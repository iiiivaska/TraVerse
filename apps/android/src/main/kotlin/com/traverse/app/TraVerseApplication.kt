package com.traverse.app

import android.app.Application
import com.traverse.app.di.TraVerseAppGraph
import com.traverse.app.di.TraVerseWorldMapLibreBootstrap

class TraVerseApplication : Application() {
    val appGraph: TraVerseAppGraph by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        TraVerseAppGraph.createForAndroid(context = applicationContext)
    }

    override fun onCreate() {
        super.onCreate()
        com.traverse.mapfog.MapLibreLogClamp.configure(com.traverse.mapfog.MapLibreLogProfile.RELEASE)
        com.traverse.mapfog.NativeLoader.configure(unifiedNative = true)
        TraVerseWorldMapLibreBootstrap.install(this)
    }

    override fun onTerminate() {
        appGraph.close()
        super.onTerminate()
    }
}
