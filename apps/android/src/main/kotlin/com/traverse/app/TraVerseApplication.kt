package com.traverse.app

import android.app.Application
import com.traverse.app.di.TraVerseAppGraph

class TraVerseApplication : Application() {
    val appGraph: TraVerseAppGraph by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        TraVerseAppGraph.createForAndroid(context = applicationContext)
    }

    override fun onCreate() {
        super.onCreate()
        com.traverse.mapfog.MapLibreLogClamp.configure(com.traverse.mapfog.MapLibreLogProfile.RELEASE)
        com.traverse.mapfog.NativeLoader.configure(unifiedNative = true)
        org.maplibre.android.MapLibre.getInstance(this)
    }

    override fun onTerminate() {
        appGraph.close()
        super.onTerminate()
    }
}
