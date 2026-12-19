package dev.localmind.data.device

import android.app.ActivityManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager
import android.os.StatFs

data class MemorySnapshot(
    val totalMb: Long,
    val availableMb: Long,
    val lowMemory: Boolean,
    val thresholdMb: Long,
) {
    val usedMb: Long get() = totalMb - availableMb
}

data class BatterySnapshot(
    val percent: Int,
    val temperatureC: Float,
    val charging: Boolean,
)

data class StorageSnapshot(val freeBytes: Long, val totalBytes: Long) {
    val freeGb: Double get() = freeBytes / 1024.0 / 1024.0 / 1024.0
    val totalGb: Double get() = totalBytes / 1024.0 / 1024.0 / 1024.0
}

/**
 * Reads the numbers the header and the Models screen show. All of this is
 * cheap and non-blocking, so the UI can poll it every few seconds without
 * waking the model.
 */
class DeviceProbe(private val context: Context) {

    private val activityManager =
        context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    private val powerManager =
        context.getSystemService(Context.POWER_SERVICE) as PowerManager

    fun memory(): MemorySnapshot {
        val info = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(info)
        return MemorySnapshot(
            totalMb = info.totalMem / (1024 * 1024),
            availableMb = info.availMem / (1024 * 1024),
            lowMemory = info.lowMemory,
            thresholdMb = info.threshold / (1024 * 1024),
        )
    }

    fun battery(): BatterySnapshot {
        val intent: Intent? = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val tempTenths = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val percent = if (level >= 0 && scale > 0) level * 100 / scale else -1
        return BatterySnapshot(
            percent = percent,
            temperatureC = tempTenths / 10f,
            charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL,
        )
    }

    fun storage(): StorageSnapshot {
        val stat = StatFs(context.filesDir.absolutePath)
        return StorageSnapshot(stat.availableBytes, stat.totalBytes)
    }

    /** Thermal status: 0 none, 1 light, 2 moderate, 3 severe, 4 critical, 5 emergency, 6 shutdown. */
    fun thermalStatus(): Int = runCatching { powerManager.currentThermalStatus }.getOrDefault(0)

    fun isPowerSaverOn(): Boolean = powerManager.isPowerSaveMode

    /**
     * True only when a network can actually carry traffic.
     *
     * `hasCapability(INTERNET)` alone is true on a captive-portal Wi-Fi with no
     * route, which is exactly the case a 1.2 GB download should refuse before it
     * starts rather than time out on.
     */
    fun networkAvailable(): Boolean = runCatching {
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val capabilities = manager.getNetworkCapabilities(manager.activeNetwork) ?: return false
        capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }.getOrDefault(false)

    /** Android's own low-RAM flag (ActivityManager.isLowRamDevice). */
    fun isLowRamDevice(): Boolean = runCatching { activityManager.isLowRamDevice }.getOrDefault(false)

    /** Largest heap the VM will hand out; a hard ceiling on Java-side buffers. */
    fun memoryClassMb(): Int = activityManager.memoryClass

    /** Physical RAM tier, ignoring virtual/memory-fusion extensions. */
    fun ramTierGb(): Int = (memory().totalMb / 1024).toInt()

    /** True when the device is under enough pressure to suggest Lite mode. */
    fun shouldSuggestLiteMode(): Boolean = memory().availableMb < 700 || isLowRamDevice()
}
