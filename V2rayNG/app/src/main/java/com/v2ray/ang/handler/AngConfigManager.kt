package com.v2ray.ang.handler

import android.content.Context
import android.graphics.Bitmap
import android.text.TextUtils
import android.util.Log
import com.v2ray.ang.AppConfig
import com.v2ray.ang.AppConfig.HY2
import com.v2ray.ang.R
import com.v2ray.ang.dto.*
import com.v2ray.ang.fmt.AmneziawgFmt
import com.v2ray.ang.fmt.CustomFmt
import com.v2ray.ang.fmt.DnstFmt
import com.v2ray.ang.fmt.SshFmt
import com.v2ray.ang.fmt.HttpFmt
import com.v2ray.ang.fmt.Hysteria2Fmt
import com.v2ray.ang.fmt.ShadowsocksFmt
import com.v2ray.ang.fmt.SocksFmt
import com.v2ray.ang.fmt.TrojanFmt
import com.v2ray.ang.fmt.VlessFmt
import com.v2ray.ang.fmt.VmessFmt
import com.v2ray.ang.fmt.WireguardFmt
import com.v2ray.ang.util.JsonUtil
import com.v2ray.ang.util.QRCodeDecoder
import com.v2ray.ang.util.Utils
import java.net.URI

object AngConfigManager {
    /**
     * parse config form qrcode or...
     */
    private fun parseConfig(
        str: String?,
        subid: String,
        subItem: SubscriptionItem?,
        removedSelectedServer: ProfileItem?
    ): Int {
        try {
            if (str == null || TextUtils.isEmpty(str)) {
                return R.string.toast_none_data
            }

            val line = str.trim()
            val lower = line.lowercase()
            val config = if (lower.startsWith(EConfigType.VMESS.protocolScheme)) {
                VmessFmt.parse(line)
            } else if (lower.startsWith(EConfigType.SHADOWSOCKS.protocolScheme)) {
                ShadowsocksFmt.parse(line)
            } else if (lower.startsWith(EConfigType.SOCKS.protocolScheme) ||
                lower.startsWith("socks5://")
            ) {
                SocksFmt.parse(line.replaceFirst("socks5://", "socks://", ignoreCase = true))
            } else if (lower.startsWith(EConfigType.HTTP.protocolScheme)) {
                HttpFmt.parse(line)
            } else if (lower.startsWith(EConfigType.TROJAN.protocolScheme)) {
                TrojanFmt.parse(line)
            } else if (lower.startsWith(EConfigType.VLESS.protocolScheme)) {
                VlessFmt.parse(line)
            } else if (lower.startsWith("ssh://")) {
                SshFmt.parse(line)
            } else if (lower.startsWith("vpn://")) {
                // AmneziaVPN / panel AmneziaWG export
                AmneziawgFmt.parseVpnLink(line)
            } else if (lower.startsWith("awg://") || lower.startsWith("amneziawg://") ||
                lower.startsWith("wg://")
            ) {
                AmneziawgFmt.parseLink(line)
            } else if (lower.startsWith(EConfigType.WIREGUARD.protocolScheme)) {
                // Amnezia params or a base64 .conf payload => AmneziaWG
                AmneziawgFmt.parseLink(line) ?: WireguardFmt.parse(line)
            } else if (lower.startsWith("dnst://")) {
                DnstFmt.parseDnst(line)
            } else if (lower.startsWith("dnstt://")) {
                DnstFmt.parseDnstt(line)
            } else if (lower.startsWith("slipstream://")) {
                DnstFmt.parseSlipstream(line)
            } else if (lower.startsWith(EConfigType.HYSTERIA2.protocolScheme) || lower.startsWith(HY2)) {
                Hysteria2Fmt.parse(line)
            } else {
                null
            }

            if (config == null) {
                return R.string.toast_incorrect_protocol
            }
            //filter
            if (subItem?.filter != null && subItem.filter?.isNotEmpty() == true && config.remarks.isNotEmpty()) {
                val matched = Regex(pattern = subItem.filter ?: "")
                    .containsMatchIn(input = config.remarks)
                if (!matched) return -1
            }

            config.subscriptionId = subid
            val guid = MmkvManager.encodeServerConfig("", config)
            if (removedSelectedServer != null &&
                config.server == removedSelectedServer.server && config.serverPort == removedSelectedServer.serverPort
            ) {
                MmkvManager.setSelectServer(guid)
            }
        } catch (e: Exception) {
            e.printStackTrace()
            return -1
        }
        return 0
    }

    /**
     * share config
     */
    private fun shareConfig(guid: String): String {
        try {
            val config = MmkvManager.decodeServerConfig(guid) ?: return ""

            return config.configType.protocolScheme + when (config.configType) {
                EConfigType.VMESS -> VmessFmt.toUri(config)
                EConfigType.CUSTOM -> ""
                EConfigType.SHADOWSOCKS -> ShadowsocksFmt.toUri(config)
                EConfigType.SOCKS -> SocksFmt.toUri(config)
                EConfigType.HTTP -> HttpFmt.toUri(config)
                EConfigType.VLESS -> VlessFmt.toUri(config)
                EConfigType.TROJAN -> TrojanFmt.toUri(config)
                EConfigType.WIREGUARD -> WireguardFmt.toUri(config)
                EConfigType.HYSTERIA2 -> Hysteria2Fmt.toUri(config)
                EConfigType.SSH -> SshFmt.toUri(config)
                EConfigType.AMNEZIAWG -> AmneziawgFmt.toUri(config)
                EConfigType.DNSTT -> DnstFmt.toUri(config)
                EConfigType.SLIPSTREAM -> DnstFmt.toUri(config)
            }
        } catch (e: Exception) {
            e.printStackTrace()
            return ""
        }
    }

    /**
     * share2Clipboard
     */
    fun share2Clipboard(context: Context, guid: String): Int {
        try {
            val conf = shareConfig(guid)
            if (TextUtils.isEmpty(conf)) {
                return -1
            }

            Utils.setClipboard(context, conf)

        } catch (e: Exception) {
            e.printStackTrace()
            return -1
        }
        return 0
    }

    /**
     * share2Clipboard
     */
    fun shareNonCustomConfigsToClipboard(context: Context, serverList: List<String>): Int {
        try {
            val sb = StringBuilder()
            for (guid in serverList) {
                val url = shareConfig(guid)
                if (TextUtils.isEmpty(url)) {
                    continue
                }
                sb.append(url)
                sb.appendLine()
            }
            if (sb.count() > 0) {
                Utils.setClipboard(context, sb.toString())
            }
            return sb.lines().count()
        } catch (e: Exception) {
            e.printStackTrace()
            return -1
        }
    }

    /**
     * share2QRCode
     */
    fun share2QRCode(guid: String): Bitmap? {
        try {
            val conf = shareConfig(guid)
            if (TextUtils.isEmpty(conf)) {
                return null
            }
            return QRCodeDecoder.createQRCode(conf)

        } catch (e: Exception) {
            e.printStackTrace()
            return null
        }
    }

    /**
     * shareFullContent2Clipboard
     */
    fun shareFullContent2Clipboard(context: Context, guid: String?): Int {
        try {
            if (guid == null) return -1
            val result = V2rayConfigManager.getV2rayConfig(context, guid)
            if (result.status) {
                val config = MmkvManager.decodeServerConfig(guid)
                if (config != null && com.v2ray.ang.util.PluginUtil.isPluginProfile(config)) {
                    val socksPort = Utils.findFreePort(listOf(100 + SettingsManager.getSocksPort(), 0))
                    val nativeConfig =
                        com.v2ray.ang.util.PluginUtil.nativeConfig(config, socksPort)
                    Utils.setClipboard(context, JsonUtil.toJsonPretty(nativeConfig) + "\n" + result.content)
                    return 0
                }
                Utils.setClipboard(context, result.content)
            } else {
                return -1
            }
        } catch (e: Exception) {
            e.printStackTrace()
            return -1
        }
        return 0
    }

    fun importBatchConfig(server: String?, subid: String, append: Boolean): Pair<Int, Int> {
        var count = parseBatchConfig(Utils.decode(server), subid, append)
        if (count <= 0) {
            count = parseBatchConfig(server, subid, append)
        }
        if (count <= 0) {
            count = parseCustomConfigServer(server, subid)
        }

        var countSub = parseBatchSubscription(server)
        if (countSub <= 0) {
            countSub = parseBatchSubscription(Utils.decode(server))
        }
        if (countSub > 0) {
            updateConfigViaSubAll()
        }

        return count to countSub
    }

    fun parseBatchSubscription(servers: String?): Int {
        try {
            if (servers == null) {
                return 0
            }

            var count = 0
            servers.lines()
                .distinct()
                .forEach { str ->
                    if (Utils.isValidSubUrl(str)) {
                        count += importUrlAsSubscription(str)
                    }
                }
            return count
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return 0
    }

    fun parseBatchConfig(servers: String?, subid: String, append: Boolean): Int {
        try {
            if (servers == null) {
                return 0
            }
            val removedSelectedServer =
                if (!TextUtils.isEmpty(subid) && !append) {
                    MmkvManager.decodeServerConfig(
                        MmkvManager.getSelectServer().orEmpty()
                    )?.let {
                        if (it.subscriptionId == subid) {
                            return@let it
                        }
                        return@let null
                    }
                } else {
                    null
                }
            if (!append) {
                MmkvManager.removeServerViaSubid(subid)
            }

            val subItem = MmkvManager.decodeSubscription(subid)
            var count = 0
            // A raw WireGuard/AmneziaWG .conf may be mixed into the body
            // alongside share links; import it instead of dropping its
            // lines as unknown schemes.
            val (confProfiles, restText) = extractConfProfiles(servers)
            confProfiles.forEach { profile ->
                profile.subscriptionId = subid
                val guid = MmkvManager.encodeServerConfig("", profile)
                if (removedSelectedServer != null &&
                    profile.server == removedSelectedServer.server &&
                    profile.serverPort == removedSelectedServer.serverPort
                ) {
                    MmkvManager.setSelectServer(guid)
                }
                count++
            }
            restText.lines()
                .distinct()
                .reversed()
                .forEach {
                    val resId = parseConfig(it, subid, subItem, removedSelectedServer)
                    if (resId == 0) {
                        count++
                    }
                }
            return count
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return 0
    }

    fun parseCustomConfigServer(server: String?, subid: String): Int {
        if (server == null) {
            return 0
        }
        if (server.contains("inbounds")
            && server.contains("outbounds")
            && server.contains("routing")
        ) {
            try {
                val serverList: Array<Any> =
                    JsonUtil.fromJson(server, Array<Any>::class.java)

                if (serverList.isNotEmpty()) {
                    var count = 0
                    for (srv in serverList.reversed()) {
                        val config = CustomFmt.parse(JsonUtil.toJson(srv)) ?: continue
                        config.subscriptionId = subid
                        val key = MmkvManager.encodeServerConfig("", config)
                        MmkvManager.encodeServerRaw(key, JsonUtil.toJsonPretty(srv) ?: "")
                        count += 1
                    }
                    return count
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }

            try {
                // For compatibility
                val config = CustomFmt.parse(server) ?: return 0
                config.subscriptionId = subid
                val key = MmkvManager.encodeServerConfig("", config)
                MmkvManager.encodeServerRaw(key, server)
                return 1
            } catch (e: Exception) {
                e.printStackTrace()
            }
            return 0
        } else if (server.contains("[Interface]") && server.contains("[Peer]")) {
            try {
                val (profiles, _) = extractConfProfiles(server)
                if (profiles.isEmpty()) return R.string.toast_incorrect_protocol
                profiles.forEach { profile ->
                    profile.subscriptionId = subid
                    val key = MmkvManager.encodeServerConfig("", profile)
                    MmkvManager.encodeServerRaw(key, server)
                }
                return profiles.size
            } catch (e: Exception) {
                e.printStackTrace()
            }
            return 0
        } else {
            return 0
        }
    }

    fun updateConfigViaSubAll(): Int {
        var count = 0
        try {
            MmkvManager.decodeSubscriptions().forEach {
                count += updateConfigViaSub(it)
            }
        } catch (e: Exception) {
            e.printStackTrace()
            return 0
        }
        return count
    }

    fun updateConfigViaSub(it: Pair<String, SubscriptionItem>): Int {
        try {
            if (TextUtils.isEmpty(it.first)
                || TextUtils.isEmpty(it.second.remarks)
                || TextUtils.isEmpty(it.second.url)
            ) {
                return 0
            }
            if (!it.second.enabled) {
                return 0
            }
            val url = Utils.idnToASCII(it.second.url)
            if (!Utils.isValidUrl(url)) {
                return 0
            }
            Log.d(AppConfig.ANG_PACKAGE, url)

            var configText = try {
                val httpPort = SettingsManager.getHttpPort()
                Utils.getUrlContentWithCustomUserAgent(url, 30000, httpPort)
            } catch (e: Exception) {
                Log.e(AppConfig.ANG_PACKAGE, "Update subscription: proxy not ready or other error, try……")
                //e.printStackTrace()
                ""
            }
            if (configText.isEmpty()) {
                configText = try {
                    Utils.getUrlContentWithCustomUserAgent(url)
                } catch (e: Exception) {
                    e.printStackTrace()
                    ""
                }
            }
            if (configText.isEmpty()) {
                return 0
            }
            return parseConfigViaSub(configText, it.first, false)
        } catch (e: Exception) {
            e.printStackTrace()
            return 0
        }
    }

    private fun parseConfigViaSub(server: String?, subid: String, append: Boolean): Int {
        var count = parseBatchConfig(Utils.decode(server), subid, append)
        if (count <= 0) {
            count = parseBatchConfig(server, subid, append)
        }
        if (count <= 0) {
            count = parseCustomConfigServer(server, subid)
        }
        return count
    }

    private fun importUrlAsSubscription(url: String): Int {
        val subscriptions = MmkvManager.decodeSubscriptions()
        subscriptions.forEach {
            if (it.second.url == url) {
                return 0
            }
        }
        val uri = URI(Utils.fixIllegalUrl(url))
        val subItem = SubscriptionItem()
        subItem.remarks = uri.fragment ?: "import sub"
        subItem.url = url
        MmkvManager.encodeSubscription("", subItem)
        return 1
    }

    /**
     * Finds raw WireGuard/AmneziaWG .conf blocks in a subscription or
     * clipboard body, parses them, and returns them with the remaining
     * text (conf lines removed) for normal link parsing.
     */
    private fun extractConfProfiles(text: String): Pair<List<ProfileItem>, String> {
        if (!text.contains("[Interface]", ignoreCase = true)) {
            return emptyList<ProfileItem>() to text
        }
        val profiles = mutableListOf<ProfileItem>()
        val rest = StringBuilder()
        val conf = StringBuilder()
        var inConf = false
        fun flushConf() {
            if (conf.isNotEmpty()) {
                AmneziawgFmt.parseConf(conf.toString())?.let { profiles.add(it) }
                conf.setLength(0)
            }
            inConf = false
        }
        text.lines().forEach { line ->
            val trimmed = line.trim()
            val isSection = trimmed.startsWith("[") && trimmed.endsWith("]")
            val isConfLine = isSection ||
                (inConf && (trimmed.isEmpty() || trimmed.startsWith("#") ||
                    trimmed.startsWith(";") || trimmed.contains("=")))
            when {
                trimmed.equals("[Interface]", ignoreCase = true) -> {
                    flushConf()
                    inConf = true
                    conf.appendLine(line)
                }
                inConf && isConfLine && !isLinkLine(trimmed) -> conf.appendLine(line)
                else -> {
                    if (inConf) flushConf()
                    rest.appendLine(line)
                }
            }
        }
        flushConf()
        return profiles to rest.toString()
    }

    private fun isLinkLine(line: String): Boolean {
        val lower = line.lowercase()
        return listOf(
            "vmess://", "vless://", "ss://", "trojan://", "socks://",
            "http://", "https://", "wireguard://", "hysteria2://", "hy2://",
            "ssh://", "vpn://", "awg://", "amneziawg://", "wg://",
            "dnst://", "dnstt://", "slipstream://"
        ).any { lower.startsWith(it) }
    }
}
