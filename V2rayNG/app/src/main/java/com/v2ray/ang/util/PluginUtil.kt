package com.v2ray.ang.util

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.v2ray.ang.AppConfig.ANG_PACKAGE
import com.v2ray.ang.dto.EConfigType
import com.v2ray.ang.dto.ProfileItem
import com.v2ray.ang.fmt.AmneziawgFmt
import com.v2ray.ang.fmt.DnstFmt
import com.v2ray.ang.fmt.Hysteria2Fmt
import com.v2ray.ang.fmt.SshFmt
import com.v2ray.ang.service.ProcessService
import java.io.File

object PluginUtil {
    private const val TAG = ANG_PACKAGE
    private val procService: ProcessService by lazy {
        ProcessService()
    }

    /** Profile types served by a native sidecar exposing loopback SOCKS5. */
    fun isPluginType(configType: EConfigType): Boolean {
        return configType == EConfigType.HYSTERIA2 ||
            configType == EConfigType.SSH ||
            configType == EConfigType.AMNEZIAWG ||
            configType == EConfigType.DNSTT ||
            configType == EConfigType.SLIPSTREAM
    }

    private fun pluginName(configType: EConfigType): String? {
        return when (configType) {
            EConfigType.HYSTERIA2 -> "libhysteria2.so"
            EConfigType.SSH -> "libssh.so"
            EConfigType.AMNEZIAWG -> "libawg.so"
            EConfigType.DNSTT -> "libdnstt.so"
            EConfigType.SLIPSTREAM -> "libslipstream.so"
            else -> null
        }
    }

    /** Native sidecar config object for a profile, or null. */
    fun nativeConfig(config: ProfileItem, socksPort: Int): Any? {
        return when (config.configType) {
            EConfigType.HYSTERIA2 -> Hysteria2Fmt.toNativeConfig(config, socksPort)
            EConfigType.SSH -> SshFmt.toNativeConfig(config, socksPort)
            EConfigType.AMNEZIAWG -> AmneziawgFmt.toNativeConfig(config, socksPort)
            EConfigType.DNSTT -> DnstFmt.toNativeConfigDnstt(config, socksPort)
            EConfigType.SLIPSTREAM -> DnstFmt.toNativeConfigSlipstream(config, socksPort)
            else -> null
        }
    }

    fun runPlugin(context: Context, config: ProfileItem?, domainPort: String?) {
        Log.d(TAG, "runPlugin")
        if (config == null || !isPluginType(config.configType)) return
        val socksPort = domainPort?.split(":")?.last()?.toIntOrNull() ?: return
        val cmd = genCmd(context, config, socksPort) ?: return
        procService.runProcess(context, cmd)
    }

    fun stopPlugin() {
        try {
            Log.d(TAG, "plugin destroy")
            procService.stopProcess()
        } catch (e: Exception) {
            Log.d(TAG, e.toString())
        }
    }

    fun realPingPlugin(context: Context, config: ProfileItem?): Long {
        Log.d(TAG, "realPingPlugin")
        val retFailure = -1L
        if (config == null || !isPluginType(config.configType)) return retFailure
        val socksPort = Utils.findFreePort(listOf(0))
        val cmd = genCmd(context, config, socksPort) ?: return retFailure
        val proc = ProcessService()
        proc.runProcess(context, cmd)
        // DNS tunnels and AWG handshakes need longer than Hysteria2.
        Thread.sleep(
            when (config.configType) {
                EConfigType.DNSTT, EConfigType.SLIPSTREAM -> 4000L
                EConfigType.AMNEZIAWG, EConfigType.SSH -> 2000L
                else -> 1000L
            }
        )
        val delay = SpeedtestUtil.testConnection(context, socksPort)
        proc.stopProcess()
        return delay.first
    }

    // Kept for compatibility with older call sites.
    fun realPingHy2(context: Context, config: ProfileItem?): Long =
        realPingPlugin(context, config)

    private fun genCmd(
        context: Context,
        config: ProfileItem,
        socksPort: Int
    ): MutableList<String>? {
        val name = pluginName(config.configType) ?: return null
        val nativeConfig = nativeConfig(config, socksPort) ?: return null
        val prefix = name.removePrefix("lib").removeSuffix(".so")
        val configFile = File(
            context.noBackupFilesDir,
            "${prefix}_${SystemClock.elapsedRealtime()}.json"
        )
        configFile.parentFile?.mkdirs()
        // Do not log the config contents: they contain private keys and
        // passwords.
        configFile.writeText(JsonUtil.toJson(nativeConfig))
        Log.d(TAG, "runPlugin $name ${configFile.absolutePath}")
        val exe = File(context.applicationInfo.nativeLibraryDir, name).absolutePath
        return if (config.configType == EConfigType.HYSTERIA2) {
            mutableListOf(
                exe,
                "--disable-update-check",
                "--config",
                configFile.absolutePath,
                "--log-level",
                "warn",
                "client"
            )
        } else {
            mutableListOf(exe, configFile.absolutePath)
        }
    }
}
