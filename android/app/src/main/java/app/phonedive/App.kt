package app.phonedive

import android.app.Application

/** Installs the crash recorder before anything else starts. */
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashLog.install(this)
    }
}
