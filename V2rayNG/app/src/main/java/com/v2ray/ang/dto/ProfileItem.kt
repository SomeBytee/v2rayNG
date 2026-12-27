package com.v2ray.ang.dto

import com.v2ray.ang.AppConfig.LOOPBACK
import com.v2ray.ang.AppConfig.PORT_SOCKS
import com.v2ray.ang.AppConfig.TAG_BLOCKED
import com.v2ray.ang.AppConfig.TAG_DIRECT
import com.v2ray.ang.AppConfig.TAG_PROXY
import com.v2ray.ang.util.Utils

data class ProfileItem(
    val configVersion: Int = 4,
    val configType: EConfigType,
    var subscriptionId: String = "",
    var addedTime: Long = System.currentTimeMillis(),

    var remarks: String = "",
    var server: String? = null,
    var serverPort: String? = null,

    var password: String? = null,
    var method: String? = null,
    var flow: String? = null,
    /** Mux override: 0/null=follow global, 1=on, 2=off (Mod6). */
    var muxState: Int? = null,
    var username: String? = null,

    var network: String? = null,
    var headerType: String? = null,
    var host: String? = null,
    var path: String? = null,
    var seed: String? = null,
    var quicSecurity: String? = null,
    var quicKey: String? = null,
    var mode: String? = null,
    var serviceName: String? = null,
    var authority: String? = null,
    var xhttpMode: String? = null,
    var xhttpExtra: String? = null,

    var security: String? = null,
    var sni: String? = null,
    var alpn: String? = null,
    var fingerPrint: String? = null,
    var insecure: Boolean? = null,

    var publicKey: String? = null,
    var shortId: String? = null,
    var spiderX: String? = null,

    var secretKey: String? = null,
    var preSharedKey: String? = null,
    var localAddress: String? = null,
    var reserved: String? = null,
    var mtu: Int? = null,

    // SSH (also reused for the inner SSH backend of DNSTT/Slipstream)
    var sshPrivateKey: String? = null,
    var sshPassphrase: String? = null,
    var hostKeyFingerprint: String? = null,

    // AmneziaWG
    var dns: String? = null,
    var allowedIps: String? = null,
    var persistentKeepalive: Int? = null,
    var awgJc: Int? = null,
    var awgJmin: Int? = null,
    var awgJmax: Int? = null,
    var awgS1: Int? = null,
    var awgS2: Int? = null,
    var awgS3: Int? = null,
    var awgS4: Int? = null,
    var awgH1: String? = null,
    var awgH2: String? = null,
    var awgH3: String? = null,
    var awgH4: String? = null,
    var awgI1: String? = null,
    var awgI2: String? = null,
    var awgI3: String? = null,
    var awgI4: String? = null,
    var awgI5: String? = null,

    // DNSTT / Slipstream (inner backend login reuses username/password/
    // method/sshPrivateKey; publicKey holds the DNSTT pubkey hex)
    var resolverMode: String? = null,
    var resolver: String? = null,
    var congestionControl: String? = null,
    var keepAliveInterval: Int? = null,
    var cert: String? = null,
    var innerType: String? = null,

    var obfsPassword: String? = null,
    var portHopping: String? = null,
    var portHoppingInterval: String? = null,
    var pinSHA256: String? = null,
    var bandwidthDown: String? = null,
    var bandwidthUp: String? = null,

    ) {
    companion object {
        fun create(configType: EConfigType): ProfileItem {
            return ProfileItem(configType = configType)
        }
    }

    fun getAllOutboundTags(): MutableList<String> {
        return mutableListOf(TAG_PROXY, TAG_DIRECT, TAG_BLOCKED)
    }

    fun getServerAddressAndPort(): String {
        if (server.isNullOrEmpty() && configType == EConfigType.CUSTOM) {
            return "$LOOPBACK:$PORT_SOCKS"
        }
        return Utils.getIpv6Address(server) + ":" + serverPort
    }

    override fun equals(other: Any?): Boolean {
        if (other == null) return false
        val obj = other as ProfileItem

        return (this.server == obj.server
                && this.serverPort == obj.serverPort
                && this.password == obj.password
                && this.method == obj.method
                && this.flow == obj.flow
                && this.username == obj.username

                && this.network == obj.network
                && this.headerType == obj.headerType
                && this.host == obj.host
                && this.path == obj.path
                && this.seed == obj.seed
                && this.quicSecurity == obj.quicSecurity
                && this.quicKey == obj.quicKey
                && this.mode == obj.mode
                && this.serviceName == obj.serviceName
                && this.authority == obj.authority
                && this.xhttpMode == obj.xhttpMode

                && this.security == obj.security
                && this.sni == obj.sni
                && this.alpn == obj.alpn
                && this.fingerPrint == obj.fingerPrint
                && this.publicKey == obj.publicKey
                && this.shortId == obj.shortId

                && this.secretKey == obj.secretKey
                && this.localAddress == obj.localAddress
                && this.reserved == obj.reserved
                && this.mtu == obj.mtu

                && this.preSharedKey == obj.preSharedKey
                && this.sshPrivateKey == obj.sshPrivateKey
                && this.sshPassphrase == obj.sshPassphrase
                && this.hostKeyFingerprint == obj.hostKeyFingerprint
                && this.dns == obj.dns
                && this.allowedIps == obj.allowedIps
                && this.persistentKeepalive == obj.persistentKeepalive
                && this.awgJc == obj.awgJc
                && this.awgJmin == obj.awgJmin
                && this.awgJmax == obj.awgJmax
                && this.awgS1 == obj.awgS1
                && this.awgS2 == obj.awgS2
                && this.awgS3 == obj.awgS3
                && this.awgS4 == obj.awgS4
                && this.awgH1 == obj.awgH1
                && this.awgH2 == obj.awgH2
                && this.awgH3 == obj.awgH3
                && this.awgH4 == obj.awgH4
                && this.awgI1 == obj.awgI1
                && this.awgI2 == obj.awgI2
                && this.awgI3 == obj.awgI3
                && this.awgI4 == obj.awgI4
                && this.awgI5 == obj.awgI5
                && this.resolverMode == obj.resolverMode
                && this.resolver == obj.resolver
                && this.congestionControl == obj.congestionControl
                && this.keepAliveInterval == obj.keepAliveInterval
                && this.cert == obj.cert
                && this.innerType == obj.innerType
                && this.configType == obj.configType
                && this.obfsPassword == obj.obfsPassword
                && this.portHopping == obj.portHopping
                && this.portHoppingInterval == obj.portHoppingInterval
                && this.pinSHA256 == obj.pinSHA256
                )
    }
}