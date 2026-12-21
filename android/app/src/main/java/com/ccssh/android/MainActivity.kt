package com.ccssh.android

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.ccssh.android.core.AndroidKeyStoreBridge
import com.ccssh.android.core.CoreClient
import com.ccssh.android.data.AppPreferencesCodec
import com.ccssh.android.data.CoreMode
import com.ccssh.android.data.appPrefsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mobile.Engine
import mobile.Mobile
import java.io.File
import java.io.IOException

class MainActivity : ComponentActivity() {
    private var localEngine: Engine? = null
    private var activeClient: CoreClient? = null
    private var pendingBackupPassword: String = ""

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
                Toast.makeText(this@MainActivity, "恢复成功：$hCount 台主机，$sCount 条片段", Toast.LENGTH_LONG).show()
            }.onFailure {
                Toast.makeText(this@MainActivity, "导入失败: ${it.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val settingsFlow = appPrefsStore.data
            .catch { cause ->
                if (cause !is IOException) throw cause
                emit(emptyPreferences())
            }
            .map(AppPreferencesCodec::read)

        setContent {
            val settings by settingsFlow.collectAsStateWithLifecycle(initialValue = null)
            val current = settings ?: return@setContent

            var baseUrl by remember { mutableStateOf("http://127.0.0.1:2280") }
            var mcpUrl by remember { mutableStateOf("http://127.0.0.1:2280/mcp") }
            var engineError by remember { mutableStateOf<String?>(null) }

            LaunchedEffect(current.coreMode, current.lanMcpEnabled, current.remoteUrl) {
                if (current.coreMode == CoreMode.Local) {
                    val listen = if (current.lanMcpEnabled) "0.0.0.0:2280" else "127.0.0.1:2280"
                    withContext(Dispatchers.IO) {
                        runCatching { localEngine?.stop() }
                        localEngine = null
                        val dataDir = File(filesDir, "vault_data").apply { mkdirs() }
                        val ks = AndroidKeyStoreBridge(dataDir)
                        try {
                            val eng = Mobile.start(dataDir.absolutePath, listen, BuildConfig.VERSION_NAME, ks)
                            localEngine = eng
                            baseUrl = eng.baseUrl()
                            mcpUrl = eng.mcpUrl()
                            engineError = null
                        } catch (e: Exception) {
                            engineError = e.message ?: "嵌入式核心启动失败"
                        }
                    }
                } else {
                    withContext(Dispatchers.IO) {
                        runCatching { localEngine?.stop() }
                        localEngine = null
                    }
                    val trimmed = current.remoteUrl.trim().trimEnd('/')
                    baseUrl = trimmed.ifEmpty { "http://192.168.31.62:2280" }
                    mcpUrl = "$baseUrl/mcp"
                    engineError = null
                }
            }

            val client = remember(baseUrl) {
                CoreClient(baseUrl).also { activeClient = it }
            }

            CcSshApp(
                settings = current,
                client = client,
                mcpUrl = mcpUrl,
                engineError = engineError,
                onChangeSettings = { transform ->
                    lifecycleScope.launch {
                        appPrefsStore.edit { p ->
                            AppPreferencesCodec.write(p, transform(AppPreferencesCodec.read(p)))
                        }
                    }
                },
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

    override fun onDestroy() {
        runCatching { localEngine?.stop() }
        localEngine = null
        super.onDestroy()
    }
}
