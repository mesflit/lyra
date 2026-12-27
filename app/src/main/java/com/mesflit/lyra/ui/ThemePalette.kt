package com.mesflit.lyra.ui

import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import com.mesflit.lyra.prefs.PrefsStore
import java.util.Locale

data class ThemePalette(
    val isDark: Boolean,
    val isAmoled: Boolean,
    val bg: Int,
    val surface: Int,
    val surfaceElevated: Int,
    val border: Int,
    val textPrimary: Int,
    val textSecondary: Int,
    val accentYoutube: Int,
    val accentMusic: Int,
    val accentShield: Int,
    val danger: Int,
    val ripple: Int
) {
    companion object {
        fun resolve(context: Context, mode: String): ThemePalette {
            val systemDark = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
            return when (mode) {
                PrefsStore.THEME_LIGHT -> light()
                PrefsStore.THEME_DARK -> dark()
                PrefsStore.THEME_SYSTEM -> if (systemDark) dark() else light()
                else -> amoled()
            }
        }

        private fun amoled() = ThemePalette(
            isDark = true,
            isAmoled = true,
            bg = Color.parseColor("#000000"),
            surface = Color.parseColor("#0B0D12"),
            surfaceElevated = Color.parseColor("#141822"),
            border = Color.parseColor("#1E2433"),
            textPrimary = Color.parseColor("#F5F7FA"),
            textSecondary = Color.parseColor("#98A4B8"),
            accentYoutube = Color.parseColor("#FF2D55"),
            accentMusic = Color.parseColor("#A855F7"),
            accentShield = Color.parseColor("#34D399"),
            danger = Color.parseColor("#F87171"),
            ripple = Color.parseColor("#33FFFFFF")
        )

        private fun dark() = ThemePalette(
            isDark = true,
            isAmoled = false,
            bg = Color.parseColor("#0D1117"),
            surface = Color.parseColor("#151B24"),
            surfaceElevated = Color.parseColor("#1D2532"),
            border = Color.parseColor("#283244"),
            textPrimary = Color.parseColor("#F3F6FA"),
            textSecondary = Color.parseColor("#9AA7BC"),
            accentYoutube = Color.parseColor("#FF2D55"),
            accentMusic = Color.parseColor("#A855F7"),
            accentShield = Color.parseColor("#34D399"),
            danger = Color.parseColor("#F87171"),
            ripple = Color.parseColor("#2EFFFFFF")
        )

        private fun light() = ThemePalette(
            isDark = false,
            isAmoled = false,
            bg = Color.parseColor("#F7F8FA"),
            surface = Color.parseColor("#FFFFFF"),
            surfaceElevated = Color.parseColor("#EFF2F7"),
            border = Color.parseColor("#DCE2EC"),
            textPrimary = Color.parseColor("#111827"),
            textSecondary = Color.parseColor("#4B5563"),
            accentYoutube = Color.parseColor("#E11D48"),
            accentMusic = Color.parseColor("#7C3AED"),
            accentShield = Color.parseColor("#059669"),
            danger = Color.parseColor("#DC2626"),
            ripple = Color.parseColor("#1F000000")
        )
    }
}

object UiDrawables {
    fun card(
        bgColor: Int,
        borderColor: Int,
        radiusPx: Float,
        strokePx: Int = 1
    ): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        setColor(bgColor)
        cornerRadius = radiusPx
        if (strokePx > 0 && borderColor != Color.TRANSPARENT) {
            setStroke(strokePx, borderColor)
        }
    }

    fun clickableCard(
        bgColor: Int,
        borderColor: Int,
        rippleColor: Int,
        radiusPx: Float,
        strokePx: Int = 1
    ): RippleDrawable {
        val content = card(bgColor, borderColor, radiusPx, strokePx)
        val mask = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(Color.WHITE)
            cornerRadius = radiusPx
        }
        return RippleDrawable(ColorStateList.valueOf(rippleColor), content, mask)
    }
}

object LocaleHelper {
    val supportedLanguages: List<Pair<String, String>> = listOf(
        "system" to "System Default",
        "en" to "English",
        "tr" to "Türkçe",
        "de" to "Deutsch",
        "es" to "Español",
        "fr" to "Français",
        "ru" to "Русский",
        "ar" to "العربية",
        "ja" to "日本語"
    )

    fun wrapContext(base: Context): Context {
        return try {
            val code = PrefsStore(base).languageCode
            if (code == "system" || code.isBlank()) return base
            val locale = Locale(code)
            Locale.setDefault(locale)
            val config = Configuration(base.resources.configuration)
            config.setLocale(locale)
            config.setLayoutDirection(locale)
            base.createConfigurationContext(config)
        } catch (_: Throwable) {
            base
        }
    }
}
