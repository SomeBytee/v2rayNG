package com.v2ray.ang.service

import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.os.Process
import android.util.Log
import com.v2ray.ang.AppConfig.ANG_PACKAGE
import com.v2ray.ang.AppConfig.MSG_MEASURE_CONFIG
import com.v2ray.ang.AppConfig.MSG_MEASURE_CONFIG_CANCEL
import com.v2ray.ang.AppConfig.MSG_MEASURE_CONFIG_SUCCESS
import com.v2ray.ang.extension.serializable
import com.v2ray.ang.handler.MmkvManager
import com.v2ray.ang.handler.V2rayConfigManager
import com.v2ray.ang.util.MessageUtil
import com.v2ray.ang.util.PluginUtil
import com.v2ray.ang.util.SpeedtestUtil
import com.v2ray.ang.util.Utils
import go.Seq
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.launch
import libv2ray.Libv2ray
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Batch real-ping in its own :ping process (Mod6). Cancel kills the
 * process, so blocking native measurements and temp sidecars can
 * never starve or wedge disconnect/switch in the daemon.
 */
class V2RayTestService : Service() {
    private val realTestScope by lazy {
        CoroutineScope(Executors.newFixedThreadPool(4).asCoroutineDispatcher())
    }
    private val batchGeneration = AtomicInteger(0)
    @Volatile private var cancelRequested = false

    override fun onCreate() {
        super.onCreate()
        Seq.setContext(this)
        Libv2ray.initV2Env(Utils.userAssetPath(this), Utils.getDeviceIdForXUDPBaseKey())
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.getIntExtra("key", 0)) {
            MSG_MEASURE_CONFIG -> {
                val guid = intent.serializable<String>("content") ?: ""
                val gen = batchGeneration.get()
                realTestScope.launch {
                    if (batchGeneration.get() != gen) return@launch
                    val result = startRealPing(guid)
                    if (batchGeneration.get() == gen && !cancelRequested) {
                        MessageUtil.sendMsg2UI(
                            this@V2RayTestService,
                            MSG_MEASURE_CONFIG_SUCCESS,
                            Pair(guid, result)
                        )
                    }
                }
            }
            MSG_MEASURE_CONFIG_CANCEL -> {
                cancelRequested = true
                batchGeneration.incrementAndGet()
                realTestScope.coroutineContext[Job]?.cancelChildren()
                Log.d(ANG_PACKAGE, "mod6: ping batch cancelled, killing :ping process")
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        if (cancelRequested) {
            Process.killProcess(Process.myPid())
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startRealPing(guid: String): Long {
        val config = MmkvManager.decodeServerConfig(guid) ?: return -1L
        return if (PluginUtil.isPluginProfile(config)) {
            PluginUtil.realPingPlugin(this, config)
        } else {
            val cfg = V2rayConfigManager.getV2rayConfig(this, guid)
            if (!cfg.status) -1L else SpeedtestUtil.realPing(cfg.content)
        }
    }
}
