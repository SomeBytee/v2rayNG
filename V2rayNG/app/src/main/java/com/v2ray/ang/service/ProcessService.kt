package com.v2ray.ang.service

import android.content.Context
import android.util.Log
import com.v2ray.ang.AppConfig.ANG_PACKAGE
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.BufferedReader
import java.io.InputStreamReader

class ProcessService {
    @Volatile
    private var process: Process? = null

    @Volatile
    var exitCode: Int? = null
        private set

    private val logBuffer = ArrayDeque<String>()

    fun isAlive(): Boolean = process?.isAlive == true

    fun recentLog(): String = synchronized(logBuffer) { logBuffer.joinToString("\n") }

    fun runProcess(context: Context, cmd: MutableList<String>) {
        Log.d(ANG_PACKAGE, cmd.toString())
        exitCode = null
        try {
            val proBuilder = ProcessBuilder(cmd)
            proBuilder.redirectErrorStream(true)
            val proc = proBuilder.directory(context.filesDir).start()
            process = proc
            // Drain stdout/stderr: sidecar errors (handshake, config)
            // must reach the app log, and an unread pipe can block the
            // sidecar once it fills.
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    BufferedReader(InputStreamReader(proc.inputStream)).useLines { lines ->
                        lines.forEach { line ->
                            Log.d(ANG_PACKAGE, "plugin: $line")
                            synchronized(logBuffer) {
                                logBuffer.addLast(line)
                                while (logBuffer.size > 200) logBuffer.removeFirst()
                            }
                        }
                    }
                } catch (e: Exception) {
                    Log.d(ANG_PACKAGE, "plugin log drain: $e")
                }
            }
            CoroutineScope(Dispatchers.IO).launch {
                val code = proc.waitFor()
                exitCode = code
                Log.d(ANG_PACKAGE, "runProcess exited code=$code")
            }
        } catch (e: Exception) {
            Log.d(ANG_PACKAGE, e.toString())
        }
    }

    fun stopProcess() {
        try {
            Log.d(ANG_PACKAGE, "runProcess destroy")
            process?.destroy()
        } catch (e: Exception) {
            Log.d(ANG_PACKAGE, e.toString())
        }
    }
}
