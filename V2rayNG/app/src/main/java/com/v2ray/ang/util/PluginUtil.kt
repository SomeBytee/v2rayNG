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
            configType == EConfigType.WIREGUARD ||
            configType == EConfigType.AMNEZIAWG ||
            configType == EConfigType.DNSTT ||
            configType == EConfigType.SLIPSTREAM
    }

    /**
     * Plain WireGuard runs through the same netstack sidecar as
     * AmneziaWG (like Nekoray's wgcore), including WARP reserved
     * bytes, which the sidecar bind injects.
     */
    fun isPluginProfile(config: ProfileItem): Boolean =
        isPluginType(config.configType)

    private fun pluginName(configType: EConfigType): String? {
        return when (configType) {
            EConfigType.HYSTERIA2 -> "libhysteria2.so"
            EConfigType.SSH -> "libssh.so"
            EConfigType.WIREGUARD, EConfigType.AMNEZIAWG -> "libawg.so"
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
            EConfigType.WIREGUARD, EConfigType.AMNEZIAWG -> AmneziawgFmt.toNativeConfig(config, socksPort)
            EConfigType.DNSTT -> DnstFmt.toNativeConfigDnstt(config, socksPort)
            EConfigType.SLIPSTREAM -> DnstFmt.toNativeConfigSlipstream(config, socksPort)
            else -> null
        }
    }

    @Volatile private var liveCmd: MutableList<String>? = null
    @Volatile private var liveContext: Context? = null
    @Volatile private var liveConfigFile: File? = null
    @Volatile private var restartCount = 0
    @Volatile private var wantRunning = false

    fun runPlugin(context: Context, config: ProfileItem?, domainPort: String?) {
        Log.d(TAG, "runPlugin")
        if (config == null || !isPluginProfile(config)) return
        val socksPort = domainPort?.split(":")?.last()?.toIntOrNull() ?: return
        val (cmd, file) = genCmd(context, config, socksPort) ?: return
        liveCmd = cmd
        liveContext = context.applicationContext
        liveConfigFile = file
        restartCount = 0
        wantRunning = true
        procService.onUnexpectedExit = { code ->
            // Watchdog: crashed sidecar must not blackhole traffic
            // forever. Restart with backoff, capped.
            if (wantRunning && restartCount < 5) {
                restartCount++
                val delayMs = 500L * restartCount
                Log.d(TAG, "mod6: sidecar exited code=$code, restart $restartCount in ${delayMs}ms")
                Thread {
                    Thread.sleep(delayMs)
                    val ctx = liveContext
                    val c = liveCmd
                    if (wantRunning && ctx != null && c != null && !procService.isAlive()) {
                        procService.runProcess(ctx, c)
                    }
                }.apply { isDaemon = true }.start()
            } else if (wantRunning) {
                Log.d(TAG, "mod6: sidecar restart cap reached, giving up")
            }
        }
        procService.runProcess(context, cmd)
    }

    fun stopPlugin() {
        wantRunning = false
        try {
            Log.d(TAG, "plugin destroy")
            procService.stopProcess()
        } catch (e: Exception) {
            Log.d(TAG, e.toString())
        }
        liveCmd = null
        liveConfigFile?.delete()
        liveConfigFile = null
    }

    /**
     * Real-delay test for sidecar profiles: wait for the SOCKS port
     * (no fixed sleep), then manual SOCKS5 domain CONNECT + TLS.
     * WG/AWG get up to 3 attempts while the sidecar stays alive so
     * the handshake (5s retransmit cadence) can complete — a single
     * short attempt false-negatives working tunnels.
     * Last classification is logged: OK / PROCESS_EXITED /
     * PORT_TIMEOUT / HANDSHAKE_TIMEOUT / DNS_FAIL / TCP_TIMEOUT /
     * TLS_FAIL / HTTP_STATUS_*.
     */
    fun realPingPlugin(context: Context, config: ProfileItem?): Long {
        Log.d(TAG, "realPingPlugin")
        if (config == null || !isPluginProfile(config)) return -1L
        val socksPort = Utils.findFreePort(listOf(0))
        val (cmd, cfgFile) = genCmd(context, config, socksPort) ?: return -1L
        val proc = ProcessService()
        proc.runProcess(context, cmd)
        try {
            val portDeadline = SystemClock.elapsedRealtime() +
                if (config.configType == EConfigType.SLIPSTREAM) 5000 else 3000
            while (SystemClock.elapsedRealtime() < portDeadline) {
                if (!proc.isAlive() && proc.exitCode != null) {
                    Log.d(TAG, "realPing ${config.configType} PROCESS_EXITED code=${proc.exitCode}")
                    Log.d(TAG, proc.recentLog())
                    return -1L
                }
                try {
                    java.net.Socket().use {
                        it.connect(java.net.InetSocketAddress("127.0.0.1", socksPort), 200)
                    }
                    break
                } catch (e: Exception) {
                    Thread.sleep(10L)
                }
            }
            val isWg = config.configType == EConfigType.WIREGUARD ||
                config.configType == EConfigType.AMNEZIAWG
            val attempts = if (isWg) 3 else 1
            val timeoutMs = when (config.configType) {
                EConfigType.DNSTT, EConfigType.SLIPSTREAM -> 10000
                else -> 6000
            }
            var lastClass = "PORT_TIMEOUT"
            for (attempt in 1..attempts) {
                if (!proc.isAlive() && proc.exitCode != null) {
                    Log.d(TAG, "realPing ${config.configType} PROCESS_EXITED code=${proc.exitCode}")
                    Log.d(TAG, proc.recentLog())
                    return -1L
                }
                val (delay, cls) = SpeedtestUtil.testSocksConnection(socksPort, timeoutMs)
                lastClass = cls
                Log.d(TAG, "realPing ${config.configType} attempt=$attempt delay=$delay class=$cls")
                if (delay >= 0) return delay
                if (attempt < attempts) Thread.sleep(700L)
            }
            if (isWg && (lastClass == "TCP_TIMEOUT" || lastClass == "TCP_FAIL")) {
                // No traffic through tunnel after warmup attempts:
                // most likely handshake never completed.
                Log.d(TAG, "realPing ${config.configType} HANDSHAKE_TIMEOUT (last=$lastClass)")
                Log.d(TAG, proc.recentLog())
            }
            return -1L
        } finally {
            proc.stopProcess()
            cfgFile.delete()
        }
    }

    // Kept for compatibility with older call sites.
    fun realPingHy2(context: Context, config: ProfileItem?): Long =
        realPingPlugin(context, config)

    private fun genCmd(
        context: Context,
        config: ProfileItem,
        socksPort: Int
    ): Pair<MutableList<String>, File>? {
        val name = pluginName(config.configType) ?: return null
        val nativeConfig = nativeConfig(config, socksPort) ?: return null
        val prefix = name.removePrefix("lib").removeSuffix(".so")
        val configFile = File(
            context.noBackupFilesDir,
            "${prefix}_${java.util.UUID.randomUUID()}.json"
        )
        configFile.parentFile?.mkdirs()
        // Do not log the config contents: they contain private keys and
        // passwords.
        configFile.writeText(JsonUtil.toJson(nativeConfig))
        Log.d(TAG, "runPlugin $name ${configFile.absolutePath}")
        val exe = File(context.applicationInfo.nativeLibraryDir, name).absolutePath
        val cmd = if (config.configType == EConfigType.HYSTERIA2) {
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
        return Pair(cmd, configFile)
    }
}
