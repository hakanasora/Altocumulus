package altocumulus.battery.stats

import altocumulus.battery.stats.utils.powerMilliwatts

import android.annotation.SuppressLint
import android.app.Service
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import altocumulus.battery.stats.objects.BatteryStatsProvider
import altocumulus.battery.stats.objects.BatteryStatsRecorder
import altocumulus.battery.stats.objects.CpuStatsProvider
import java.util.Timer
import java.util.TimerTask

class FloatMonitorService : Service() {
    companion object {
        private const val MAX_PACKAGE_NAME_LENGTH = 36
        private const val PACKAGE_NAME_HEAD_LENGTH = 18
        private const val PACKAGE_NAME_TAIL_LENGTH = 15

        private var serviceCreated = false
        fun isServiceCreated(): Boolean {
            return serviceCreated
        }
    }

    private var floatWindow: TextView? = null
    private var timer: Timer? = null

    override fun onBind(intent: Intent?): IBinder? {
        return null
    }

    override fun onCreate() {
        super.onCreate()
        serviceCreated = true
        BatteryStatsProvider.init(applicationContext)
        BatteryStatsRecorder.init(applicationContext)
        createFloatWindow()
        startTimer()
    }

    override fun onDestroy() {
        stopTimer()
        destroyFloatWindow()
        serviceCreated = false
        super.onDestroy()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        return START_REDELIVER_INTENT
    }

    @SuppressLint("SetTextI18n")
    @Suppress("deprecation")
    private fun createFloatWindow() {
        if (floatWindow != null) {
            return
        }
        val view = TextView(this).apply {
            setBackgroundColor(0x88000000.toInt())
            val paddingPx = (applicationContext.resources.displayMetrics.density * 5 + 0.5f).toInt()
            setPadding(paddingPx, paddingPx, paddingPx, paddingPx)
            text = ""
            setTextColor(0xFFFFFFFF.toInt())
            textSize = 9f
            typeface = ResourcesCompat.getFont(applicationContext, R.font.jetbrainsmono)
        }

        val windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        val layoutParams = WindowManager.LayoutParams().apply {
            type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                WindowManager.LayoutParams.TYPE_SYSTEM_ALERT
            }
            flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE +
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            format = PixelFormat.RGBA_8888
            width = LinearLayout.LayoutParams.WRAP_CONTENT
            height = LinearLayout.LayoutParams.WRAP_CONTENT
            gravity = Gravity.TOP or Gravity.END
            alpha = 0.6f
        }
        windowManager.addView(view, layoutParams)
        floatWindow = view
    }

    private fun destroyFloatWindow() {
        val view = floatWindow ?: return
        floatWindow = null
        val windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        runCatching { windowManager.removeViewImmediate(view) }
    }

    @SuppressLint("DefaultLocale")
    private fun updateMonitorText() {
        val batteryCapacity = BatteryStatsProvider.getBatteryCapacity(applicationContext)
        val batteryTemperature = BatteryStatsProvider.getBatteryTemperature(applicationContext)
        val batteryCurrent = BatteryStatsProvider.getBatteryCurrent(applicationContext)
        val batteryPower = powerMilliwatts(
            BatteryStatsProvider.getBatteryVoltage(applicationContext), batteryCurrent
        )
        val preciseCurrent = BatteryStatsProvider.isPreciseCurrent()
        val cpuFreqs = CpuStatsProvider.getCpuFreqs()
        val cpuGovernor = CpuStatsProvider.getCpuGovernor()
        val foregroundPkgName = BatteryStatsRecorder.getLatestRecord()?.packageName.orEmpty()

        val batteryPowerText = when {
            batteryPower == null -> "—"
            preciseCurrent -> "$batteryPower mW"
            else -> String.format("%.2f W", batteryPower / 1000.0)
        }

        val batteryCurrentText = when {
            batteryCurrent == null -> "—"
            preciseCurrent -> "$batteryCurrent mA"
            else -> String.format("%.2f A", batteryCurrent / 1000.0)
        }

        var monitorText = ""
        monitorText += "#App ${formatPackageName(foregroundPkgName)} \n"
        monitorText += "#Battery ${batteryCapacity} % ${batteryTemperature} °C \n"
        monitorText += "#Power ${batteryPowerText} \n"
        monitorText += "#Current ${batteryCurrentText} \n"
        for (cpuCore in 0 until cpuFreqs.size) {
            val cpuFreqMHz = cpuFreqs[cpuCore] / 1000
            monitorText += "#CPU${cpuCore}    ${cpuFreqMHz} MHz \n"
        }
        monitorText += "#Governor ${cpuGovernor}"
        val handler = Handler(Looper.getMainLooper())
        handler.post {
            if (floatWindow == null) {
                return@post
            }
            floatWindow!!.text = monitorText
        }
    }

    private fun formatPackageName(packageName: String): String {
        if (packageName.isBlank()) {
            return "-"
        }
        if (packageName.length <= MAX_PACKAGE_NAME_LENGTH) {
            return packageName
        }
        return packageName.take(PACKAGE_NAME_HEAD_LENGTH) +
                "..." +
                packageName.takeLast(PACKAGE_NAME_TAIL_LENGTH)
    }

    private fun startTimer() {
        if (timer != null) {
            return
        }
        timer = Timer()
        timer!!.schedule(object : TimerTask() {
            override fun run() {
                updateMonitorText()
            }
        }, 0, 1000)
    }

    private fun stopTimer() {
        if (timer == null) {
            return
        }
        timer!!.cancel()
        timer = null
    }
}
