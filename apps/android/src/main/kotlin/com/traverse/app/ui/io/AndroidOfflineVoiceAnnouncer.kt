package com.traverse.app.ui.io

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.traverse.app.di.AndroidLocalPreferences
import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.UuidV7
import com.traverse.domain.navigation.RideVoiceCueEngine
import com.traverse.domain.navigation.RideVoiceUtterance
import com.traverse.domain.navigation.RouteManeuver
import com.traverse.domain.navigation.RouteManeuverExtractor
import com.traverse.domain.navigation.RouteProgress
import com.traverse.domain.navigation.VoiceLocale
import com.traverse.domain.ports.Clock
import com.traverse.presentation.ride.ActiveRideHudUiState
import com.traverse.presentation.ride.RideRecordingPhase
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

enum class OfflineSpeechQueueMode {
    FLUSH,
    ADD,
}

interface OfflineSpeechListener {
    fun onEngineReady()
    fun onStart(utteranceId: String)
    fun onDone(utteranceId: String)
    fun onError(utteranceId: String)
    fun onStop(utteranceId: String, interrupted: Boolean)
}

interface OfflineTtsEngine {
    val isReady: Boolean
    fun setListener(listener: OfflineSpeechListener)
    fun setLocale(locale: VoiceLocale): Boolean
    fun speak(
        text: String,
        queueMode: OfflineSpeechQueueMode,
        utteranceId: String,
        networkSynthesisDisabled: Boolean,
    ): Boolean

    fun stop()
    fun shutdown()
}

interface TransientAudioFocusController {
    fun requestTransientDuckFocus(): Boolean
    fun abandonTransientDuckFocus()
}

interface RideVoiceAnnouncing {
    fun speak(utterance: RideVoiceUtterance, locale: VoiceLocale = defaultVoiceLocale())
    fun stopAndAbandonFocus()
    fun shutdown()
}

object NoOpRideVoiceAnnouncer : RideVoiceAnnouncing {
    override fun speak(utterance: RideVoiceUtterance, locale: VoiceLocale) = Unit
    override fun stopAndAbandonFocus() = Unit
    override fun shutdown() = Unit
}

fun defaultVoiceLocale(locale: Locale = Locale.getDefault()): VoiceLocale =
    if (locale.language.equals("ru", ignoreCase = true)) VoiceLocale.RU else VoiceLocale.EN

fun VoiceLocale.toJavaLocale(): Locale = when (this) {
    VoiceLocale.RU -> Locale("ru", "RU")
    VoiceLocale.EN -> Locale.US
}

class AndroidAudioManagerDuckFocusController(
    context: Context,
    onFocusLost: () -> Unit = {},
) : TransientAudioFocusController {
    private val lock = Any()
    private val audioManager: AudioManager? =
        context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    // INVARIANT: v1.2-F — transient ducking only so music/podcasts return to 100% volume immediately after each phrase.
    private val focusRequest: AudioFocusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(navigationSpeechAttributes())
        .setAcceptsDelayedFocusGain(false)
        .setWillPauseWhenDucked(false)
        .setOnAudioFocusChangeListener { change -> if (change < 0) onFocusLost() }
        .build()

    private var hasFocus: Boolean = false

    override fun requestTransientDuckFocus(): Boolean {
        synchronized(lock) {
            val manager = audioManager ?: return false
            if (hasFocus) return true
            val result = runCatching { manager.requestAudioFocus(focusRequest) }
                .getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
            hasFocus = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            return hasFocus
        }
    }

    override fun abandonTransientDuckFocus() {
        synchronized(lock) {
            if (!hasFocus) return
            hasFocus = false
            runCatching { audioManager?.abandonAudioFocusRequest(focusRequest) }
        }
    }
}

private fun navigationSpeechAttributes(): AudioAttributes = AudioAttributes.Builder()
    .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
    .build()

internal fun isInstalledRussianGuidanceVoice(
    locale: Locale,
    requiresNetwork: Boolean,
    features: Set<String>?,
): Boolean = locale.language == "ru" && locale.country == "RU" && !requiresNetwork &&
    features != null && TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in features

class AndroidTextToSpeechEngine(
    context: Context,
    private val installedRussianOnly: Boolean = false,
) : OfflineTtsEngine {
    private val lock = Any()
    @Volatile
    private var ready: Boolean = false
    @Volatile
    private var listener: OfflineSpeechListener? = null
    private var shutDown: Boolean = false
    private var tts: TextToSpeech? = null

    override val isReady: Boolean
        get() = ready && !shutDown

    init {
        val appContext = context.applicationContext
        val instance = runCatching {
            TextToSpeech(appContext) { status ->
                val becameReady = synchronized(lock) {
                    if (shutDown) {
                        false
                    } else {
                        ready = status == TextToSpeech.SUCCESS
                        ready
                    }
                }
                if (becameReady) {
                    listener?.onEngineReady()
                }
            }
        }.getOrNull()

        if (instance != null) {
            instance.setOnUtteranceProgressListener(
                object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        if (!utteranceId.isNullOrEmpty()) {
                            listener?.onStart(utteranceId)
                        }
                    }

                    override fun onDone(utteranceId: String?) {
                        if (!utteranceId.isNullOrEmpty()) {
                            listener?.onDone(utteranceId)
                        }
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        if (!utteranceId.isNullOrEmpty()) {
                            listener?.onError(utteranceId)
                        }
                    }

                    override fun onError(utteranceId: String?, errorCode: Int) {
                        if (!utteranceId.isNullOrEmpty()) {
                            listener?.onError(utteranceId)
                        }
                    }

                    override fun onStop(utteranceId: String?, interrupted: Boolean) {
                        if (!utteranceId.isNullOrEmpty()) {
                            listener?.onStop(utteranceId, interrupted)
                        }
                    }
                },
            )
            synchronized(lock) {
                if (shutDown) {
                    runCatching { instance.shutdown() }
                } else {
                    tts = instance
                }
            }
        }
    }

    override fun setListener(listener: OfflineSpeechListener) {
        this.listener = listener
        if (isReady) {
            listener.onEngineReady()
        }
    }

    override fun setLocale(locale: VoiceLocale): Boolean {
        synchronized(lock) {
            val engine = tts ?: return false
            if (!isReady) return false
            if (installedRussianOnly) {
                return locale == VoiceLocale.RU && selectInstalledRussianVoice(engine)
            }
            val targetLocale = locale.toJavaLocale()
            val availability = runCatching { engine.setLanguage(targetLocale) }
                .getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
            runCatching {
                val offlineVoice = engine.voices
                    ?.firstOrNull { voice ->
                        !voice.isNetworkConnectionRequired &&
                            voice.locale.language.equals(targetLocale.language, ignoreCase = true)
                    }
                if (offlineVoice != null) {
                    engine.voice = offlineVoice
                }
            }
            return availability != TextToSpeech.LANG_MISSING_DATA &&
                availability != TextToSpeech.LANG_NOT_SUPPORTED
        }
    }

    private fun selectInstalledRussianVoice(engine: TextToSpeech): Boolean = runCatching {
        val candidate = engine.voices?.firstOrNull {
            isInstalledRussianGuidanceVoice(it.locale, it.isNetworkConnectionRequired, it.features)
        } ?: return@runCatching false
        if (engine.setVoice(candidate) != TextToSpeech.SUCCESS) return@runCatching false
        val active = engine.voice ?: return@runCatching false
        active.name == candidate.name &&
            isInstalledRussianGuidanceVoice(active.locale, active.isNetworkConnectionRequired, active.features)
    }.getOrDefault(false)

    override fun speak(
        text: String,
        queueMode: OfflineSpeechQueueMode,
        utteranceId: String,
        networkSynthesisDisabled: Boolean,
    ): Boolean {
        synchronized(lock) {
            val engine = tts ?: return false
            if (!isReady) return false
            if (installedRussianOnly && (!networkSynthesisDisabled || !selectInstalledRussianVoice(engine))) return false
            val androidMode = when (queueMode) {
                OfflineSpeechQueueMode.FLUSH -> TextToSpeech.QUEUE_FLUSH
                OfflineSpeechQueueMode.ADD -> TextToSpeech.QUEUE_ADD
            }
            val params = Bundle().apply {
                if (networkSynthesisDisabled && !installedRussianOnly) {
                    // INVARIANT: ADR-003 & v1.2-F — strictly offline on-device synthesis only.
                    putString(TextToSpeech.Engine.KEY_FEATURE_NETWORK_SYNTHESIS, "false")
                }
            }
            val result = runCatching {
                if (installedRussianOnly &&
                    engine.setAudioAttributes(navigationSpeechAttributes()) != TextToSpeech.SUCCESS
                ) return false
                engine.speak(text, androidMode, params, utteranceId)
            }.getOrDefault(TextToSpeech.ERROR)
            return result == TextToSpeech.SUCCESS
        }
    }

    override fun stop() {
        synchronized(lock) {
            runCatching { tts?.stop() }
        }
    }

    override fun shutdown() {
        synchronized(lock) {
            shutDown = true
            ready = false
            runCatching { tts?.stop() }
            runCatching { tts?.shutdown() }
            tts = null
            if (installedRussianOnly) listener = null
        }
    }
}

class AndroidOfflineVoiceAnnouncer(
    private val ttsEngine: OfflineTtsEngine,
    private val audioFocus: TransientAudioFocusController,
) : RideVoiceAnnouncing, OfflineSpeechListener {
    constructor(context: Context) : this(
        ttsEngine = AndroidTextToSpeechEngine(context),
        audioFocus = AndroidAudioManagerDuckFocusController(context),
    )

    private val lock = Any()
    private val inFlightUtteranceIds = LinkedHashSet<String>()
    private var focusHeld: Boolean = false
    private var nextSequence: Long = 0L
    private var pendingBeforeInit: Pair<RideVoiceUtterance, VoiceLocale>? = null
    private var isShutDown: Boolean = false

    init {
        ttsEngine.setListener(this)
    }

    override fun speak(utterance: RideVoiceUtterance, locale: VoiceLocale) {
        val text = utterance.text.trim()
        if (text.isEmpty()) return
        synchronized(lock) {
            if (isShutDown) return
            if (!ttsEngine.isReady) {
                pendingBeforeInit = utterance.copy(text = text) to locale
                return
            }
            speakLocked(text = text, interruptCurrent = utterance.interruptCurrent, locale = locale)
        }
    }

    override fun onEngineReady() {
        synchronized(lock) {
            if (isShutDown || !ttsEngine.isReady) return
            val pending = pendingBeforeInit ?: return
            pendingBeforeInit = null
            speakLocked(
                text = pending.first.text,
                interruptCurrent = pending.first.interruptCurrent,
                locale = pending.second,
            )
        }
    }

    override fun onStart(utteranceId: String) = Unit

    override fun onDone(utteranceId: String) {
        onUtteranceFinished(utteranceId)
    }

    override fun onError(utteranceId: String) {
        onUtteranceFinished(utteranceId)
    }

    override fun onStop(utteranceId: String, interrupted: Boolean) {
        onUtteranceFinished(utteranceId)
    }

    override fun stopAndAbandonFocus() {
        synchronized(lock) {
            pendingBeforeInit = null
            inFlightUtteranceIds.clear()
            ttsEngine.stop()
            if (focusHeld) {
                focusHeld = false
                audioFocus.abandonTransientDuckFocus()
            }
        }
    }

    override fun shutdown() {
        synchronized(lock) {
            if (isShutDown) return
            isShutDown = true
            pendingBeforeInit = null
            inFlightUtteranceIds.clear()
            ttsEngine.stop()
            if (focusHeld) {
                focusHeld = false
                audioFocus.abandonTransientDuckFocus()
            }
            ttsEngine.shutdown()
        }
    }

    private fun speakLocked(
        text: String,
        interruptCurrent: Boolean,
        locale: VoiceLocale,
    ) {
        val utteranceId = "tv_voice_${++nextSequence}"
        val queueMode = if (interruptCurrent) {
            // WHY: Drop older IDs and register the replacement ID before QUEUE_FLUSH so onStop(oldId) cannot drop audio focus mid-phrase.
            inFlightUtteranceIds.clear()
            OfflineSpeechQueueMode.FLUSH
        } else {
            OfflineSpeechQueueMode.ADD
        }
        inFlightUtteranceIds.add(utteranceId)

        if (!focusHeld) {
            val granted = audioFocus.requestTransientDuckFocus()
            if (!granted) {
                inFlightUtteranceIds.remove(utteranceId)
                return
            }
            focusHeld = true
        }

        ttsEngine.setLocale(locale)
        val started = ttsEngine.speak(
            text = text,
            queueMode = queueMode,
            utteranceId = utteranceId,
            networkSynthesisDisabled = true,
        )
        if (!started) {
            inFlightUtteranceIds.remove(utteranceId)
            if (inFlightUtteranceIds.isEmpty() && focusHeld) {
                focusHeld = false
                audioFocus.abandonTransientDuckFocus()
            }
        }
    }

    private fun onUtteranceFinished(utteranceId: String) {
        synchronized(lock) {
            if (!inFlightUtteranceIds.remove(utteranceId)) return
            if (inFlightUtteranceIds.isEmpty() && focusHeld) {
                focusHeld = false
                audioFocus.abandonTransientDuckFocus()
            }
        }
    }
}

class RideVoiceGuidanceController(
    private val announcer: RideVoiceAnnouncing,
    private val localPreferences: AndroidLocalPreferences,
    private val clock: Clock,
    private val localeProvider: () -> VoiceLocale = { defaultVoiceLocale() },
) {
    private val lock = Any()
    private val cueEngine = RideVoiceCueEngine(localeProvider())
    private val _isVoiceEnabled = MutableStateFlow(localPreferences.isHudVoiceEnabled)
    private val _routeProgress = MutableStateFlow<RouteProgress?>(null)

    private var plannedRoutePoints: List<GeoCoordinate> = emptyList()
    private var maneuvers: List<RouteManeuver> = emptyList()
    private var previousAlongRouteMeters: Double? = null
    private var lastObservedPhase: RideRecordingPhase = RideRecordingPhase.IDLE
    private var activeRideId: UuidV7? = null
    private var lastEvaluatedFixKey: Pair<Double, Double>? = null
    private var lastObservedConfirmedFixCount: Int = 0
    private var lastObservedNewHexCount: Int = 0
    @Volatile
    private var viewModelOwnsRouteVoiceCues: Boolean = false

    val isVoiceEnabled: StateFlow<Boolean> = _isVoiceEnabled.asStateFlow()
    val routeProgress: StateFlow<RouteProgress?> = _routeProgress.asStateFlow()

    fun setVoiceEnabled(enabled: Boolean) {
        synchronized(lock) {
            localPreferences.isHudVoiceEnabled = enabled
            _isVoiceEnabled.value = enabled
            if (!enabled) {
                announcer.stopAndAbandonFocus()
            }
        }
    }

    fun speakExternalUtterance(
        utterance: RideVoiceUtterance,
        locale: VoiceLocale = localeProvider(),
    ) {
        if (!_isVoiceEnabled.value) return
        announcer.speak(utterance, locale)
    }

    fun setViewModelOwnsRouteVoiceCues(owns: Boolean) {
        viewModelOwnsRouteVoiceCues = owns
    }

    fun toggleVoiceEnabled(): Boolean {
        val next = !_isVoiceEnabled.value
        setVoiceEnabled(next)
        return next
    }

    fun updatePlannedRoute(points: List<GeoCoordinate>) {
        synchronized(lock) {
            if (points == plannedRoutePoints) return
            plannedRoutePoints = points.toList()
            maneuvers = if (points.size >= 2) {
                RouteManeuverExtractor.extractFromPoints(points)
            } else {
                emptyList()
            }
            previousAlongRouteMeters = null
            _routeProgress.value = null
            lastEvaluatedFixKey = null
        }
    }

    fun onHudStateChanged(
        state: ActiveRideHudUiState,
        latestCoordinate: GeoCoordinate? = null,
    ) {
        var utteranceToSpeak: Pair<RideVoiceUtterance, VoiceLocale>? = null
        synchronized(lock) {
            val prevPhase = lastObservedPhase
            val isNewRideSession = state.phase == RideRecordingPhase.RECORDING &&
                (prevPhase == RideRecordingPhase.IDLE ||
                    prevPhase == RideRecordingPhase.SUMMARY ||
                    (state.activeRideId != null && state.activeRideId != activeRideId))

            when {
                isNewRideSession -> {
                    val locale = localeProvider()
                    cueEngine.locale = locale
                    cueEngine.reset()
                    activeRideId = state.activeRideId
                    previousAlongRouteMeters = null
                    _routeProgress.value = null
                    lastEvaluatedFixKey = null
                    lastObservedConfirmedFixCount = state.confirmedFixCount
                    lastObservedNewHexCount = state.newHexCount
                    if (_isVoiceEnabled.value) {
                        utteranceToSpeak = cueEngine.onRideStarted() to locale
                    }
                }

                prevPhase == RideRecordingPhase.RECORDING && state.phase == RideRecordingPhase.PAUSED -> {
                    val locale = localeProvider()
                    cueEngine.locale = locale
                    if (_isVoiceEnabled.value) {
                        utteranceToSpeak = cueEngine.onRidePaused() to locale
                    }
                }

                prevPhase == RideRecordingPhase.PAUSED && state.phase == RideRecordingPhase.RECORDING -> {
                    val locale = localeProvider()
                    cueEngine.locale = locale
                    if (_isVoiceEnabled.value) {
                        utteranceToSpeak = cueEngine.onRideResumed() to locale
                    }
                }

                state.phase == RideRecordingPhase.SUMMARY && prevPhase != RideRecordingPhase.SUMMARY -> {
                    val completed = state.completedRide
                    if (completed != null && _isVoiceEnabled.value) {
                        val locale = localeProvider()
                        cueEngine.locale = locale
                        utteranceToSpeak = cueEngine.onRideFinished(
                            distanceKm = completed.distanceMeters / 1000.0,
                            newHexCount = state.newHexCount.coerceIn(0, completed.unlockedHexIds.size),
                        ) to locale
                    }
                    activeRideId = null
                    previousAlongRouteMeters = null
                    _routeProgress.value = null
                    lastEvaluatedFixKey = null
                    lastObservedConfirmedFixCount = 0
                    lastObservedNewHexCount = 0
                }

                state.phase == RideRecordingPhase.IDLE && prevPhase != RideRecordingPhase.IDLE -> {
                    activeRideId = null
                    previousAlongRouteMeters = null
                    _routeProgress.value = null
                    lastEvaluatedFixKey = null
                    lastObservedConfirmedFixCount = 0
                    lastObservedNewHexCount = 0
                    cueEngine.reset()
                    announcer.stopAndAbandonFocus()
                }
            }
            lastObservedPhase = state.phase

            if (utteranceToSpeak == null && state.phase == RideRecordingPhase.RECORDING) {
                val hasNewFix = state.confirmedFixCount > lastObservedConfirmedFixCount
                val hasNewHex = state.newHexCount > lastObservedNewHexCount
                lastObservedConfirmedFixCount = state.confirmedFixCount
                lastObservedNewHexCount = state.newHexCount
                if (hasNewFix && latestCoordinate != null) {
                    val fixKey = latestCoordinate.latDeg to latestCoordinate.lonDeg
                    if (fixKey != lastEvaluatedFixKey) {
                        utteranceToSpeak = evaluateFixLocked(
                            coordinate = latestCoordinate,
                            newHexCount = state.newHexCount,
                            nowMs = clock.nowEpochMs(),
                        )
                    } else if (hasNewHex) {
                        utteranceToSpeak = evaluateHexMilestonesLocked(
                            newHexCount = state.newHexCount,
                            nowMs = clock.nowEpochMs(),
                        )
                    }
                } else if (hasNewHex) {
                    utteranceToSpeak = evaluateHexMilestonesLocked(
                        newHexCount = state.newHexCount,
                        nowMs = clock.nowEpochMs(),
                    )
                }
            }
        }
        utteranceToSpeak?.let { (utterance, locale) ->
            announcer.speak(utterance, locale)
        }
    }

    fun onLiveFix(
        coordinate: GeoCoordinate,
        newHexCount: Int,
        nowMs: Long = clock.nowEpochMs(),
    ): RouteProgress? {
        var utteranceToSpeak: Pair<RideVoiceUtterance, VoiceLocale>? = null
        val progress: RouteProgress?
        synchronized(lock) {
            utteranceToSpeak = evaluateFixLocked(
                coordinate = coordinate,
                newHexCount = newHexCount,
                nowMs = nowMs,
            )
            progress = _routeProgress.value
        }
        utteranceToSpeak?.let { (utterance, locale) ->
            announcer.speak(utterance, locale)
        }
        return progress
    }

    fun shutdown() {
        synchronized(lock) {
            announcer.shutdown()
        }
    }

    private fun evaluateFixLocked(
        coordinate: GeoCoordinate,
        newHexCount: Int,
        nowMs: Long,
    ): Pair<RideVoiceUtterance, VoiceLocale>? {
        lastEvaluatedFixKey = coordinate.latDeg to coordinate.lonDeg
        val progress = if (plannedRoutePoints.size >= 2) {
            RouteManeuverExtractor.computeProgress(
                location = coordinate,
                routePoints = plannedRoutePoints,
                maneuvers = maneuvers,
                previousAlongRouteMeters = previousAlongRouteMeters,
            )
        } else {
            null
        }
        if (progress != null) {
            previousAlongRouteMeters = progress.alongRouteMeters
            _routeProgress.value = progress
        }

        val locale = localeProvider()
        cueEngine.locale = locale
        if (viewModelOwnsRouteVoiceCues) {
            return null
        }
        val utterance = cueEngine.evaluateTick(
            alongRouteMeters = progress?.alongRouteMeters ?: Double.NaN,
            crossTrackMeters = progress?.crossTrackMeters ?: Double.NaN,
            maneuvers = if (progress != null) maneuvers else emptyList(),
            newHexCount = newHexCount,
            nowMs = nowMs,
        )
        return if (utterance != null && _isVoiceEnabled.value) {
            utterance to locale
        } else {
            null
        }
    }

    private fun evaluateHexMilestonesLocked(
        newHexCount: Int,
        nowMs: Long,
    ): Pair<RideVoiceUtterance, VoiceLocale>? {
        val currentProgress = _routeProgress.value
        val locale = localeProvider()
        cueEngine.locale = locale
        val utterance = cueEngine.evaluateTick(
            alongRouteMeters = currentProgress?.alongRouteMeters ?: Double.NaN,
            crossTrackMeters = currentProgress?.crossTrackMeters ?: Double.NaN,
            maneuvers = if (currentProgress != null) maneuvers else emptyList(),
            newHexCount = newHexCount,
            nowMs = nowMs,
        )
        return if (utterance != null && _isVoiceEnabled.value) {
            utterance to locale
        } else {
            null
        }
    }
}
