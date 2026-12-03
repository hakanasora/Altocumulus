const int batteryStatusCharging = 2;
const int batteryStatusDischarging = 3;
const int batteryStatusNotCharging = 4;
const int batteryStatusFull = 5;

String formatDuration(int seconds) {
  if (seconds >= 60) {
    final buffer = StringBuffer();
    final days = seconds ~/ (3600 * 24);
    if (days > 0) {
      buffer.write('$days天');
    }
    final hours = (seconds ~/ 3600) % 24;
    if (hours > 0) {
      buffer.write('$hours小时');
    }
    final minutes = (seconds ~/ 60) % 60;
    if (minutes > 0) {
      buffer.write('$minutes分钟');
    }
    return buffer.toString();
  }
  return '小于1分钟';
}

String formatPower(int? powerMw, {required bool preciseCurrent}) {
  if (powerMw == null) return '—';
  if (preciseCurrent) {
    return '$powerMw mW';
  }
  return '${(powerMw / 1000.0).toStringAsFixed(2)} W';
}

String formatCurrent(int? currentValue, {required bool preciseCurrent}) {
  if (currentValue == null) return '—';
  if (preciseCurrent) {
    return '$currentValue mA';
  }
  return '${(currentValue / 1000.0).toStringAsFixed(2)} A';
}

String batteryStatusLabel(int status) => switch (status) {
  batteryStatusFull => '已充满电',
  batteryStatusCharging => '充电中',
  batteryStatusDischarging => '放电中',
  batteryStatusNotCharging => '未在充电',
  _ => '未知状态',
};

bool isChargingBatteryStatus(int status) =>
    status == batteryStatusCharging || status == batteryStatusFull;

String appUsagePercentText(
  int? appAveragePower,
  int appDuration,
  int? screenOnAveragePower,
  int screenOnDuration,
  int screenOnUsedPercentage,
) {
  if (appAveragePower == null || screenOnAveragePower == null) {
    return '暂无有效数据';
  }
  final denominator = screenOnAveragePower.toDouble() * screenOnDuration;
  if (denominator <= 0) {
    return '暂无有效数据';
  }
  final used =
      appAveragePower.toDouble() *
      appDuration /
      denominator *
      screenOnUsedPercentage;
  if (used < 1) {
    return '<1%';
  }
  return '${used.toInt()}%';
}
