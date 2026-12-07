package com.example.mocklocation

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.mocklocation.databinding.ActivityMainBinding
import kotlinx.coroutines.launch
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private var pendingStartAfterPermission = false

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        val fineGranted = result[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)
        val coarseGranted = result[Manifest.permission.ACCESS_COARSE_LOCATION] == true ||
            hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION)

        if (pendingStartAfterPermission) {
            pendingStartAfterPermission = false
            if (fineGranted || coarseGranted) {
                startMockServiceFromInputs()
            } else {
                Toast.makeText(
                    this,
                    "需要定位权限才能启动前台定位服务",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        restoreSavedInputs()
        setupListeners()
        observeServiceState()
    }

    private fun restoreSavedInputs() {
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        binding.etLatitude.setText(prefs.getString(KEY_LAT, DEFAULT_LAT))
        binding.etLongitude.setText(prefs.getString(KEY_LNG, DEFAULT_LNG))
        binding.switchGcj02.isChecked = prefs.getBoolean(KEY_USE_GCJ02, true)
    }

    private fun saveInputs(latText: String, lngText: String, useGcj02: Boolean) {
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
            .edit()
            .putString(KEY_LAT, latText)
            .putString(KEY_LNG, lngText)
            .putBoolean(KEY_USE_GCJ02, useGcj02)
            .apply()
    }

    private fun setupListeners() {
        binding.btnToggleMock.setOnClickListener {
            if (MockLocationState.state.value.isRunning) {
                stopMockService()
            } else {
                requestPermissionsAndStart()
            }
        }

        binding.btnFixDevSettings.setOnClickListener { openDeveloperSettings() }
        binding.btnOpenDevSettings.setOnClickListener { openDeveloperSettings() }
    }

    private fun observeServiceState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                MockLocationState.state.collect { snapshot ->
                    renderState(snapshot)
                }
            }
        }
    }

    private fun renderState(snapshot: MockLocationState.Snapshot) {
        val dotColor = ContextCompat.getColor(
            this,
            if (snapshot.isRunning) R.color.status_running_dot else R.color.status_idle_dot
        )
        ViewCompat.setBackgroundTintList(binding.statusDot, ColorStateList.valueOf(dotColor))

        binding.tvStatus.setText(
            if (snapshot.isRunning) R.string.status_running else R.string.status_idle
        )

        if (snapshot.isRunning) {
            val providersText = snapshot.activeProviders.joinToString(" / ")
            binding.tvDetail.visibility = View.VISIBLE
            binding.tvDetail.text = String.format(
                Locale.US,
                "底层注入坐标 (WGS-84)：%.6f, %.6f\n生效通道：%s\n持续推送次数：%d 次（每 200ms 高频刷新）",
                snapshot.latitude,
                snapshot.longitude,
                providersText.ifEmpty { "gps" },
                snapshot.pushCount
            )
        } else {
            binding.tvDetail.visibility = View.GONE
        }

        if (!snapshot.errorMessage.isNullOrBlank()) {
            binding.layoutError.visibility = View.VISIBLE
            binding.tvError.text = snapshot.errorMessage
            binding.btnFixDevSettings.visibility =
                if (snapshot.needsMockAppSelection) View.VISIBLE else View.GONE
        } else {
            binding.layoutError.visibility = View.GONE
        }

        val buttonColor = ContextCompat.getColor(
            this,
            if (snapshot.isRunning) R.color.stop_red else R.color.start_green
        )
        binding.btnToggleMock.backgroundTintList = ColorStateList.valueOf(buttonColor)
        binding.btnToggleMock.setText(
            if (snapshot.isRunning) R.string.action_stop_mock else R.string.action_start_mock
        )

        // 运行期间锁定输入项，避免误改产生困惑
        val editable = !snapshot.isRunning
        binding.etLatitude.isEnabled = editable
        binding.etLongitude.isEnabled = editable
        binding.switchGcj02.isEnabled = editable
    }

    private fun requestPermissionsAndStart() {
        if (parseInputCoordinates() == null) return

        val missing = mutableListOf<String>()
        if (!hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)) {
            missing.add(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        if (!hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION)) {
            missing.add(Manifest.permission.ACCESS_COARSE_LOCATION)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !hasPermission(Manifest.permission.POST_NOTIFICATIONS)
        ) {
            missing.add(Manifest.permission.POST_NOTIFICATIONS)
        }

        if (missing.isEmpty()) {
            startMockServiceFromInputs()
        } else {
            pendingStartAfterPermission = true
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    private fun parseInputCoordinates(): Pair<Double, Double>? {
        val latStr = binding.etLatitude.text?.toString()?.trim().orEmpty()
        val lngStr = binding.etLongitude.text?.toString()?.trim().orEmpty()

        val lat = latStr.toDoubleOrNull()
        val lng = lngStr.toDoubleOrNull()

        binding.tilLatitude.error = null
        binding.tilLongitude.error = null

        var valid = true
        if (lat == null || lat < -90.0 || lat > 90.0) {
            binding.tilLatitude.error = "请输入 -90 到 90 之间的有效纬度"
            valid = false
        }
        if (lng == null || lng < -180.0 || lng > 180.0) {
            binding.tilLongitude.error = "请输入 -180 到 180 之间的有效经度"
            valid = false
        }

        if (!valid || lat == null || lng == null) return null
        saveInputs(latStr, lngStr, binding.switchGcj02.isChecked)
        return lat to lng
    }

    private fun startMockServiceFromInputs() {
        val (inputLat, inputLng) = parseInputCoordinates() ?: return
        MockLocationState.clearError()

        val target = if (binding.switchGcj02.isChecked) {
            CoordinateConverter.gcj02ToWgs84(inputLat, inputLng)
        } else {
            CoordinateConverter.LatLng(inputLat, inputLng)
        }

        val intent = MockLocationService.buildStartIntent(
            context = this,
            latitude = target.latitude,
            longitude = target.longitude
        )
        ContextCompat.startForegroundService(this, intent)
    }

    private fun stopMockService() {
        stopService(Intent(this, MockLocationService::class.java))
    }

    private fun hasPermission(permission: String): Boolean {
        return ContextCompat.checkSelfPermission(this, permission) ==
            PackageManager.PERMISSION_GRANTED
    }

    private fun openDeveloperSettings() {
        try {
            startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(
                this,
                "请先在「设置 → 关于手机」中连续点击版本号 7 次开启开发者选项",
                Toast.LENGTH_LONG
            ).show()
            runCatching { startActivity(Intent(Settings.ACTION_DEVICE_INFO_SETTINGS)) }
        }
    }

    companion object {
        private const val PREFS_NAME = "mock_location_prefs"
        private const val KEY_LAT = "latitude"
        private const val KEY_LNG = "longitude"
        private const val KEY_USE_GCJ02 = "use_gcj02"

        // 默认坐标：北京天安门（GCJ-02）
        private const val DEFAULT_LAT = "39.908823"
        private const val DEFAULT_LNG = "116.397470"
    }
}
