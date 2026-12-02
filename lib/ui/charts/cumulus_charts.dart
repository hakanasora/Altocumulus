import 'dart:math' as math;
import 'dart:ui' as ui;

import 'package:flutter/widgets.dart';
import 'package:prism_ui/prism_ui.dart';

import '../../app/app_theme.dart';
import '../../bridge/altocumulus_repository.dart';

const int _regularTickIntervals = 3;
const int _fixedRangeTickIntervals = 4;
const List<double> _niceStepMultipliers = <double>[
  1.0,
  1.5,
  2.0,
  2.5,
  3.0,
  4.0,
  5.0,
  6.0,
  8.0,
  10.0,
];
const Color _averageLineColor = Color(0xFF666666);
const Color _tickGridColor = Color(0x80AAAAAA);

class SingleLineChart extends StatelessWidget {
  const SingleLineChart({
    super.key,
    required this.points,
    required this.lineColor,
    this.yAxisMaxValue,
    this.height = 140,
  });

  final List<ChartPointDto> points;
  final Color lineColor;
  final int? yAxisMaxValue;
  final double height;

  @override
  Widget build(BuildContext context) {
    final colorScheme = context.colorScheme;
    return RepaintBoundary(
      child: SizedBox(
        height: height,
        width: double.infinity,
        child: CustomPaint(
          painter: _SingleLineChartPainter(
            points: points,
            lineColor: lineColor,
            labelColor: colorScheme.primary,
            yAxisMaxValue: yAxisMaxValue,
          ),
        ),
      ),
    );
  }
}

class MultiLineChart extends StatelessWidget {
  const MultiLineChart({
    super.key,
    required this.series0,
    required this.series1,
    required this.line0Color,
    required this.line1Color,
    required this.line0Title,
    required this.line1Title,
    this.height = 150,
  });

  final List<ChartPointDto> series0;
  final List<ChartPointDto> series1;
  final Color line0Color;
  final Color line1Color;
  final String line0Title;
  final String line1Title;
  final double height;

  @override
  Widget build(BuildContext context) {
    final colorScheme = context.colorScheme;
    return RepaintBoundary(
      child: SizedBox(
        height: height,
        width: double.infinity,
        child: CustomPaint(
          painter: _MultiLineChartPainter(
            series0: series0,
            series1: series1,
            line0Color: line0Color,
            line1Color: line1Color,
            labelColor: colorScheme.primary,
            line0Title: line0Title,
            line1Title: line1Title,
          ),
        ),
      ),
    );
  }
}

class HistoryBatteryChart extends StatelessWidget {
  const HistoryBatteryChart({
    super.key,
    required this.kind,
    required this.chart,
    this.height = 190,
  });

  final SessionKindDto kind;
  final HistoryBatteryChartDto chart;
  final double height;

  @override
  Widget build(BuildContext context) {
    final colorScheme = context.colorScheme;
    final secondary = colorScheme.onSurfaceVariant;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        RepaintBoundary(
          child: SizedBox(
            height: height,
            width: double.infinity,
            child: CustomPaint(
              painter: _HistoryBatteryChartPainter(
                chart: chart,
                kind: kind,
                colorScheme: colorScheme,
              ),
            ),
          ),
        ),
        if (kind == SessionKindDto.discharging && chart.networks.isNotEmpty) ...[
          const SizedBox(height: 8),
          Wrap(
            spacing: 12,
            runSpacing: 4,
            children: [
              for (final net in chart.networks)
                Row(
                  mainAxisSize: MainAxisSize.min,
                  children: [
                    Container(
                      width: 6,
                      height: 6,
                      decoration: BoxDecoration(
                        color: _networkColor(net, colorScheme),
                        shape: BoxShape.circle,
                      ),
                    ),
                    const SizedBox(width: 4),
                    Text(
                      _networkLabel(net),
                      style: AppTextStyle.caption1
                          .of(context)
                          .copyWith(color: secondary),
                    ),
                  ],
                ),
            ],
          ),
        ],
      ],
    );
  }

  static String _networkLabel(HistoryNetworkDto net) => switch (net) {
    HistoryNetworkDto.wlan => 'WLAN',
    HistoryNetworkDto.cellular => '蜂窝网络',
    HistoryNetworkDto.offline => '离线',
  };
}

Color _networkColor(HistoryNetworkDto network, ColorScheme scheme) =>
    switch (network) {
      HistoryNetworkDto.wlan => AppSemanticColors.accentBlue(scheme),
      HistoryNetworkDto.cellular => AppSemanticColors.cellularGreen(scheme),
      HistoryNetworkDto.offline => AppSemanticColors.offlineNeutral(scheme),
    };

class _SingleLineChartPainter extends CustomPainter {
  const _SingleLineChartPainter({
    required this.points,
    required this.lineColor,
    required this.labelColor,
    this.yAxisMaxValue,
  });

  final List<ChartPointDto> points;
  final Color lineColor;
  final Color labelColor;
  final int? yAxisMaxValue;

  @override
  void paint(Canvas canvas, Size size) {
    if (size.width <= 24 || size.height <= 12) {
      return;
    }
    const double chartLeft = 2;
    final double chartRight = size.width - 20;
    const double chartTop = 5;
    final double chartBottom = size.height - 5;

    final tickValues = _computeTickValues(points, yAxisMaxValue);
    final tickMax = tickValues.last.toDouble();

    final gridPaint = Paint()
      ..color = _tickGridColor
      ..strokeWidth = 0.5
      ..style = PaintingStyle.stroke;

    for (final tick in tickValues) {
      final y = _yForValue(tick.toDouble(), tickMax, chartTop, chartBottom);
      _drawDashedLine(canvas, Offset(0, y), Offset(chartRight, y), gridPaint);
      _drawRightAlignedText(
        canvas,
        tick.toString(),
        Offset(size.width - 2, y),
        labelColor,
        fontSize: 8,
      );
    }

    if (points.length < 2) {
      return;
    }
    final mapped = _mapPoints(points, tickMax, chartLeft, chartRight, chartTop, chartBottom);
    final linePath = _smoothPath(mapped);
    final fillPath = _fillPath(linePath, mapped.first.dx, mapped.last.dx, chartBottom);

    canvas.drawPath(
      fillPath,
      Paint()
        ..shader = ui.Gradient.linear(
          const Offset(0, chartTop),
          Offset(0, chartBottom),
          [lineColor.withValues(alpha: 0.25), lineColor.withValues(alpha: 0.0)],
        ),
    );
    canvas.drawPath(
      linePath,
      Paint()
        ..color = lineColor
        ..strokeWidth = 2
        ..style = PaintingStyle.stroke
        ..strokeCap = StrokeCap.round
        ..strokeJoin = StrokeJoin.round,
    );
  }

  @override
  bool shouldRepaint(_SingleLineChartPainter oldDelegate) =>
      oldDelegate.points != points ||
      oldDelegate.lineColor != lineColor ||
      oldDelegate.labelColor != labelColor ||
      oldDelegate.yAxisMaxValue != yAxisMaxValue;
}

class _MultiLineChartPainter extends CustomPainter {
  const _MultiLineChartPainter({
    required this.series0,
    required this.series1,
    required this.line0Color,
    required this.line1Color,
    required this.labelColor,
    required this.line0Title,
    required this.line1Title,
  });

  final List<ChartPointDto> series0;
  final List<ChartPointDto> series1;
  final Color line0Color;
  final Color line1Color;
  final Color labelColor;
  final String line0Title;
  final String line1Title;

  @override
  void paint(Canvas canvas, Size size) {
    if (size.width <= 48 || size.height <= 36) {
      return;
    }
    const double chartLeft = 20;
    final double chartRight = size.width - 20;
    const double chartTop = 5;
    final double chartBottom = size.height - 25;

    final tickValues0 = _computeTickValues(series0, null);
    final tickValues1 = _computeTickValues(series1, null);
    final tickMax0 = tickValues0.last.toDouble();
    final tickMax1 = tickValues1.last.toDouble();
    final avg0 = _averageY(series0);
    final avg1 = _averageY(series1);
    final labels0 = _removeNearestTickToAverage(tickValues0, avg0);
    final labels1 = _removeNearestTickToAverage(tickValues1, avg1);

    final gridPaint = Paint()
      ..color = _tickGridColor
      ..strokeWidth = 0.5
      ..style = PaintingStyle.stroke;

    for (final tick in tickValues0) {
      final y = _yForValue(tick.toDouble(), tickMax0, chartTop, chartBottom);
      _drawDashedLine(canvas, Offset(chartLeft, y), Offset(chartRight, y), gridPaint);
    }

    for (final tick in labels0) {
      final y = _yForValue(tick.toDouble(), tickMax0, chartTop, chartBottom);
      _drawLeftAlignedText(canvas, tick.toString(), Offset(2, y), labelColor, fontSize: 8);
    }
    for (final tick in labels1.skip(1)) {
      final y = _yForValue(tick.toDouble(), tickMax1, chartTop, chartBottom);
      _drawRightAlignedText(
        canvas,
        tick.toString(),
        Offset(size.width - 2, y),
        labelColor,
        fontSize: 8,
      );
    }

    final avgPaint = Paint()
      ..color = _averageLineColor
      ..strokeWidth = 1
      ..style = PaintingStyle.stroke;
    if (avg0 != null) {
      final y = _yForValue(avg0, tickMax0, chartTop, chartBottom);
      _drawDashedLine(canvas, Offset(chartLeft, y), Offset(chartRight, y), avgPaint, dash: 3, gap: 3);
      _drawLeftAlignedText(
        canvas,
        _formatAverageTick(avg0),
        Offset(2, y - 5),
        _averageLineColor,
        fontSize: 8,
      );
    }
    if (avg1 != null) {
      final y = _yForValue(avg1, tickMax1, chartTop, chartBottom);
      _drawDashedLine(canvas, Offset(chartLeft, y), Offset(chartRight, y), avgPaint, dash: 3, gap: 3);
      _drawRightAlignedText(
        canvas,
        _formatAverageTick(avg1),
        Offset(size.width - 2, y - 5),
        _averageLineColor,
        fontSize: 8,
      );
    }

    _drawSeries(canvas, series0, tickMax0, line0Color, chartLeft, chartRight, chartTop, chartBottom);
    _drawSeries(canvas, series1, tickMax1, line1Color, chartLeft, chartRight, chartTop, chartBottom);

    _drawLegendItem(canvas, line0Color, line0Title, 30, size.height - 15);
    _drawLegendItem(
      canvas,
      line1Color,
      line1Title,
      (size.width - 40) / 2,
      size.height - 15,
    );
  }

  void _drawSeries(
    Canvas canvas,
    List<ChartPointDto> data,
    double tickMax,
    Color color,
    double chartLeft,
    double chartRight,
    double chartTop,
    double chartBottom,
  ) {
    if (data.length < 2) {
      return;
    }
    final mapped = _mapPoints(data, tickMax, chartLeft, chartRight, chartTop, chartBottom);
    final linePath = _smoothPath(mapped);
    final fillPath = _fillPath(linePath, mapped.first.dx, mapped.last.dx, chartBottom);

    canvas.drawPath(
      fillPath,
      Paint()
        ..shader = ui.Gradient.linear(
          Offset(0, chartTop),
          Offset(0, chartBottom),
          [color.withValues(alpha: 0.15), color.withValues(alpha: 0.0)],
        ),
    );
    canvas.drawPath(
      linePath,
      Paint()
        ..color = color
        ..strokeWidth = 2
        ..style = PaintingStyle.stroke
        ..strokeCap = StrokeCap.round
        ..strokeJoin = StrokeJoin.round,
    );
  }

  void _drawLegendItem(
    Canvas canvas,
    Color color,
    String title,
    double x,
    double y,
  ) {
    canvas.drawRRect(
      RRect.fromRectAndRadius(Rect.fromLTWH(x, y, 15, 10), const Radius.circular(2)),
      Paint()..color = color,
    );
    _drawLeftAlignedText(canvas, title, Offset(x + 20, y + 5), color, fontSize: 8);
  }

  @override
  bool shouldRepaint(_MultiLineChartPainter oldDelegate) =>
      oldDelegate.series0 != series0 ||
      oldDelegate.series1 != series1 ||
      oldDelegate.line0Color != line0Color ||
      oldDelegate.line1Color != line1Color ||
      oldDelegate.labelColor != labelColor ||
      oldDelegate.line0Title != line0Title ||
      oldDelegate.line1Title != line1Title;
}

class _HistoryBatteryChartPainter extends CustomPainter {
  const _HistoryBatteryChartPainter({
    required this.chart,
    required this.kind,
    required this.colorScheme,
  });

  final HistoryBatteryChartDto chart;
  final SessionKindDto kind;
  final ColorScheme colorScheme;

  @override
  void paint(Canvas canvas, Size size) {
    if (size.width <= 40 || size.height <= 36) {
      return;
    }
    const double left = 24;
    final double right = size.width - 4;
    const double top = 6;
    final double bottom = size.height - 22;

    final spanX = math.max(1e-6, chart.end - chart.start);
    Offset project(HistorySampleDto sample) {
      final fracX = ((sample.chartTime - chart.start) / spanX).clamp(0.0, 1.0);
      final fracY = (sample.percentage / 100.0).clamp(0.0, 1.0);
      return Offset(left + (right - left) * fracX, bottom - (bottom - top) * fracY);
    }

    final gridPaint = Paint()
      ..color = _tickGridColor
      ..strokeWidth = 0.5
      ..style = PaintingStyle.stroke;

    for (final pct in const [0, 25, 50, 75, 100]) {
      final y = bottom - (bottom - top) * (pct / 100.0);
      _drawDashedLine(canvas, Offset(left, y), Offset(right, y), gridPaint);
      _drawLeftAlignedText(
        canvas,
        '$pct',
        Offset(0, y),
        colorScheme.onSurfaceVariant,
        fontSize: 8,
      );
    }

    final contextPaint = Paint()
      ..color = colorScheme.onSurfaceVariant.withValues(alpha: 0.35)
      ..strokeWidth = 1.4
      ..style = PaintingStyle.stroke
      ..strokeCap = StrokeCap.round
      ..strokeJoin = StrokeJoin.round;
    for (final run in chart.contextRuns) {
      final points = run.points;
      if (points.length < 2) {
        continue;
      }
      final path = Path()
        ..moveTo(project(points.first).dx, project(points.first).dy);
      for (final pt in points.skip(1)) {
        final offset = project(pt);
        path.lineTo(offset.dx, offset.dy);
      }
      canvas.drawPath(path, contextPaint);
    }

    for (final segment in chart.selectedSegments) {
      if (segment.points.length < 2) {
        continue;
      }
      final color = kind == SessionKindDto.charging
          ? AppSemanticColors.cellularGreen(colorScheme)
          : _networkColor(segment.network, colorScheme);
      final path = _smoothPath([for (final pt in segment.points) project(pt)]);
      canvas.drawPath(
        path,
        Paint()
          ..color = color
          ..strokeWidth = 2.4
          ..style = PaintingStyle.stroke
          ..strokeCap = StrokeCap.round
          ..strokeJoin = StrokeJoin.round,
      );
    }

    for (final marker in chart.isolatedPoints) {
      final color = kind == SessionKindDto.charging
          ? AppSemanticColors.cellularGreen(colorScheme)
          : _networkColor(marker.network, colorScheme);
      canvas.drawCircle(project(marker.point), 1.8, Paint()..color = color.withValues(alpha: 0.6));
    }

    final surfaceColor = colorScheme.surface;
    for (final marker in chart.endpoints) {
      final center = project(marker.point);
      final strokeColor = kind == SessionKindDto.charging
          ? AppSemanticColors.cellularGreen(colorScheme)
          : _networkColor(marker.network, colorScheme);
      canvas.drawCircle(center, 3.3, Paint()..color = surfaceColor);
      canvas.drawCircle(
        center,
        3.3,
        Paint()
          ..color = strokeColor
          ..strokeWidth = 1.8
          ..style = PaintingStyle.stroke,
      );
    }

    for (var i = 0; i < chart.ticks.length; i++) {
      final tick = chart.ticks[i];
      final x = left + (right - left) * ((tick.position - chart.start) / spanX).clamp(0.0, 1.0);
      final align = chart.ticks.length == 1
          ? TextAlign.center
          : (i == 0
                ? TextAlign.left
                : (i == chart.ticks.length - 1 ? TextAlign.right : TextAlign.center));
      _drawAlignedText(
        canvas,
        tick.label,
        Offset(x, size.height - 8),
        colorScheme.onSurfaceVariant,
        align: align,
        fontSize: 9,
      );
    }
  }

  @override
  bool shouldRepaint(_HistoryBatteryChartPainter oldDelegate) =>
      oldDelegate.chart != chart ||
      oldDelegate.kind != kind ||
      oldDelegate.colorScheme != colorScheme;
}

List<int> _computeTickValues(List<ChartPointDto> points, int? fixedMax) {
  if (fixedMax != null && fixedMax > 0) {
    final result = <int>{};
    for (var i = 0; i <= _fixedRangeTickIntervals; i++) {
      result.add((fixedMax * i / _fixedRangeTickIntervals).round());
    }
    return result.toList(growable: false);
  }

  var maxY = 0.0;
  for (final p in points) {
    if (p.y.isFinite && p.y > maxY) {
      maxY = p.y;
    }
  }
  final rawStep = maxY / _regularTickIntervals;
  if (!rawStep.isFinite || rawStep <= 0) {
    return const [0, 1];
  }
  var magnitude = 1.0;
  var niceStep = 0.0;
  while (niceStep == 0.0) {
    for (final multiplier in _niceStepMultipliers) {
      final step = magnitude * multiplier;
      if (step >= rawStep && step % 1.0 == 0.0) {
        niceStep = step;
        break;
      }
    }
    magnitude *= 10.0;
  }
  final stepInt = math.max(1, niceStep.toInt());
  final tickMax = math.max((maxY / stepInt).ceil() * stepInt, 1);
  return <int>[for (var v = 0; v <= tickMax; v += stepInt) v];
}

double? _averageY(List<ChartPointDto> points) {
  if (points.isEmpty) {
    return null;
  }
  var total = 0.0;
  for (final p in points) {
    total += p.y;
  }
  return total / points.length;
}

List<int> _removeNearestTickToAverage(List<int> ticks, double? avg) {
  if (avg == null || ticks.length <= 2) {
    return ticks;
  }
  int? nearest;
  var minDiff = double.infinity;
  for (final tick in ticks) {
    if (tick == 0) {
      continue;
    }
    final diff = (tick - avg).abs();
    if (diff < minDiff) {
      minDiff = diff;
      nearest = tick;
    }
  }
  if (nearest == null) {
    return ticks;
  }
  return [for (final t in ticks) if (t != nearest) t];
}

String _formatAverageTick(double value) {
  final rounded = value.round();
  if ((value - rounded).abs() < 0.05) {
    return rounded.toString();
  }
  return value.toStringAsFixed(1);
}

double _yForValue(double value, double tickMax, double top, double bottom) =>
    bottom - (bottom - top) * value / math.max(1.0, tickMax);

List<Offset> _mapPoints(
  List<ChartPointDto> points,
  double tickMax,
  double left,
  double right,
  double top,
  double bottom,
) {
  final minX = points.first.x;
  final rangeX = math.max(1.0, points.last.x - minX);
  return [
    for (final p in points)
      Offset(
        left + (right - left) * ((p.x - minX) / rangeX),
        _yForValue(p.y, tickMax, top, bottom),
      ),
  ];
}

Path _smoothPath(List<Offset> points) {
  final path = Path()..moveTo(points.first.dx, points.first.dy);
  for (var i = 1; i < points.length; i++) {
    final prev = points[i - 1];
    final curr = points[i];
    final midX = (prev.dx + curr.dx) / 2;
    path.cubicTo(midX, prev.dy, midX, curr.dy, curr.dx, curr.dy);
  }
  return path;
}

Path _fillPath(Path line, double firstX, double lastX, double bottom) {
  return Path.from(line)
    ..lineTo(lastX, bottom)
    ..lineTo(firstX, bottom)
    ..close();
}

void _drawDashedLine(
  Canvas canvas,
  Offset start,
  Offset end,
  Paint paint, {
  double dash = 4,
  double gap = 4,
}) {
  final delta = end - start;
  final dist = delta.distance;
  if (dist <= 0) {
    return;
  }
  final dir = delta / dist;
  var progress = 0.0;
  while (progress < dist) {
    final segEnd = math.min(progress + dash, dist);
    canvas.drawLine(start + dir * progress, start + dir * segEnd, paint);
    progress += dash + gap;
  }
}

void _drawLeftAlignedText(
  Canvas canvas,
  String text,
  Offset anchorLeftCenter,
  Color color, {
  required double fontSize,
}) => _drawAlignedText(
  canvas,
  text,
  anchorLeftCenter,
  color,
  align: TextAlign.left,
  fontSize: fontSize,
);

void _drawRightAlignedText(
  Canvas canvas,
  String text,
  Offset anchorRightCenter,
  Color color, {
  required double fontSize,
}) => _drawAlignedText(
  canvas,
  text,
  anchorRightCenter,
  color,
  align: TextAlign.right,
  fontSize: fontSize,
);

void _drawAlignedText(
  Canvas canvas,
  String text,
  Offset anchor,
  Color color, {
  required TextAlign align,
  required double fontSize,
}) {
  final painter = TextPainter(
    text: TextSpan(
      text: text,
      style: TextStyle(color: color, fontSize: fontSize),
    ),
    textDirection: TextDirection.ltr,
    textAlign: align,
  )..layout();
  final dx = switch (align) {
    TextAlign.right => anchor.dx - painter.width,
    TextAlign.center => anchor.dx - painter.width / 2,
    _ => anchor.dx,
  };
  painter.paint(canvas, Offset(dx, anchor.dy - painter.height / 2));
}
