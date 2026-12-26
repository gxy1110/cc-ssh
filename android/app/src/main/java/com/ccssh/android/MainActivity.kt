package com.ccssh.android

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.ccssh.android.core.CcSshCoreService
import com.ccssh.android.core.CoreClient
import com.ccssh.android.core.CoreRuntime
import com.ccssh.android.core.KeepAliveHelper
import com.ccssh.android.data.AppPreferencesCodec
import com.ccssh.android.data.AppSettings
import com.ccssh.android.data.CoreMode
import com.ccssh.android.data.appPrefsStore
import com.ccssh.android.ui.VaultLockScreen
import dev.daji.designkit.core.theme.DkTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

class MainActivity : ComponentActivity() {
    private fun mcpEndpoint(settings: AppSettings, client: CoreClient): String {
        if (settings.coreMode == CoreMode.Local && settings.lanMcpEnabled &&
            CoreRuntime.activeListenAddr()?.endsWith(":2280") == true
        ) {
            val cm = getSystemService(android.net.ConnectivityManager::class.java)
            val address = cm.getLinkProperties(cm.activeNetwork)?.linkAddresses
                ?.map { it.address }?.firstOrNull { it is java.net.Inet4Address && it.isSiteLocalAddress }
            if (address != null) return "http://" + address.hostAddress + ":2280/mcp"
        }
        return client.baseUrl + "/mcp"
    }

    private var activeClient: CoreClient? = null
    private var pendingBackupPassword: String = ""
    private val openTerminalSignal = MutableStateFlow(0)
    private val importRefreshSignal = MutableStateFlow(0)
    private val permissionRefreshSignal = MutableStateFlow(0)

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        permissionRefreshSignal.value += 1
        if (granted) {
            Toast.makeText(this, "已开启后台保活通知权限", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "未授予通知权限，后台实况与保活通知可能不可见", Toast.LENGTH_LONG).show()
        }
    }

    private val exportBackupLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        val client = activeClient ?: return@registerForActivityResult
        val pwd = pendingBackupPassword
        pendingBackupPassword = ""
        if (uri == null || pwd.isEmpty()) return@registerForActivityResult
        lifecycleScope.launch {
            runCatching {
                val bundle = client.exportBackup(pwd)
                withContext(Dispatchers.IO) {
                    contentResolver.openOutputStream(uri)?.use { it.write(bundle.toByteArray(Charsets.UTF_8)) }
                }
                Toast.makeText(this@MainActivity, "加密备份已导出", Toast.LENGTH_SHORT).show()
            }.onFailure {
                Toast.makeText(this@MainActivity, "导出失败: ${it.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private val importBackupLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        val client = activeClient ?: return@registerForActivityResult
        val pwd = pendingBackupPassword
        pendingBackupPassword = ""
        if (uri == null || pwd.isEmpty()) return@registerForActivityResult
        lifecycleScope.launch {
            runCatching {
                val raw = withContext(Dispatchers.IO) {
                    contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                } ?: error("无法读取备份文件")
                val (hCount, sCount) = client.importBackup(raw, pwd, "merge")
                importRefreshSignal.value += 1
                Toast.makeText(this@MainActivity, "恢复成功：$hCount 台主机，$sCount 条片段", Toast.LENGTH_LONG).show()
            }.onFailure {
                Toast.makeText(this@MainActivity, "导入失败: ${it.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(CcSshCoreService.EXTRA_OPEN_TERMINAL, false)) {
            openTerminalSignal.value += 1
        }
    }

    override fun onResume() {
        super.onResume()
        permissionRefreshSignal.value += 1
    }

    fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !KeepAliveHelper.hasNotificationPermission(this)) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            KeepAliveHelper.openPromotedOrNotificationSettings(this)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (intent?.getBooleanExtra(CcSshCoreService.EXTRA_OPEN_TERMINAL, false) == true) {
            openTerminalSignal.value += 1
        }

        val settingsFlow = appPrefsStore.data
            .catch { cause ->
                if (cause !is IOException) throw cause
                emit(emptyPreferences())
            }
            .map(AppPreferencesCodec::read)

        setContent {
            val settings by settingsFlow.collectAsStateWithLifecycle(initialValue = null)
            val current = settings ?: return@setContent
            val openTerminalTick by openTerminalSignal.collectAsStateWithLifecycle()
            val importRefreshTick by importRefreshSignal.collectAsStateWithLifecycle()
            val permissionRefreshTick by permissionRefreshSignal.collectAsStateWithLifecycle()

            val updateSettings: ((AppSettings) -> AppSettings) -> Unit = { transform ->
                lifecycleScope.launch {
                    appPrefsStore.edit { p -> AppPreferencesCodec.write(p, transform(AppPreferencesCodec.read(p))) }
                }
            }
            var retry by remember { mutableIntStateOf(0) }
            key(current.coreMode, current.lanMcpEnabled, current.remoteUrl, retry) {
                var ready by remember { mutableStateOf<CoreClient?>(null) }
                var error by remember { mutableStateOf<String?>(null) }
                LaunchedEffect(Unit) {
                    activeClient = null
                    try {
                        val acquired = CoreRuntime.acquire(
                            appContext = applicationContext,
                            mode = current.coreMode,
                            lanMcpEnabled = current.lanMcpEnabled,
                            remoteUrl = current.remoteUrl,
                            versionName = BuildConfig.VERSION_NAME,
                            forceRestart = retry > 0,
                        )
                        if (acquired.lanPortFallback) {
                            Toast.makeText(
                                this@MainActivity,
                                "2280 端口被占用，局域网 MCP 已回退为仅本机访问",
                                Toast.LENGTH_LONG,
                            ).show()
                        }
                        activeClient = acquired.client
                        ready = acquired.client
                    } catch (e: Exception) {
                        error = e.message ?: "无法打开 SSH 主机库"
                    }
                }
                val client = ready
                if (client == null) {
                    DkTheme(uiMode = current.style, config = current.themeConfig(isSystemInDarkTheme())) {
                        if (error == null) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        } else VaultLockScreen(
                            status = null,
                            errorMessage = error,
                            settings = current,
                            onChangeSettings = updateSettings,
                            onUnlock = { _, _, _, _ -> },
                            onRetryConnect = { retry++ },
                        )
                    }
                } else CcSshApp(
                    settings = current,
                    client = client,
                    mcpUrl = mcpEndpoint(current, client),
                    openTerminalSignal = openTerminalTick,
                    importRefreshSignal = importRefreshTick,
                    permissionRefreshSignal = permissionRefreshTick,
                    onRequestNotificationPermission = ::requestNotificationPermission,
                    onChangeSettings = updateSettings,
                    onExportBackup = { pwd ->
                        pendingBackupPassword = pwd
                        exportBackupLauncher.launch("cc-ssh-backup.ccssh")
                    },
                    onImportBackup = { pwd ->
                        pendingBackupPassword = pwd
                        importBackupLauncher.launch(arrayOf("application/json", "application/octet-stream", "*/*"))
                    },
                    onShowMessage = { msg ->
                        Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
                    },
                )
            }
        }
    }
}
