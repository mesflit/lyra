package com.mesflit.lyra.engine

import android.net.Uri
import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream
import java.nio.charset.StandardCharsets

enum class BlockVerdict {
    ALLOW,
    BLOCK_AD,
    BLOCK_TRACKER
}

/**
 * Layer 1 native network-level ad & tracker filter executed inside WebViewClient.shouldInterceptRequest.
 * Strictly preserves Google authentication, YouTube media streams, thumbnails, and Watch History endpoints.
 */
object AdBlockEngine {

    private val authAndMediaWhitelist = setOf(
        "accounts.google.com",
        "accounts.youtube.com",
        "myaccount.google.com",
        "gds.google.com",
        "oauth2.googleapis.com",
        "googlevideo.com",
        "i.ytimg.com",
        "s.ytimg.com",
        "ytimg.com",
        "yt3.ggpht.com",
        "yt3.googleusercontent.com",
        "lh3.googleusercontent.com",
        "fonts.gstatic.com",
        "ssl.gstatic.com",
        "www.gstatic.com",
        "jnn-pa.googleapis.com"
    )

    private val adDomains = setOf(
        "doubleclick.net",
        "googlesyndication.com",
        "googleadservices.com",
        "adservice.google.com",
        "imasdk.googleapis.com",
        "2mdn.net",
        "ads.youtube.com",
        "ad.youtube.com",
        "ads.google.com",
        "fundingchoicesmessages.google.com",
        "innovid.com",
        "moatads.com",
        "scorecardresearch.com",
        "outbrain.com",
        "taboola.com",
        "criteo.com",
        "pubmatic.com",
        "rubiconproject.com",
        "openx.net",
        "adnxs.com",
        "amazon-adsystem.com",
        "adsrvr.org",
        "casalemedia.com",
        "demdex.net"
    )

    private val trackerDomains = setOf(
        "google-analytics.com",
        "googletagmanager.com",
        "analytics.google.com",
        "app-measurement.com",
        "firebaselogging.googleapis.com",
        "firebaselogging-pa.googleapis.com",
        "crashlytics.com",
        "segment.io",
        "mixpanel.com",
        "hotjar.com",
        "connect.facebook.net",
        "facebook.net"
    )

    fun evaluate(
        uri: Uri,
        adBlockEnabled: Boolean,
        trackerBlockEnabled: Boolean
    ): BlockVerdict {
        val host = uri.host?.lowercase() ?: return BlockVerdict.ALLOW
        if (!adBlockEnabled && !trackerBlockEnabled) return BlockVerdict.ALLOW

        // Never interfere with Google OAuth / login / media delivery
        if (matchesDomainSet(host, authAndMediaWhitelist)) {
            return BlockVerdict.ALLOW
        }

        if (adBlockEnabled) {
            if (host.startsWith("adservice.google.") || matchesDomainSet(host, adDomains)) {
                return BlockVerdict.BLOCK_AD
            }
        }

        if (trackerBlockEnabled) {
            if (matchesDomainSet(host, trackerDomains)) {
                return BlockVerdict.BLOCK_TRACKER
            }
        }

        // First-party YouTube / YouTube Music ad & telemetry endpoints
        if (isYouTubeHost(host)) {
            val path = uri.path?.lowercase() ?: ""
            val query = uri.encodedQuery?.lowercase() ?: ""

            // Explicitly keep watch history & normal playback heartbeats intact
            if (path.startsWith("/api/stats/watchtime") || path.startsWith("/api/stats/playback")) {
                return BlockVerdict.ALLOW
            }

            if (adBlockEnabled) {
                if (path.contains("/pagead/") ||
                    path.startsWith("/api/stats/ads") ||
                    path.startsWith("/get_midroll_info") ||
                    path.startsWith("/pcs/activeview") ||
                    path.startsWith("/ad_data_204") ||
                    path.startsWith("/ptracking") ||
                    path.contains("/youtubei/v1/ad_") ||
                    (path.contains("generate_204") && (query.contains("adformat=") || query.contains("el=adunit")))
                ) {
                    return BlockVerdict.BLOCK_AD
                }
            }

            if (trackerBlockEnabled) {
                if (path.startsWith("/youtubei/v1/log_event") ||
                    path.startsWith("/api/stats/atr") ||
                    path.startsWith("/error_204") ||
                    path.startsWith("/client_204")
                ) {
                    return BlockVerdict.BLOCK_TRACKER
                }
            }
        }

        return BlockVerdict.ALLOW
    }

    fun emptyBlockedResponse(uri: Uri): WebResourceResponse {
        val path = uri.path?.lowercase() ?: ""
        return if (path.contains("/youtubei/")) {
            val bytes = "{}".toByteArray(StandardCharsets.UTF_8)
            WebResourceResponse(
                "application/json",
                "utf-8",
                200,
                "OK",
                mapOf("Cache-Control" to "no-store"),
                ByteArrayInputStream(bytes)
            )
        } else {
            WebResourceResponse(
                "text/plain",
                "utf-8",
                204,
                "No Content",
                mapOf("Cache-Control" to "no-store"),
                ByteArrayInputStream(ByteArray(0))
            )
        }
    }

    private fun isYouTubeHost(host: String): Boolean {
        return host == "youtube.com" ||
            host.endsWith(".youtube.com") ||
            host == "youtu.be"
    }

    private fun matchesDomainSet(host: String, domains: Set<String>): Boolean {
        if (domains.contains(host)) return true
        var idx = host.indexOf('.')
        while (idx != -1 && idx + 1 < host.length) {
            val parent = host.substring(idx + 1)
            if (domains.contains(parent)) return true
            idx = host.indexOf('.', idx + 1)
        }
        return false
    }
}
