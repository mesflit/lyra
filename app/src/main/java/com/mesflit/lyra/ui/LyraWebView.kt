package com.mesflit.lyra.ui

import android.content.Context
import android.view.View
import android.webkit.WebView

/**
 * Custom WebView that keeps Chromium media pipelines active when the Activity enters the
 * background or the screen locks whenever background playback is enabled.
 */
class LyraWebView(context: Context) : WebView(context) {

    @Volatile
    var keepAliveInBackground: Boolean = true

    override fun onWindowVisibilityChanged(visibility: Int) {
        if (keepAliveInBackground && visibility != View.VISIBLE) {
            super.onWindowVisibilityChanged(View.VISIBLE)
        } else {
            super.onWindowVisibilityChanged(visibility)
        }
    }
}
