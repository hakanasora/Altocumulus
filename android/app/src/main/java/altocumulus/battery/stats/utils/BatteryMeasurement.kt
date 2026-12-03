package altocumulus.battery.stats.utils

internal fun calibratedCurrent(
    rawCurrent: Int,
    dualBattery: Boolean,
    convertFromMicroamps: Boolean,
    reverse: Boolean
): Int? {
    if (rawCurrent == Int.MIN_VALUE) return null
    var current = rawCurrent.toLong()
    if (dualBattery) current *= 2
    if (convertFromMicroamps) current /= 1000
    if (reverse) current = -current
    return current.takeIf { it in -Int.MAX_VALUE.toLong()..Int.MAX_VALUE.toLong() }?.toInt()
}

internal fun voltageMillivolts(rawVoltage: Int): Int =
    if (rawVoltage in 1..999) rawVoltage * 1000 else rawVoltage

internal fun powerMilliwatts(voltageMv: Int, currentMa: Int?): Int? {
    if (voltageMv <= 0 || currentMa == null) return null
    val power = voltageMv.toLong() * currentMa / 1000
    return power.takeIf { it in -Int.MAX_VALUE.toLong()..Int.MAX_VALUE.toLong() }?.toInt()
}
