package altocumulus.battery.stats

import android.content.res.Resources
import android.os.BatteryManager
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.appcompat.content.res.AppCompatResources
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import altocumulus.battery.stats.objects.BatteryStatsProvider
import altocumulus.battery.stats.ui.theme.cumulusColor
import altocumulus.battery.stats.ui.theme.setCumulusContent
import altocumulus.battery.stats.widgets.CumulusScrollablePage
import altocumulus.battery.stats.widgets.GoToButton
import altocumulus.battery.stats.widgets.Switch
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class CurrentAdjustActivity : ComponentActivity() {
    private var statsJob: Job? = null
    private var batteryCurrent by mutableIntStateOf(0)
    private var batteryStatus by mutableIntStateOf(BatteryManager.BATTERY_STATUS_UNKNOWN)
    private var currentReverse by mutableStateOf(false)
    private var currentUnitUA by mutableStateOf(false)
    private var dualBattery by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        BatteryStatsProvider.setCurrentAdjusted(true)
        setCumulusContent {
            CumulusScrollablePage(
                title = "电流调整",
                onBack = { finish() }
            ) {
                BatteryCurrentBar()
                CurrentReverseSwitch()
                CurrentUnitUASwitch()
                DualBatterySwitch()
                AutoAdjustButton()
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
        statsJob = lifecycleScope.launch {
            while (isActive) {
                updateBatteryStats()
                delay(1_000)
            }
        }
    }

    override fun onStop() {
        statsJob?.cancel()
        statsJob = null
        super.onStop()
    }

    @Composable
    private fun BatteryCurrentBar() {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .height(120.dp)
                .background(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surface
                ),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "$batteryCurrent ${if (currentUnitUA) "mA" else "µA"}",
                fontSize = 32.sp,
                fontWeight = FontWeight.Bold,
                color = cumulusColor().blue
            )

            var tipText = "请确保电流值为负且大小正确"
            if (batteryStatus == BatteryManager.BATTERY_STATUS_CHARGING) {
                tipText = "请确保电流值为正且大小正确"
            }
            Text(
                modifier = Modifier.padding(top = 5.dp),
                text = tipText,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.secondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }

    @Composable
    fun CurrentReverseSwitch() {
        Switch(
            modifier = Modifier
                .padding(top = 20.dp)
                .height(50.dp)
                .fillMaxWidth()
                .background(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surface
                ),
            icon = AppCompatResources.getDrawable(
                applicationContext,
                R.drawable.current
            ),
            text = "电流反转",
            state = currentReverse
        ) { state ->
            BatteryStatsProvider.setCurrentReverse(state)
            updateBatteryStats()
        }
    }

    @Composable
    fun CurrentUnitUASwitch() {
        Switch(
            modifier = Modifier
                .padding(top = 5.dp)
                .height(50.dp)
                .fillMaxWidth()
                .background(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surface
                ),
            icon = AppCompatResources.getDrawable(applicationContext, R.drawable.swap),
            text = "µA–mA 单位切换",
            state = currentUnitUA
        ) { state ->
            BatteryStatsProvider.setCurrentUnitUA(state)
            updateBatteryStats()
        }
    }

    @Composable
    fun DualBatterySwitch() {
        Switch(
            modifier = Modifier
                .padding(top = 5.dp)
                .height(50.dp)
                .fillMaxWidth()
                .background(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surface
                ),
            icon = AppCompatResources.getDrawable(
                applicationContext,
                R.drawable.device
            ),
            text = "双电芯设备",
            state = dualBattery
        ) { state ->
            BatteryStatsProvider.setDualBattery(state)
            updateBatteryStats()
        }
    }

    @Composable
    fun AutoAdjustButton() {
        GoToButton(
            modifier = Modifier
                .padding(top = 20.dp)
                .height(50.dp)
                .fillMaxWidth()
                .background(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surface
                ),
            icon = AppCompatResources.getDrawable(applicationContext, R.drawable.auto_done),
            text = "自动调整"
        ) {
            autoAdjustCurrent()
        }
    }

    private fun autoAdjustCurrent() {
        if ((batteryStatus != BatteryManager.BATTERY_STATUS_CHARGING && batteryCurrent > 0) ||
            (batteryStatus == BatteryManager.BATTERY_STATUS_CHARGING && batteryCurrent < 0)
        ) {
            BatteryStatsProvider.setCurrentReverse(!BatteryStatsProvider.isCurrentReverse())
        }
        if (batteryCurrent > 100000 || batteryCurrent < -100000) {
            BatteryStatsProvider.setCurrentUnitUA(true)
        } else if (batteryCurrent == 0) {
            BatteryStatsProvider.setCurrentUnitUA(false)
        }
        updateBatteryStats()
        Toast.makeText(applicationContext, "自动调整完毕", Toast.LENGTH_LONG).show()
    }

    private fun updateBatteryStats() {
        val convertFromMicroamps = BatteryStatsProvider.isCurrentUnitUA()
        batteryCurrent = BatteryStatsProvider.getBatteryCurrent(applicationContext, convertFromMicroamps)
        currentUnitUA = convertFromMicroamps
        batteryStatus = BatteryStatsProvider.getBatteryStatus(applicationContext)
        currentReverse = BatteryStatsProvider.isCurrentReverse()
        dualBattery = BatteryStatsProvider.isDualBattery()
    }
}