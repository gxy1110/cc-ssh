package com.ccssh.android.data

import android.content.Context
import android.os.Build
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dev.daji.designkit.core.theme.DkColorMode
import dev.daji.designkit.core.theme.DkPaletteStyle
import dev.daji.designkit.core.theme.DkThemeConfig
import dev.daji.designkit.core.theme.DkUiMode

val Context.appPrefsStore by preferencesDataStore(name = "cc_ssh_prefs")

enum class BrightnessMode { Light, Dark, System }
enum class CoreMode { Local, Remote }

private const val DEFAULT_MATERIAL_SEED = 0xFF2196F3.toInt()
val REFRESH_INTERVAL_OPTIONS = listOf(1, 2, 3, 5, 10)

data class AppSettings(
    val style: DkUiMode = DkUiMode.Miuix,
    val brightness: BrightnessMode = BrightnessMode.Light,
    val wallpaper: Boolean = false,
    val seedColor: Int = 0,
    val paletteStyle: DkPaletteStyle = DkPaletteStyle.TonalSpot,
    val glass: Boolean = true,
    val pureBlack: Boolean = false,
    val coreMode: CoreMode = CoreMode.Local,
    val lanMcpEnabled: Boolean = false,
    val remoteUrl: String = "",
    val gateways: Set<String> = emptySet(),
    val favorites: Set<String> = emptySet(),
    val recent: List<String> = emptyList(),
    val rememberDevice: Boolean = true,
    val lastUsername: String = "admin",
    val refreshIntervalSec: Int = 3,
    val alwaysKeepAlive: Boolean = false,
    val keepAliveWakeLock: Boolean = false,
    val sftpShowHidden: Boolean = true,
    val sftpSortBy: String = "name",
) {
    fun hostKey(id: String) = (if (coreMode == CoreMode.Local) "local" else remoteUrl) + "#" + id

    fun isDark(systemDark: Boolean): Boolean = when (brightness) {
        BrightnessMode.Light -> false
        BrightnessMode.Dark -> true
        BrightnessMode.System -> systemDark
    }

    fun themeConfig(systemDark: Boolean): DkThemeConfig {
        val dark = isDark(systemDark)
        val useWallpaper = wallpaper && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        val colorMode = when {
            useWallpaper -> if (dark) DkColorMode.MONET_DARK else DkColorMode.MONET_LIGHT
            dark -> DkColorMode.DARK
            else -> DkColorMode.LIGHT
        }
        val effectiveSeed = when {
            useWallpaper -> 0
            seedColor != 0 -> seedColor
            style == DkUiMode.Material -> DEFAULT_MATERIAL_SEED
            else -> 0
        }
        return DkThemeConfig(
            colorMode = colorMode,
            keyColor = effectiveSeed,
            paletteStyle = paletteStyle,
            pureBlack = pureBlack,
            reducedMotion = false,
        )
    }
}

object AppPreferencesCodec {
    private val KEY_STYLE = stringPreferencesKey("ui_style")
    private val KEY_BRIGHTNESS = stringPreferencesKey("brightness")
    private val KEY_WALLPAPER = booleanPreferencesKey("wallpaper_monet")
    private val KEY_SEED = intPreferencesKey("seed_color_v2")
    private val KEY_PALETTE = stringPreferencesKey("palette_style")
    private val KEY_GLASS = booleanPreferencesKey("glass")
    private val KEY_PURE_BLACK = booleanPreferencesKey("pure_black")
    private val KEY_CORE_MODE = stringPreferencesKey("core_mode")
    private val KEY_LAN_MCP = booleanPreferencesKey("lan_mcp")
    private val KEY_REMOTE_URL = stringPreferencesKey("remote_url")
    private val KEY_LAST_USER = stringPreferencesKey("last_username")
    private val KEY_REFRESH_SEC = intPreferencesKey("refresh_interval_sec")
    private val KEY_ALWAYS_KEEP_ALIVE = booleanPreferencesKey("always_keep_alive")
    private val KEY_KEEP_ALIVE_WAKELOCK = booleanPreferencesKey("keep_alive_wakelock")
    private val KEY_SFTP_HIDDEN = booleanPreferencesKey("sftp_show_hidden")
    private val KEY_SFTP_SORT = stringPreferencesKey("sftp_sort_by")

    private val GATEWAYS = stringSetPreferencesKey("gateways")
    private val FAVORITES = stringSetPreferencesKey("favorites")
    private val RECENT = stringPreferencesKey("recent")
    private val REMEMBER = booleanPreferencesKey("remember_device")

    fun read(p: Preferences): AppSettings = AppSettings(
        style = runCatching { DkUiMode.valueOf(p[KEY_STYLE] ?: DkUiMode.Miuix.name) }.getOrDefault(DkUiMode.Miuix),
        brightness = runCatching { BrightnessMode.valueOf(p[KEY_BRIGHTNESS] ?: BrightnessMode.Light.name) }.getOrDefault(BrightnessMode.Light),
        wallpaper = p[KEY_WALLPAPER] ?: false,
        seedColor = p[KEY_SEED] ?: 0,
        paletteStyle = runCatching { DkPaletteStyle.valueOf(p[KEY_PALETTE] ?: DkPaletteStyle.TonalSpot.name) }.getOrDefault(DkPaletteStyle.TonalSpot),
        glass = p[KEY_GLASS] ?: true,
        pureBlack = p[KEY_PURE_BLACK] ?: false,
        coreMode = runCatching { CoreMode.valueOf(p[KEY_CORE_MODE] ?: CoreMode.Local.name) }.getOrDefault(CoreMode.Local),
        lanMcpEnabled = p[KEY_LAN_MCP] ?: false,
        remoteUrl = p[KEY_REMOTE_URL].orEmpty(),
        gateways = p[GATEWAYS].orEmpty(),
        favorites = p[FAVORITES].orEmpty(),
        recent = p[RECENT].orEmpty().lines().filter { it.isNotBlank() },
        rememberDevice = p[REMEMBER] ?: true,
        lastUsername = p[KEY_LAST_USER]?.ifBlank { "admin" } ?: "admin",
        refreshIntervalSec = (p[KEY_REFRESH_SEC] ?: 3).coerceIn(1, 10),
        alwaysKeepAlive = p[KEY_ALWAYS_KEEP_ALIVE] ?: false,
        keepAliveWakeLock = p[KEY_KEEP_ALIVE_WAKELOCK] ?: false,
        sftpShowHidden = p[KEY_SFTP_HIDDEN] ?: true,
        sftpSortBy = p[KEY_SFTP_SORT]?.takeIf { it in setOf("name", "size", "time") } ?: "name",
    )

    fun write(p: MutablePreferences, s: AppSettings) {
        p[KEY_STYLE] = s.style.name
        p[KEY_BRIGHTNESS] = s.brightness.name
        p[KEY_WALLPAPER] = s.wallpaper
        p[KEY_SEED] = s.seedColor
        p[KEY_PALETTE] = s.paletteStyle.name
        p[KEY_GLASS] = s.glass
        p[KEY_PURE_BLACK] = s.pureBlack
        p[KEY_CORE_MODE] = s.coreMode.name
        p[KEY_LAN_MCP] = s.lanMcpEnabled
        p[KEY_REMOTE_URL] = s.remoteUrl
        p[GATEWAYS] = s.gateways
        p[FAVORITES] = s.favorites
        p[RECENT] = s.recent.joinToString("\n")
        p[REMEMBER] = s.rememberDevice
        p[KEY_LAST_USER] = s.lastUsername
        p[KEY_REFRESH_SEC] = s.refreshIntervalSec.coerceIn(1, 10)
        p[KEY_ALWAYS_KEEP_ALIVE] = s.alwaysKeepAlive
        p[KEY_KEEP_ALIVE_WAKELOCK] = s.keepAliveWakeLock
        p[KEY_SFTP_HIDDEN] = s.sftpShowHidden
        p[KEY_SFTP_SORT] = s.sftpSortBy
    }
}
