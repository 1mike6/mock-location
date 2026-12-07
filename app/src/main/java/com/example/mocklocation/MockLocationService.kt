package com.example.mocklocation

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Criteria
import android.location.Location
import android.location.LocationManager
import android.location.provider.ProviderProperties
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import java.util.Locale
import kotlin.random.Random

/**
 * 极简模拟定位前台服务。
 *
 * 切到微信等其他 App 时，依靠带常驻通知栏的 ForegroundService 保持进程存活，
 * 并通过独立 HandlerThread 持续向 LocationManager 的测试提供器写入最新时间戳的虚拟位置，
 * 避免真实 GPS 或基站定位把虚拟坐标覆盖掉。
 */
class MockLocationService : Service() {

    private lateinit var locationManager: LocationManager
    private var workerThread: HandlerThread? = null
    private var workerHandler: Handler? = null

    private val enabledProviders = mutableListOf<String>()
    private var targetLat: Double = 0.0
    private var targetLng: Double = 0.0
    private var intervalMs: Long = DEFAULT_INTERVAL_MS
    private var pushCount: Long = 0L
    private var isMocking: Boolean = false

    private val pushRunnable = object : Runnable {
        override fun run() {
            if (!isMocking) return
            val success = pushMockLocationOnce()
            if (success) {
                workerHandler?.postDelayed(this, intervalMs)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopMockingAndSelf()
                return START_NOT_STICKY
            }

            ACTION_START -> {
                val lat = intent.getDoubleExtra(EXTRA_LATITUDE, Double.NaN)
                val lng = intent.getDoubleExtra(EXTRA_LONGITUDE, Double.NaN)
                val interval = intent.getLongExtra(EXTRA_INTERVAL_MS, DEFAULT_INTERVAL_MS)
                    .coerceIn(MIN_INTERVAL_MS, MAX_INTERVAL_MS)

                if (lat.isNaN() || lng.isNaN()) {
                    reportError("坐标无效，请重新输入经纬度", needsMockApp = false)
                    stopSelf()
                    return START_NOT_STICKY
                }

                startMocking(lat, lng, interval)
                return START_REDELIVER_INTENT
            }

            else -> {
                stopSelf()
                return START_NOT_STICKY
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        teardownMocking(updateState = true)
        super.onDestroy()
    }

    private fun startMocking(lat: Double, lng: Double, interval: Long) {
        // 先立刻挂起前台服务通知，满足 Android 8+ 的 5 秒限制
        val notification = buildNotification(lat, lng)
        try {
            val serviceType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            } else {
                0
            }
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, serviceType)
        } catch (e: SecurityException) {
            reportError("缺少定位权限，无法启动前台定位服务", needsMockApp = false)
            stopSelf()
            return
        }

        // 若此前已在运行，先清理旧定时器和提供器
        teardownMocking(updateState = false)

        targetLat = lat
        targetLng = lng
        intervalMs = interval
        pushCount = 0L

        val providersToTry = buildList {
            add(LocationManager.GPS_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(LocationManager.FUSED_PROVIDER)
            }
        }

        var encounteredSecurityException = false
        for (provider in providersToTry) {
            try {
                registerTestProvider(provider)
                enabledProviders.add(provider)
            } catch (e: SecurityException) {
                encounteredSecurityException = true
            } catch (_: IllegalArgumentException) {
                // 个别 ROM 不允许为特定 provider 添加测试提供器，跳过即可
            } catch (_: Exception) {
                // 忽略单个辅助提供器的兼容性异常
            }
        }

        if (enabledProviders.isEmpty()) {
            val message = if (encounteredSecurityException) {
                "尚未授予模拟位置权限：请前往系统「开发者选项 → 选择模拟位置信息应用」并选择本应用。"
            } else {
                "无法注册测试定位提供器，请检查系统定位开关与开发者选项设置。"
            }
            reportError(message, needsMockApp = encounteredSecurityException)
            stopMockingAndSelf()
            return
        }

        isMocking = true
        MockLocationState.update {
            MockLocationState.Snapshot(
                isRunning = true,
                latitude = targetLat,
                longitude = targetLng,
                pushCount = 0L,
                activeProviders = enabledProviders.toList(),
                errorMessage = null,
                needsMockAppSelection = false
            )
        }

        val thread = HandlerThread("MockLocationWorker").apply { start() }
        workerThread = thread
        workerHandler = Handler(thread.looper).also { it.post(pushRunnable) }
    }

    private fun registerTestProvider(provider: String) {
        // 先尝试移除可能残留的同名测试提供器
        runCatching { locationManager.removeTestProvider(provider) }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val properties = ProviderProperties.Builder()
                .setHasNetworkRequirement(false)
                .setHasSatelliteRequirement(false)
                .setHasCellRequirement(false)
                .setHasMonetaryCost(false)
                .setHasAltitudeSupport(true)
                .setHasSpeedSupport(true)
                .setHasBearingSupport(true)
                .setPowerUsage(ProviderProperties.POWER_USAGE_LOW)
                .setAccuracy(ProviderProperties.ACCURACY_FINE)
                .build()
            locationManager.addTestProvider(provider, properties)
        } else {
            @Suppress("DEPRECATION")
            locationManager.addTestProvider(
                provider,
                false,
                false,
                false,
                false,
                true,
                true,
                true,
                Criteria.POWER_LOW,
                Criteria.ACCURACY_FINE
            )
        }
        locationManager.setTestProviderEnabled(provider, true)
    }

    private fun pushMockLocationOnce(): Boolean {
        // 增加极微小的自然抖动（约 ±0.2 米），防止部分应用过滤完全静止的重复坐标
        val jitterLat = (Random.nextDouble() - 0.5) * 0.000004
        val jitterLng = (Random.nextDouble() - 0.5) * 0.000004
        val nowMillis = System.currentTimeMillis()
        val elapsedNanos = SystemClock.elapsedRealtimeNanos()

        var anySucceeded = false
        var hitSecurityError = false

        for (provider in enabledProviders) {
            val mockLocation = Location(provider).apply {
                latitude = targetLat + jitterLat
                longitude = targetLng + jitterLng
                altitude = 30.0
                accuracy = 3.0f
                speed = 0.0f
                bearing = 0.0f
                time = nowMillis
                elapsedRealtimeNanos = elapsedNanos
                bearingAccuracyDegrees = 0.1f
                verticalAccuracyMeters = 1.0f
                speedAccuracyMetersPerSecond = 0.01f
                extras = Bundle().apply {
                    putInt("satellites", 12)
                }
            }

            try {
                locationManager.setTestProviderLocation(provider, mockLocation)
                anySucceeded = true
            } catch (e: SecurityException) {
                hitSecurityError = true
            } catch (_: Exception) {
                // 跳过单次异常
            }
        }

        if (!anySucceeded && hitSecurityError) {
            reportError(
                "模拟位置权限已失效：请重新在「开发者选项 → 选择模拟位置信息应用」中选中本应用。",
                needsMockApp = true
            )
            stopMockingAndSelf()
            return false
        }

        if (anySucceeded) {
            pushCount += 1
            MockLocationState.update { current ->
                current.copy(
                    isRunning = true,
                    latitude = targetLat,
                    longitude = targetLng,
                    pushCount = pushCount,
                    activeProviders = enabledProviders.toList(),
                    errorMessage = null,
                    needsMockAppSelection = false
                )
            }
        }
        return true
    }

    private fun stopMockingAndSelf() {
        teardownMocking(updateState = true)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun teardownMocking(updateState: Boolean) {
        isMocking = false
        workerHandler?.removeCallbacksAndMessages(null)
        workerHandler = null
        workerThread?.quitSafely()
        workerThread = null

        for (provider in enabledProviders) {
            runCatching { locationManager.setTestProviderEnabled(provider, false) }
            runCatching { locationManager.removeTestProvider(provider) }
        }
        enabledProviders.clear()

        if (updateState) {
            MockLocationState.update { current ->
                current.copy(
                    isRunning = false,
                    activeProviders = emptyList()
                )
            }
        }
    }

    private fun reportError(message: String, needsMockApp: Boolean) {
        MockLocationState.update { current ->
            current.copy(
                isRunning = false,
                activeProviders = emptyList(),
                errorMessage = message,
                needsMockAppSelection = needsMockApp
            )
        }
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notification_channel_desc)
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(lat: Double, lng: Double): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openAppPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, MockLocationService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val coordText = String.format(Locale.US, "WGS-84: %.6f, %.6f", lat, lng)

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_mock_location)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(coordText)
            .setSubText(getString(R.string.notification_subtext))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openAppPendingIntent)
            .addAction(
                R.drawable.ic_stop_circle,
                getString(R.string.action_stop_mock),
                stopPendingIntent
            )
            .build()
    }

    companion object {
        const val ACTION_START = "com.example.mocklocation.action.START"
        const val ACTION_STOP = "com.example.mocklocation.action.STOP"

        const val EXTRA_LATITUDE = "extra_latitude"
        const val EXTRA_LONGITUDE = "extra_longitude"
        const val EXTRA_INTERVAL_MS = "extra_interval_ms"

        private const val CHANNEL_ID = "mock_location_foreground_channel"
        private const val NOTIFICATION_ID = 1001
        private const val DEFAULT_INTERVAL_MS = 1000L
        private const val MIN_INTERVAL_MS = 500L
        private const val MAX_INTERVAL_MS = 5000L

        fun buildStartIntent(
            context: Context,
            latitude: Double,
            longitude: Double,
            intervalMs: Long = DEFAULT_INTERVAL_MS
        ): Intent {
            return Intent(context, MockLocationService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_LATITUDE, latitude)
                putExtra(EXTRA_LONGITUDE, longitude)
                putExtra(EXTRA_INTERVAL_MS, intervalMs)
            }
        }

        fun buildStopIntent(context: Context): Intent {
            return Intent(context, MockLocationService::class.java).apply {
                action = ACTION_STOP
            }
        }
    }
}
