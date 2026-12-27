package com.v2ray.ang.util

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Process
import androidx.preference.PreferenceManager
import com.tencent.mmkv.MMKV
import com.v2ray.ang.AppConfig
import com.v2ray.ang.handler.MmkvManager
import com.v2ray.ang.ui.MainActivity
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipFile

/**
 * Mod7 backup/restore shared by the updater, About and the
 * first-launch restore prompt. Backup = all MMKV stores (profiles,
 * subscriptions, settings, routing, mux, allowInsecure) +
 * mod-update.json metadata + custom asset files.
 */
object ModBackup {

    fun backupFileName(toMod: Int) = "v2rayNG-Mod$toMod-backup.zip"

    /** Create a verified backup zip in cacheDir. Blocking. */
    fun createBackup(context: Context, toMod: Int): File? {
        return try {
            val folderName = "mod-backup-${System.currentTimeMillis()}"
            val backupDir = File(context.cacheDir, folderName)
            val count = MMKV.backupAllToDirectory(backupDir.absolutePath)
            if (count <= 0) return null
            val meta = JSONObject().apply {
                put("fromMod", ModUpdater.currentMod())
                put("toMod", toMod)
                put("createdAt", System.currentTimeMillis())
                put("profileCount", MmkvManager.decodeServerList().size)
                put("subCount", MmkvManager.decodeSubscriptions().size)
            }
            File(backupDir, "mod-update.json").writeText(meta.toString())
            // Custom asset files (skip stock geo databases).
            val assetsDir = File(Utils.userAssetPath(context))
            assetsDir.listFiles()?.forEach { f ->
                if (f.isFile && f.name != "geoip.dat" && f.name != "geosite.dat") {
                    val dest = File(backupDir, "assets/${f.name}")
                    dest.parentFile?.mkdirs()
                    f.copyTo(dest, overwrite = true)
                }
            }
            val out = File(context.cacheDir, backupFileName(toMod))
            out.delete()
            if (!ZipUtil.zipFromFolder(backupDir.absolutePath, out.absolutePath)) return null
            if (!verifyBackup(out)) return null
            out
        } catch (e: Exception) {
            null
        }
    }

    /** Zip must contain the core MMKV stores. */
    fun verifyBackup(zip: File): Boolean {
        return try {
            if (!zip.exists() || zip.length() <= 0) return false
            ZipFile(zip).use { z ->
                val names = z.entries().asSequence().map { it.name }.toSet()
                names.any { it == "MAIN" || it.startsWith("MAIN.") } &&
                    names.any { it == "PROFILE_FULL_CONFIG" || it.startsWith("PROFILE_FULL_CONFIG.") }
            }
        } catch (e: Exception) {
            false
        }
    }

    /**
     * Restore from a zip file: MMKV stores + assets, rehydrate the
     * Settings screen's SharedPreferences from restored MMKV, then
     * restart the process so every cache reloads restored state.
     * Blocking; on success this does not return (process restarts).
     */
    fun restoreBackup(context: Context, zipFile: File): Boolean {
        return try {
            if (!verifyBackup(zipFile)) return false
            Utils.stopVService(context)
            val dir = File(context.cacheDir, "restore-${System.currentTimeMillis()}")
            if (!ZipUtil.unzipToFolder(zipFile, dir.absolutePath)) return false
            val count = MMKV.restoreAllFromDirectory(dir.absolutePath)
            if (count <= 0) return false
            // Custom assets back to the user asset dir.
            val assetsSrc = File(dir, "assets")
            if (assetsSrc.isDirectory) {
                val dest = File(Utils.userAssetPath(context))
                dest.mkdirs()
                assetsSrc.listFiles()?.forEach { f ->
                    if (f.isFile) f.copyTo(File(dest, f.name), overwrite = true)
                }
            }
            rehydratePreferences(context)
            MmkvManager.encodeSettings(AppConfig.PREF_MOD_RESTORE_PROMPT_DONE, true)
            restartProcess(context)
            true
        } catch (e: Exception) {
            false
        }
    }

    fun restoreFromUri(context: Context, uri: Uri): Boolean {
        return try {
            val tmp = File(context.cacheDir, "restore-pick-${System.currentTimeMillis()}.zip")
            context.contentResolver.openInputStream(uri)?.use { input ->
                tmp.outputStream().use { input.copyTo(it) }
            } ?: return false
            restoreBackup(context, tmp)
        } catch (e: Exception) {
            false
        }
    }

    /** Settings UI reads SharedPreferences; runtime reads MMKV.
     *  After restore, copy MMKV SETTING back into prefs. */
    private fun rehydratePreferences(context: Context) {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        val editor = prefs.edit()
        val stringKeys = listOf(
            AppConfig.PREF_MODE, AppConfig.PREF_VPN_DNS, AppConfig.PREF_VPN_BYPASS_LAN,
            AppConfig.PREF_REMOTE_DNS, AppConfig.PREF_DOMESTIC_DNS, AppConfig.PREF_DNS_HOSTS,
            AppConfig.PREF_DELAY_TEST_URL, AppConfig.PREF_LOCAL_DNS_PORT,
            AppConfig.PREF_SOCKS_PORT, AppConfig.PREF_LOGLEVEL, AppConfig.PREF_LANGUAGE,
            AppConfig.PREF_UI_MODE_NIGHT, AppConfig.PREF_ROUTING_DOMAIN_STRATEGY,
            AppConfig.SUBSCRIPTION_AUTO_UPDATE_INTERVAL, AppConfig.PREF_FRAGMENT_PACKETS,
            AppConfig.PREF_FRAGMENT_LENGTH, AppConfig.PREF_FRAGMENT_INTERVAL,
            AppConfig.PREF_MUX_XUDP_QUIC, AppConfig.PREF_MUX_CONCURRENCY,
            AppConfig.PREF_MUX_XUDP_CONCURRENCY
        )
        stringKeys.forEach { key ->
            MmkvManager.decodeSettingsString(key)?.let { editor.putString(key, it) }
        }
        val boolKeys = listOf(
            AppConfig.PREF_ROUTE_ONLY_ENABLED, AppConfig.PREF_IS_BOOTED,
            AppConfig.PREF_SPEED_ENABLED, AppConfig.PREF_PROXY_SHARING,
            AppConfig.PREF_LOCAL_DNS_ENABLED, AppConfig.PREF_FAKE_DNS_ENABLED,
            AppConfig.PREF_APPEND_HTTP_PROXY, AppConfig.PREF_PREFER_IPV6,
            AppConfig.PREF_PER_APP_PROXY, AppConfig.PREF_BYPASS_APPS,
            AppConfig.PREF_CONFIRM_REMOVE, AppConfig.PREF_START_SCAN_IMMEDIATE,
            AppConfig.SUBSCRIPTION_AUTO_UPDATE, AppConfig.PREF_FRAGMENT_ENABLED,
            AppConfig.PREF_MUX_ENABLED, AppConfig.PREF_ALLOW_INSECURE,
            AppConfig.PREF_SNIFFING_ENABLED
        )
        boolKeys.forEach { key ->
            val def = key == AppConfig.PREF_ALLOW_INSECURE ||
                key == AppConfig.PREF_SNIFFING_ENABLED
            editor.putBoolean(key, MmkvManager.decodeSettingsBool(key, def))
        }
        editor.commit()
    }

    private fun restartProcess(context: Context) {
        val intent = Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        }
        context.startActivity(intent)
        Process.killProcess(Process.myPid())
    }
}
