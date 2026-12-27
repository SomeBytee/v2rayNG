package com.v2ray.ang.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.v2ray.ang.AppConfig
import com.v2ray.ang.AppConfig.ANG_PACKAGE
import com.v2ray.ang.AppConfig.TAG_DIRECT
import com.v2ray.ang.AppConfig.VPN
import com.v2ray.ang.R
import com.v2ray.ang.dto.EConfigType
import com.v2ray.ang.dto.ProfileItem
import com.v2ray.ang.extension.toSpeedString
import com.v2ray.ang.extension.toast
import com.v2ray.ang.handler.MmkvManager
import com.v2ray.ang.handler.V2rayConfigManager
import com.v2ray.ang.ui.MainActivity
import com.v2ray.ang.util.MessageUtil
import com.v2ray.ang.util.PluginUtil
import com.v2ray.ang.util.RapidPing
import com.v2ray.ang.util.SpeedtestUtil
import com.v2ray.ang.util.Utils
import go.Seq
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import libv2ray.Libv2ray
import libv2ray.V2RayPoint
import libv2ray.V2RayVPNServiceSupportsSet
import java.lang.ref.SoftReference
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.min

/**
 * Mod6 connection controller.
 *
 * All start/stop/switch/restart operations are serialized on one
 * dedicated control thread with a generation counter. Stop is
 * bounded: if the native core does not stop within
 * [STOP_TIMEOUT_MS], the daemon process is killed (the UI lives in
 * another process and survives), so disconnect can never wedge the
 * app into needing Android Settings force-stop. Ping is
 * single-flight on its own thread and can never starve stop.
 */
object V2RayServiceManager {
    private const val NOTIFICATION_ID = 1
    private const val NOTIFICATION_PENDING_INTENT_CONTENT = 0
    private const val NOTIFICATION_PENDING_INTENT_STOP_V2RAY = 1
    private const val NOTIFICATION_PENDING_INTENT_RESTART_V2RAY = 2
    private const val NOTIFICATION_ICON_THRESHOLD = 3000
    private const val STOP_TIMEOUT_MS = 3000L
    private const val START_STUCK_MS = 8000L

    enum class State { STOPPED, STARTING, RUNNING, STOPPING }

    private val state = AtomicReference(State.STOPPED)
    private val generation = AtomicLong(0)
    @Volatile private var runningGuid: String? = null
    @Volatile private var setupFailed = false
    @Volatile private var receiverRegistered = false
    @Volatile private var lastService: Service? = null
    @Volatile private var stopRequestedAt = 0L

    private val controlExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "mod-control").apply { isDaemon = true }
    }
    private val pingInFlight = AtomicBoolean(false)
    @Volatile private var pendingPing = false
    @Volatile private var pingStartedAt = 0L
    private val pingSeq = AtomicLong(0)
    @Volatile private var runningSidecarPort: Int? = null
    @Volatile private var runningPingPort: Int = 0

    // Mod7 desired-state mailbox: only the LATEST intent is kept.
    // Rapid A->B->A->B switching coalesces to the final tap instead
    // of replaying every queued restart (Mod6 oscillation bug).
    private data class Desired(val running: Boolean, val guid: String?, val force: Boolean, val seq: Long)
    private val desired = AtomicReference(Desired(false, null, false, 0))
    private val desiredSeq = AtomicLong(0)
    @Volatile private var appliedSeq = 0L
    private val workerActive = AtomicBoolean(false)

    val v2rayPoint: V2RayPoint = Libv2ray.newV2RayPoint(V2RayCallback(), Build.VERSION.SDK_INT >= Build.VERSION_CODES.N_MR1)
    private val mMsgReceive = ReceiveMessageHandler()

    var serviceControl: SoftReference<ServiceControl>? = null
        set(value) {
            field = value
            val svc = value?.get()?.getService() ?: return
            if (lastService !== svc) {
                lastService = svc
                receiverRegistered = false
            }
            Seq.setContext(svc.applicationContext)
            Libv2ray.initV2Env(Utils.userAssetPath(svc), Utils.getDeviceIdForXUDPBaseKey())
            registerReceiver(svc)
        }
    var currentConfig: ProfileItem? = null

    private var lastQueryTime = 0L
    private var mBuilder: NotificationCompat.Builder? = null
    private var speedNotificationJob: Job? = null
    private var mNotificationManager: NotificationManager? = null

    fun isRunningOrStarting(): Boolean =
        state.get() == State.RUNNING || state.get() == State.STARTING

    private fun stage(msg: String, t0: Long = 0L) {
        val extra = if (t0 > 0) " +${SystemClock.elapsedRealtime() - t0}ms" else ""
        Log.d(ANG_PACKAGE, "mod7: $msg gen=${generation.get()} state=${state.get()}$extra")
    }

    private fun registerReceiver(service: Service) {
        if (receiverRegistered) return
        try {
            val mFilter = IntentFilter(AppConfig.BROADCAST_ACTION_SERVICE)
            mFilter.addAction(Intent.ACTION_SCREEN_ON)
            mFilter.addAction(Intent.ACTION_SCREEN_OFF)
            mFilter.addAction(Intent.ACTION_USER_PRESENT)
            ContextCompat.registerReceiver(service, mMsgReceive, mFilter, Utils.receiverFlags())
            receiverRegistered = true
        } catch (e: Exception) {
            Log.d(ANG_PACKAGE, e.toString())
        }
    }

    fun startV2Ray(context: Context) {
        val guid = MmkvManager.getSelectServer() ?: return
        val config = MmkvManager.decodeServerConfig(guid) ?: return
        if (config.configType != EConfigType.CUSTOM
            && !Utils.isValidUrl(config.server)
            && !Utils.isIpAddress(config.server)
        ) return
        if (MmkvManager.decodeSettingsBool(AppConfig.PREF_PROXY_SHARING) == true) {
            context.toast(R.string.toast_warning_pref_proxysharing_short)
        } else {
            context.toast(R.string.toast_services_start)
        }
        val intent = if ((MmkvManager.decodeSettingsString(AppConfig.PREF_MODE) ?: VPN) == VPN) {
            Intent(context.applicationContext, V2RayVpnService::class.java)
        } else {
            Intent(context.applicationContext, V2RayProxyOnlyService::class.java)
        }
        if (Build.VERSION.SDK_INT > Build.VERSION_CODES.N_MR1) {
            context.startForegroundService(intent)
        } else {
            context.startService(intent)
        }
    }

    private class V2RayCallback : V2RayVPNServiceSupportsSet {
        override fun shutdown(): Long {
            // called by go
            return try {
                requestStop()
                0
            } catch (e: Exception) {
                Log.d(ANG_PACKAGE, e.toString())
                -1
            }
        }

        override fun prepare(): Long = 0

        override fun protect(l: Long): Boolean {
            val serviceControl = serviceControl?.get() ?: return true
            return serviceControl.vpnProtect(l.toInt())
        }

        override fun onEmitStatus(l: Long, s: String?): Long = 0

        override fun setup(s: String): Long {
            val serviceControl = serviceControl?.get() ?: return -1
            return try {
                serviceControl.startService()
                if (setupFailed) return -1
                lastQueryTime = System.currentTimeMillis()
                0
            } catch (e: Exception) {
                Log.d(ANG_PACKAGE, e.toString())
                setupFailed = true
                -1
            }
        }
    }

    fun notifySetupFailed() {
        setupFailed = true
    }

    fun submitIntent(running: Boolean, guid: String? = null, force: Boolean = false) {
        val seq = desiredSeq.incrementAndGet()
        desired.set(Desired(running, guid, force, seq))
        stage("intent running=$running guid=$guid force=$force seq=$seq")
        if (!running) {
            // Disconnect always wins: kill pending ping, arm watchdog
            // keyed to this seq so a superseded start can't kill us.
            generation.incrementAndGet()
            pendingPing = false
            stopRequestedAt = SystemClock.elapsedRealtime()
            Thread {
                Thread.sleep(START_STUCK_MS)
                if (state.get() == State.STARTING && desired.get().seq == seq &&
                    !desired.get().running &&
                    SystemClock.elapsedRealtime() - stopRequestedAt >= START_STUCK_MS
                ) {
                    Log.d(ANG_PACKAGE, "mod7: WATCHDOG start wedged, killing daemon")
                    Process.killProcess(Process.myPid())
                }
            }.apply { isDaemon = true }.start()
        }
        if (workerActive.compareAndSet(false, true)) {
            controlExecutor.execute { drainIntents() }
        }
    }

    private fun drainIntents() {
        try {
            while (true) {
                val d = desired.get()
                if (d.seq == appliedSeq) break
                try {
                    applyIntent(d)
                } catch (e: Exception) {
                    Log.d(ANG_PACKAGE, "mod7: applyIntent error $e")
                }
                appliedSeq = d.seq
            }
        } finally {
            workerActive.set(false)
            if (desired.get().seq != appliedSeq &&
                workerActive.compareAndSet(false, true)
            ) {
                controlExecutor.execute { drainIntents() }
            }
        }
    }

    private fun applyIntent(d: Desired) {
        if (!d.running) {
            if (state.get() != State.STOPPED || v2rayPoint.isRunning) {
                handleStopLocked(terminal = true, seq = d.seq)
            } else {
                serviceControl?.get()?.getService()?.let {
                    MessageUtil.sendMsg2UI(it, AppConfig.MSG_STATE_STOP_SUCCESS, d.seq.toString())
                }
                serviceControl?.get()?.teardown()
            }
            return
        }
        val guid = d.guid ?: MmkvManager.getSelectServer() ?: return
        if (!d.force && state.get() == State.RUNNING && runningGuid == guid && v2rayPoint.isRunning) {
            stage("already running final intent $guid")
            serviceControl?.get()?.getService()?.let {
                MessageUtil.sendMsg2UI(it, AppConfig.MSG_STATE_START_SUCCESS, d.seq.toString())
            }
            return
        }
        if (state.get() != State.STOPPED) {
            // Switch teardown: no STOP broadcast, no stopSelf.
            handleStopLocked(terminal = false, seq = d.seq)
        }
        handleStart(guid, d.seq)
    }

    /** Start (or switch to) the selected profile. Coalesced. */
    fun startV2rayPoint() = submitIntent(true, MmkvManager.getSelectServer())

    /** Guaranteed, bounded stop. Disconnect always wins. */
    fun requestStop() = submitIntent(false)

    fun stopV2rayPoint() = requestStop()

    /** Switch/restart to [guid] (default: selected). Coalesced. */
    fun requestRestart(guid: String? = null, force: Boolean = false) =
        submitIntent(true, guid ?: MmkvManager.getSelectServer(), force)

    fun onServiceDestroyed() {
        // Ignore destruction of a service superseded by a newer
        // running intent; only stop on unexpected destruction.
        if (desired.get().running && desired.get().seq > appliedSeq) return
        if (state.get() != State.STOPPED) requestStop()
    }

    private fun handleStart(guid: String, seq: Long) {
        val service = serviceControl?.get()?.getService() ?: return
        val config = MmkvManager.decodeServerConfig(guid) ?: return
        val gen = generation.incrementAndGet()
        val t0 = SystemClock.elapsedRealtime()
        state.set(State.STARTING)
        setupFailed = false
        stage("start begin ${config.remarks}", t0)

        val result = V2rayConfigManager.getV2rayConfig(service, guid)
        if (!result.status) {
            state.set(State.STOPPED)
            MessageUtil.sendMsg2UI(service, AppConfig.MSG_STATE_START_FAILURE, seq.toString())
            if (desired.get().seq == seq) serviceControl?.get()?.teardown()
            return
        }
        stage("config generated", t0)
        registerReceiver(service)
        v2rayPoint.configureFileContent = result.content
        v2rayPoint.domainName = result.domainPort
        currentConfig = config
        runningGuid = guid
        runningSidecarPort = if (PluginUtil.isPluginProfile(config)) {
            result.domainPort?.substringAfterLast(':')?.toIntOrNull()
        } else null
        runningPingPort = result.pingPort

        // Foreground notification immediately (Android 12+ FGS deadline),
        // before any native work.
        showNotification()
        // Sidecar first so its SOCKS port exists before TUN traffic.
        PluginUtil.runPlugin(service, config, result.domainPort)
        stage("sidecar spawned", t0)

        try {
            v2rayPoint.runLoop(MmkvManager.decodeSettingsBool(AppConfig.PREF_PREFER_IPV6))
        } catch (e: Exception) {
            Log.d(ANG_PACKAGE, e.toString())
        }
        stage("runLoop returned running=${v2rayPoint.isRunning} setupFailed=$setupFailed", t0)

        if (v2rayPoint.isRunning && !setupFailed && generation.get() == gen) {
            state.set(State.RUNNING)
            MessageUtil.sendMsg2UI(service, AppConfig.MSG_STATE_START_SUCCESS, seq.toString())
            showNotification()
            startSpeedNotification()
            stage("connected", t0)
            // Mod8: warm the ping connections now so even the
            // first tap is a warm RTT, Nekoray-style.
            RapidPing.configure(runningPingPort)
            RapidPing.prewarm()
            if (pendingPing) {
                pendingPing = false
                measureV2rayDelay()
            }
        } else {
            if (v2rayPoint.isRunning) stopLoopBounded()
            PluginUtil.stopPlugin()
            state.set(State.STOPPED)
            runningGuid = null
            runningSidecarPort = null
            runningPingPort = 0
            RapidPing.closeAll()
            MessageUtil.sendMsg2UI(service, AppConfig.MSG_STATE_START_FAILURE, seq.toString())
            if (desired.get().seq == seq) {
                cancelNotification()
                serviceControl?.get()?.teardown()
            }
            stage("start failed", t0)
        }
    }

    /**
     * Runs only on the control thread. Bounded and idempotent.
     * [terminal]=true: real disconnect (broadcast + service teardown).
     * false: switch-internal teardown (silent, service stays alive).
     */
    private fun handleStopLocked(terminal: Boolean, seq: Long) {
        val service = serviceControl?.get()?.getService()
        val t0 = SystemClock.elapsedRealtime()
        generation.incrementAndGet() // invalidate ping/results
        pendingPing = false
        state.set(State.STOPPING)
        RapidPing.closeAll()
        stage("stop begin terminal=$terminal", t0)
        stopSpeedNotification()
        PluginUtil.stopPlugin()
        stage("sidecar stopped", t0)
        val stopped = stopLoopBounded()
        stage("core stopped=$stopped", t0)
        state.set(State.STOPPED)
        runningGuid = null
        runningSidecarPort = null
        runningPingPort = 0
        currentConfig = null
        if (terminal) {
            if (service != null) {
                MessageUtil.sendMsg2UI(service, AppConfig.MSG_STATE_STOP_SUCCESS, seq.toString())
            }
            cancelNotification()
            serviceControl?.get()?.teardown()
        } else {
            serviceControl?.get()?.teardownCore()
        }
        stage("stopped", t0)
        if (!stopped) {
            Log.d(ANG_PACKAGE, "mod7: WATCHDOG stopLoop timeout, killing daemon")
            Process.killProcess(Process.myPid())
        }
    }

    private fun stopLoopBounded(): Boolean {
        if (!v2rayPoint.isRunning) return true
        val t = Thread {
            try {
                v2rayPoint.stopLoop()
            } catch (e: Exception) {
                Log.d(ANG_PACKAGE, e.toString())
            }
        }
        t.isDaemon = true
        t.start()
        t.join(STOP_TIMEOUT_MS)
        return !t.isAlive
    }

    private class ReceiveMessageHandler : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            val serviceControl = serviceControl?.get() ?: return
            when (intent?.getIntExtra("key", 0)) {
                AppConfig.MSG_REGISTER_CLIENT -> {
                    val key = if (isRunningOrStarting()) {
                        AppConfig.MSG_STATE_RUNNING
                    } else {
                        AppConfig.MSG_STATE_NOT_RUNNING
                    }
                    MessageUtil.sendMsg2UI(serviceControl.getService(), key, desiredSeq.get().toString())
                }
                AppConfig.MSG_STATE_STOP -> {
                    Log.d(ANG_PACKAGE, "mod7: stop requested")
                    requestStop()
                }
                AppConfig.MSG_STATE_RESTART -> {
                    val guid = intent.getStringExtra("content")?.takeIf { it.isNotBlank() }
                    Log.d(ANG_PACKAGE, "mod7: restart/switch requested guid=$guid")
                    // Empty guid = notification restart of current: force cycle.
                    requestRestart(guid, force = guid == null)
                }
                AppConfig.MSG_MEASURE_DELAY -> measureV2rayDelay()
            }
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> stopSpeedNotification()
                Intent.ACTION_SCREEN_ON -> startSpeedNotification()
            }
        }
    }

    private fun measureV2rayDelay() {
        when (state.get()) {
            State.STARTING -> {
                // Never silent-drop: run as soon as connected.
                pendingPing = true
                stage("ping queued until connected")
                return
            }
            State.STOPPING, State.STOPPED -> return // disconnect wins
            State.RUNNING -> {}
        }
        // Mod10: back to the Mod8 speed check the user liked —
        // warm keep-alive pool measurement only. Mod9 made a tap
        // during a slow ping supersede with FRESH cold connections,
        // which paid SOCKS+TCP setup again and gave worse ping
        // numbers. Now a tap during an in-flight ping queues ONE
        // immediate rerun on the warm pool (Mod8 behaviour); the
        // UI shows plain Testing instantly (no fade, no tap count
        // numbers — Mod11). A wedged ping older than the 6s lease may be
        // superseded, still on the warm pool.
        val now = SystemClock.elapsedRealtime()
        if (pingInFlight.get() && now - pingStartedAt < 6000) {
            pendingPing = true
            Log.d(ANG_PACKAGE, "mod10: ping tap queued rerun (warm)")
            return
        }
        pingInFlight.set(true)
        pingStartedAt = now
        Log.d(ANG_PACKAGE, "mod10: ping tap warm measure")
        val mySeq = pingSeq.incrementAndGet()
        val gen = generation.get()
        val guid = runningGuid
        val port = runningSidecarPort
        Thread {
            try {
                var time = -1L
                var errstr = "timeout"
                val pingPort = runningPingPort
                if (pingPort > 0) {
                    // Mod8 rapid ping: warm keep-alive HTTP raced
                    // over 2 endpoints through the live outbound
                    // (native or sidecar), Nekoray-style. No fresh
                    // TLS/QUIC handshake inflating the number.
                    val wall0 = SystemClock.elapsedRealtime()
                    val r = RapidPing.measure()
                    time = r.ms
                    if (time == -1L) errstr = r.error
                    Log.d(
                        ANG_PACKAGE,
                        "mod8: ping ms=$time warm=${r.warm} ep=${r.endpoint} " +
                            "connectMs=${r.connectMs} wall=" +
                            "${SystemClock.elapsedRealtime() - wall0}ms err=${r.error}"
                    )
                } else if (port != null) {
                    // Sidecar (Hy2/SSH/WG/AWG/DNSTT/Slipstream): HTTP
                    // ping straight through the LIVE sidecar SOCKS,
                    // hard-bounded, no core hop.
                    val r = SpeedtestUtil.testSocksConnection(port, 4000)
                    time = r.first
                    if (time == -1L) errstr = r.second
                } else if (v2rayPoint.isRunning) {
                    val t0 = SystemClock.elapsedRealtime()
                    try {
                        time = v2rayPoint.measureDelay(Utils.getDelayTestUrl())
                    } catch (e: Exception) {
                        errstr = e.message?.substringAfter("\":") ?: "empty message"
                    }
                    if (time == -1L && SystemClock.elapsedRealtime() - t0 < 1500 &&
                        generation.get() == gen && state.get() == State.RUNNING
                    ) {
                        try {
                            time = v2rayPoint.measureDelay(Utils.getDelayTestUrl(true))
                        } catch (e: Exception) {
                            errstr = e.message?.substringAfter("\":") ?: "empty message"
                        }
                    }
                }
                if (pingSeq.get() != mySeq || generation.get() != gen || runningGuid != guid) {
                    stage("ping result dropped (stale)")
                    return@Thread
                }
                val service = serviceControl?.get()?.getService() ?: return@Thread
                val result = if (time == -1L) {
                    service.getString(R.string.connection_test_error, errstr)
                } else {
                    service.getString(R.string.connection_test_available, time)
                }
                MessageUtil.sendMsg2UI(service, AppConfig.MSG_MEASURE_DELAY_SUCCESS, result)
            } finally {
                if (pingSeq.get() == mySeq) {
                    pingInFlight.set(false)
                    // Queued tap (Mod8 rerun): measure again right
                    // away on the warm pool, unless we switched or
                    // disconnected meanwhile (disconnect wins).
                    if (pendingPing && generation.get() == gen &&
                        state.get() == State.RUNNING
                    ) {
                        pendingPing = false
                        measureV2rayDelay()
                    }
                }
            }
        }.apply { isDaemon = true; name = "mod-ping" }.start()
    }

    private fun showNotification() {
        val service = serviceControl?.get()?.getService() ?: return
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val startMainIntent = Intent(service, MainActivity::class.java)
        val contentPendingIntent = PendingIntent.getActivity(service, NOTIFICATION_PENDING_INTENT_CONTENT, startMainIntent, flags)
        val stopV2RayIntent = Intent(AppConfig.BROADCAST_ACTION_SERVICE)
        stopV2RayIntent.`package` = ANG_PACKAGE
        stopV2RayIntent.putExtra("key", AppConfig.MSG_STATE_STOP)
        val stopV2RayPendingIntent = PendingIntent.getBroadcast(service, NOTIFICATION_PENDING_INTENT_STOP_V2RAY, stopV2RayIntent, flags)
        val restartV2RayIntent = Intent(AppConfig.BROADCAST_ACTION_SERVICE)
        restartV2RayIntent.`package` = ANG_PACKAGE
        restartV2RayIntent.putExtra("key", AppConfig.MSG_STATE_RESTART)
        val restartV2RayPendingIntent = PendingIntent.getBroadcast(service, NOTIFICATION_PENDING_INTENT_RESTART_V2RAY, restartV2RayIntent, flags)
        val channelId =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                createNotificationChannel()
            } else {
                ""
            }
        mBuilder = NotificationCompat.Builder(service, channelId)
            .setSmallIcon(R.drawable.ic_stat_name)
            .setContentTitle(currentConfig?.remarks)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setOngoing(true)
            .setShowWhen(false)
            .setOnlyAlertOnce(true)
            .setContentIntent(contentPendingIntent)
            .addAction(
                R.drawable.ic_delete_24dp,
                service.getString(R.string.notification_action_stop_v2ray),
                stopV2RayPendingIntent
            )
            .addAction(
                R.drawable.ic_delete_24dp,
                service.getString(R.string.title_service_restart),
                restartV2RayPendingIntent
            )
        try {
            service.startForeground(NOTIFICATION_ID, mBuilder?.build())
        } catch (e: Exception) {
            Log.d(ANG_PACKAGE, "mod7: startForeground $e")
        }
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun createNotificationChannel(): String {
        val channelId = AppConfig.RAY_NG_CHANNEL_ID
        val channelName = AppConfig.RAY_NG_CHANNEL_NAME
        val chan = NotificationChannel(
            channelId,
            channelName, NotificationManager.IMPORTANCE_HIGH
        )
        chan.lightColor = Color.DKGRAY
        chan.importance = NotificationManager.IMPORTANCE_NONE
        chan.lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        getNotificationManager()?.createNotificationChannel(chan)
        return channelId
    }

    fun cancelNotification() {
        val service = serviceControl?.get()?.getService() ?: return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                service.stopForeground(Service.STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                service.stopForeground(true)
            }
        } catch (e: Exception) {
            Log.d(ANG_PACKAGE, e.toString())
        }
        mBuilder = null
        speedNotificationJob?.cancel()
        speedNotificationJob = null
    }

    private fun updateNotification(contentText: String?, proxyTraffic: Long, directTraffic: Long) {
        if (mBuilder != null) {
            if (proxyTraffic < NOTIFICATION_ICON_THRESHOLD && directTraffic < NOTIFICATION_ICON_THRESHOLD) {
                mBuilder?.setSmallIcon(R.drawable.ic_stat_name)
            } else if (proxyTraffic > directTraffic) {
                mBuilder?.setSmallIcon(R.drawable.ic_stat_proxy)
            } else {
                mBuilder?.setSmallIcon(R.drawable.ic_stat_direct)
            }
            mBuilder?.setStyle(NotificationCompat.BigTextStyle().bigText(contentText))
            mBuilder?.setContentText(contentText)
            getNotificationManager()?.notify(NOTIFICATION_ID, mBuilder?.build())
        }
    }

    private fun getNotificationManager(): NotificationManager? {
        if (mNotificationManager == null) {
            val service = serviceControl?.get()?.getService() ?: return null
            mNotificationManager = service.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        }
        return mNotificationManager
    }

    private fun startSpeedNotification() {
        if (speedNotificationJob?.isActive == true) return
        if (state.get() != State.RUNNING) return
        if (MmkvManager.decodeSettingsBool(AppConfig.PREF_SPEED_ENABLED) != true) return
        var lastZeroSpeed = false
        val outboundTags = currentConfig?.getAllOutboundTags()
        outboundTags?.remove(TAG_DIRECT)
        val gen = generation.get()
        speedNotificationJob = CoroutineScope(Dispatchers.IO).launch {
            while (isActive && generation.get() == gen && state.get() == State.RUNNING) {
                val queryTime = System.currentTimeMillis()
                val sinceLastQueryInSeconds = ((queryTime - lastQueryTime) / 1000.0).coerceAtLeast(0.1)
                var proxyTotal = 0L
                val text = StringBuilder()
                outboundTags?.forEach {
                    val up = v2rayPoint.queryStats(it, AppConfig.UPLINK)
                    val down = v2rayPoint.queryStats(it, AppConfig.DOWNLINK)
                    if (up + down > 0) {
                        appendSpeedString(text, it, up / sinceLastQueryInSeconds, down / sinceLastQueryInSeconds)
                        proxyTotal += up + down
                    }
                }
                val directUplink = v2rayPoint.queryStats(TAG_DIRECT, AppConfig.UPLINK)
                val directDownlink = v2rayPoint.queryStats(TAG_DIRECT, AppConfig.DOWNLINK)
                val zeroSpeed = proxyTotal == 0L && directUplink == 0L && directDownlink == 0L
                if (!zeroSpeed || !lastZeroSpeed) {
                    if (proxyTotal == 0L) {
                        appendSpeedString(text, outboundTags?.firstOrNull(), 0.0, 0.0)
                    }
                    appendSpeedString(
                        text, TAG_DIRECT, directUplink / sinceLastQueryInSeconds,
                        directDownlink / sinceLastQueryInSeconds
                    )
                    updateNotification(text.toString(), proxyTotal, directDownlink + directUplink)
                }
                lastZeroSpeed = zeroSpeed
                lastQueryTime = queryTime
                delay(3000)
            }
        }
    }

    private fun appendSpeedString(text: StringBuilder, name: String?, up: Double, down: Double) {
        var n = name ?: "no tag"
        n = n.substring(0, min(n.length, 6))
        text.append(n)
        for (i in n.length..6 step 2) {
            text.append("\t")
        }
        text.append("•  ${up.toLong().toSpeedString()}↑  ${down.toLong().toSpeedString()}↓\n")
    }

    private fun stopSpeedNotification() {
        speedNotificationJob?.let {
            it.cancel()
            speedNotificationJob = null
            updateNotification(currentConfig?.remarks, 0, 0)
        }
    }
}
