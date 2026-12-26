package com.ccssh.android.core

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.ccssh.android.MainActivity
import com.ccssh.android.R
import com.ccssh.android.data.CoreMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import mobile.Engine
import mobile.Mobile
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.File
import java.security.MessageDigest

data class CoreConfigKey(
    val mode: CoreMode,
    val lanMcpEnabled: Boolean,
    val remoteUrl: String,
)

data class CoreAcquireResult(
    val client: CoreClient,
    val lanPortFallback: Boolean,
)

/**
 * Process-scoped holder for the embedded Go SSH engine and active HTTP client.
 * Decoupled from MainActivity so backgrounding or Activity recreation NEVER drops SSH sessions.
 */
object CoreRuntime {
    private val mutex = Mutex()
    private var currentKey: CoreConfigKey? = null
    @Volatile private var localEngine: Engine? = null
    @Volatile private var currentClient: CoreClient? = null

    private val _serviceRunning = MutableStateFlow(false)
    val serviceRunning = _serviceRunning.asStateFlow()

    private val _events = MutableSharedFlow<RuntimeEvent>(extraBufferCapacity = 8)
    val events = _events.asSharedFlow()

    sealed interface RuntimeEvent {
        data object DisconnectAllRequested : RuntimeEvent
        data object StopKeepAliveRequested : RuntimeEvent
    }

    internal fun setServiceRunning(running: Boolean) {
        _serviceRunning.value = running
    }

    internal fun emitEvent(event: RuntimeEvent) {
        _events.tryEmit(event)
    }

    fun activeListenAddr(): String? = localEngine?.listenAddr()

    fun activeClient(): CoreClient? = currentClient

    suspend fun acquire(
        appContext: Context,
        mode: CoreMode,
        lanMcpEnabled: Boolean,
        remoteUrl: String,
        versionName: String,
        forceRestart: Boolean = false,
    ): CoreAcquireResult = withContext(Dispatchers.IO) {
        val ctx = appContext.applicationContext
        val key = CoreConfigKey(mode, lanMcpEnabled, remoteUrl.trim())
        mutex.withLock {
            val cached = currentClient
            if (!forceRestart && cached != null && currentKey == key) {
                val fallback = mode == CoreMode.Local && lanMcpEnabled && localEngine?.listenAddr()?.endsWith(":2280") != true
                return@withLock CoreAcquireResult(cached, fallback)
            }

            try {
                localEngine?.stop()
            } catch (_: Exception) {
                // ignore stop errors
            }
            localEngine = null
            currentClient = null
            currentKey = null

            var lanPortFallback = false
            val client = if (mode == CoreMode.Local) {
                val dir = File(ctx.filesDir, "vault_data").apply { mkdirs() }
                val listen = if (lanMcpEnabled) "0.0.0.0:2280" else "127.0.0.1:2280"
                val engine = Mobile.start(dir.absolutePath, listen, versionName, AndroidKeyStoreBridge(dir))
                localEngine = engine
                lanPortFallback = lanMcpEnabled && !engine.listenAddr().endsWith(":2280")
                CoreClient(engine.baseUrl(), engine.takeDeviceCookie())
            } else {
                val url = key.remoteUrl.toHttpUrl()
                require(
                    url.username.isBlank() && url.password.isBlank() && url.encodedPath == "/" &&
                        url.query == null && url.fragment == null,
                ) { "请输入网关根地址" }
                val id = MessageDigest.getInstance("SHA-256").digest(url.toString().toByteArray())
                    .joinToString("") { "%02x".format(it) }
                val store = AndroidKeyStoreBridge(File(ctx.filesDir, "sessions/$id"))
                val cookie = runCatching { String(store.readKey()) }.getOrDefault("")
                CoreClient(url.toString(), cookie, store)
            }

            currentClient = client
            currentKey = key
            CoreAcquireResult(client, lanPortFallback)
        }
    }
}

object KeepAliveHelper {
    fun hasNotificationPermission(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        val pm = context.getSystemService(PowerManager::class.java) ?: return true
        return pm.isIgnoringBatteryOptimizations(context.packageName)
    }

    fun supportsPromotedNotifications(): Boolean = Build.VERSION.SDK_INT >= 36

    fun canPostPromotedNotifications(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < 36) return false
        val nm = context.getSystemService(NotificationManager::class.java) ?: return false
        return runCatching { nm.canPostPromotedNotifications() }.getOrDefault(false)
    }

    @SuppressLint("BatteryLife")
    fun requestIgnoreBatteryOptimizations(context: Context) {
        val pkgUri = Uri.parse("package:${context.packageName}")
        val direct = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkgUri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val started = runCatching { context.startActivity(direct); true }.getOrDefault(false)
        if (!started) {
            runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    },
                )
            }
        }
    }

    fun openPromotedOrNotificationSettings(context: Context) {
        if (Build.VERSION.SDK_INT >= 36) {
            val promo = Intent("android.settings.APP_NOTIFICATION_PROMOTION_SETTINGS").apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (runCatching { context.startActivity(promo); true }.getOrDefault(false)) return
        }
        val notif = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (!runCatching { context.startActivity(notif); true }.getOrDefault(false)) {
            openAppDetails(context)
        }
    }

    fun openAppDetails(context: Context) {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                },
            )
        }
    }
}

/**
 * Foreground Service keeping SSH connections & local MCP gateway alive in the background.
 * Supports Android 16 Live Updates / ColorOS Fluid Cloud (流体云) promoted ongoing capsules
 * as well as optional WakeLock/WifiLock.
 */
class CcSshCoreService : Service() {
    companion object {
        private const val CHANNEL_ID = "cc_ssh_keepalive_v2"
        private const val NOTIF_ID = 2280

        private const val ACTION_SYNC = "com.ccssh.android.action.SYNC"
        private const val ACTION_DISCONNECT_ALL = "com.ccssh.android.action.DISCONNECT_ALL"
        private const val ACTION_STOP_KEEPALIVE = "com.ccssh.android.action.STOP_KEEPALIVE"

        private const val EXTRA_SESSION_COUNT = "session_count"
        private const val EXTRA_HOST_SUMMARY = "host_summary"
        private const val EXTRA_LAN_MCP = "lan_mcp"
        private const val EXTRA_PERMANENT = "permanent"
        private const val EXTRA_WAKELOCK = "wakelock"
        private const val EXTRA_LOCAL_MODE = "local_mode"

        const val EXTRA_OPEN_TERMINAL = "open_terminal"

        fun sync(
            context: Context,
            sessionCount: Int,
            hostSummary: String,
            lanMcp: Boolean,
            permanent: Boolean,
            wakeLock: Boolean,
            localMode: Boolean,
        ) {
            val shouldRun = sessionCount > 0 || (localMode && lanMcp) || permanent
            val appCtx = context.applicationContext
            if (!shouldRun) {
                if (CoreRuntime.serviceRunning.value) {
                    runCatching { appCtx.stopService(Intent(appCtx, CcSshCoreService::class.java)) }
                }
                return
            }
            val intent = Intent(appCtx, CcSshCoreService::class.java).apply {
                action = ACTION_SYNC
                putExtra(EXTRA_SESSION_COUNT, sessionCount)
                putExtra(EXTRA_HOST_SUMMARY, hostSummary)
                putExtra(EXTRA_LAN_MCP, lanMcp)
                putExtra(EXTRA_PERMANENT, permanent)
                putExtra(EXTRA_WAKELOCK, wakeLock)
                putExtra(EXTRA_LOCAL_MODE, localMode)
            }
            runCatching {
                ContextCompat.startForegroundService(appCtx, intent)
            }
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var lastSessionCount = 0
    private var lastHostSummary = ""
    private var lastLanMcp = false
    private var lastPermanent = false
    private var lastWakeLock = false
    private var lastLocalMode = true

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_DISCONNECT_ALL -> {
                serviceScope.launch {
                    val client = CoreRuntime.activeClient()
                    if (client != null) {
                        runCatching {
                            val list = client.listSessions()
                            list.filter { !it.closed }.forEach { s ->
                                runCatching { client.closeSession(s.id) }
                            }
                        }
                    }
                    CoreRuntime.emitEvent(CoreRuntime.RuntimeEvent.DisconnectAllRequested)
                    lastSessionCount = 0
                    lastHostSummary = ""
                    if (lastPermanent || (lastLocalMode && lastLanMcp)) {
                        startOrUpdateForeground()
                    } else {
                        stopForegroundCompat()
                        stopSelf()
                    }
                }
                return START_NOT_STICKY
            }

            ACTION_STOP_KEEPALIVE -> {
                CoreRuntime.emitEvent(CoreRuntime.RuntimeEvent.StopKeepAliveRequested)
                lastPermanent = false
                if (lastSessionCount > 0 || (lastLocalMode && lastLanMcp)) {
                    startOrUpdateForeground()
                } else {
                    stopForegroundCompat()
                    stopSelf()
                }
                return START_NOT_STICKY
            }

            else -> {
                if (intent != null && intent.action == ACTION_SYNC) {
                    lastSessionCount = intent.getIntExtra(EXTRA_SESSION_COUNT, 0)
                    lastHostSummary = intent.getStringExtra(EXTRA_HOST_SUMMARY).orEmpty()
                    lastLanMcp = intent.getBooleanExtra(EXTRA_LAN_MCP, false)
                    lastPermanent = intent.getBooleanExtra(EXTRA_PERMANENT, false)
                    lastWakeLock = intent.getBooleanExtra(EXTRA_WAKELOCK, false)
                    lastLocalMode = intent.getBooleanExtra(EXTRA_LOCAL_MODE, true)
                }
                val shouldRun = lastSessionCount > 0 || (lastLocalMode && lastLanMcp) || lastPermanent
                if (!shouldRun) {
                    stopForegroundCompat()
                    stopSelf()
                    return START_NOT_STICKY
                }
                startOrUpdateForeground()
                syncPowerLocks(lastWakeLock)
                return START_STICKY
            }
        }
    }

    override fun onDestroy() {
        releasePowerLocks()
        CoreRuntime.setServiceRunning(false)
        super.onDestroy()
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        // IMPORTANCE_DEFAULT with silent sound/vibration satisfies Android 16 Promoted Ongoing / Fluid Cloud
        // requirements without making any chime or vibration.
        val ch = NotificationChannel(CHANNEL_ID, "SSH 后台保活与实况状态", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "保持 SSH 会话与本地 MCP 服务在后台不断开（支持 Android 16 实况/流体云胶囊）"
            setSound(null, null)
            enableVibration(false)
            enableLights(false)
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        nm.createNotificationChannel(ch)
    }

    private fun startOrUpdateForeground() {
        val notification = buildNotification()
        CoreRuntime.setServiceRunning(true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    private fun stopForegroundCompat() {
        releasePowerLocks()
        CoreRuntime.setServiceRunning(false)
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    @SuppressLint("WakelockTimeout")
    private fun syncPowerLocks(enable: Boolean) {
        if (!enable) {
            releasePowerLocks()
            return
        }
        if (wakeLock?.isHeld != true) {
            runCatching {
                val pm = getSystemService(PowerManager::class.java)
                wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ccssh:keepalive")?.apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }
        }
        if (wifiLock?.isHeld != true) {
            runCatching {
                val wm = applicationContext.getSystemService(WifiManager::class.java)
                @Suppress("DEPRECATION")
                val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                } else {
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF
                }
                wifiLock = wm?.createWifiLock(mode, "ccssh:wifilock")?.apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }
        }
    }

    private fun releasePowerLocks() {
        runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
        wakeLock = null
        runCatching { if (wifiLock?.isHeld == true) wifiLock?.release() }
        wifiLock = null
    }

    private fun buildNotification(): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_TERMINAL, lastSessionCount > 0)
        }
        val contentPi = PendingIntent.getActivity(
            this,
            100,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val disconnectPi = PendingIntent.getService(
            this,
            101,
            Intent(this, CcSshCoreService::class.java).apply { action = ACTION_DISCONNECT_ALL },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopKeepAlivePi = PendingIntent.getService(
            this,
            102,
            Intent(this, CcSshCoreService::class.java).apply { action = ACTION_STOP_KEEPALIVE },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val title = when {
            lastSessionCount > 0 -> "SSH 运行中 · $lastSessionCount 个活跃会话"
            lastLocalMode && lastLanMcp -> "cc-ssh 局域网 MCP 网关运行中"
            else -> "cc-ssh 后台保活运行中"
        }
        val body = buildString {
            if (lastHostSummary.isNotBlank()) {
                append(lastHostSummary)
            } else {
                append(if (lastLocalMode) "本机引擎待命" else "远程网关保活中")
            }
            if (lastLocalMode && lastLanMcp) append(" · 局域网 MCP")
            if (lastWakeLock) append(" · 防休眠锁")
        }
        val capsuleText = when {
            lastSessionCount > 0 -> "${lastSessionCount}会话"
            lastLocalMode && lastLanMcp -> "MCP"
            else -> "SSH保活"
        }

        if (Build.VERSION.SDK_INT >= 36) {
            val builder = Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_cc_ssh)
                .setContentTitle(title)
                .setContentText(body)
                .setContentIntent(contentPi)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setCategory(Notification.CATEGORY_SERVICE)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setRequestPromotedOngoing(true)
                .setShortCriticalText(capsuleText)

            if (lastSessionCount > 0) {
                builder.addAction(Notification.Action.Builder(null as android.graphics.drawable.Icon?, "返回终端", contentPi).build())
                builder.addAction(Notification.Action.Builder(null as android.graphics.drawable.Icon?, "全部断开", disconnectPi).build())
            } else if (lastPermanent) {
                builder.addAction(Notification.Action.Builder(null as android.graphics.drawable.Icon?, "停止保活", stopKeepAlivePi).build())
            }
            return builder.build()
        }

        val compat = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_cc_ssh)
            .setContentTitle(title)
            .setContentText(body)
            .setContentIntent(contentPi)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)

        if (lastSessionCount > 0) {
            compat.addAction(0, "返回终端", contentPi)
            compat.addAction(0, "全部断开", disconnectPi)
        } else if (lastPermanent) {
            compat.addAction(0, "停止保活", stopKeepAlivePi)
        }
        return compat.build()
    }
}
