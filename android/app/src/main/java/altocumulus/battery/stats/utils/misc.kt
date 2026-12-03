package altocumulus.battery.stats.utils

import android.content.Context
import android.os.Build
import android.provider.Settings
import java.util.TimeZone

fun GetTimeStamp(): Long = System.currentTimeMillis() / 1000

internal fun legacyWallClockEncoding(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P

internal fun legacyClock(utcSeconds: Long): Long =
    if (legacyWallClockEncoding()) utcSeconds + TimeZone.getDefault().getOffset(utcSeconds * 1000) / 1000
    else utcSeconds

internal fun currentBootCount(context: Context): Int? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
        Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1).takeIf { it >= 0 }
    } else null

internal data class HistoryRetentionCutoff(val bootCount: Int, val elapsedMs: Long)

internal fun historyRetentionCutoff(
    bootCount: Int,
    elapsedMs: Long,
    olderBootUptimes: Sequence<Pair<Int, Long>> = emptySequence()
): HistoryRetentionCutoff? {
    var remainingMs = HISTORY_WINDOW_SECONDS * 1000 - elapsedMs
    if (remainingMs < 0) return HistoryRetentionCutoff(bootCount, -remainingMs)

    // Recorded uptime provides a lower bound on age across boots even if the wall clock moved.
    for ((olderBoot, uptimeMs) in olderBootUptimes) {
        remainingMs -= uptimeMs
        if (remainingMs < 0) return HistoryRetentionCutoff(olderBoot, -remainingMs)
    }
    return null
}

fun DurationToText(duration: Long): String {
    if (duration >= 60) {
        var text = ""
        val day = duration / 3600 / 24
        if (day > 0) {
            text += "${day}天"
        }
        val hour = (duration / 3600) % 24
        if (hour > 0) {
            text += "${hour}小时"
        }
        val minute = (duration / 60) % 60
        if (minute > 0) {
            text += "${minute}分钟"
        }
        return text
    }
    return "小于1分钟"
}
