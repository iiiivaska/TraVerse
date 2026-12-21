package com.traverse.app.ui.navigation

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import com.traverse.designsystem.generated.TvThemeMode
import com.traverse.presentation.ride.ActiveRideHudEffect

enum class RootTab(val labelRu: String) {
    ATLAS("Карта"),
    DATA("Журнал"),
    GARAGE("Гараж"),
    SETTINGS("Настройки"),
}

enum class TraVerseFlow(val figmaSectionId: String) {
    ONBOARDING("18:126"),
    ATLAS_MAP("180:957"),
    RIDE_HUD_AND_POST_RIDE("180:957"),
    IMPORT_PRIVACY_GARAGE_BACKUP("179:865"),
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
        figmaNodeId = "180:959",
        defaultThemeMode = TvThemeMode.AtlasLight,
    ),
    MapHomeDark(
        flow = TraVerseFlow.ATLAS_MAP,
        figmaScreenName = "Map/Home/Dark",
        figmaNodeId = "180:1036",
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
        figmaNodeId = "180:1113",
        defaultThemeMode = TvThemeMode.SunlightHud,
    ),
    RideHudActiveNight(
        flow = TraVerseFlow.RIDE_HUD_AND_POST_RIDE,
        figmaScreenName = "RideHUD/Active/NightHybrid",
        figmaNodeId = "180:1176",
        defaultThemeMode = TvThemeMode.AtlasDark,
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
        figmaNodeId = "179:867",
        defaultThemeMode = TvThemeMode.AtlasLight,
    ),
    GarageEditBike(
        flow = TraVerseFlow.IMPORT_PRIVACY_GARAGE_BACKUP,
        figmaScreenName = "Garage/EditBike/SecondaryBack",
        figmaNodeId = "179:1087",
        defaultThemeMode = TvThemeMode.AtlasLight,
    ),
    DataHub(
        flow = TraVerseFlow.IMPORT_PRIVACY_GARAGE_BACKUP,
        figmaScreenName = "Data/Hub/Light",
        figmaNodeId = "179:1135",
        defaultThemeMode = TvThemeMode.AtlasLight,
    ),
    DataMilestoneShareCard(
        flow = TraVerseFlow.IMPORT_PRIVACY_GARAGE_BACKUP,
        figmaScreenName = "Data/MilestoneShareCard/9x16",
        figmaNodeId = "179:1136",
        defaultThemeMode = TvThemeMode.AtlasDark,
    ),
    RideDetail(
        flow = TraVerseFlow.IMPORT_PRIVACY_GARAGE_BACKUP,
        figmaScreenName = "Data/RideDetail/FullScreen",
        figmaNodeId = "179:1137",
        defaultThemeMode = TvThemeMode.AtlasLight,
    ),
    AtlasTimeLapse(
        flow = TraVerseFlow.IMPORT_PRIVACY_GARAGE_BACKUP,
        figmaScreenName = "Journal/TimeLapse/FullScreen",
        figmaNodeId = "179:1138",
        defaultThemeMode = TvThemeMode.AtlasDark,
    ),
    SettingsHub(
        flow = TraVerseFlow.IMPORT_PRIVACY_GARAGE_BACKUP,
        figmaScreenName = "Settings/Hub/Light",
        figmaNodeId = "179:1208",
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

    val isTabBarVisible: Boolean
        get() = when (this) {
            MapHomeDefault,
            MapHomeDark,
            MapHomeColdStartFog,
            MapReliefModeToggle,
            GarageBikeDetailDefault,
            DataHub,
            SettingsHub,
            -> true
            else -> false
        }

    val rootTab: RootTab
        get() = when (this) {
            GarageBikeDetailDefault,
            GarageEditBike,
            -> RootTab.GARAGE
            DataHub,
            DataMilestoneShareCard,
            RideDetail,
            AtlasTimeLapse,
            -> RootTab.DATA
            SettingsHub,
            SettingsPrivacyZoneEdit,
            ImportLocalBulkZip,
            SettingsBackupManualZip,
            MapHomeOffline,
            PaywallProOffer,
            PaywallProFreeComparison,
            -> RootTab.SETTINGS
            else -> RootTab.ATLAS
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
    val activeRideDetailId: String? = null,
) {
    init {
        require(backStack.isNotEmpty()) { "Navigation backStack must not be empty" }
    }

    val current: TraVerseDestination
        get() = backStack.last()

    val canGoBack: Boolean
        get() = backStack.size > 1

    val isTabBarVisible: Boolean
        get() = current.isTabBarVisible

    val activeRootTab: RootTab
        get() = current.rootTab

    fun navigateTo(destination: TraVerseDestination, replaceTop: Boolean = false): TraVerseNavigationState {
        if (current == destination) return this
        val nextStack = if (replaceTop) {
            backStack.dropLast(1) + destination
        } else {
            backStack + destination
        }
        return copy(
            backStack = nextStack,
            activeRideDetailId = if (destination == TraVerseDestination.RideDetail) activeRideDetailId else null,
        )
    }

    fun openRideDetail(rideId: String): TraVerseNavigationState {
        val nextStack = if (current == TraVerseDestination.RideDetail) {
            backStack
        } else {
            backStack + TraVerseDestination.RideDetail
        }
        return copy(
            backStack = nextStack,
            activeRideDetailId = rideId,
        )
    }

    fun selectRootTab(tab: RootTab, isDarkTheme: Boolean = false): TraVerseNavigationState {
        val target = when (tab) {
            RootTab.ATLAS -> if (isDarkTheme) TraVerseDestination.MapHomeDark else TraVerseDestination.MapHomeDefault
            RootTab.GARAGE -> TraVerseDestination.GarageBikeDetailDefault
            RootTab.DATA -> TraVerseDestination.DataHub
            RootTab.SETTINGS -> TraVerseDestination.SettingsHub
        }
        return TraVerseNavigationState(backStack = listOf(target), activeRideDetailId = null)
    }

    fun resetTo(destination: TraVerseDestination): TraVerseNavigationState =
        TraVerseNavigationState(
            backStack = listOf(destination),
            activeRideDetailId = if (destination == TraVerseDestination.RideDetail) activeRideDetailId else null,
        )

    fun popBack(): TraVerseNavigationState {
        if (!canGoBack) return this
        val nextStack = backStack.dropLast(1)
        return copy(
            backStack = nextStack,
            activeRideDetailId = if (nextStack.last() == TraVerseDestination.RideDetail) activeRideDetailId else null,
        )
    }

    fun applyActiveRideEffect(
        effect: ActiveRideHudEffect,
        isDarkTheme: Boolean = false,
    ): TraVerseNavigationState =
        when (effect) {
            is ActiveRideHudEffect.RideFinalized -> navigateTo(TraVerseDestination.PostRideAntiCheatQuarantine)
            is ActiveRideHudEffect.EmptyRideDiscarded -> selectRootTab(RootTab.ATLAS, isDarkTheme = isDarkTheme)
            else -> this
        }

    fun resolveThemeMode(overrideMode: TvThemeMode? = null): TvThemeMode {
        // INVARIANT: SunlightHUD handlebar screens strictly enforce opaque high-contrast mode (ADR-002 / Design System).
        if (current.defaultThemeMode == TvThemeMode.SunlightHud) {
            return TvThemeMode.SunlightHud
        }
        if (current == TraVerseDestination.RideHudActiveNight ||
            current == TraVerseDestination.MapHomeDark ||
            current == TraVerseDestination.PostRideShareCardPrivacyZone
        ) {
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

        private const val SAVER_RIDE_ID_PREFIX = "rideId:"

        fun encodeBackStack(state: TraVerseNavigationState): List<String> = buildList {
            state.backStack.forEach { add(it.name) }
            val rideId = state.activeRideDetailId
            if (!rideId.isNullOrBlank() && state.current == TraVerseDestination.RideDetail) {
                add("$SAVER_RIDE_ID_PREFIX$rideId")
            }
        }

        fun decodeBackStack(
            saved: List<String>,
            fallback: TraVerseDestination = TraVerseDestination.OnboardingWelcomeZeroLogin,
        ): TraVerseNavigationState {
            var restoredRideId: String? = null
            val restored = saved.mapNotNull { entry ->
                if (entry.startsWith(SAVER_RIDE_ID_PREFIX)) {
                    restoredRideId = entry.removePrefix(SAVER_RIDE_ID_PREFIX).takeIf { it.isNotBlank() }
                    null
                } else {
                    TraVerseDestination.fromRouteName(entry)
                }
            }
            val stack = restored.ifEmpty { listOf(fallback) }
            return TraVerseNavigationState(
                backStack = stack,
                activeRideDetailId = if (stack.last() == TraVerseDestination.RideDetail) restoredRideId else null,
            )
        }

        fun saver(
            fallback: TraVerseDestination = TraVerseDestination.OnboardingWelcomeZeroLogin,
        ): Saver<TraVerseNavigationState, Any> = listSaver(
            save = { encodeBackStack(it) },
            restore = { decodeBackStack(it, fallback) },
        )
    }
}
