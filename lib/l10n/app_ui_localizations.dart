import 'package:flutter/widgets.dart';
import 'package:prism_ui/prism_ui.dart';

class AppUiLocalizations extends UiLocalizations {
  AppUiLocalizations();

  static const LocalizationsDelegate<UiLocalizations> delegate =
      _AppUiLocalizationsDelegate();

  @override
  String get back => '返回';

  @override
  String get cancel => '取消';

  @override
  String get clearSearch => '清除';

  @override
  String get close => '关闭';

  @override
  String get copy => '复制';

  @override
  String get cut => '剪切';

  @override
  String get dialog => '对话框';

  @override
  String get hidePassword => '隐藏';

  @override
  String get more => '更多';

  @override
  String get noSearchResults => '无结果';

  @override
  String get paste => '粘贴';

  @override
  String get reset => '重置';

  @override
  String get search => '搜索';

  @override
  String get select => '选择';

  @override
  String get selectAll => '全选';

  @override
  String get showLess => '收起';

  @override
  String get showMore => '展开';

  @override
  String get showPassword => '显示';

  @override
  String get sort => '排序';

  @override
  String get submit => '确定';
}

class _AppUiLocalizationsDelegate
    extends LocalizationsDelegate<UiLocalizations> {
  const _AppUiLocalizationsDelegate();

  @override
  bool isSupported(Locale locale) => true;

  @override
  Future<UiLocalizations> load(Locale locale) async => AppUiLocalizations();

  @override
  bool shouldReload(_AppUiLocalizationsDelegate old) => false;
}
