import 'dart:async';

import 'package:flutter/widgets.dart';
import 'package:prism_ui/icons/icons.dart';
import 'package:prism_ui/prism_ui.dart';

import '../../app/app_theme.dart';
import '../../bridge/altocumulus_repository.dart';
import '../../ui/formatters.dart';
import '../../ui/icons/app_glyphs.dart';
import '../../ui/widgets/active_polling.dart';
import '../../ui/widgets/app_scaffold.dart';
import '../../ui/widgets/battery_cards.dart';

class CurrentAdjustPage extends StatefulWidget {
  const CurrentAdjustPage({super.key, required this.repository});

  final AltocumulusRepository repository;

  @override
  State<CurrentAdjustPage> createState() => _CurrentAdjustPageState();
}

class _CurrentAdjustPageState extends State<CurrentAdjustPage>
    with
        WidgetsBindingObserver,
        ActivePollingMixin<CurrentAdjustPage>,
        RouteMotionHoldMixin<CurrentAdjustPage> {
  final ValueNotifier<CurrentCalibrationDto?> _calibrationNotifier =
      ValueNotifier(null);
  final ValueNotifier<bool> _busyNotifier = ValueNotifier(false);
  String? _errorMessage;
  int _mutationSeq = 0;

  @override
  Duration get pollInterval => const Duration(seconds: 1);

  @override
  void initState() {
    super.initState();
    unawaited(_refresh(markAdjusted: true));
  }

  @override
  void dispose() {
    _calibrationNotifier.dispose();
    _busyNotifier.dispose();
    super.dispose();
  }

  @override
  void onPollTick() {
    if (_busyNotifier.value) {
      return;
    }
    unawaited(_refresh(markAdjusted: false));
  }

  Future<void> _refresh({required bool markAdjusted}) async {
    final startSeq = _mutationSeq;
    try {
      final result = await widget.repository.getCurrentCalibration(
        markAdjusted: markAdjusted,
      );
      if (!mounted || startSeq != _mutationSeq || _busyNotifier.value) {
        return;
      }
      updateWhenRouteSettled(() {
        if (!mounted || startSeq != _mutationSeq) {
          return;
        }
        _calibrationNotifier.value = result;
        if (_errorMessage != null) {
          setState(() => _errorMessage = null);
        }
      });
    } catch (_) {
      if (!mounted) {
        return;
      }
      if (_calibrationNotifier.value == null) {
        setState(() => _errorMessage = '无法读取电流校准参数，请重试');
      }
    }
  }

  Future<void> _runMutation(
    Future<CurrentCalibrationDto> Function() action,
  ) async {
    _mutationSeq++;
    _busyNotifier.value = true;
    try {
      final updated = await action();
      if (!mounted) {
        return;
      }
      _calibrationNotifier.value = updated;
      if (_errorMessage != null) {
        setState(() => _errorMessage = null);
      }
    } catch (_) {
      if (mounted) {
        setState(() => _errorMessage = '操作失败，请重试');
      }
    } finally {
      if (mounted) {
        _busyNotifier.value = false;
      }
    }
  }

  @override
  Widget build(BuildContext context) {
    final horizontalInset = context.listInsets.margin;
    final topPadding = context.contentTopPadding;
    final bottomPadding = context.bottomInset + 20;

    return AppScaffold(
      title: const Text('电流调整'),
      loading: _busyNotifier,
      body: CustomScrollView(
        slivers: [
          SliverPadding(
            padding: EdgeInsets.fromLTRB(
              horizontalInset,
              topPadding,
              horizontalInset,
              bottomPadding,
            ),
            sliver: SliverList.list(
              children: [
                if (_errorMessage != null) ...[
                  SectionMessageCard(
                    title: _errorMessage!,
                    isWarning: true,
                    glyph: AppGlyphs.warning,
                    actionLabel: '重试',
                    onAction: () => unawaited(_refresh(markAdjusted: true)),
                  ),
                  const SizedBox(height: 12),
                ],
                Card(
                  inert: true,
                  padding: const EdgeInsets.all(18),
                  child: RepaintBoundary(
                    child: ValueListenableBuilder<CurrentCalibrationDto?>(
                      valueListenable: _calibrationNotifier,
                      builder: (context, data, _) =>
                          _CalibrationReadout(data: data),
                    ),
                  ),
                ),
                const SizedBox(height: 12),
                ValueListenableBuilder<CurrentCalibrationDto?>(
                  valueListenable: _calibrationNotifier,
                  builder: (context, data, _) {
                    if (data == null) {
                      return const SizedBox.shrink();
                    }
                    return _CalibrationControls(
                      data: data,
                      onSetReverse: (v) => unawaited(
                        _runMutation(() => widget.repository.setCurrentReverse(v)),
                      ),
                      onSetUnitUA: (v) => unawaited(
                        _runMutation(() => widget.repository.setCurrentUnitUA(v)),
                      ),
                      onSetDualBattery: (v) => unawaited(
                        _runMutation(() => widget.repository.setDualBattery(v)),
                      ),
                      onAutoAdjust: () => unawaited(
                        _runMutation(widget.repository.autoAdjustCurrent),
                      ),
                    );
                  },
                ),
              ],
            ),
          ),
        ],
      ),
    );
  }
}

class _CalibrationReadout extends StatelessWidget {
  const _CalibrationReadout({required this.data});

  final CurrentCalibrationDto? data;

  @override
  Widget build(BuildContext context) {
    final colorScheme = context.colorScheme;
    final current = data;
    if (current == null) {
      return const Text('正在读取实时电流…');
    }
    final charging = isChargingBatteryStatus(current.batteryStatus);
    final unit = current.currentUnitUA ? 'mA' : 'µA';
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Text(
          '当前实测电流',
          style: AppTextStyle.caption1
              .of(context)
              .copyWith(color: colorScheme.onSurfaceVariant),
        ),
        const SizedBox(height: 6),
        Row(
          crossAxisAlignment: CrossAxisAlignment.baseline,
          textBaseline: TextBaseline.alphabetic,
          children: [
            Text(
              '${current.batteryCurrent} $unit',
              style: AppTextStyle.title1
                  .of(context, emphasized: true)
                  .copyWith(
                    color: AppSemanticColors.accentBlue(colorScheme),
                    fontFeatures: const [FontFeature.tabularFigures()],
                  ),
            ),
            const SizedBox(width: 10),
            Text(
              batteryStatusLabel(current.batteryStatus),
              style: AppTextStyle.subheadline
                  .of(context, emphasized: true)
                  .copyWith(
                    color: charging
                        ? AppSemanticColors.cellularGreen(colorScheme)
                        : colorScheme.onSurfaceVariant,
                  ),
            ),
          ],
        ),
        const SizedBox(height: 8),
        Text(
          '理想情况下：充电时电流应为正值（约 +300 ~ +10000 mA），放电时应为负值。',
          style: AppTextStyle.caption1
              .of(context)
              .copyWith(color: colorScheme.onSurfaceVariant),
        ),
      ],
    );
  }
}

class _CalibrationControls extends StatelessWidget {
  const _CalibrationControls({
    required this.data,
    required this.onSetReverse,
    required this.onSetUnitUA,
    required this.onSetDualBattery,
    required this.onAutoAdjust,
  });

  final CurrentCalibrationDto data;
  final ValueChanged<bool> onSetReverse;
  final ValueChanged<bool> onSetUnitUA;
  final ValueChanged<bool> onSetDualBattery;
  final VoidCallback onAutoAdjust;

  @override
  Widget build(BuildContext context) {
    final colorScheme = context.colorScheme;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Card(
          inert: true,
          padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 10),
          child: Column(
            children: [
              ListRow(
                padding: EdgeInsets.zero,
                leading: GlyphIcon(
                  AppGlyphs.reverse,
                  size: 20,
                  color: AppSemanticColors.accentBlue(colorScheme),
                ),
                title: const Text('电流符号反转'),
                subtitle: const Text('当充电显示负值或放电显示正值时开启'),
                trailing: Switch(
                  value: data.currentReverse,
                  semanticLabel: '电流符号反转',
                  onChanged: onSetReverse,
                ),
              ),
              const SizedBox(height: 10),
              ListRow(
                padding: EdgeInsets.zero,
                leading: GlyphIcon(
                  AppGlyphs.swap,
                  size: 20,
                  color: AppSemanticColors.accentBlue(colorScheme),
                ),
                title: const Text('系统以微安 (uA) 上报'),
                subtitle: const Text('当读数放大 1000 倍（数万以上）时开启'),
                trailing: Switch(
                  value: data.currentUnitUA,
                  semanticLabel: '系统以微安上报',
                  onChanged: onSetUnitUA,
                ),
              ),
              const SizedBox(height: 10),
              ListRow(
                padding: EdgeInsets.zero,
                leading: GlyphIcon(
                  AppGlyphs.dualCell,
                  size: 20,
                  color: AppSemanticColors.accentBlue(colorScheme),
                ),
                title: const Text('双电芯串联电池'),
                subtitle: const Text('电压与功率计算按 2× 串联电芯换算'),
                trailing: Switch(
                  value: data.dualBattery,
                  semanticLabel: '双电芯串联电池',
                  onChanged: onSetDualBattery,
                ),
              ),
            ],
          ),
        ),
        const SizedBox(height: 14),
        FilledButton(
          onPressed: onAutoAdjust,
          child: const Text('自动校准电流参数'),
        ),
      ],
    );
  }
}
