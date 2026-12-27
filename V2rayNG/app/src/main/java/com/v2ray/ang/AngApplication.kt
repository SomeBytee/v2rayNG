package com.v2ray.ang

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.multidex.MultiDexApplication
import androidx.work.Configuration
import androidx.work.WorkManager
import com.tencent.mmkv.MMKV
import com.v2ray.ang.AppConfig.ANG_PACKAGE
import androidx.preference.PreferenceManager
import com.v2ray.ang.handler.MmkvManager
import com.v2ray.ang.handler.SettingsManager
import com.v2ray.ang.util.Utils

class AngApplication : MultiDexApplication() {
    companion object {
        //const val PREF_LAST_VERSION = "pref_last_version"
        lateinit var application: AngApplication
    }

    override fun attachBaseContext(base: Context?) {
        super.attachBaseContext(base)
        application = this
    }

    private val workManagerConfiguration: Configuration = Configuration.Builder()
        .setDefaultProcessName("${ANG_PACKAGE}:bg")
        .build()

    override fun onCreate() {
        super.onCreate()

//        LeakCanary.install(this)

//        val defaultSharedPreferences = PreferenceManager.getDefaultSharedPreferences(this)
//        firstRun = defaultSharedPreferences.getInt(PREF_LAST_VERSION, 0) != BuildConfig.VERSION_CODE
//        if (firstRun)
//            defaultSharedPreferences.edit().putInt(PREF_LAST_VERSION, BuildConfig.VERSION_CODE).apply()

        MMKV.initialize(this)

        // Mod5: allowInsecure enabled by default. One-time migration for
        // existing installs: switch it on once (settings UI + MMKV mirror);
        // turning it off afterwards sticks.
        if (!MmkvManager.decodeSettingsBool(AppConfig.PREF_ALLOW_INSECURE_MOD5_MIGRATED, false)) {
            MmkvManager.encodeSettings(AppConfig.PREF_ALLOW_INSECURE, true)
            PreferenceManager.getDefaultSharedPreferences(this)
                .edit().putBoolean(AppConfig.PREF_ALLOW_INSECURE, true).apply()
            MmkvManager.encodeSettings(AppConfig.PREF_ALLOW_INSECURE_MOD5_MIGRATED, true)
        }

        Utils.setNightMode()
        // Mod6: daemon/ping processes start fast — skip UI-only init.
        val procName = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            getProcessName()
        } else {
            try {
                java.io.File("/proc/self/cmdline").readText().trim('\u0000')
            } catch (e: Exception) {
                ANG_PACKAGE
            }
        }
        val isMainProcess = procName == ANG_PACKAGE
        if (isMainProcess) {
            WorkManager.initialize(this, workManagerConfiguration)
            SettingsManager.initRoutingRulesets(this)
        }
    }

}
