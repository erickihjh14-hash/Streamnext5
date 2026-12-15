package com.streamnext.app.data.extractor

import com.streamnext.app.core.ProtectionShieldManager
import java.net.URI

/**
 * Resuelve automáticamente dominios espejo para familias de servidores de video (embed hosts).
 * Cuando un host rota de TLD o devuelve 404/error DNS manteniendo el mismo ID de video
 * (por ejemplo /e/abc123 o /v/abc123), genera alternativas saludables priorizadas por rendimiento.
 */
object VideoHostMirrorResolver {

    private data class HostMirrorFamily(
        val familyName: String,
        val matchTokens: List<String>,
        val mirrorHosts: List<String>
    )

    private val HOST_FAMILIES: List<HostMirrorFamily> = listOf(
        HostMirrorFamily(
            familyName = "StreamWish",
            matchTokens = listOf(
                "streamwish", "wishembed", "hlswish", "swdyu", "sfastwish",
                "flaswish", "wishfast", "awish", "cdnwish", "strwish", "embedwish", "playerwish"
            ),
            mirrorHosts = listOf(
                "wishembed.pro",
                "hlswish.com",
                "streamwish.to",
                "swdyu.com",
                "sfastwish.com",
                "flaswish.com"
            )
        ),
        HostMirrorFamily(
            familyName = "Filemoon",
            matchTokens = listOf(
                "filemoon", "bysezejataos", "kerapoxy", "moonmov", "fmoonembed", "bysesukior"
            ),
            mirrorHosts = listOf(
                "filemoon.sx",
                "filemoon.to",
                "filemoon.in",
                "filemoon.wf",
                "filemoon.nl"
            )
        ),
        HostMirrorFamily(
            familyName = "Doodstream",
            matchTokens = listOf(
                "dood.", "d0000d", "d000d", "do0od", "doodstream", "ds2play",
                "ds2video", "vide0.net", "myvidplay", "doods.pro"
            ),
            mirrorHosts = listOf(
                "dood.li",
                "dood.wf",
                "dood.re",
                "d0000d.com",
                "ds2play.com",
                "vide0.net"
            )
        ),
        HostMirrorFamily(
            familyName = "VOE",
            matchTokens = listOf(
                "voe.sx", "voe-network", "jilliandescribecompany",
                "markstyleall", "alejandrocenturyoil", "audaciousboundary", "kellywhatcould"
            ),
            mirrorHosts = listOf(
                "voe.sx",
                "jilliandescribecompany.com",
                "voe-network.net"
            )
        ),
        HostMirrorFamily(
            familyName = "MixDrop",
            matchTokens = listOf(
                "mixdrop", "mxdrop", "m1xdrop", "mdy48tn", "mdzsmut", "mdfx9d", "mixdroop"
            ),
            mirrorHosts = listOf(
                "mixdrop.ag",
                "mixdrop.ps",
                "mixdrop.sb",
                "mxdrop.to",
                "mixdrop.my"
            )
        ),
        HostMirrorFamily(
            familyName = "LuluVdo",
            matchTokens = listOf("luluvdo", "lulustream", "lulu.st", "luluvid"),
            mirrorHosts = listOf(
                "luluvdo.com",
                "lulustream.com",
                "lulu.st",
                "luluvid.com"
            )
        ),
        HostMirrorFamily(
            familyName = "Streamtape",
            matchTokens = listOf("streamtape", "shavetape", "strcloud", "tapeblocker", "antiadtape"),
            mirrorHosts = listOf(
                "streamtape.com",
                "streamtape.to",
                "streamtape.net",
                "shavetape.cash"
            )
        ),
        HostMirrorFamily(
            familyName = "Goodstream",
            matchTokens = listOf("goodstream"),
            mirrorHosts = listOf("goodstream.one", "goodstream.uno")
        ),
        HostMirrorFamily(
            familyName = "Uqload",
            matchTokens = listOf("uqload"),
            mirrorHosts = listOf("uqload.net", "uqload.cx", "uqload.to", "uqload.ws", "uqload.vc", "uqload.io", "uqload.cc")
        )
    )

    private val EXTRA_KNOWN_EMBED_TOKENS: List<String> = listOf(
        "vidhide", "callistanise", "dhtpre", "niikaplayerr", "filelions",
        "embed69", "xupalace", "gxplayer", "ok.ru", "odnoklassniki", "vk.com", "vkvideo",
        "sendvid", "yourupload", "vidoza", "videzz", "loadx", "mp4upload",
        "sibnet", "fembed", "netu", "waaw", "hqq", "mega.nz", "supervideo",
        "dropload", "streamlare", "streamhub", "vembed", "dailymotion", "dai.ly",
        "tokyvideo", "jkplayer", "cserver", "megacloud", "rabbitstream", "vidcloud",
        "vidplay", "streamruby", "vidmoly", "pelisplushd", "player.", "embed.",
        "vimeo.com", "youtube.com", "youtube-nocookie.com", "youtu.be", "drive.google.com"
    )

    fun buildMirrorUrls(embedUrl: String, maxMirrors: Int = 3): List<String> {
        if (!embedUrl.startsWith("http", ignoreCase = true)) return emptyList()
        if (VidHideHostingService.isVidHideUrl(embedUrl)) {
            return VidHideHostingService.buildVidHideMirrorUrls(embedUrl)
                .filterNot { it.equals(embedUrl, ignoreCase = true) }
                .sortedWith(
                    compareBy<String> { ProtectionShieldManager.isHostCaptchaWalled(it) }
                        .thenBy { HostHealthTracker.isInCooldown(it) }
                        .thenByDescending { HostHealthTracker.healthScoreBonus(it) }
                )
                .take(maxMirrors)
        }

        val uri = runCatching { URI(embedUrl) }.getOrNull() ?: return emptyList()
        val currentHost = uri.host?.lowercase()?.removePrefix("www.").orEmpty()
        if (currentHost.isBlank()) return emptyList()
        val family = HOST_FAMILIES.firstOrNull { fam ->
            fam.matchTokens.any { token -> currentHost.contains(token) }
        } ?: return emptyList()

        val pathAndQuery = buildString {
            append(uri.rawPath.orEmpty().ifBlank { "/" })
            if (!uri.rawQuery.isNullOrBlank()) {
                append("?")
                append(uri.rawQuery)
            }
        }
        val scheme = uri.scheme?.takeIf { it.equals("http", true) || it.equals("https", true) } ?: "https"

        return family.mirrorHosts
            .filterNot { mirrorHost ->
                val clean = mirrorHost.lowercase().removePrefix("www.")
                clean == currentHost
            }
            .map { mirrorHost -> "$scheme://$mirrorHost$pathAndQuery" }
            .sortedWith(
                compareBy<String> { ProtectionShieldManager.isHostCaptchaWalled(it) }
                    .thenBy { HostHealthTracker.isInCooldown(it) }
                    .thenByDescending { HostHealthTracker.healthScoreBonus(it) }
            )
            .take(maxMirrors)
    }

    fun isKnownVideoEmbedHost(url: String): Boolean {
        val host = runCatching { URI(url).host.orEmpty().lowercase() }.getOrDefault("")
        if (host.isBlank()) return false
        if (HOST_FAMILIES.any { fam -> fam.matchTokens.any { host.contains(it) } }) return true
        return EXTRA_KNOWN_EMBED_TOKENS.any { host.contains(it) }
    }
}
