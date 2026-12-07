package com.traverse.app

import android.app.Application
import com.traverse.app.di.TraVerseAppGraph

class TraVerseApplication : Application() {
    val appGraph: TraVerseAppGraph by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        TraVerseAppGraph.createForAndroid(context = applicationContext)
    }

    override fun onTerminate() {
        appGraph.close()
        super.onTerminate()
    }
}
