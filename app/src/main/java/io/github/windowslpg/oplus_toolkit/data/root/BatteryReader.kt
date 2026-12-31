package io.github.windowslpg.oplus_toolkit.data.root

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

data class BatteryDetails(
    val level: String = "--",
    val status: String = "--",
    val cycleCount: String = "--",
    val temperature: String = "--",
    val power: String = "--",
    val remainingCapacity: String = "--",
    val fullChargeCapacity: String = "--",
    val designCapacity: String = "--",
    val isRootDataAvailable: Boolean = false
)

object BatteryReader {

    private const val OPLUS_CHG_BATTERY_PATH = "/sys/class/oplus_chg/battery"
    private const val BCC_VOLTAGE_0_INDEX = 6
    private const val BCC_CURRENT_INDEX = 8
    private const val BCC_VOLTAGE_1_INDEX = 11

    suspend fun readBatteryDetails(
        context: Context,
        isRootGranted: Boolean
    ): BatteryDetails = withContext(Dispatchers.IO) {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val batteryManager = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager

        val rawLevel = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val rawScale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val levelText = if (rawLevel >= 0 && rawScale > 0) {
            "${(rawLevel * 100f / rawScale).toInt()}%"
        } else {
            "未知"
        }

        val statusInt = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val statusText = when (statusInt) {
            BatteryManager.BATTERY_STATUS_CHARGING -> "充电中"
            BatteryManager.BATTERY_STATUS_DISCHARGING -> "放电中"
            BatteryManager.BATTERY_STATUS_FULL -> "已充满"
            else -> "未充电"
        }

        val cycleInt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            intent?.getIntExtra(BatteryManager.EXTRA_CYCLE_COUNT, -1) ?: -1
        } else {
            intent?.getIntExtra("android.os.extra.CYCLE_COUNT", -1) ?: -1
        }
        val cycleText = if (cycleInt >= 0) "$cycleInt 次" else "未知 / 不支持"

        val tempInt = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -999) ?: -999
        val tempText = if (tempInt > -999) {
            String.format(Locale.getDefault(), "%.1f °C", tempInt / 10.0)
        } else {
            "未知"
        }

        val fallbackVoltage = intent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) ?: 0
        val fallbackCurrent = batteryManager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
        val fallbackPower = fallbackCurrent * fallbackVoltage / 1_000_000.0

        if (!isRootGranted) {
            return@withContext BatteryDetails(
                level = levelText,
                status = statusText,
                cycleCount = cycleText,
                temperature = tempText,
                power = String.format(Locale.getDefault(), "%.2f W", fallbackPower),
                remainingCapacity = "需 Root 权限",
                fullChargeCapacity = "需 Root 权限",
                designCapacity = "需 Root 权限",
                isRootDataAvailable = false
            )
        }

        val cmd = """
            echo "RM=$(cat $OPLUS_CHG_BATTERY_PATH/battery_rm 2>/dev/null)"
            echo "FCC=$(cat $OPLUS_CHG_BATTERY_PATH/battery_fcc 2>/dev/null)"
            echo "DESIGN=$(cat $OPLUS_CHG_BATTERY_PATH/design_capacity 2>/dev/null)"
            echo "BCC=$(cat $OPLUS_CHG_BATTERY_PATH/bcc_parms 2>/dev/null)"
            echo "AGING=$(cat $OPLUS_CHG_BATTERY_PATH/aging_ffc_data 2>/dev/null)"
        """.trimIndent()

        val output = RootShellExecutor.executeCommand(cmd)
        val map = output.lines().mapNotNull { line ->
            val idx = line.indexOf('=')
            if (idx > 0) line.substring(0, idx).trim() to line.substring(idx + 1).trim() else null
        }.toMap()

        val rmVal = map["RM"].orEmpty()
        val fccVal = map["FCC"].orEmpty()
        val designVal = map["DESIGN"].orEmpty()

        val rmText = if (rmVal.isNotBlank()) "$rmVal mAh" else "未知"
        val fccText = if (fccVal.isNotBlank()) "$fccVal mAh" else "未知"
        val designText = if (designVal.isNotBlank()) "$designVal mAh" else "未知"

        val bccParts = map["BCC"]?.split(",") ?: emptyList()
        val voltage0 = bccParts.getOrNull(BCC_VOLTAGE_0_INDEX)?.trim()?.toIntOrNull() ?: 0
        val voltage1 = bccParts.getOrNull(BCC_VOLTAGE_1_INDEX)?.trim()?.toIntOrNull() ?: 0
        val rootCurrent = bccParts.getOrNull(BCC_CURRENT_INDEX)?.trim()?.toIntOrNull()

        val agingParts = map["AGING"]?.split(",") ?: emptyList()
        val isDualBattery = agingParts.getOrNull(1)?.trim() == "2"

        val powerW = if (voltage0 > 0 && rootCurrent != null) {
            val totalVoltage = if (isDualBattery) voltage0 + voltage1 else voltage0
            totalVoltage * rootCurrent / 1_000_000.0
        } else {
            fallbackPower
        }

        BatteryDetails(
            level = levelText,
            status = statusText,
            cycleCount = cycleText,
            temperature = tempText,
            power = String.format(Locale.getDefault(), "%.2f W", powerW),
            remainingCapacity = rmText,
            fullChargeCapacity = fccText,
            designCapacity = designText,
            isRootDataAvailable = rmVal.isNotBlank() || fccVal.isNotBlank() || designVal.isNotBlank()
        )
    }
}
