# Completed power-session history

`HistorySnapshot.build` copies immutable samples from the retained 30-day window, and `BatteryHistoryLoader` loads the same 30-day window through `readHistoryIndexedSnapshot`. A session starts at an actual power-connected or power-disconnected broadcast (or immediately at a `GAP` boundary after an unobserved restart flip) and stays continuous across `BackgroundService` process restarts (`captureId` changes) and device reboots while the physical power state remains unchanged. Battery FULL and NOT_CHARGING do not create physical power boundaries.

A snapshot without a prior open session or confirmed boundary cannot invent a start time on initial launch or after 30-day retention. Unknown physical power (`powerConnected = -1`) invalidates any open candidate, while an unobserved recharge/discharge cycle or power flip across a dead capture closes any open session at `SessionBoundary.GAP` (requiring at least two observed samples). Within a continuous run, sampling gaps over 120 seconds split active high-frequency energy integration (`measureCharging`, `StreamingHealthScanner`, screen-on power), whereas observed `standby` Doze intervals up to 60 minutes (`STANDBY_GAP_SECONDS`) remain connected on discharge curves and count toward screen-off duration/drain.

## Collection and storage

`BackgroundService` registers for protected system power broadcasts after recorder initialization. Broadcast samples bypass screen-settle and idle throttles. Their timestamps are captured before waiting for the sampling lock. Regular samples retain the existing two-second active and ten-second idle intervals. Sticky battery state is a snapshot, never an event.

`BatteryStatsRecorder` captures each immutable write request before placing it on one executor. Its general initialization does not change the capture ID. Only service connection starts a capture. Opening the main Activity or the floating monitor therefore leaves the active session intact.

Database version 2 adds four columns with conditional `ALTER TABLE` statements. `networkType` defaults to 0, `powerConnected` to -1, `powerEvent` to 0, and `captureId` to 0. Existing raw samples remain unchanged. A version-1 database whose table was previously dropped creates the complete version-2 table on upgrade. Clearing history now deletes rows while retaining the schema.

Network values are 0 for unknown, 1 for WLAN, and 2 for cellular. Power states are -1 for unknown, 0 for disconnected, and 1 for connected. Events are 0 for no event, 1 for actual connection, and 2 for actual disconnection. Old status-only samples cannot prove completed sessions or network types.

Network capture uses the active network and its capabilities with `ACCESS_NETWORK_STATE`. A VPN-only or ambiguous active transport remains unknown. Cellular does not identify a mobile generation. No phone-state permission is needed.

The existing second-resolution timestamp remains the primary key. A regular same-second sample cannot replace an event row. Two opposite events inside the same second can still replace each other. This storage limit can omit a very short session. The model does not invent a duration or a missing boundary.

Database version 5 adds three derived index tables in `BatteryDataSQLHelper` and bounded reads for live screens. `HistorySessionIndex` stores completed session summaries and sample bounds (`firstSampleId`, `endpointSampleId`, `firstChartTime`, `endpointChartTime`, `chartPadding`). `BatteryHealthIndex` stores qualifying charging health segments. `HistoryIndexMeta` tracks `schemaVersion`, `lastProcessedSampleId`, `openSessionStartSampleId`, `openHealthStartSampleId`, and `hasLegacyRows`. `syncDerivedIndex` advances these tables incrementally in 4,096-row chunks and falls back to `syncDerivedIndexOrdered` when timestamps or capture IDs arrive out of order.

`readHistoryIndexedSnapshot` returns `HistorySnapshot.fromIndex` with session summaries for the 30-day window without loading raw samples upfront. Opening a session loads only that session via `loadSessionForIndex`, its chart window via `readSessionSlice`, and its historical health via `readBatteryHealth`. Live screens also use bounded reads instead of `readAll`. Home reads the trailing 24-hour window (`readRecentRecords`) and backward-paged discharging usage (`readLatestDischargingUsageRecords`). Power Analysis reads the latest discharging run backward by `sampleId` (`readLatestDischargingSessionRecords`) with `readBatteryHealth`. Charging Process reads the active charging tail or latest charging run (`readLatestChargingSessionRecords`) with `readBatteryHealth`.

## Selection and analysis

`SessionRef` freezes the actual start, end, sample content, capture ID, and endpoint evidence with SHA-256 digests. `resolve` requires an exact current reference. Changed or expired records show unavailable and never fall back to a nearby or current session.

The ending event belongs to the next physical power state. The previous session reads only its timestamp and battery percentage as its endpoint. Selected analysis copies the previous sample's package, power, temperature, and status to that endpoint for interval calculations. Power and temperature averages, screen averages, and application sample-count thresholds exclude the copied endpoint. Health calculations use raw samples no later than the selected end.

History interval statistics exclude gaps over 120 seconds. The main battery chart splits paths at gaps and capture changes, and preserves every network boundary before extrema reduction. The charging power and temperature chart is omitted when its shared renderer would connect a missing interval.

## Presentation

History reuses the shared cards and one scrolling detail layout. Discharge battery paths and fills use blue for WLAN, green for cellular, and a neutral color for unknown transport. Charging paths remain green. Selected endpoints retain circular markers. Tick labels use actual timestamps, include seconds for short ranges, and use one tick for a single-point domain without expanding time.

Both detail pages use the homepage battery typography for the 40sp bold blue headline, 14sp bold primary endpoint levels, and a 13sp bold secondary date range. Duration values are bold, including values below one minute. Error and unavailable states remain visible.

The existing timestamp encoding is unchanged. Android 28 and newer stores local wall time as UTC values, which history decodes as UTC wall time. Earlier Android versions store real epochs and use the device zone. Rows have no timezone provenance, so old timezone changes cannot be reconstructed.

## Verification and limits

The local regression suite covers event-only completion, FULL, unknown power, capture changes, 30-day retention, reference identity, endpoint statistics, network-switch reduction, time labels, v5 derived index parity, bounded suffix reads, chart layout, and snapshot store transitions. Run `:app:testDebugUnitTest :app:lintDebug :app:assembleDebug` for the source checks. The suite contains 93 unit tests across `BatteryHistoryTest` (47), `BatteryStatsRecordAnalysisTest` (16), `HistoryChartTest` (14), and `HistorySnapshotStoreTest` (16). Final build and emulator checks are recorded by the coordinating task.

The banking warning has no verified cause in this revision. Accessibility flags, accessibility configuration, package identity, signing setup, overlay APIs, and screen APIs are unchanged. Only the sampling path adds power-event and active-network capture.
