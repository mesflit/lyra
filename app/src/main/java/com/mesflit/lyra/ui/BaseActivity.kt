package com.mesflit.lyra.ui

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowInsetsController
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.mesflit.lyra.LyraApp
import com.mesflit.lyra.R
import com.mesflit.lyra.prefs.PrefsStore

abstract class BaseActivity : Activity() {

    protected lateinit var prefs: PrefsStore
    protected lateinit var palette: ThemePalette
    protected val mainHandler = Handler(Looper.getMainLooper())

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrapContext(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = (application as LyraApp).prefs
        palette = ThemePalette.resolve(this, prefs.themeMode)
    }

    protected fun applySystemBarStyle(lightIconsOnDarkBg: Boolean = palette.isDark) {
        try {
            @Suppress("DEPRECATION")
            window.statusBarColor = palette.bg
            @Suppress("DEPRECATION")
            window.navigationBarColor = palette.bg
            window.decorView.post {
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        val ctrl = window.insetsController
                        val statusApp = if (lightIconsOnDarkBg) 0 else WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        ctrl?.setSystemBarsAppearance(statusApp, WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS)
                        val navApp = if (palette.isDark) 0 else WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                        ctrl?.setSystemBarsAppearance(navApp, WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS)
                    } else {
                        @Suppress("DEPRECATION")
                        var flags = window.decorView.systemUiVisibility
                        @Suppress("DEPRECATION")
                        flags = if (lightIconsOnDarkBg) {
                            flags and View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv()
                        } else {
                            flags or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                        }
                        @Suppress("DEPRECATION")
                        window.decorView.systemUiVisibility = flags
                    }
                } catch (_: Throwable) {
                }
            }
        } catch (_: Throwable) {
        }
    }

    protected fun applyRootInsetsPadding(target: View, applyTop: Boolean = true, applyBottom: Boolean = true) {
        val origLeft = target.paddingLeft
        val origTop = target.paddingTop
        val origRight = target.paddingRight
        val origBottom = target.paddingBottom
        target.setOnApplyWindowInsetsListener { v, insets ->
            val topInset: Int
            val bottomInset: Int
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val sys = insets.getInsets(
                    android.view.WindowInsets.Type.systemBars() or
                        android.view.WindowInsets.Type.displayCutout()
                )
                topInset = if (applyTop) sys.top else 0
                bottomInset = if (applyBottom) sys.bottom else 0
            } else {
                @Suppress("DEPRECATION")
                topInset = if (applyTop) insets.systemWindowInsetTop else 0
                @Suppress("DEPRECATION")
                bottomInset = if (applyBottom) insets.systemWindowInsetBottom else 0
            }
            v.setPadding(origLeft, origTop + topInset, origRight, origBottom + bottomInset)
            insets
        }
        target.requestApplyInsets()
    }

    protected fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
    protected fun dpF(value: Float): Float = value * resources.displayMetrics.density

    protected fun roundCorners(view: View, radiusDp: Float) {
        val r = dpF(radiusDp)
        view.outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(v: View, outline: android.graphics.Outline) {
                outline.setRoundRect(0, 0, v.width, v.height, r)
            }
        }
        view.clipToOutline = true
    }

    protected fun tintSeekBar(seekBar: android.widget.SeekBar, activeColor: Int, trackColor: Int) {
        val active = android.content.res.ColorStateList.valueOf(activeColor)
        val track = android.content.res.ColorStateList.valueOf(trackColor)
        seekBar.progressTintList = active
        seekBar.thumbTintList = active
        seekBar.progressBackgroundTintList = track
    }

    protected fun createCircularAvatar(sizeDp: Int): Triple<android.widget.FrameLayout, ImageView, TextView> {
        val sizePx = dp(sizeDp)
        val container = android.widget.FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(sizePx, sizePx)
        }
        roundCorners(container, sizeDp / 2f)
        val fallback = TextView(this).apply {
            textSize = (sizeDp * 0.42f).coerceIn(11f, 16f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            layoutParams = android.widget.FrameLayout.LayoutParams(sizePx, sizePx)
        }
        val img = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            layoutParams = android.widget.FrameLayout.LayoutParams(sizePx, sizePx)
        }
        container.addView(fallback)
        container.addView(img)
        return Triple(container, img, fallback)
    }

    protected fun bindCircularAvatar(
        img: ImageView,
        fallback: TextView,
        avatarUrl: String,
        authorName: String,
        fallbackBgColor: Int
    ) {
        fallback.text = authorName.trim().removePrefix("@").firstOrNull()?.uppercaseChar()?.toString() ?: "Y"
        fallback.setBackgroundColor(fallbackBgColor)
        if (avatarUrl.isNotBlank()) {
            img.visibility = View.VISIBLE
            com.mesflit.lyra.data.ImageLoader.loadInto(img, avatarUrl)
        } else {
            img.tag = null
            img.setImageDrawable(null)
            img.visibility = View.GONE
        }
    }

    protected fun makeIconButton(
        iconRes: Int,
        contentDesc: String,
        tintColor: Int,
        bgColor: Int = Color.TRANSPARENT,
        borderColor: Int = Color.TRANSPARENT,
        sizeDp: Int = 44,
        padDp: Int = 10,
        onClick: () -> Unit
    ): ImageButton {
        val size = dp(sizeDp)
        return ImageButton(this).apply {
            layoutParams = LinearLayout.LayoutParams(size, size)
            setImageResource(iconRes)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(padDp), dp(padDp), dp(padDp), dp(padDp))
            setColorFilter(tintColor, PorterDuff.Mode.SRC_IN)
            background = UiDrawables.clickableCard(
                bgColor = bgColor,
                borderColor = borderColor,
                rippleColor = palette.ripple,
                radiusPx = dpF(12f),
                strokePx = if (borderColor == Color.TRANSPARENT) 0 else dp(1)
            )
            contentDescription = contentDesc
            isFocusable = true
            setOnClickListener { onClick() }
        }
    }

    protected fun makeSectionLabel(text: String): TextView = TextView(this).apply {
        this.text = text.uppercase()
        textSize = 11.5f
        letterSpacing = 0.08f
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        setTextColor(palette.textSecondary)
        setPadding(dp(4), dp(20), dp(4), dp(8))
    }

    protected fun makeSimpleTopBar(titleText: String, onBack: () -> Unit): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(8), dp(16), dp(8))
            setBackgroundColor(palette.bg)
            addView(
                makeIconButton(
                    iconRes = R.drawable.ic_back,
                    contentDesc = getString(R.string.cd_back),
                    tintColor = palette.textPrimary,
                    onClick = onBack
                )
            )
            addView(TextView(this@BaseActivity).apply {
                text = titleText
                textSize = 19f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(palette.textPrimary)
                setPadding(dp(8), 0, 0, 0)
            })
        }
    }
}
