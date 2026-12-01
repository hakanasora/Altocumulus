package altocumulus.battery.stats

import android.content.Context
import android.content.res.Configuration
import altocumulus.battery.stats.bridge.AltocumulusBridgePlugin
import altocumulus.battery.stats.bridge.AltocumulusFlutterApi
import altocumulus.battery.stats.bridge.AltocumulusHostApi
import altocumulus.battery.stats.objects.BatteryStatsProvider
import altocumulus.battery.stats.objects.BatteryStatsRecorder
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine

class MainActivity : FlutterActivity() {
    private var bridgePlugin: AltocumulusBridgePlugin? = null

    override fun attachBaseContext(newBase: Context) {
        val config = Configuration(newBase.resources.configuration).apply {
            fontScale = 1.0f
        }
        super.attachBaseContext(newBase.createConfigurationContext(config))
    }

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        BatteryStatsProvider.init(applicationContext)
        BatteryStatsRecorder.init(applicationContext)
        BatteryStatsRecorder.optimize()
        val bridge = AltocumulusBridgePlugin(applicationContext) { this }
        AltocumulusHostApi.setUp(flutterEngine.dartExecutor.binaryMessenger, bridge)
        bridge.attachFlutterApi(AltocumulusFlutterApi(flutterEngine.dartExecutor.binaryMessenger))
        bridgePlugin = bridge
    }

    override fun cleanUpFlutterEngine(flutterEngine: FlutterEngine) {
        AltocumulusHostApi.setUp(flutterEngine.dartExecutor.binaryMessenger, null)
        bridgePlugin?.dispose()
        bridgePlugin = null
        super.cleanUpFlutterEngine(flutterEngine)
    }
}
