# History verification

Run with JDK 17 and the existing Android SDK:

```powershell
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:lintDebug --console=plain
```

The unit tests use JUnit 4.13.2 through the existing version catalog. There are 93 unit tests: 47 in `BatteryHistoryTest`, 16 in `BatteryStatsRecordAnalysisTest`, 14 in `HistoryChartTest`, and 16 in `HistorySnapshotStoreTest`. They run on the JVM against pure session, analysis, chart, and store logic without Android SQLite mocks.

The focused regression `latestDischargeIncludesBothEndpointsAndExcludesCharging` failed before the production fix with `expected:<2> but was:<1>` for used percentage. The old slice mixed the preceding charging row and omitted the final discharge row. The fixed slice includes both discharge endpoints and excludes charging. Charging-only data produces no discharge report.

Coverage includes short selected charging without latest fallback, FULL holding at full, 120-second and 121-second gaps, UNKNOWN, explicit 30-day retention and boundary checks, frozen ongoing prefixes, endpoint removal, same-second replacement, previous and following boundary changes, empty and single-point data, snapshot immutability, v5 derived index parity with `HistorySnapshot.build`, bounded suffix reads and streaming health segments, shared Long time projection, unavailable app percentages, legacy wall-clock labels in UTC and Shanghai, actual-epoch cross-day labels, chart gap bridging, and `HistorySnapshotStore` concurrency.

Pure tests, build, and lint do not verify rendered layout, SQLite migration on Android, lifecycle interaction, or navigation on a device. The parent task owns emulator acceptance, screenshots, and video. Use external SQLite fixtures through `adb` and `run-as` on the dedicated emulator because this branch adds no fixture import or exported debug component. Check older charge and discharge selection against expected endpoints, v5 derived index rebuilds (`HistorySessionIndex`, `BatteryHealthIndex`, `HistoryIndexMeta`), single-session slice loading, app expansion, light and dark themes, empty, single-point, and gap data, clearing while detail is stopped, process recreation, and bounded reads on the Home, Power Analysis, Charging Process, and Settings screens. A 1296000-row fixture represents 30 days at the fastest two-second cadence. Measure IO, first display, and repeated scrolling on that device before making a performance claim.

Remaining limits include unrecoverable exact plug events or missing screen state when sampling misses them. Health is an estimate from retained qualifying samples up to the selected end, not a saved historical health snapshot. Identical deletion and recreation cannot be distinguished without persistent identity. The feature does not archive records outside the 30-day window. Historical timezone changes remain ambiguous.

## Local check result

After extending retention to 30 days, `:app:testDebugUnitTest :app:lintDebug :app:assembleDebug` completed with zero errors. Test XML reports 93 tests (47 in `BatteryHistoryTest`, 16 in `BatteryStatsRecordAnalysisTest`, 14 in `HistoryChartTest`, and 16 in `HistorySnapshotStoreTest`), zero failures, zero errors, and zero skipped tests. Lint reports zero errors, 16 warnings, and one hint (6 `GradleDependency`, 4 `UnusedResources`, 2 `LocalContextResourcesRead`, 1 `MonochromeLauncherIcon`, 1 `UnnecessaryArrayInit`, 1 `DefaultLocale`, 1 `AndroidGradlePluginVersion`, and 1 `NewerVersionAvailable`).

The debug APK is `app/build/outputs/apk/debug/app-debug.apk` using the original application ID. The parent task may build a separate preview application ID externally for side-by-side installation.
