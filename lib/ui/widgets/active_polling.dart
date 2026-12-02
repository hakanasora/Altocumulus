import 'dart:async';

import 'package:flutter/widgets.dart';
import 'package:prism_ui/prism_ui.dart';

mixin ActivePollingMixin<T extends StatefulWidget>
    on State<T>, WidgetsBindingObserver {
  Timer? _pollTimer;
  bool _lifecycleActive = true;
  bool _pageActive = true;
  bool _tickerEnabled = true;
  bool _routeCurrent = true;
  bool _wasActive = false;

  Duration get pollInterval;
  bool get pollingEnabled => true;
  bool get isPollingActive =>
      pollingEnabled &&
      _lifecycleActive &&
      _pageActive &&
      _tickerEnabled &&
      _routeCurrent;

  void onPollTick();

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    _lifecycleActive = _isLifecycleResumed(
      WidgetsBinding.instance.lifecycleState,
    );
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    _pageActive = PageActivityScope.isActiveOf(context);
    _tickerEnabled = TickerMode.valuesOf(context).enabled;
    _routeCurrent = ModalRoute.of(context)?.isCurrent ?? true;
    final becomingActive = !_wasActive && isPollingActive;
    syncPolling();
    if (becomingActive) {
      onPollTick();
    }
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    final next = _isLifecycleResumed(state);
    if (_lifecycleActive != next) {
      _lifecycleActive = next;
      syncPolling();
      if (isPollingActive) {
        onPollTick();
      }
    }
  }

  void syncPolling() {
    _wasActive = isPollingActive;
    if (!mounted || !isPollingActive) {
      _pollTimer?.cancel();
      _pollTimer = null;
      return;
    }
    if (_pollTimer != null) {
      return;
    }
    _pollTimer = Timer.periodic(pollInterval, (_) {
      if (mounted && isPollingActive) {
        onPollTick();
      }
    });
  }

  @override
  void dispose() {
    _pollTimer?.cancel();
    _pollTimer = null;
    WidgetsBinding.instance.removeObserver(this);
    super.dispose();
  }

  bool _isLifecycleResumed(AppLifecycleState? state) =>
      state == null || state == AppLifecycleState.resumed;
}
