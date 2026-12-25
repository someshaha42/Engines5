package com.example.framescope

import android.app.Application
import android.content.pm.ApplicationInfo
import android.os.StrictMode
import com.example.framescope.data.RecordingsRepository
import com.example.framescope.data.SettingsRepository

class FrameScopeApplication : Application() {
    lateinit var settingsRepository: SettingsRepository
        private set

    lateinit var recordingsRepository: RecordingsRepository
        private set

    @Volatile
    var hasCompletedWelcomeInProcess: Boolean = false

    override fun onCreate() {
        super.onCreate()
        if ((applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            StrictMode.setVmPolicy(
                StrictMode.VmPolicy.Builder()
                    .detectNonSdkApiUsage()
                    .penaltyLog()
                    .build()
            )
        }
        settingsRepository = SettingsRepository(applicationContext)
        recordingsRepository = RecordingsRepository(applicationContext)
    }
}
