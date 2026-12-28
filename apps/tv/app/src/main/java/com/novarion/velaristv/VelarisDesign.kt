package com.novarion.velaristv

import android.content.Context
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Shader
import android.widget.TextView
import org.json.JSONObject

/** Shared 5.0 design data; selection is device-local and never affects Jellyfin credentials. */
object VelarisDesign {
    private var config = JSONObject()
    private var paletteKey = "polar"
    private var accentKey = "auto"
    private var oled = false
    private fun prefs(context: Context) = context.getSharedPreferences("velaris_tv", Context.MODE_PRIVATE)
    fun setCategory(section: String) { /* All categories now follow the selected palette. */ }
    fun darkTextOnAccent(): Boolean = true

    private fun paletteConfig(key: String) = config.optJSONObject("palettes")?.optJSONObject(key)
    val palettes: Map<String, Pair<String, String>>
        get() = listOf("polar", "netflix", "prime", "paramount", "hbo").mapNotNull { key ->
            paletteConfig(key)?.let { key to (it.optString("label") to it.optString("accent")) }
        }.toMap()
    val accents: Map<String, Pair<String, String>>
        get() = listOf("auto", "jade", "citrine", "ruby", "amber", "cobalt", "amethyst").mapNotNull { key ->
            config.optJSONObject("accentOptions")?.optJSONObject(key)?.let {
                key to (it.optString("label") to it.optString("color", paletteConfig(paletteKey)?.optString("accent") ?: "#B9D5E4"))
            }
        }.toMap()
    fun selectedPalette(): String = paletteKey
    fun selectedAccent(context: Context): String = accentKey
    fun isOled(): Boolean = oled
    fun setPalette(context: Context, key: String) {
        if (!palettes.containsKey(key)) return
        paletteKey = key
        accentKey = "auto"
        prefs(context).edit().putString("ui_palette_v5", key).putString("ui_accent_v5", accentKey).apply()
    }
    fun setAccent(context: Context, key: String) {
        if (!accents.containsKey(key)) return
        accentKey = key
        prefs(context).edit().putString("ui_accent_v5", key).apply()
    }
    fun setOled(context: Context, enabled: Boolean) {
        oled = enabled
        prefs(context).edit().putBoolean("ui_oled_v5", enabled).apply()
    }
    fun load(context: Context) {
        config = try { JSONObject(context.assets.open("brand.json").bufferedReader().use { it.readText() }) }
        catch (_: Exception) { JSONObject() }
        paletteKey = prefs(context).getString("ui_palette_v5","polar")?.takeIf { palettes.containsKey(it) } ?: "polar"
        accentKey = prefs(context).getString("ui_accent_v5","auto")?.takeIf { accents.containsKey(it) } ?: "auto"
        oled = prefs(context).getBoolean("ui_oled_v5",false)
    }
    fun paletteColor(palette: String, key: String, fallback: Int): Int =
        try { Color.parseColor(paletteConfig(palette)?.optString(key).orEmpty()) } catch (_: Exception) { fallback }
    fun color(key: String, fallback: Int): Int {
        if (key == "background" && oled) return Color.BLACK
        if (key in setOf("accent", "focus", "accentPressed", "progress") && accentKey != "auto") {
            try { return Color.parseColor(accents[accentKey]?.second.orEmpty()) } catch (_: Exception) {}
        }
        return try {
            val value=paletteConfig(paletteKey)?.optString(key).orEmpty().ifBlank { config.optJSONObject("theme")?.optString(key).orEmpty() }
            Color.parseColor(value)
        } catch (_: Exception) { fallback }
    }
    fun alpha(key: String, opacity: Int): Int = (color(key, 0xFF0B1017.toInt()) and 0x00FFFFFF) or (opacity.coerceIn(0,255) shl 24)
    fun applyWordmark(view: TextView) {
        view.text = "Velaris"
        view.letterSpacing = -0.02f
        view.setTextColor(Color.WHITE)
        val spectrum = config.optJSONArray("brandSpectrum") ?: return
        val colors = IntArray(spectrum.length()) { i -> Color.parseColor(spectrum.getString(i)) }
        if (colors.size < 2) return
        view.paint.shader = LinearGradient(0f,0f,view.paint.measureText("Velaris").coerceAtLeast(1f),0f,
            colors, null, Shader.TileMode.CLAMP)
        view.invalidate()
    }
    fun navigation(key: String, fallback: String): String =
        config.optJSONObject("navigation")?.optString(key, fallback) ?: fallback
    fun homeRow(key: String, fallback: String): String =
        config.optJSONObject("homeRows")?.optString(key, fallback) ?: fallback
    fun themeText(key: String, fallback: String): String =
        config.optJSONObject("theme")?.optString(key, fallback) ?: fallback
    fun defaultServerUrl(): String =
        config.optString("defaultServerUrl","http://192.168.254.74:8097")
    fun maxProfiles(): Int =
        config.optJSONObject("profiles")?.optInt("maxProfiles", 5)?.coerceIn(1, 10) ?: 5
}
