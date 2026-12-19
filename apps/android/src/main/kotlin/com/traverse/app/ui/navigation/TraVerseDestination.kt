package com.traverse.app.ui.navigation

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import com.traverse.designsystem.generated.TvThemeMode
import com.traverse.presentation.ride.ActiveRideHudEffect

enum class TraVerseFlow(val figmaSectionId: String) {
    ONBOARDING("18:126"),
    ATLAS_MAP("88:226"),
    RIDE_HUD_AND_POST_RIDE("88:611"),
    IMPORT_PRIVACY_GARAGE_BACKUP("88:890"),
    PAYWALL("88:1172"),
}

@Immutable
enum class TraVerseDestination(
    val flow: TraVerseFlow,
    val figmaScreenName: String,
    val figmaNodeId: String,
    val defaultThemeMode: TvThemeMode,
) {
    OnboardingWelcomeZeroLogin(
        flow = TraVerseFlow.ONBOARDING,
        figmaScreenName = "Onboarding/Welcome/ZeroLogin",
        figmaNodeId = "88:9",
        defaultThemeMode = TvThemeMode.AtlasLight,
    ),
    OnboardingRegionPackDownloading(
        flow = TraVerseFlow.ONBOARDING,
        figmaScreenName = "Onboarding/RegionPack/Downloading",
        figmaNodeId = "88:63",
        defaultThemeMode = TvThemeMode.AtlasLight,
    ),
    OnboardingImportHealthOneTap(
        flow = TraVerseFlow.ONBOARDING,
        figmaScreenName = "Onboarding/Import/HealthKitOneTap",
        figmaNodeId = "88:118",
        defaultThemeMode = TvThemeMode.AtlasLight,
    ),
    OnboardingTrialSoftSkip(
        flow = TraVerseFlow.ONBOARDING,
        figmaScreenName = "Onboarding/Trial/SoftSkip",
        figmaNodeId = "88:161",
        defaultThemeMode = TvThemeMode.AtlasLight,
    ),

    MapHomeDefault(
        flow = TraVerseFlow.ATLAS_MAP,
        figmaScreenName = "Map/Home/Default",
        figmaNodeId = "88:234",
        defaultThemeMode = TvThemeMode.AtlasLight,
    ),
    MapHomeDark(
        flow = TraVerseFlow.ATLAS_MAP,
        figmaScreenName = "Map/Home/Dark",
        figmaNodeId = "88:318",
        defaultThemeMode = TvThemeMode.AtlasDark,
    ),
    MapHomeOffline(
        flow = TraVerseFlow.ATLAS_MAP,
        figmaScreenName = "Map/Home/Offline",
        figmaNodeId = "88:402",
        defaultThemeMode = TvThemeMode.AtlasLight,
    ),
    MapHomeColdStartFog(
        flow = TraVerseFlow.ATLAS_MAP,
        figmaScreenName = "Map/Home/ColdStartFog",
        figmaNodeId = "88:481",
        defaultThemeMode = TvThemeMode.AtlasLight,
    ),
    MapReliefModeToggle(
        flow = TraVerseFlow.ATLAS_MAP,
        figmaScreenName = "Map/ReliefMode/Toggle",
        figmaNodeId = "88:538",
        defaultThemeMode = TvThemeMode.AtlasLight,
    ),

    RideHudActiveSunlight(
        flow = TraVerseFlow.RIDE_HUD_AND_POST_RIDE,
        figmaScreenName = "RideHUD/Active/SunlightHighContrast",
        figmaNodeId = "88:619",
        defaultThemeMode = TvThemeMode.SunlightHud,
    ),
    RideHudGpsLostTunnel(
        flow = TraVerseFlow.RIDE_HUD_AND_POST_RIDE,
        figmaScreenName = "RideHUD/Anomaly/GpsLostTunnel",
        figmaNodeId = "88:711",
        defaultThemeMode = TvThemeMode.SunlightHud,
    ),
    PostRideAntiCheatQuarantine(
        flow = TraVerseFlow.RIDE_HUD_AND_POST_RIDE,
        figmaScreenName = "PostRide/AntiCheat/SuspectedMotorized",
        figmaNodeId = "88:772",
        defaultThemeMode = TvThemeMode.AtlasLight,
    ),
    PostRideShareCardPrivacyZone(
        flow = TraVerseFlow.RIDE_HUD_AND_POST_RIDE,
        figmaScreenName = "PostRide/ShareCard/PrivacyZone",
        figmaNodeId = "88:839",
        defaultThemeMode = TvThemeMode.AtlasDark,
    ),

    ImportLocalBulkZip(
        flow = TraVerseFlow.IMPORT_PRIVACY_GARAGE_BACKUP,
        figmaScreenName = "Import/Local/BulkZip",
        figmaNodeId = "88:898",
        defaultThemeMode = TvThemeMode.AtlasLight,
    ),
    SettingsPrivacyZoneEdit(
        flow = TraVerseFlow.IMPORT_PRIVACY_GARAGE_BACKUP,
        figmaScreenName = "Settings/PrivacyZone/Edit",
        figmaNodeId = "88:958",
        defaultThemeMode = TvThemeMode.AtlasLight,
    ),
    GarageBikeDetailDefault(
        flow = TraVerseFlow.IMPORT_PRIVACY_GARAGE_BACKUP,
        figmaScreenName = "Garage/BikeDetail/Default",
        figmaNodeId = "88:1037",
        defaultThemeMode = TvThemeMode.AtlasLight,
    ),
    SettingsBackupManualZip(
        flow = TraVerseFlow.IMPORT_PRIVACY_GARAGE_BACKUP,
        figmaScreenName = "Settings/Backup/ManualZip",
        figmaNodeId = "88:1122",
        defaultThemeMode = TvThemeMode.AtlasLight,
    ),

    PaywallProOffer(
        flow = TraVerseFlow.PAYWALL,
        figmaScreenName = "Paywall/Pro/Offer",
        figmaNodeId = "88:1180",
        defaultThemeMode = TvThemeMode.AtlasLight,
    ),
    PaywallProFreeComparison(
        flow = TraVerseFlow.PAYWALL,
        figmaScreenName = "Paywall/Pro/FreeComparison",
        figmaNodeId = "88:1242",
        defaultThemeMode = TvThemeMode.AtlasLight,
    );

    val isMapHomeDestination: Boolean
        get() = when (this) {
            MapHomeDefault,
            MapHomeDark,
            MapHomeOffline,
            MapHomeColdStartFog,
            -> true
            else -> false
        }

    companion object {
        fun resolveInitialForColdLaunch(
            isOnboardingCompleted: Boolean,
            debugOverrideDestination: TraVerseDestination? = null,
        ): TraVerseDestination = debugOverrideDestination
            ?: if (isOnboardingCompleted) MapHomeDefault else OnboardingWelcomeZeroLogin

        fun fromRouteName(raw: String?): TraVerseDestination? {
            if (raw.isNullOrBlank()) return null
            val trimmed = raw.trim()
            return entries.firstOrNull {
                it.name.equals(trimmed, ignoreCase = true) ||
                    it.figmaScreenName.equals(trimmed, ignoreCase = true)
            }
        }
    }
}

@Immutable
data class TraVerseNavigationState(
    val backStack: List<TraVerseDestination> = listOf(TraVerseDestination.OnboardingWelcomeZeroLogin),
) {
    init {
        require(backStack.isNotEmpty()) { "Navigation backStack must not be empty" }
    }

    val current: TraVerseDestination
        get() = backStack.last()

    val canGoBack: Boolean
        get() = backStack.size > 1

    fun navigateTo(destination: TraVerseDestination, replaceTop: Boolean = false): TraVerseNavigationState {
        if (current == destination) return this
        val nextStack = if (replaceTop) {
            backStack.dropLast(1) + destination
        } else {
            backStack + destination
        }
        return copy(backStack = nextStack)
    }

    fun resetTo(destination: TraVerseDestination): TraVerseNavigationState =
        TraVerseNavigationState(backStack = listOf(destination))

    fun popBack(): TraVerseNavigationState {
        if (!canGoBack) return this
        return copy(backStack = backStack.dropLast(1))
    }

    fun applyActiveRideEffect(effect: ActiveRideHudEffect): TraVerseNavigationState =
        when (effect) {
            is ActiveRideHudEffect.RideFinalized -> navigateTo(TraVerseDestination.PostRideAntiCheatQuarantine)
            is ActiveRideHudEffect.EmptyRideDiscarded -> resetTo(TraVerseDestination.MapHomeDefault)
            else -> this
        }

    fun resolveThemeMode(overrideMode: TvThemeMode? = null): TvThemeMode {
        // INVARIANT: SunlightHUD handlebar screens strictly enforce opaque high-contrast mode (ADR-002 / Design System).
        if (current.defaultThemeMode == TvThemeMode.SunlightHud) {
            return TvThemeMode.SunlightHud
        }
        if (current == TraVerseDestination.MapHomeDark || current == TraVerseDestination.PostRideShareCardPrivacyZone) {
            return TvThemeMode.AtlasDark
        }
        if (current == TraVerseDestination.MapHomeDefault) {
            return TvThemeMode.AtlasLight
        }
        return overrideMode ?: current.defaultThemeMode
    }

    companion object {
        fun initialForLaunch(
            initialDestination: TraVerseDestination,
            isRideActive: Boolean,
        ): TraVerseNavigationState =
            if (isRideActive &&
                (initialDestination == TraVerseDestination.OnboardingWelcomeZeroLogin ||
                    initialDestination == TraVerseDestination.MapHomeDefault)
            ) {
                TraVerseNavigationState(
                    backStack = listOf(
                        TraVerseDestination.MapHomeDefault,
                        TraVerseDestination.RideHudActiveSunlight,
                    ),
                )
            } else {
                TraVerseNavigationState(backStack = listOf(initialDestination))
            }

        fun encodeBackStack(state: TraVerseNavigationState): List<String> =
            state.backStack.map { it.name }

        fun decodeBackStack(
            saved: List<String>,
            fallback: TraVerseDestination = TraVerseDestination.OnboardingWelcomeZeroLogin,
        ): TraVerseNavigationState {
            val restored = saved.mapNotNull { TraVerseDestination.fromRouteName(it) }
            return TraVerseNavigationState(backStack = restored.ifEmpty { listOf(fallback) })
        }

        fun saver(
            fallback: TraVerseDestination = TraVerseDestination.OnboardingWelcomeZeroLogin,
        ): Saver<TraVerseNavigationState, Any> = listSaver(
            save = { encodeBackStack(it) },
            restore = { decodeBackStack(it, fallback) },
        )
    }
}
