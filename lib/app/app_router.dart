import 'package:flutter/widgets.dart';
import 'package:prism_ui/prism_ui.dart';

Route<T> buildAppPageRoute<T>({required WidgetBuilder builder}) =>
    CardPageRoute<T>(builder: builder);
