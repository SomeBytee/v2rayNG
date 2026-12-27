package com.v2ray.ang.service

import android.app.Service

interface ServiceControl {
    fun getService(): Service

    /** Called by the core during runLoop to establish the TUN. */
    fun startService()

    /** Request a stop (serialized + bounded by the manager). */
    fun stopService()

    /** Final teardown after the core stopped: TUN, tun2socks, stopSelf. */
    fun teardown()

    fun vpnProtect(socket: Int): Boolean
}
