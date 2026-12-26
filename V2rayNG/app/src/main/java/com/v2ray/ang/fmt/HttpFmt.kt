package com.v2ray.ang.fmt

import com.v2ray.ang.dto.EConfigType
import com.v2ray.ang.dto.ProfileItem
import com.v2ray.ang.dto.V2rayConfig.OutboundBean
import com.v2ray.ang.extension.isNotNullEmpty
import com.v2ray.ang.util.Utils
import kotlin.text.orEmpty

object HttpFmt : FmtBase() {
    fun parse(str: String): ProfileItem? {
        val config = ProfileItem.create(EConfigType.HTTP)
        val link = LinkUtil.parseLink(str) ?: return null
        if (link.host.isEmpty()) return null
        config.remarks = link.fragment
        config.server = link.host
        config.serverPort = (link.port ?: 80).toString()
        val (user, pass) = LinkUtil.splitUserInfo(link.userInfo)
        if (user.isNotEmpty()) { config.username = user; config.password = pass }
        return config
    }

    fun toUri(config: ProfileItem): String {
        val userInfo = if (config.username.isNullOrEmpty()) ""
            else "${Utils.urlEncode(config.username.orEmpty())}:${Utils.urlEncode(config.password.orEmpty())}@"
        return "$userInfo${Utils.getIpv6Address(config.server)}:${config.serverPort.orEmpty()}#${Utils.urlEncode(config.remarks)}"
    }

    fun toOutbound(profileItem: ProfileItem): OutboundBean? {
        val outboundBean = OutboundBean.create(EConfigType.HTTP)

        outboundBean?.settings?.servers?.first()?.let { server ->
            server.address = profileItem.server.orEmpty()
            server.port = profileItem.serverPort.orEmpty().toInt()
            if (profileItem.username.isNotNullEmpty()) {
                val socksUsersBean = OutboundBean.OutSettingsBean.ServersBean.SocksUsersBean()
                socksUsersBean.user = profileItem.username.orEmpty()
                socksUsersBean.pass = profileItem.password.orEmpty()
                server.users = listOf(socksUsersBean)
            }
        }

        return outboundBean
    }


}