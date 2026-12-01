import 'package:prism_ui/icons/icons.dart';

abstract final class AppGlyphs {
  static const overview = Glyph([
    GlyphBox(4, 3.5, 20, 20.5, 4),
    GlyphPolyline([
      GlyphVertex(13, 7.5),
      GlyphVertex(9.2, 12.5),
      GlyphVertex(12.2, 12.5),
      GlyphVertex(11, 16.5),
      GlyphVertex(14.8, 11.5),
      GlyphVertex(11.8, 11.5),
    ], role: GlyphRole.detail, closed: true),
  ]);

  static const history = Glyph([
    GlyphCircle(12, 12, 8.8),
    GlyphPolyline([
      GlyphVertex(12, 7.2),
      GlyphVertex(12, 12, 0.5),
      GlyphVertex(15.5, 14.2),
    ], role: GlyphRole.detail),
  ]);

  static const settings = Glyph([
    GlyphCircle(12, 12, 7.2),
    GlyphCircle(12, 12, 2.8, role: GlyphRole.detail),
    GlyphPolyline([GlyphVertex(12, 2.6), GlyphVertex(12, 4.8)]),
    GlyphPolyline([GlyphVertex(12, 19.2), GlyphVertex(12, 21.4)]),
    GlyphPolyline([GlyphVertex(2.6, 12), GlyphVertex(4.8, 12)]),
    GlyphPolyline([GlyphVertex(19.2, 12), GlyphVertex(21.4, 12)]),
    GlyphPolyline([GlyphVertex(5.35, 5.35), GlyphVertex(6.9, 6.9)]),
    GlyphPolyline([GlyphVertex(17.1, 17.1), GlyphVertex(18.65, 18.65)]),
    GlyphPolyline([GlyphVertex(18.65, 5.35), GlyphVertex(17.1, 6.9)]),
    GlyphPolyline([GlyphVertex(6.9, 17.1), GlyphVertex(5.35, 18.65)]),
  ]);

  static const bolt = Glyph([
    GlyphPolyline([
      GlyphVertex(13.2, 2.8),
      GlyphVertex(5.8, 13.2),
      GlyphVertex(11.6, 13.2),
      GlyphVertex(10.8, 21.2),
      GlyphVertex(18.2, 10.8),
      GlyphVertex(12.4, 10.8),
    ], closed: true),
  ]);

  static const consumption = Glyph([
    GlyphPolyline([
      GlyphVertex(4, 17.5),
      GlyphVertex(9, 12.2, 0.8),
      GlyphVertex(13.5, 14.8, 0.8),
      GlyphVertex(20, 7.5),
    ], role: GlyphRole.line),
    GlyphPolyline([
      GlyphVertex(15.5, 7.5),
      GlyphVertex(20, 7.5, 0.4),
      GlyphVertex(20, 12),
    ], role: GlyphRole.detail),
  ]);

  static const warning = Glyph([
    GlyphPolyline([
      GlyphVertex(12, 3.6, 1.4),
      GlyphVertex(20.6, 19.4, 1.4),
      GlyphVertex(3.4, 19.4, 1.4),
    ], closed: true),
    GlyphPolyline([
      GlyphVertex(12, 9.5),
      GlyphVertex(12, 13.8),
    ], role: GlyphRole.detail),
    GlyphCircle(12, 16.7, 0.8, role: GlyphRole.detail, solid: true),
  ]);

  static const filter = Glyph([
    GlyphPolyline([
      GlyphVertex(4, 6),
      GlyphVertex(20, 6),
    ], role: GlyphRole.line),
    GlyphPolyline([
      GlyphVertex(7, 12),
      GlyphVertex(17, 12),
    ], role: GlyphRole.line),
    GlyphPolyline([
      GlyphVertex(10, 18),
      GlyphVertex(14, 18),
    ], role: GlyphRole.line),
  ]);

  static const trash = Glyph([
    GlyphPolyline([
      GlyphVertex(4.5, 6.5),
      GlyphVertex(19.5, 6.5),
    ], role: GlyphRole.line),
    GlyphPolyline([
      GlyphVertex(9, 6.5),
      GlyphVertex(9.5, 3.8, 0.8),
      GlyphVertex(14.5, 3.8, 0.8),
      GlyphVertex(15, 6.5),
    ], role: GlyphRole.line),
    GlyphPolyline([
      GlyphVertex(6.5, 6.5),
      GlyphVertex(7.3, 19.5, 1.5),
      GlyphVertex(16.7, 19.5, 1.5),
      GlyphVertex(17.5, 6.5),
    ]),
    GlyphPolyline([
      GlyphVertex(10.2, 10.5),
      GlyphVertex(10.2, 16),
    ], role: GlyphRole.detail),
    GlyphPolyline([
      GlyphVertex(13.8, 10.5),
      GlyphVertex(13.8, 16),
    ], role: GlyphRole.detail),
  ]);

  static const selectAll = Glyph([
    GlyphBox(4, 4, 20, 20, 4),
    GlyphPolyline([
      GlyphVertex(8.2, 12.4),
      GlyphVertex(11, 15.2, 0.4),
      GlyphVertex(16.2, 9.2),
    ], role: GlyphRole.detail),
  ]);

  static const monitor = Glyph([
    GlyphBox(3.5, 4.5, 20.5, 16.5, 2.5),
    GlyphPolyline([
      GlyphVertex(8.5, 20),
      GlyphVertex(15.5, 20),
    ], role: GlyphRole.line),
    GlyphPolyline([
      GlyphVertex(12, 16.5),
      GlyphVertex(12, 20),
    ], role: GlyphRole.line),
    GlyphPolyline([
      GlyphVertex(6.5, 11.2),
      GlyphVertex(9.5, 11.2),
      GlyphVertex(11.2, 8.2),
      GlyphVertex(13.2, 13.4),
      GlyphVertex(15, 10.5),
      GlyphVertex(17.5, 10.5),
    ], role: GlyphRole.detail),
  ]);

  static const tune = Glyph([
    GlyphPolyline([
      GlyphVertex(4, 7.5),
      GlyphVertex(11.5, 7.5),
    ], role: GlyphRole.line),
    GlyphPolyline([
      GlyphVertex(16.5, 7.5),
      GlyphVertex(20, 7.5),
    ], role: GlyphRole.line),
    GlyphCircle(14, 7.5, 2.5),
    GlyphPolyline([
      GlyphVertex(4, 16.5),
      GlyphVertex(7.5, 16.5),
    ], role: GlyphRole.line),
    GlyphPolyline([
      GlyphVertex(12.5, 16.5),
      GlyphVertex(20, 16.5),
    ], role: GlyphRole.line),
    GlyphCircle(10, 16.5, 2.5),
  ]);

  static const swap = Glyph([
    GlyphPolyline([
      GlyphVertex(5, 8.5),
      GlyphVertex(19, 8.5),
    ], role: GlyphRole.line),
    GlyphPolyline([
      GlyphVertex(15.5, 5),
      GlyphVertex(19, 8.5, 0.4),
      GlyphVertex(15.5, 12),
    ], role: GlyphRole.line),
    GlyphPolyline([
      GlyphVertex(19, 15.5),
      GlyphVertex(5, 15.5),
    ], role: GlyphRole.line),
    GlyphPolyline([
      GlyphVertex(8.5, 12),
      GlyphVertex(5, 15.5, 0.4),
      GlyphVertex(8.5, 19),
    ], role: GlyphRole.line),
  ]);

  static const reverse = Glyph([
    GlyphPolyline([
      GlyphVertex(12, 4.5),
      GlyphVertex(12, 19.5),
    ], role: GlyphRole.line),
    GlyphPolyline([
      GlyphVertex(8.5, 8),
      GlyphVertex(12, 4.5, 0.4),
      GlyphVertex(15.5, 8),
    ], role: GlyphRole.line),
    GlyphPolyline([
      GlyphVertex(8.5, 16),
      GlyphVertex(12, 19.5, 0.4),
      GlyphVertex(15.5, 16),
    ], role: GlyphRole.line),
  ]);

  static const dualCell = Glyph([
    GlyphBox(3.5, 6.5, 11, 18.5, 2),
    GlyphBox(13, 6.5, 20.5, 18.5, 2),
    GlyphPolyline([
      GlyphVertex(6, 4.5),
      GlyphVertex(8.5, 4.5),
    ], role: GlyphRole.line),
    GlyphPolyline([
      GlyphVertex(15.5, 4.5),
      GlyphVertex(18, 4.5),
    ], role: GlyphRole.line),
  ]);

  static const shield = Glyph([
    GlyphPolyline([
      GlyphVertex(12, 3.2),
      GlyphVertex(19, 6.2),
      GlyphVertex(19, 11.8, 3),
      GlyphVertex(12, 20.5),
      GlyphVertex(5, 11.8, 3),
      GlyphVertex(5, 6.2),
    ], closed: true),
    GlyphPolyline([
      GlyphVertex(9.2, 11.8),
      GlyphVertex(11.3, 14, 0.4),
      GlyphVertex(15.2, 9.6),
    ], role: GlyphRole.detail),
  ]);

  static const batteryOptimize = Glyph([
    GlyphBox(4, 7, 19, 17, 2.5),
    GlyphPolyline([
      GlyphVertex(20.5, 10),
      GlyphVertex(20.5, 14),
    ], role: GlyphRole.line),
    GlyphCircle(11.5, 12, 2.2, role: GlyphRole.detail),
  ]);

  static const glassLayer = Glyph([
    GlyphPolyline([
      GlyphVertex(12, 4),
      GlyphVertex(20, 8.5),
      GlyphVertex(12, 13),
      GlyphVertex(4, 8.5),
    ], closed: true),
    GlyphPolyline([
      GlyphVertex(4, 12.5),
      GlyphVertex(12, 17),
      GlyphVertex(20, 12.5),
    ], role: GlyphRole.detail),
    GlyphPolyline([
      GlyphVertex(4, 16.5),
      GlyphVertex(12, 21),
      GlyphVertex(20, 16.5),
    ], role: GlyphRole.detail),
  ]);

  static const appearance = Glyph([
    GlyphCircle(12, 12, 4.4),
    GlyphPolyline([GlyphVertex(12, 3), GlyphVertex(12, 5)]),
    GlyphPolyline([GlyphVertex(12, 19), GlyphVertex(12, 21)]),
    GlyphPolyline([GlyphVertex(3, 12), GlyphVertex(5, 12)]),
    GlyphPolyline([GlyphVertex(19, 12), GlyphVertex(21, 12)]),
    GlyphPolyline([GlyphVertex(5.6, 5.6), GlyphVertex(7, 7)]),
    GlyphPolyline([GlyphVertex(17, 17), GlyphVertex(18.4, 18.4)]),
    GlyphPolyline([GlyphVertex(18.4, 5.6), GlyphVertex(17, 7)]),
    GlyphPolyline([GlyphVertex(7, 17), GlyphVertex(5.6, 18.4)]),
  ]);

  static const info = Glyph([
    GlyphCircle(12, 12, 8.8),
    GlyphCircle(12, 8.2, 0.9, role: GlyphRole.detail, solid: true),
    GlyphPolyline([
      GlyphVertex(12, 11.4),
      GlyphVertex(12, 16.5),
    ], role: GlyphRole.detail),
  ]);

  static const refresh = Glyph([
    GlyphArc(12, 12, 7.6, -2.5, 4.8, role: GlyphRole.line),
    GlyphPolyline([
      GlyphVertex(16.2, 5.5),
      GlyphVertex(19, 7.2),
      GlyphVertex(17.5, 10.4),
    ], role: GlyphRole.line),
  ]);
}
