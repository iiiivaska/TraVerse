package com.traverse.storage

import com.traverse.domain.navigation.IosGuidanceHudSink
import com.traverse.domain.navigation.IosPhoneGuidanceEffectSink
import com.traverse.domain.navigation.IosPhoneGuidanceRuntime

public object IosGuidanceAssembly {
    public fun make(
        effects: IosPhoneGuidanceEffectSink,
        hud: IosGuidanceHudSink,
    ): IosPhoneGuidanceRuntime = IosPhoneGuidanceRuntime(effects, hud)
}
