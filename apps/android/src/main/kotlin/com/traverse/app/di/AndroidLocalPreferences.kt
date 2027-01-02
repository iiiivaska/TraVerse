package com.traverse.app.di

import android.annotation.SuppressLint
import android.content.Context
import com.traverse.designsystem.generated.TvThemeMode
import com.traverse.designsystem.generated.TvVisualPreset
import com.traverse.domain.model.UuidV7
import com.traverse.domain.model.UuidV7Generator
import com.traverse.domain.quest.BikeValhallaProfile
import com.traverse.domain.quest.RoadPreference
import com.traverse.domain.quest.RouteOptimization
import com.traverse.domain.quest.RoutingPreferences
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

enum class AppThemeSelection(
    val storageCode: String,
    val labelRu: String,
) {
    AUTO("AUTO", "Авто"),
    ALABASTER("ALABASTER", "Alabaster"),
    ALPINE("ALPINE", "Alpine"),
    OBSIDIAN("OBSIDIAN", "Obsidian"),
    ;

    fun resolvePreset(isSystemDark: Boolean): TvVisualPreset = when (this) {
        AUTO -> if (isSystemDark) TvVisualPreset.OBSIDIAN else TvVisualPreset.ALABASTER
        ALABASTER -> TvVisualPreset.ALABASTER
        ALPINE -> TvVisualPreset.ALPINE
        OBSIDIAN -> TvVisualPreset.OBSIDIAN
    }

    fun resolvePresetAndMode(
        isSystemDark: Boolean,
        isHudOpaqueRequired: Boolean = false,
    ): Pair<TvVisualPreset, TvThemeMode> {
        val preset = resolvePreset(isSystemDark)
        val mode = if (isHudOpaqueRequired) TvThemeMode.SunlightHud else preset.defaultMode
        return preset to mode
    }

    companion object {
        // Backward-compatible TraVerse 2.0 aliases (Cube -> Alabaster, Horizon -> Alpine, Vice -> Obsidian)
        val CUBE: AppThemeSelection get() = ALABASTER
        val HORIZON: AppThemeSelection get() = ALPINE
        val VICE: AppThemeSelection get() = OBSIDIAN

        fun fromStorageCode(raw: String?): AppThemeSelection {
            return when (raw?.trim()?.uppercase()) {
                "ALABASTER", "CUBE" -> ALABASTER
                "ALPINE", "HORIZON" -> ALPINE
                "OBSIDIAN", "VICE" -> OBSIDIAN
                else -> AUTO
            }
        }
    }
}

interface LocalPreferencesBackingStore {
    fun getString(key: String): String?
    fun putString(key: String, value: String)
    fun getBoolean(key: String, defaultValue: Boolean): Boolean
    fun putBoolean(key: String, value: Boolean)
}

class SharedPreferencesLocalStore(
    context: Context,
    prefsName: String = DEFAULT_PREFS_NAME,
) : LocalPreferencesBackingStore {
    private val prefs = context.applicationContext.getSharedPreferences(prefsName, Context.MODE_PRIVATE)

    override fun getString(key: String): String? = prefs.getString(key, null)

    @SuppressLint("ApplySharedPref")
    override fun putString(key: String, value: String) {
        // WHY: synchronous commit ensures rider_id_v1 / active pack survive immediate process kill (SIGKILL / am force-stop).
        prefs.edit().putString(key, value).commit()
    }

    override fun getBoolean(key: String, defaultValue: Boolean): Boolean =
        prefs.getBoolean(key, defaultValue)

    @SuppressLint("ApplySharedPref")
    override fun putBoolean(key: String, value: Boolean) {
        // WHY: synchronous commit ensures onboarding_completed_v1 survives immediate process kill (SIGKILL / am force-stop).
        prefs.edit().putBoolean(key, value).commit()
    }

    companion object {
        const val DEFAULT_PREFS_NAME: String = "traverse_local_preferences"
    }
}

class InMemoryLocalPreferencesStore : LocalPreferencesBackingStore {
    private val strings = HashMap<String, String>()
    private val booleans = HashMap<String, Boolean>()

    @Synchronized
    override fun getString(key: String): String? = strings[key]

    @Synchronized
    override fun putString(key: String, value: String) {
        strings[key] = value
    }

    @Synchronized
    override fun getBoolean(key: String, defaultValue: Boolean): Boolean =
        booleans[key] ?: defaultValue

    @Synchronized
    override fun putBoolean(key: String, value: Boolean) {
        booleans[key] = value
    }
}

class AndroidLocalPreferences(
    private val store: LocalPreferencesBackingStore,
    private val riderProfileMirrorFile: File? = null,
) {
    // INVARIANT: data_extraction_rules.xml backs up files/storage/ only; mirror rider_profile_v1.json there so restored main.sqlite keeps the same riderId.
    constructor(context: Context) : this(
        store = SharedPreferencesLocalStore(context),
        riderProfileMirrorFile = File(File(context.filesDir, "storage"), RIDER_PROFILE_MIRROR_FILENAME),
    )

    @Synchronized
    fun getOrCreateRiderId(idGenerator: UuidV7Generator): UuidV7 {
        val raw = store.getString(KEY_RIDER_ID)?.trim()
        if (!raw.isNullOrEmpty()) {
            val parsed = runCatching { UuidV7(raw) }.getOrNull()
            if (parsed != null) {
                ensureMirrorSynced(parsed)
                return parsed
            }
        }
        val mirrored = readMirroredRiderId()
        if (mirrored != null) {
            store.putString(KEY_RIDER_ID, mirrored.value)
            return mirrored
        }
        val created = idGenerator.next()
        writeMirroredRiderId(created)
        store.putString(KEY_RIDER_ID, created.value)
        return created
    }

    private fun readMirroredRiderId(): UuidV7? {
        val file = riderProfileMirrorFile ?: return null
        if (!file.isFile) return null
        return runCatching {
            val root = MIRROR_JSON.parseToJsonElement(file.readText(Charsets.UTF_8)) as? JsonObject
                ?: return@runCatching null
            val rawId = (root["riderId"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            if (rawId.isEmpty()) null else UuidV7(rawId)
        }.getOrNull()
    }

    private fun ensureMirrorSynced(riderId: UuidV7) {
        val file = riderProfileMirrorFile ?: return
        val existing = readMirroredRiderId()
        if (existing != riderId || !file.isFile) {
            writeMirroredRiderId(riderId)
        }
    }

    private fun writeMirroredRiderId(riderId: UuidV7) {
        val file = riderProfileMirrorFile ?: return
        runCatching {
            val parent = file.parentFile
            if (parent != null && !parent.exists()) {
                parent.mkdirs()
            }
            val tmpFile = File(file.parentFile, "${file.name}.tmp")
            val jsonObj = buildJsonObject {
                put("schemaVersion", 1)
                put("riderId", riderId.value)
            }
            tmpFile.writeText(jsonObj.toString(), Charsets.UTF_8)
            try {
                Files.move(
                    tmpFile.toPath(),
                    file.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING,
                )
            } catch (_: UnsupportedOperationException) {
                Files.move(tmpFile.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tmpFile.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        }
    }

    var isOnboardingCompleted: Boolean
        @Synchronized
        get() = store.getBoolean(KEY_ONBOARDING_COMPLETED, defaultValue = false)
        @Synchronized
        set(value) {
            store.putBoolean(KEY_ONBOARDING_COMPLETED, value)
        }

    private val revision = com.traverse.domain.ports.RouteRevision()
    internal fun bindRouteChanges(serialize: (() -> Unit) -> Unit) = revision.bind(serialize)
    internal val packChanges get() = revision.changes
    internal val activeRegionPackRevision: Long get() = revision.value

    var activeRegionPackId: String
        @Synchronized
        get() {
            val stored = store.getString(KEY_ACTIVE_REGION_PACK_ID)?.trim()
            return if (stored != null && RegionPackPathValidator.isValidPackId(stored)) {
                stored
            } else {
                DEFAULT_REGION_PACK_ID
            }
        }
        @Synchronized
        set(value) {
            val trimmed = value.trim()
            if (RegionPackPathValidator.isValidPackId(trimmed)) {
                // Revoke readers before the write, including a return to the same pack after an intervening choice.
                if (trimmed != activeRegionPackId) {
                    revision.advance()
                }
                store.putString(KEY_ACTIVE_REGION_PACK_ID, trimmed)
            }
        }

    var isHudVoiceEnabled: Boolean
        @Synchronized
        get() = store.getBoolean(KEY_HUD_VOICE_ENABLED, defaultValue = true)
        @Synchronized
        set(value) {
            store.putBoolean(KEY_HUD_VOICE_ENABLED, value)
        }

    var isAutoPauseEnabled: Boolean
        @Synchronized
        get() = store.getBoolean(KEY_AUTO_PAUSE_ENABLED, defaultValue = true)
        @Synchronized
        set(value) {
            store.putBoolean(KEY_AUTO_PAUSE_ENABLED, value)
        }

    var themeSelection: AppThemeSelection
        @Synchronized
        get() = AppThemeSelection.fromStorageCode(store.getString(KEY_THEME_SELECTION))
        @Synchronized
        set(value) {
            store.putString(KEY_THEME_SELECTION, value.storageCode)
        }

    var routingPreferences: RoutingPreferences
        @Synchronized
        get() = RoutingPreferences(
            roadPreference = RoadPreference.fromStorageCode(store.getString(KEY_ROUTING_ROAD_PREF)),
            optimization = RouteOptimization.fromStorageCode(store.getString(KEY_ROUTING_OPT_MODE)),
        )
        @Synchronized
        set(value) {
            store.putString(KEY_ROUTING_ROAD_PREF, value.roadPreference.storageCode)
            store.putString(KEY_ROUTING_OPT_MODE, value.optimization.storageCode)
        }

    var onboardingBikeStyle: BikeValhallaProfile
        @Synchronized
        get() = BikeValhallaProfile.fromBikeBrand(store.getString(KEY_ONBOARDING_BIKE_STYLE))
        @Synchronized
        set(value) {
            store.putString(KEY_ONBOARDING_BIKE_STYLE, value.storageCode)
        }

    override fun toString(): String = "AndroidLocalPreferences(<redacted>)"

    companion object {
        const val KEY_RIDER_ID: String = "traverse.local.rider_id.v1"
        const val KEY_ONBOARDING_COMPLETED: String = "traverse.onboarding.completed.v1"
        const val KEY_ACTIVE_REGION_PACK_ID: String = "traverse.active.region_pack_id.v1"
        const val KEY_HUD_VOICE_ENABLED: String = "traverse.hud.voice_enabled.v1"
        const val KEY_AUTO_PAUSE_ENABLED: String = "traverse.hud.auto_pause_enabled.v1"
        const val KEY_THEME_SELECTION: String = "traverse.ui.theme_selection.v1"
        const val KEY_ROUTING_ROAD_PREF: String = "traverse.routing.road_pref.v1"
        const val KEY_ROUTING_OPT_MODE: String = "traverse.routing.opt_mode.v1"
        const val KEY_ONBOARDING_BIKE_STYLE: String = "traverse.onboarding.bike_style.v1"
        const val FULL_MOSCOW_PACK_ID: String = "ru-mow-moscow"
        const val LEGACY_MOSCOW_CENTER_PACK_ID: String = "ru-mow-moscow-center"
        const val DEFAULT_REGION_PACK_ID: String = FULL_MOSCOW_PACK_ID
        const val RIDER_PROFILE_MIRROR_FILENAME: String = "rider_profile_v1.json"

        private val MIRROR_JSON: Json = Json {
            ignoreUnknownKeys = true
        }

        fun inMemory(riderProfileMirrorFile: File? = null): AndroidLocalPreferences =
            AndroidLocalPreferences(InMemoryLocalPreferencesStore(), riderProfileMirrorFile)
    }
}
