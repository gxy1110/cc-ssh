package com.ccssh.android.data

import android.content.Context
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dev.daji.designkit.core.theme.DkColorMode
import dev.daji.designkit.core.theme.DkPaletteStyle
import dev.daji.designkit.core.theme.DkThemeConfig
import dev.daji.designkit.core.theme.DkUiMode

val Context.appPrefsStore by preferencesDataStore(name = "cc_ssh_prefs")

enum class BrightnessMode { Light, Dark, System }
enum class CoreMode { Local, Remote }

data class AppSettings(
    val style: DkUiMode = DkUiMode.Miuix,
    val brightness: BrightnessMode = BrightnessMode.Light,
    val glass: Boolean = true,
    val pureBlack: Boolean = false,
    val seedColor: Int = 0xFF0EA5E9.toInt(),
    val coreMode: CoreMode = CoreMode.Local,
    val lanMcpEnabled: Boolean = false,
    val remoteUrl: String = "http://192.168.31.62:2280",
) {
    fun isDark(systemDark: Boolean): Boolean = when (brightness) {
        BrightnessMode.Light -> false
        BrightnessMode.Dark -> true
        BrightnessMode.System -> systemDark
    }

    fun themeConfig(systemDark: Boolean): DkThemeConfig {
        val dark = isDark(systemDark)
        return DkThemeConfig(
            colorMode = if (dark) DkColorMode.DARK else DkColorMode.LIGHT,
            keyColor = seedColor,
            paletteStyle = DkPaletteStyle.TonalSpot,
            pureBlack = pureBlack,
            reducedMotion = false,
        )
    }
}

object AppPreferencesCodec {
    private val KEY_STYLE = stringPreferencesKey("ui_style")
    private val KEY_BRIGHTNESS = stringPreferencesKey("brightness")
    private val KEY_GLASS = booleanPreferencesKey("glass")
    private val KEY_PURE_BLACK = booleanPreferencesKey("pure_black")
    private val KEY_SEED = intPreferencesKey("seed_color")
    private val KEY_CORE_MODE = stringPreferencesKey("core_mode")
    private val KEY_LAN_MCP = booleanPreferencesKey("lan_mcp")
    private val KEY_REMOTE_URL = stringPreferencesKey("remote_url")

    fun read(p: Preferences): AppSettings = AppSettings(
        style = runCatching { DkUiMode.valueOf(p[KEY_STYLE] ?: DkUiMode.Miuix.name) }.getOrDefault(DkUiMode.Miuix),
        brightness = runCatching { BrightnessMode.valueOf(p[KEY_BRIGHTNESS] ?: BrightnessMode.Light.name) }.getOrDefault(BrightnessMode.Light),
        glass = p[KEY_GLASS] ?: true,
        pureBlack = p[KEY_PURE_BLACK] ?: false,
        seedColor = p[KEY_SEED] ?: 0xFF0EA5E9.toInt(),
        coreMode = runCatching { CoreMode.valueOf(p[KEY_CORE_MODE] ?: CoreMode.Local.name) }.getOrDefault(CoreMode.Local),
        lanMcpEnabled = p[KEY_LAN_MCP] ?: false,
        remoteUrl = p[KEY_REMOTE_URL] ?: "http://192.168.31.62:2280",
    )

    fun write(p: MutablePreferences, s: AppSettings) {
        p[KEY_STYLE] = s.style.name
        p[KEY_BRIGHTNESS] = s.brightness.name
        p[KEY_GLASS] = s.glass
        p[KEY_PURE_BLACK] = s.pureBlack
        p[KEY_SEED] = s.seedColor
        p[KEY_CORE_MODE] = s.coreMode.name
        p[KEY_LAN_MCP] = s.lanMcpEnabled
        p[KEY_REMOTE_URL] = s.remoteUrl
    }
}
