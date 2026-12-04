package altocumulus.battery.stats.objects

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.os.BatteryManager
import androidx.core.content.edit
import altocumulus.battery.stats.utils.HistoryFilterSpec
import altocumulus.battery.stats.utils.HistoryFilterTier
import altocumulus.battery.stats.utils.calibratedCurrent
import altocumulus.battery.stats.utils.powerMilliwatts
import altocumulus.battery.stats.utils.voltageMillivolts

internal data class BatteryReading(
    val level: Int,
    val status: Int,
    val temperature: Int,
    val current: Int?,
    val power: Int?
)

object BatteryStatsProvider {
    private var sharedPreferences: SharedPreferences? = null

    fun init(context: Context) {
        if (sharedPreferences == null) {
            sharedPreferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        }
    }

    @SuppressLint("PrivateApi")
    fun getBatteryDesignCapacity(context: Context): Int {
        try {
            val powerProfileClassName = "com.android.internal.os.PowerProfile"
            val mPowerProfile =
                Class.forName(powerProfileClassName).getConstructor(Context::class.java)
                    .newInstance(context)
            val capacity = Class.forName(powerProfileClassName).getMethod("getBatteryCapacity")
                .invoke(mPowerProfile)
            val reflected = (capacity as? Number)?.toInt() ?: 0
            if (reflected in 500..25000) return reflected
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return estimateCapacityFromChargeCounter(context)
    }

    private fun estimateCapacityFromChargeCounter(context: Context): Int {
        return try {
            val batteryManager = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
            val chargeCounterUah = batteryManager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
            val level = getBatteryChangedIntent(context)?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            if (chargeCounterUah <= 0 || level !in 5..100) return 0
            val estimatedMah = (chargeCounterUah / 1000.0 * 100.0 / level).toInt()
            estimatedMah.takeIf { it in 500..25000 } ?: 0
        } catch (_: Exception) {
            0
        }
    }

    internal fun readBattery(context: Context): BatteryReading {
        val intent = getBatteryChangedIntent(context)
        val current = getBatteryCurrent(context)
        val voltage = intent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) ?: 0
        return BatteryReading(
            level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) ?: 0,
            status = intent.batteryStatus(),
            temperature = (intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10,
            current = current,
            power = powerMilliwatts(voltageMillivolts(voltage), current)
        )
    }

    internal fun getBatteryStatus(context: Context): Int = getBatteryChangedIntent(context).batteryStatus()

    private fun Intent?.batteryStatus(): Int =
        this?.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN)
            ?: BatteryManager.BATTERY_STATUS_UNKNOWN

    internal fun getBatteryChangedIntent(context: Context): Intent? = try {
        context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    } catch (e: Exception) {
        e.printStackTrace()
        null
    }

    fun getBatteryCurrent(context: Context, convertFromMicroamps: Boolean = isCurrentUnitUA()): Int? {
        try {
            val batteryManager = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
            return calibratedCurrent(
                batteryManager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW),
                isDualBattery(),
                convertFromMicroamps,
                isCurrentReverse()
            )
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return null
    }

    fun getBatteryHealth(context: Context): Int {
        try {
            val intent = getBatteryChangedIntent(context)
            val batteryHealth = intent?.getIntExtra(
                BatteryManager.EXTRA_HEALTH,
                BatteryManager.BATTERY_HEALTH_UNKNOWN
            )
            if (batteryHealth != null) {
                return batteryHealth
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return BatteryManager.BATTERY_HEALTH_UNKNOWN
    }

    fun getBatteryTechnology(context: Context): String {
        try {
            val intent = getBatteryChangedIntent(context)
            val batteryTechnology = intent?.getStringExtra(BatteryManager.EXTRA_TECHNOLOGY)
            if (batteryTechnology != null) {
                return batteryTechnology
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return "unknown"
    }

    @SuppressLint("InlinedApi")
    fun getBatteryCycleCount(context: Context): Int {
        try {
            val intent = getBatteryChangedIntent(context)
            if (intent != null) {
                return intent.getIntExtra(BatteryManager.EXTRA_CYCLE_COUNT, 0)
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return 0
    }

    private fun getBoolean(key: String, default: Boolean): Boolean =
        sharedPreferences?.getBoolean(key, default) ?: default

    private fun setBoolean(key: String, value: Boolean) {
        sharedPreferences?.edit {
            putBoolean(key, value)
        }
    }

    fun setDualBattery(dualBattery: Boolean) = setBoolean("dualBattery", dualBattery)

    fun setCurrentUnitUA(currentUnitUA: Boolean) = setBoolean("currentUnitUA", currentUnitUA)

    fun setCurrentReverse(currentReverse: Boolean) = setBoolean("currentReverse", currentReverse)

    fun setCurrentAdjusted(currentAdjusted: Boolean) = setBoolean("currentAdjusted", currentAdjusted)

    fun setPreciseCurrent(preciseCurrent: Boolean) = setBoolean("preciseCurrent", preciseCurrent)

    fun setHistoryFilterSpec(spec: HistoryFilterSpec) {
        sharedPreferences?.edit {
            putString("historyFilterTier", spec.tier.storageValue)
            putBoolean("historyHideWirelessCharging", spec.hideWirelessCharging)
        }
    }

    fun isDualBattery(): Boolean = getBoolean("dualBattery", false)

    fun isCurrentUnitUA(): Boolean = getBoolean("currentUnitUA", false)

    fun isCurrentReverse(): Boolean = getBoolean("currentReverse", false)

    fun isCurrentAdjusted(): Boolean = getBoolean("currentAdjusted", false)

    fun isPreciseCurrent(): Boolean = getBoolean("preciseCurrent", true)

    fun getUiLiquidGlassMode(): String =
        sharedPreferences?.getString("uiLiquidGlassMode", null) ?: "ultra"

    fun setUiLiquidGlassMode(mode: String) {
        sharedPreferences?.edit {
            putString("uiLiquidGlassMode", mode)
        }
    }

    fun getUiThemeMode(): String =
        sharedPreferences?.getString("uiThemeMode", null) ?: "system"

    fun setUiThemeMode(mode: String) {
        sharedPreferences?.edit {
            putString("uiThemeMode", mode)
        }
    }

    fun getHistoryFilterSpec(): HistoryFilterSpec {
        val rawTier = sharedPreferences?.getString("historyFilterTier", null)
        val legacyEnabled = getBoolean("historyFilterShortZero", true)
        return HistoryFilterSpec(
            tier = HistoryFilterTier.fromStorage(rawTier, legacyEnabled),
            hideWirelessCharging = getBoolean("historyHideWirelessCharging", false)
        )
    }
}
