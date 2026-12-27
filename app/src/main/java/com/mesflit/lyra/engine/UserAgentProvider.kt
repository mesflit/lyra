package com.mesflit.lyra.engine

import android.content.Context
import android.webkit.WebSettings

/**
 * Generates clean Chrome User-Agent strings derived from the device's actual Android System WebView
 * Chromium version while stripping WebView tokens ("; wv" and "Version/x.y") so Google Account
 * OAuth sign-in and YouTube Music web playback work seamlessly.
 */
object UserAgentProvider {

    private val chromeVersionRegex = Regex("""Chrome/(\d+\.\d+\.\d+\.\d+)""")
    private val versionTokenRegex = Regex("""Version/\d+\.\d+\s*""")

    fun mobileChromeUserAgent(context: Context): String {
        val raw = runCatching { WebSettings.getDefaultUserAgent(context) }.getOrDefault("")
        if (raw.isBlank()) {
            return "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.6778.200 Mobile Safari/537.36"
        }
        return raw
            .replace("; wv)", ")")
            .replace("; wv;", ";")
            .replace(versionTokenRegex, "")
            .replace(Regex("""\s{2,}"""), " ")
            .trim()
    }

    fun desktopChromeUserAgent(context: Context): String {
        val raw = runCatching { WebSettings.getDefaultUserAgent(context) }.getOrDefault("")
        val chromeVer = chromeVersionRegex.find(raw)?.groupValues?.getOrNull(1) ?: "131.0.6778.200"
        return "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$chromeVer Safari/537.36"
    }
}
