package bk.launcher.lauso

import android.app.Application

/** Installs asynchronous framework delivery without opening an Activity or reading storage here. */
class LauSoApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        ConfigurationDistribution.initialize(this)
    }
}
