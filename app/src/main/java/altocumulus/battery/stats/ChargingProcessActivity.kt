package altocumulus.battery.stats

import android.content.res.Resources
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import altocumulus.battery.stats.objects.BatteryStatsRecorder
import altocumulus.battery.stats.ui.theme.cumulusColor
import altocumulus.battery.stats.ui.theme.setCumulusContent
import altocumulus.battery.stats.utils.BatteryStatsRecordAnalysis
import altocumulus.battery.stats.utils.ChargingAnalysisReport
import altocumulus.battery.stats.widgets.BatteryHealthBar
import altocumulus.battery.stats.widgets.ChargingBasicInfoBar
import altocumulus.battery.stats.widgets.ChargingPowerTemperatureChart
import altocumulus.battery.stats.widgets.CumulusScrollablePage
import altocumulus.battery.stats.widgets.currentDeviceInfo
import altocumulus.battery.stats.widgets.SingleLineChart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ChargingProcessActivity : ComponentActivity() {
    private var analysisReport: ChargingAnalysisReport by
        mutableStateOf(ChargingAnalysisReport())
    private val chargingStats get() = analysisReport.chargingStats
    private val batteryHealth get() = analysisReport.batteryHealth

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setCumulusContent {
            CumulusScrollablePage(
                title = "充电分析",
                onBack = { finish() }
            ) {
                ChargingBasicInfoBar(chargingStats)
                ChargingCapacityChart()
                ChargingPowerTemperatureChart(chargingStats)
                BatteryHealthBar(batteryHealth, remember { currentDeviceInfo(this@ChargingProcessActivity) })
            }
        }
    }

    override fun getResources(): Resources {
        val resources = super.getResources()
        val configContext = createConfigurationContext(resources.configuration)
        return configContext.resources.apply {
            configuration.fontScale = 1.0f
        }
    }

    override fun onStart() {
        super.onStart()
        updateRecordAnalysis()
    }

    @Composable
    private fun ChargingCapacityChart() {
        Column(
            modifier = Modifier
                .padding(top = 10.dp)
                .fillMaxWidth()
                .height(180.dp)
                .background(
                    color = MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(10.dp)
                ),
            verticalArrangement = Arrangement.Top,
            horizontalAlignment = Alignment.Start
        ) {
            Text(
                modifier = Modifier.padding(start = 20.dp, top = 10.dp),
                text = "电池充电曲线",
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                color = cumulusColor().purple
            )
            SingleLineChart(
                modifier = Modifier
                    .padding(start = 20.dp, end = 20.dp, top = 10.dp)
                    .fillMaxWidth()
                    .height(120.dp),
                dataPointList = chargingStats.percentageDataPoints,
                lineColor = cumulusColor().blue,
                yAxisMaxValue = 100
            )
        }
    }

    private fun updateRecordAnalysis() {
        lifecycleScope.launch {
            analysisReport = withContext(Dispatchers.IO) {
                val records = BatteryStatsRecorder.getLatestChargingSessionRecords()
                val health = BatteryStatsRecorder.getBatteryHealth()
                BatteryStatsRecordAnalysis(records, precomputedHealth = health).analyzeCharging()
            }
        }
    }
}
