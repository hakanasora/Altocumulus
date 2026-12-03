import 'dart:async';
import 'dart:math' as math;

import 'package:flutter/physics.dart';
import 'package:flutter/services.dart';
import 'package:flutter/widgets.dart';
import 'package:prism_ui/icons/icons.dart';
import 'package:prism_ui/prism_ui.dart';

import '../../app/app_router.dart';
import '../../app/app_theme.dart';
import '../../bridge/altocumulus_repository.dart';
import '../../ui/icons/app_glyphs.dart';
import '../../ui/widgets/app_scaffold.dart';
import '../../ui/widgets/battery_cards.dart';
import 'history_detail_page.dart';

class HistoryPage extends StatefulWidget {
  const HistoryPage({super.key, required this.repository});

  final AltocumulusRepository repository;

  @override
  State<HistoryPage> createState() => _HistoryPageState();
}

class _HistoryPageState extends State<HistoryPage>
    with SingleTickerProviderStateMixin {
  static const int _pageSize = 40;
  static const double _loadMoreThresholdPx = 320;

  final ValueNotifier<bool> _loadingNotifier = ValueNotifier<bool>(false);
  final ScrollController _scrollController = ScrollController();
  late final AnimationController _selectionProgress = AnimationController(
    vsync: this,
  );
  static final _selectionSpring = SpringDescription.withDampingRatio(
    mass: 1,
    stiffness: 400,
  );
  final Map<String, DeletedSessionKeyDto> _selectedKeys =
      <String, DeletedSessionKeyDto>{};

  StreamSubscription<void>? _historyUpdatesSub;

  HistoryLoadStatusDto _loadStatus = HistoryLoadStatusDto.initialLoading;
  HistoryRefreshStatusDto _refreshStatus = HistoryRefreshStatusDto.fresh;
  HistoryFilterTierDto _filterTier = HistoryFilterTierDto.off;
  bool _hideWirelessCharging = false;
  int _hiddenCount = 0;
  bool _hasMore = false;
  int? _nextOffset;
  List<HistorySessionRowDto> _items = const [];

  bool _selectionMode = false;
  bool _loadingPage = false;
  bool _loadingMore = false;
  bool _loadMoreFailed = false;
  bool _deleting = false;
  bool _isActive = true;
  bool _pendingHistoryRefresh = false;
  String? _deleteErrorMessage;
  int _requestSeq = 0;

  bool get _selectionActive => _selectionMode || _selectedKeys.isNotEmpty;

  @override
  void initState() {
    super.initState();
    _scrollController.addListener(_onScroll);
    _historyUpdatesSub = widget.repository.historyUpdates.listen((_) {
      if (!mounted) {
        return;
      }
      if (!_isActive) {
        _pendingHistoryRefresh = true;
        return;
      }
      unawaited(
        _loadPageZero(
          forceRefresh: false,
          resetScroll: false,
          limit: math.max(_pageSize, _items.length),
        ),
      );
    });
    unawaited(_loadPageZero(forceRefresh: false, resetScroll: false));
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    final active = PageActivityScope.isActiveOf(context);
    final resumed = !_isActive && active;
    _isActive = active;
    if (resumed && _pendingHistoryRefresh) {
      _pendingHistoryRefresh = false;
      unawaited(
        _loadPageZero(
          forceRefresh: false,
          resetScroll: false,
          limit: math.max(_pageSize, _items.length),
        ),
      );
    }
  }

  @override
  void dispose() {
    unawaited(_historyUpdatesSub?.cancel());
    _scrollController.removeListener(_onScroll);
    _scrollController.dispose();
    _loadingNotifier.dispose();
    _selectionProgress.dispose();
    super.dispose();
  }

  void _syncLoadingIndicator() {
    if (!mounted) {
      return;
    }
    _loadingNotifier.value =
        _loadingPage ||
        _loadingMore ||
        _deleting ||
        _refreshStatus == HistoryRefreshStatusDto.refreshing;
  }

  void _onScroll() {
    if (!_scrollController.hasClients) {
      return;
    }
    if (!_hasMore ||
        _nextOffset == null ||
        _loadingMore ||
        _loadingPage ||
        _loadMoreFailed) {
      return;
    }
    if (_scrollController.position.extentAfter < _loadMoreThresholdPx) {
      unawaited(_loadMore());
    }
  }

  Future<void> _loadPageZero({
    required bool forceRefresh,
    required bool resetScroll,
    int limit = _pageSize,
  }) async {
    final seq = ++_requestSeq;
    _loadingPage = true;
    _loadingMore = false;
    _loadMoreFailed = false;
    _syncLoadingIndicator();

    try {
      final result = await widget.repository.getHistoryPage(
        offset: 0,
        limit: limit,
        forceRefresh: forceRefresh,
      );
      if (!mounted || seq != _requestSeq) {
        return;
      }
      setState(() {
        _loadStatus = result.loadStatus;
        _refreshStatus = result.refreshStatus;
        _filterTier = result.filterTier;
        _hideWirelessCharging = result.hideWirelessCharging;
        _hiddenCount = result.hiddenCount;
        _hasMore = result.hasMore;
        _nextOffset = result.nextOffset;
        _items = List<HistorySessionRowDto>.unmodifiable(result.items);
        _pruneSelection();
      });
      if (resetScroll && _scrollController.hasClients) {
        _scrollController.jumpTo(0);
      }
    } catch (_) {
      if (!mounted || seq != _requestSeq) {
        return;
      }
      setState(() {
        if (_items.isEmpty) {
          _loadStatus = HistoryLoadStatusDto.initialFailure;
        } else {
          _refreshStatus = HistoryRefreshStatusDto.refreshFailed;
        }
      });
    } finally {
      if (seq == _requestSeq) {
        _loadingPage = false;
        _syncLoadingIndicator();
      }
    }
  }

  Future<void> _loadMore() async {
    final offset = _nextOffset;
    if (!_hasMore || offset == null || _loadingMore || _loadingPage) {
      return;
    }
    final seq = _requestSeq;
    setState(() {
      _loadingMore = true;
      _loadMoreFailed = false;
    });
    _syncLoadingIndicator();

    try {
      final result = await widget.repository.getHistoryPage(
        offset: offset,
        limit: _pageSize,
        forceRefresh: false,
      );
      if (!mounted || seq != _requestSeq) {
        return;
      }
      final seen = <String>{for (final row in _items) _rowId(row.key)};
      final merged = <HistorySessionRowDto>[..._items];
      for (final row in result.items) {
        if (seen.add(_rowId(row.key))) {
          merged.add(row);
        }
      }
      setState(() {
        _loadStatus = result.loadStatus;
        _refreshStatus = result.refreshStatus;
        _filterTier = result.filterTier;
        _hideWirelessCharging = result.hideWirelessCharging;
        _hiddenCount = result.hiddenCount;
        _hasMore = result.hasMore;
        _nextOffset = result.nextOffset;
        _items = List<HistorySessionRowDto>.unmodifiable(merged);
      });
    } catch (_) {
      if (!mounted || seq != _requestSeq) {
        return;
      }
      setState(() {
        _loadMoreFailed = true;
      });
    } finally {
      if (seq == _requestSeq) {
        _loadingMore = false;
        _syncLoadingIndicator();
      }
    }
  }

  Future<void> _applyFilter({
    required HistoryFilterTierDto tier,
    required bool hideWirelessCharging,
  }) async {
    final previousTier = _filterTier;
    final previousHideWireless = _hideWirelessCharging;
    setState(() {
      _filterTier = tier;
      _hideWirelessCharging = hideWirelessCharging;
    });
    try {
      await widget.repository.setHistoryFilter(
        tier: tier,
        hideWirelessCharging: hideWirelessCharging,
      );
      if (!mounted) {
        return;
      }
      await _loadPageZero(forceRefresh: false, resetScroll: true);
    } catch (_) {
      if (!mounted) {
        return;
      }
      setState(() {
        _filterTier = previousTier;
        _hideWirelessCharging = previousHideWireless;
        _refreshStatus = HistoryRefreshStatusDto.refreshFailed;
      });
    }
  }

  void _pruneSelection() {
    if (_selectedKeys.isEmpty) {
      return;
    }
    final validIds = <String>{for (final row in _items) _rowId(row.key)};
    _selectedKeys.removeWhere((id, _) => !validIds.contains(id));
  }

  void _animateSelection() {
    final target = _selectionActive ? 1.0 : 0.0;
    if (MediaQuery.disableAnimationsOf(context)) {
      _selectionProgress.value = target;
      return;
    }
    unawaited(
      _selectionProgress
          .animateWith(
            SpringSimulation(
              _selectionSpring,
              _selectionProgress.value,
              target,
              _selectionProgress.velocity,
              snapToEnd: true,
            ),
          )
          .then((_) {
            if (mounted && !_selectionActive) setState(() {});
          }),
    );
  }

  void _enterSelectionWithRow(HistorySessionRowDto row) {
    final id = _rowId(row.key);
    final entering = !_selectionActive;
    setState(() {
      _selectionMode = true;
      _deleteErrorMessage = null;
      _selectedKeys[id] = row.key;
    });
    if (entering) {
      unawaited(HapticFeedback.selectionClick());
      _animateSelection();
    }
  }

  void _toggleRowSelection(HistorySessionRowDto row) {
    final id = _rowId(row.key);
    setState(() {
      _deleteErrorMessage = null;
      if (_selectedKeys.containsKey(id)) {
        _selectedKeys.remove(id);
      } else {
        _selectedKeys[id] = row.key;
      }
    });
  }

  void _toggleDaySelection(List<HistorySessionRowDto> dayRows, bool select) {
    setState(() {
      _deleteErrorMessage = null;
      for (final row in dayRows) {
        final id = _rowId(row.key);
        if (select) {
          _selectedKeys[id] = row.key;
        } else {
          _selectedKeys.remove(id);
        }
      }
    });
  }

  void _toggleSelectAll() {
    if (_items.isEmpty) {
      return;
    }
    final allSelected = _items.every(
      (row) => _selectedKeys.containsKey(_rowId(row.key)),
    );
    setState(() {
      _deleteErrorMessage = null;
      if (allSelected) {
        _selectedKeys.clear();
      } else {
        for (final row in _items) {
          _selectedKeys[_rowId(row.key)] = row.key;
        }
      }
    });
  }

  void _exitSelection() {
    if (!_selectionActive) {
      return;
    }
    setState(() {
      _selectionMode = false;
      _selectedKeys.clear();
      _deleteErrorMessage = null;
    });
    _animateSelection();
  }

  Future<void> _confirmAndDeleteSelected() async {
    if (_selectedKeys.isEmpty || _deleting) {
      return;
    }
    final count = _selectedKeys.length;
    final confirmed = await showFloatingDialog<bool>(
      context: context,
      child: AlertDialog(
        title: '删除历史记录',
        destructive: true,
        actions: [
          TextButton(
            onPressed: () => Navigator.of(context).pop(false),
            child: const Text('取消'),
          ),
          TextButton(
            onPressed: () => Navigator.of(context).pop(true),
            child: const Text('删除'),
          ),
        ],
        child: Text('确认删除选中的 $count 条记录？'),
      ),
    );
    if (!mounted || confirmed != true) {
      return;
    }
    await _performDeleteSelected();
  }

  Future<void> _performDeleteSelected() async {
    if (_selectedKeys.isEmpty || _deleting) {
      return;
    }
    final keys = _selectedKeys.values.toList(growable: false);
    setState(() {
      _deleting = true;
      _deleteErrorMessage = null;
    });
    _syncLoadingIndicator();

    try {
      final deleted = await widget.repository.deleteHistorySessions(keys);
      if (!mounted) {
        return;
      }
      if (!deleted) {
        setState(() {
          _deleting = false;
          _deleteErrorMessage = '删除失败，请重试';
        });
        _syncLoadingIndicator();
        return;
      }
      setState(() {
        _deleting = false;
        _selectionMode = false;
        _selectedKeys.clear();
        _deleteErrorMessage = null;
      });
      _animateSelection();
      _syncLoadingIndicator();
      await _loadPageZero(forceRefresh: false, resetScroll: false);
    } catch (_) {
      if (!mounted) {
        return;
      }
      setState(() {
        _deleting = false;
        _deleteErrorMessage = '删除失败，请重试';
      });
      _syncLoadingIndicator();
    }
  }

  void _handleRowTap(HistorySessionRowDto row) {
    if (_selectionActive) {
      _toggleRowSelection(row);
      return;
    }
    unawaited(
      Navigator.of(context).push(
        buildAppPageRoute<void>(
          builder: (_) =>
              HistoryDetailPage(repository: widget.repository, row: row),
        ),
      ),
    );
  }

  List<PopupMenuItem> _buildFilterMenuItems() {
    return [
      PopupMenuItem(
        label: '关闭',
        subtitle: '显示所有充放电记录',
        checked: _filterTier == HistoryFilterTierDto.off,
        onPressed: () => unawaited(
          _applyFilter(
            tier: HistoryFilterTierDto.off,
            hideWirelessCharging: _hideWirelessCharging,
          ),
        ),
      ),
      PopupMenuItem(
        label: '标准',
        subtitle: '过滤短时零电量变化记录',
        checked: _filterTier == HistoryFilterTierDto.standard,
        onPressed: () => unawaited(
          _applyFilter(
            tier: HistoryFilterTierDto.standard,
            hideWirelessCharging: _hideWirelessCharging,
          ),
        ),
      ),
      PopupMenuItem(
        label: '扩展',
        subtitle: '仅保留较长或显著变化记录',
        checked: _filterTier == HistoryFilterTierDto.extended,
        onPressed: () => unawaited(
          _applyFilter(
            tier: HistoryFilterTierDto.extended,
            hideWirelessCharging: _hideWirelessCharging,
          ),
        ),
      ),
      PopupMenuItem(
        section: const PopupMenuSection(),
        label: '隐藏无线充电记录',
        checked: _hideWirelessCharging,
        keepsOpen: true,
        onPressed: () => unawaited(
          _applyFilter(
            tier: _filterTier,
            hideWirelessCharging: !_hideWirelessCharging,
          ),
        ),
      ),
    ];
  }

  List<IconButtonData> _buildActions() => [
    IconButtonData(
      glyph: AppGlyphs.filter,
      tooltip: '筛选',
      onPressed: null,
      menuItems: _buildFilterMenuItems,
    ),
  ];

  List<IconButtonData> _buildSelectionActions() {
    if (!_selectionActive) {
      return const [];
    }
    final allSelected =
        _items.isNotEmpty &&
        _items.every((row) => _selectedKeys.containsKey(_rowId(row.key)));
    return [
      IconButtonData(
        glyph: AppGlyphs.trash,
        tooltip: '删除',
        isLoading: _deleting,
        onPressed: _selectedKeys.isEmpty || _deleting
            ? null
            : () => unawaited(_confirmAndDeleteSelected()),
      ),
      IconButtonData(
        glyph: AppGlyphs.selectAll,
        tooltip: allSelected ? '取消全选' : '全选',
        onPressed: _items.isEmpty ? null : _toggleSelectAll,
      ),
    ];
  }

  Widget _buildBarTitle(BuildContext context) {
    return Row(
      mainAxisSize: MainAxisSize.min,
      children: [
        ToolbarItemTransition(
          alignment: AlignmentDirectional.centerStart,
          child: _selectionActive
              ? Padding(
                  padding: const EdgeInsetsDirectional.only(end: 12),
                  child: ElasticPress(
                    child: AppBarActionButton(
                      data: IconButtonData(
                        glyph: Glyphs.close,
                        tooltip: '取消选择',
                        onPressed: _exitSelection,
                      ),
                    ),
                  ),
                )
              : null,
        ),
        Flexible(
          child: FadeThroughBox(
            alignment: AlignmentDirectional.centerStart,
            child: _selectionActive
                ? FittedBox(
                    key: const ValueKey('history-title-selecting'),
                    fit: BoxFit.scaleDown,
                    alignment: AlignmentDirectional.centerStart,
                    child: Text('已选择 ${_selectedKeys.length} 项'),
                  )
                : const Text('历史', key: ValueKey('history-title-idle')),
          ),
        ),
      ],
    );
  }

  @override
  Widget build(BuildContext context) {
    final horizontalInset = context.listInsets.margin;
    final topPadding = context.contentTopPadding;
    final bottomPadding = context.bottomInset + 20;
    final scaffold = AppScaffold(
      title: _buildBarTitle(context),
      showBackButton: false,
      loading: _loadingNotifier,
      actions: _buildActions(),
      selectionActions: _buildSelectionActions(),
      body: CustomScrollView(
        controller: _scrollController,
        slivers: [
          SliverPadding(
            padding: EdgeInsets.fromLTRB(
              horizontalInset,
              topPadding,
              horizontalInset,
              bottomPadding,
            ),
            sliver: SliverList.list(children: _buildBodyItems(context)),
          ),
        ],
      ),
    );

    return Stack(
      fit: StackFit.expand,
      children: [
        scaffold,
        if (_selectionActive)
          Positioned(
            child: BackLayerScope(
              onBack: _exitSelection,
              child: const SizedBox.shrink(),
            ),
          ),
      ],
    );
  }

  List<Widget> _buildBodyItems(BuildContext context) {
    final colorScheme = context.colorScheme;
    final children = <Widget>[];

    if (_refreshStatus == HistoryRefreshStatusDto.refreshFailed) {
      children.add(
        SectionMessageCard(
          title: '历史记录更新失败',
          isWarning: true,
          glyph: AppGlyphs.warning,
          actionLabel: '重试',
          onAction: () =>
              unawaited(_loadPageZero(forceRefresh: true, resetScroll: false)),
        ),
      );
      children.add(const SizedBox(height: 12));
    }

    if (_deleteErrorMessage != null) {
      children.add(
        SectionMessageCard(
          title: _deleteErrorMessage!,
          isWarning: true,
          glyph: AppGlyphs.warning,
          actionLabel: _selectedKeys.isNotEmpty && !_deleting ? '重试' : null,
          onAction: _selectedKeys.isNotEmpty && !_deleting
              ? () => unawaited(_performDeleteSelected())
              : null,
        ),
      );
      children.add(const SizedBox(height: 12));
    }

    if (_items.isEmpty) {
      if (_loadStatus == HistoryLoadStatusDto.initialLoading) {
        children.add(
          const Card(
            inert: true,
            padding: EdgeInsets.symmetric(vertical: 32),
            child: Center(child: Text('正在读取历史记录…')),
          ),
        );
        return children;
      }
      if (_loadStatus == HistoryLoadStatusDto.initialFailure) {
        children.add(
          SectionMessageCard(
            title: '历史记录读取失败',
            isWarning: true,
            glyph: AppGlyphs.warning,
            actionLabel: '重试',
            onAction: () => unawaited(
              _loadPageZero(forceRefresh: true, resetScroll: false),
            ),
          ),
        );
        return children;
      }
      if (_hiddenCount > 0) {
        children.add(
          SectionMessageCard(
            title: '当前筛选已隐藏 $_hiddenCount 条记录',
            subtitle: '可调整筛选条件或显示全部记录',
            glyph: AppGlyphs.filter,
            actionLabel: '显示全部',
            onAction: () => unawaited(
              _applyFilter(
                tier: HistoryFilterTierDto.off,
                hideWirelessCharging: false,
              ),
            ),
          ),
        );
        return children;
      }
      children.add(
        Card(
          inert: true,
          padding: const EdgeInsets.symmetric(vertical: 36),
          child: Center(
            child: Text(
              '暂无充放电记录',
              style: AppTextStyle.body
                  .of(context)
                  .copyWith(color: colorScheme.onSurfaceVariant),
            ),
          ),
        ),
      );
      return children;
    }

    final groups = _groupByDay(_items);
    for (var g = 0; g < groups.length; g++) {
      final group = groups[g];
      final allDaySelected = group.rows.every(
        (row) => _selectedKeys.containsKey(_rowId(row.key)),
      );
      children.add(
        ListHeader(
          title: group.dayLabel,
          atTop: g == 0,
          padding: EdgeInsets.only(
            top: g == 0 ? 0 : listHeaderPaddingOf(context).top,
            bottom: listHeaderPaddingOf(context).bottom,
            left: math.max(
              0,
              context.listInsets.leading - context.listInsets.margin,
            ),
          ),
          trailing: FadeScaleBox(
            child: _selectionActive
                ? PressSurface(
                    key: ValueKey('day-select-${group.dayLabel}'),
                    fill: colorScheme.surfaceContainerHigh,
                    foreground: colorScheme.onSurfaceVariant,
                    shape: const StadiumBorder(),
                    padding: const EdgeInsets.symmetric(
                      horizontal: 6,
                      vertical: 3,
                    ),
                    tapTarget: const Size(44, 40),
                    textStyle: AppTextStyle.caption2.of(
                      context,
                      emphasized: true,
                    ),
                    onPressed: () =>
                        _toggleDaySelection(group.rows, !allDaySelected),
                    child: Text(allDaySelected ? '取消全选' : '全选'),
                  )
                : const SizedBox.shrink(key: ValueKey('day-select-empty')),
          ),
        ),
      );

      for (var i = 0; i < group.rows.length; i++) {
        final row = group.rows[i];
        final selected = _selectedKeys.containsKey(_rowId(row.key));
        if (i > 0) {
          children.add(const SizedBox(height: 8));
        }
        children.add(
          _HistorySessionCard(
            key: ValueKey(_rowId(row.key)),
            row: row,
            selectionProgress: _selectionProgress,
            selectionActive: _selectionActive,
            selected: selected,
            onTap: () => _handleRowTap(row),
            onLongPress: () => _enterSelectionWithRow(row),
            onToggleSelect: () => _toggleRowSelection(row),
          ),
        );
      }
    }

    if (_hasMore && _nextOffset != null) {
      children.add(const SizedBox(height: 12));
      if (_loadingMore) {
        children.add(
          Card(
            inert: true,
            padding: const EdgeInsets.symmetric(vertical: 16),
            child: Center(
              child: Text(
                '正在加载更多…',
                style: AppTextStyle.subheadline
                    .of(context)
                    .copyWith(color: colorScheme.onSurfaceVariant),
              ),
            ),
          ),
        );
      } else if (_loadMoreFailed) {
        children.add(
          SectionMessageCard(
            title: '加载更多失败',
            isWarning: true,
            glyph: AppGlyphs.warning,
            actionLabel: '重试',
            onAction: () => unawaited(_loadMore()),
          ),
        );
      } else {
        children.add(
          Card(
            onPressed: () => unawaited(_loadMore()),
            padding: const EdgeInsets.symmetric(vertical: 14),
            child: Center(
              child: Text(
                '加载更多',
                style: AppTextStyle.subheadline
                    .of(context, emphasized: true)
                    .copyWith(color: AppSemanticColors.accentBlue(colorScheme)),
              ),
            ),
          ),
        );
      }
    }

    return children;
  }

  static String _rowId(DeletedSessionKeyDto key) =>
      '${key.kind.name}:${key.firstTimestamp}:${key.lastTimestamp}:${key.digest}';

  static List<_DayGroup> _groupByDay(List<HistorySessionRowDto> items) {
    final groups = <_DayGroup>[];
    final byLabel = <String, List<HistorySessionRowDto>>{};
    for (final row in items) {
      var list = byLabel[row.dayLabel];
      if (list == null) {
        list = <HistorySessionRowDto>[];
        byLabel[row.dayLabel] = list;
        groups.add(_DayGroup(dayLabel: row.dayLabel, rows: list));
      }
      list.add(row);
    }
    return groups;
  }
}

class _DayGroup {
  const _DayGroup({required this.dayLabel, required this.rows});

  final String dayLabel;
  final List<HistorySessionRowDto> rows;
}

class _HistorySessionCard extends StatelessWidget {
  const _HistorySessionCard({
    super.key,
    required this.row,
    required this.selectionProgress,
    required this.selectionActive,
    required this.selected,
    required this.onTap,
    required this.onLongPress,
    required this.onToggleSelect,
  });

  final HistorySessionRowDto row;
  final Animation<double> selectionProgress;
  final bool selectionActive;
  final bool selected;
  final VoidCallback onTap;
  final VoidCallback onLongPress;
  final VoidCallback onToggleSelect;

  @override
  Widget build(BuildContext context) {
    final colorScheme = context.colorScheme;
    final isWireless = row.chargeSource == ChargeSourceDto.wireless;

    final insets = context.listInsets;
    final secondaryStyle = AppTextStyle.footnote.of(context).toLighter;
    final direction = Directionality.of(context);
    final start = AlignmentDirectional.centerStart.resolve(direction);
    final sign = direction == TextDirection.rtl ? -1.0 : 1.0;
    return LayoutBuilder(
      builder: (context, constraints) {
        final width = constraints.maxWidth;
        if (width <= 0) return const SizedBox.shrink();
        final slot = math.min(36.0, width);
        return Stack(
          alignment: AlignmentDirectional.centerEnd,
          children: [
            AnimatedBuilder(
              animation: selectionProgress,
              builder: (_, child) => Transform.scale(
                scale: (width - slot * selectionProgress.value) / width,
                alignment: start,
                child: child,
              ),
              child: MergeSemantics(
                child: Semantics(
                  checked: selectionActive ? selected : null,
                  child: GestureDetector(
                    onLongPress: onLongPress,
                    child: Card(
                      radius: AppCorner.xl,
                      onPressed: onTap,
                      padding: EdgeInsets.symmetric(
                        horizontal: insets.leading,
                        vertical: 12,
                      ),
                      child: Row(
                        children: [
                          Expanded(
                            child: Column(
                              crossAxisAlignment: CrossAxisAlignment.start,
                              children: [
                                Wrap(
                                  spacing: 8,
                                  runSpacing: 4,
                                  crossAxisAlignment: WrapCrossAlignment.center,
                                  children: [
                                    Text(
                                      row.title,
                                      style: AppTextStyle.headline.of(context),
                                    ),
                                    HistoryLevelBadge(
                                      kind: row.ref.kind,
                                      firstPercentage: row.firstPercentage,
                                      lastPercentage: row.lastPercentage,
                                      compact: true,
                                    ),
                                    if (isWireless) const _WirelessBadge(),
                                  ],
                                ),
                                const SizedBox(height: 4),
                                Text(row.timeRange, style: secondaryStyle),
                              ],
                            ),
                          ),
                          const SizedBox(width: 8),
                          ConstrainedBox(
                            constraints: BoxConstraints(maxWidth: width / 3),
                            child: Text(
                              row.durationText,
                              style: secondaryStyle,
                            ),
                          ),
                          const SizedBox(width: 4),
                          FadeTransition(
                            opacity: ReverseAnimation(selectionProgress),
                            child: GlyphIcon(
                              Glyphs.chevronForward,
                              size: 16,
                              color: colorScheme.onSurfaceVariant,
                            ),
                          ),
                        ],
                      ),
                    ),
                  ),
                ),
              ),
            ),
            PositionedDirectional(
              end: 0,
              child: ExcludeSemantics(
                child: IgnorePointer(
                  ignoring: !selectionActive,
                  child: AnimatedBuilder(
                    animation: selectionProgress,
                    builder: (_, child) {
                      final t = selectionProgress.value.clamp(0.0, 1.0);
                      return Transform.translate(
                        offset: Offset(sign * slot * (1 - t), 0),
                        child: Opacity(
                          opacity: t,
                          child: Transform.scale(
                            scale: 0.85 + 0.15 * t,
                            child: child,
                          ),
                        ),
                      );
                    },
                    child: SizedBox(
                      width: slot,
                      child: Checkbox(
                        value: selected,
                        isCircle: true,
                        onChanged: (_) => onToggleSelect(),
                      ),
                    ),
                  ),
                ),
              ),
            ),
          ],
        );
      },
    );
  }
}

class _WirelessBadge extends StatelessWidget {
  const _WirelessBadge();

  @override
  Widget build(BuildContext context) {
    final colorScheme = context.colorScheme;
    return DecoratedBox(
      decoration: BoxDecoration(
        color: colorScheme.secondaryContainer,
        borderRadius: BorderRadius.circular(999),
      ),
      child: Padding(
        padding: const EdgeInsets.symmetric(horizontal: 6, vertical: 2),
        child: Text(
          '无线',
          style: AppTextStyle.caption2
              .of(context, emphasized: true)
              .copyWith(color: colorScheme.onSecondaryContainer),
        ),
      ),
    );
  }
}
