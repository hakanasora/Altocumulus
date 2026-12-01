import 'package:flutter/widgets.dart';

import 'app/altocumulus_app.dart';
import 'bridge/altocumulus_repository.dart';

void main() {
  WidgetsFlutterBinding.ensureInitialized();
  final repository = PigeonAltocumulusRepository();
  runApp(AltocumulusApp(repository: repository));
}
