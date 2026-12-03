# Recording continuity

Run check.ps1 with the installed pstack statechart.ts, a TLC JAR and a JDK 17 java executable.

    pwsh -File verification/recording/check.ps1 -StatechartScript <statechart.ts> -TlcJar <tla2tools.jar> -Java <java>

The model separates an observation queued on the writer, a committed sample, and a history read. It explores two committed observations and three recording generations. It groups accepted time only when the samples come from one uninterrupted recording interval. This model abstracts the executor to one queued observation. Generation numbers are representative identities, and a gap represents an invalid or oversized measured interval. It checks safety up to those bounds. It depends on SQLite's transaction semantics and does not model battery hardware, scheduling fairness, time-zone conversion, or the entire schema.

| Model step | Production path |
|---|---|
| Observe | BackgroundService.submitObservation |
| CommitSample and WriteFails | BatteryStatsRecorder.addItem and CaptureWrites.insert around BatteryDataSQLHelper.insert |
| ProcessStops and ServiceReconnects | BackgroundService.stopCapture and onServiceConnected |
| ReadHistory | History index reads committed rows. BatteryStatsRecordAnalysis.isInContinuousRunWith bounds observed intervals. |

The original configuration passes. Each other configuration deliberately removes a protection and must fail. The write-negative configuration leaks a queued sample into a read. The capture-negative configuration keeps the same capture after a write fails. The baseline configuration also allows statistics to use an unobserved interval.

Replay against Kotlin with the Android Gradle unit suite. CaptureWritesTest checks an actual failed insert callback and replays committed observations through HistorySnapshot. BatteryStatsRecordAnalysisTest checks a discharging gap, separate charging captures and the common charging-power result. The file-backed SQLite and emulator fault checks are separate evidence for the transaction and system boundaries.

The positive diagram in recording.mmd omits self-transitions inside a visible state. TLC checks these transitions.
