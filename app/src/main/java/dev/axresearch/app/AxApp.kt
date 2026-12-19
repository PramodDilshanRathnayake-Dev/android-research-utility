package dev.axresearch.app

import android.app.Application
import dev.axresearch.app.runtime.ObserverRuntime

class AxApp : Application() {
    override fun onCreate() {
        super.onCreate()
        runtime = ObserverRuntime(this)
    }

    companion object {
        lateinit var runtime: ObserverRuntime
            private set
    }
}
