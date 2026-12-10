package com.aether.home

import android.app.Application
import com.aether.home.di.AppContainer

class AetherApp : Application() {

    /** Manuelle DI statt Hilt/Dagger: kein Annotation-Processing, schnellerer Build & Start. */
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }

    /** Speicherdruck: lokales Sprachmodell freigeben, bevor Android Aether beendet. */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (::container.isInitialized) container.deviceMode.onTrimMemory(level)
    }
}
