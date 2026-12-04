package altocumulus.battery.stats.utils

import org.junit.Assert.*
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class BatteryHistoryTest {
    private fun row(t: Long, connected: Int = 0, event: Int = 0, status: Int = if (connected == 1) 2 else 3,
        percentage: Int = 50, power: Int = if (connected == 1) 5000 else -2000,
        network: Int = 1, capture: Long = 1, pluggedType: Int = 0) =
        BatteryStatsItem(t, "app", status, percentage, power, 30, network, connected, event, capture, pluggedType)
    private fun snapshot(vararg rows: BatteryStatsItem, now: Long = 1000) = HistorySnapshot.build(rows.toList(), now)
    private fun complete() = listOf(row(100, event = 2), row(102, percentage = 49), row(104, 1, 1))
    private fun BatteryStatsItem.recorded(id: Long, elapsedMs: Long) =
        copy(sampleId = id, elapsedRealtimeMs = elapsedMs)

    @Test fun hiddenSessionRemainsHiddenWhenAnInteriorSampleArrivesLate() {
        val initial = listOf(
            row(100, event = 2).recorded(1, 1000),
            row(102).recorded(2, 3000),
            row(106, connected = 1, event = 1).recorded(3, 7000)
        )
        val original = HistorySnapshot.build(initial, now = 110).summaries.single()
        val updated = initial + row(104).recorded(4, 5000)
        val rebuilt = HistorySnapshot.build(updated, now = 110).summaries.single()
        assertNotEquals(original.ref.digest, rebuilt.ref.digest)
        assertEquals(original.deletionKey, rebuilt.deletionKey)
        assertTrue(HistorySnapshot.build(updated, now = 110, deletedSessions = setOf(original.deletionKey)).sessions.isEmpty())
        assertTrue(HistorySnapshot.build(initial, now = 110, deletedSessions = setOf(original.ref.toDeletedKey())).sessions.isEmpty())
    }

    @Test fun reconnectAndRebootDoNotEstablishAgeFromBriefObservations() {
        val lastBootUptime = 2_000_000L
        assertNull(historyRetentionCutoff(1, lastBootUptime + 10_000))
        assertNull(historyRetentionCutoff(1, 1_000))
        assertNull(historyRetentionCutoff(2, 1_000, sequenceOf(1 to lastBootUptime)))
    }

    @Test fun wallClockRollbackKeepsBoundaryOrderDurationAndActualChartDates() {
        val open = row(6600, 1, 1, percentage = 32).recorded(1, 1000)
        val middle = row(4800, 1, percentage = 36).recorded(2, 901000)
        val close = row(4801, 0, 2, percentage = 38).recorded(3, 1801000)
        val data = snapshot(close, open, middle, now = 4805)
        val session = data.sessions.single()
        assertEquals(6600L, session.ref.firstTimestamp)
        assertEquals(4801L, session.ref.lastTimestamp)
        assertEquals(1800L, session.duration)
        val chart = data.chart(session)
        assertEquals(1800L, chart.durationSeconds)
        assertEquals(listOf(6600L, 4800L, 4801L), chart.tickTimes().map(chart::wallTimeAt))
        assertEquals(0.5f, chart.x(901000), 0.001f)
    }

    @Test fun sameSecondBoundariesHaveSeparateIdentitiesAndTombstones() {
        val rows = (0L..4L).map { i ->
            val connected = if (i % 2L == 0L) 1 else 0
            row(100, connected, if (connected == 1) 1 else 2).recorded(i + 1, 3000 + i * 100)
        }
        val snapshot = HistorySnapshot.build(rows, 101)
        assertEquals(4, snapshot.sessions.size)
        val charging = snapshot.sessions.filter { it.ref.kind == SessionKind.CHARGING }
        assertNotEquals(charging.first().ref, charging.last().ref)
        for (session in charging) {
            assertEquals(session, snapshot.resolve(session.ref))
            assertEquals(1, snapshot.chart(session).baseLayout.selectedSegments.size)
        }
        val hidden = charging.first().ref
        val filtered = HistorySnapshot.build(rows, 101, setOf(hidden.toDeletedKey()))
        assertNull(filtered.resolve(hidden))
        assertEquals(charging.last(), filtered.resolve(charging.last().ref))
    }

    @Test fun nearbyStickySamplesOnEitherSideDoNotEraseConfirmedBoundaries() {
        val data = snapshot(
            row(100, 1, 1).recorded(1, 1000),
            row(102, 0).recorded(2, 3000),
            row(104, 1).recorded(3, 5000),
            row(159, 0).recorded(4, 60000),
            row(160, 0, 2).recorded(5, 61000)
        )
        val session = data.sessions.single()
        assertEquals(listOf(1L, 3L), session.samples.map { it.sampleId })
        assertEquals(5L, session.endpoint.sampleId)
    }

    @Test fun reversalAndCaptureChangesKeepObservedSessionsHonest() {
        val open = row(100, 1, 1).recorded(1, 1000)
        val established = row(103, 1).recorded(2, 4000)
        val reversal = row(110, 0).recorded(3, 11000)
        val resumed = row(112, 1).recorded(4, 13000)
        val close = row(160, 0, 2).recorded(5, 61000)

        // Sticky reversal that settles within 5s does not destroy the ongoing charging session.
        val jittered = snapshot(open, established, reversal, resumed, close).sessions.single()
        assertEquals(listOf(1L, 2L, 4L), jittered.samples.map { it.sampleId })
        assertEquals(5L, jittered.endpoint.sampleId)

        // Persistent opposite power across >5s closes at the first opposite sample (missed broadcast).
        val disc2 = row(120, 0).recorded(6, 21000)
        val nextPlug = row(200, 1, 1).recorded(7, 101000)
        val missedBroadcast = snapshot(open, established, reversal, disc2, nextPlug).sessions
        assertEquals(listOf(SessionKind.CHARGING, SessionKind.DISCHARGING), missedBroadcast.map { it.ref.kind })
        assertEquals(3L, missedBroadcast[0].endpoint.sampleId)
        assertEquals(SessionBoundary.STATE_CHANGE, missedBroadcast[0].ref.end)
        assertEquals(listOf(3L, 6L), missedBroadcast[1].samples.map { it.sampleId })
        assertEquals(7L, missedBroadcast[1].endpoint.sampleId)
        // Verify single-session indexed loader (with initialOpenBoundary + finishBoundary) resolves BOTH missed-broadcast S1 & S2.
        for (target in missedBroadcast) {
            val loader = StreamingSessionScanner(collectSamples = true, initialOpenBoundary = target.ref.start)
            val slice = listOf(open, established, reversal, disc2, nextPlug).filter {
                it.sampleId in target.samples.first().sampleId..target.endpoint.sampleId
            }
            var resolved: Session? = null
            for (item in slice) {
                val emitted = loader.accept(HistorySample.from(item))
                if (emitted?.indexed?.summary?.ref == target.ref) {
                    resolved = emitted.session
                    break
                }
            }
            if (resolved == null) {
                resolved = loader.finishBoundary(target.ref.end)?.takeIf { it.indexed.summary.ref == target.ref }?.session
            }
            assertEquals(target, resolved)
        }

        // Immediate capture jump onto an opposite event closes observed prefix at GAP without inventing gap end.
        val gapEnded = snapshot(open, established, close.copy(captureId = 2)).sessions.single()
        assertEquals(103L, gapEnded.ref.lastTimestamp)
        assertEquals(SessionBoundary.GAP, gapEnded.ref.end)

        val observedEdge = snapshot(open, established, close.copy(batteryPercentage = -1)).sessions.single()
        assertEquals(-1, observedEdge.summary.lastPercentage)
    }

    @Test fun migratedRowsPreserveLegacyRefsAndDeletionKeysAlongsideUtcRows() {
        val legacy = complete()
        val legacySnapshot = HistorySnapshot.build(legacy, 1000)
        val legacyRef = legacySnapshot.sessions.single().ref
        val migrated = legacy.mapIndexed { i, item -> item.copy(sampleId = i.toLong() + 1) }
        val current = listOf(
            row(99, 1, 1, capture = 2).recorded(4, 3000),
            row(101, 0, 2, capture = 2).recorded(5, 5000)
        )
        val snapshot = HistorySnapshot.build(migrated + current, 102, legacyNow = 1000)
        assertEquals(2, snapshot.sessions.size)
        assertFalse(snapshot.resolve(legacyRef)!!.usesUtcTime)
        val deleted = HistorySnapshot.build(migrated + current, 102, setOf(legacyRef.toDeletedKey()), legacyNow = 1000)
        assertEquals(true, deleted.sessions.single().usesUtcTime)
    }

    @Test fun currentCandidateNeverAppears() {
        assertTrue(snapshot(row(100, event = 2), row(102)).sessions.isEmpty())
    }
    @Test fun statusOnlyLegacyDataCannotProvePowerEvents() {
        assertTrue(snapshot(BatteryStatsItem(100, "app", 3, 50, -2000, 30),
            BatteryStatsItem(102, "app", 2, 50, 5000, 30)).sessions.isEmpty())
    }
    @Test fun initialSnapshotIsNotAnEvent() {
        assertTrue(snapshot(row(100), row(102, 1, 1)).sessions.isEmpty())
    }
    @Test fun actualEventsCompletePrecedingPhysicalPowerSession() {
        val session = HistorySnapshot.build(complete(), 1000).sessions.single()
        assertEquals(SessionKind.DISCHARGING, session.ref.kind)
        assertEquals(4L, session.duration)
        assertEquals(listOf(100L, 102L), session.samples.map { it.timestamp })
        assertEquals(104L, session.endpoint.timestamp)
    }
    @Test fun endpointPowerAndAppDoNotEnterPreviousStatistics() {
        val rows = (0..11).map { row(100L + it * 2, event = if (it == 0) 2 else 0) } +
            row(124, 1, 1, power = 999999).copy(packageName = "next.app")
        val data = HistorySnapshot.build(rows, 1000)
        val report = data.analysis(data.sessions.single()).analyzePowerConsumption(5000)
        assertFalse(report.appStats.containsKey("next.app"))
        assertEquals(2000, report.screenOn.averagePower)
        assertEquals(24L, report.screenOn.duration)
    }
    @Test fun shortChargingHistoryShowsObservedPowerTemperatureAndDuration() {
        val rows = listOf(
            row(100, 1, 1, percentage = 44, power = 3000).copy(batteryTemperature = 27),
            row(130, 1, percentage = 45, power = 5000).copy(batteryTemperature = 29),
            row(160, 0, 2, percentage = 46, power = -2000)
        )
        val snapshot = HistorySnapshot.build(rows, 1000)
        val session = snapshot.sessions.single()
        val stats = snapshot.analysis(session).analyzeCharging().chargingStats
        assertEquals(60L, stats.duration)
        assertEquals(2, stats.percentageDifference)
        assertEquals(5000, stats.maxPower)
        assertEquals(4000, stats.averagePower)
        assertEquals(29, stats.maxTemperature)
        assertEquals(28, stats.averageTemperature)
    }
    @Test fun confirmedEdgeWithNoLevelPreservesBothPhysicalSessions() {
        val observations = listOf(
            row(100, 1, 1, percentage = 44, power = 3000),
            row(110, 1, percentage = 45, power = 4000),
            row(120, 0, 2, percentage = -1, power = UNAVAILABLE_POWER_MW),
            row(130, 0, percentage = 45),
            row(140, 1, 1, percentage = 44)
        ).mapIndexed { index, item ->
            item.copy(elapsedRealtimeMs = item.timestamp * 1000, sampleId = index + 1L)
        }
        val snapshot = HistorySnapshot.build(observations, 1000)
        assertEquals(listOf(SessionKind.CHARGING, SessionKind.DISCHARGING), snapshot.sessions.map { it.ref.kind })
        val charge = snapshot.sessions.first()
        assertEquals(20L, charge.duration)
        assertEquals(-1, charge.summary.lastPercentage)
        assertEquals(-1, snapshot.sessions.last().summary.firstPercentage)
        assertTrue(HistoryFilterSpec(HistoryFilterTier.EXTENDED).matches(charge.summary))
        val stats = snapshot.analysis(charge).analyzeCharging().chargingStats
        assertEquals(10L, stats.duration)
        assertEquals(3500, stats.averagePower)
        assertNull(stats.percentageDifference)
    }
    @Test fun chargingSummaryIncludesEventEndLevelAndTimeWithoutOppositePower() {
        val rows = (0..11).map { row(100L + it * 2, 1, if (it == 0) 1 else 0, percentage = 10 + it,
                power = if (it == 11) 17000 else 5000).copy(batteryTemperature = if (it == 11) 90 else 30) } +
            row(124, 0, 2, percentage = 22, power = -999999)
        val data = HistorySnapshot.build(rows, 1000)
        val report = data.analysis(data.sessions.single()).analyzeCharging().chargingStats
        assertEquals(24L, report.duration)
        assertEquals(12, report.percentageDifference)
        assertEquals(5545, report.averagePower)
        assertEquals(35, report.averageTemperature)
    }
    @Test fun fullAndNotChargingDoNotEndPhysicalCharging() {
        val data = snapshot(row(100, 1, 1), row(102, 1, status = 5), row(104, 1, status = 4), row(106, 0, 2))
        assertEquals(1, data.sessions.size)
        assertEquals(SessionKind.CHARGING, data.sessions.single().ref.kind)
        assertEquals(6L, data.sessions.single().duration)
    }
    @Test fun longGapDoesNotFabricateCompletion() {
        assertTrue(snapshot(row(100, event = 2), row(500)).sessions.isEmpty())
    }
    @Test fun sameCaptureGapCanFinishOnlyAtActualEventAndChartBreaks() {
        val data = snapshot(row(100, event = 2), row(102), row(500), row(502, 1, 1))
        val session = data.sessions.single()
        assertEquals(402L, session.duration)
        assertEquals(2, data.chart(session).selectedRuns.size)
        assertEquals(4L, data.analysis(session).analyzePowerConsumption(5000).screenOn.duration)
    }
    @Test fun unknownPhysicalStateInvalidatesCandidate() {
        assertTrue(snapshot(row(100, event = 2), row(102, -1), row(104), row(106, 1, 1)).sessions.isEmpty())
    }
    @Test fun unknownChargeStatusDoesNotReplacePhysicalEvidence() {
        assertEquals(1, snapshot(row(100, event = 2), row(102, status = 1), row(104, 1, 1)).sessions.size)
    }
    @Test fun unobservedStateChangeCannotFinishCandidate() {
        assertTrue(snapshot(row(100, event = 2), row(102, 1), row(104, 1, 1)).sessions.isEmpty())
    }
    @Test fun samePowerAcrossRestartPreservesPhysicalSession() {
        val data = snapshot(
            row(100, event = 2, percentage = 100, capture = 1).copy(bootCount = 103).recorded(1, 1_000),
            row(102, percentage = 99, capture = 1).copy(bootCount = 103).recorded(2, 3_000),
            row(200, percentage = 85, capture = 2).copy(bootCount = 103).recorded(3, 101_000),
            row(300, 1, 1, percentage = 67, capture = 2).copy(bootCount = 103).recorded(4, 201_000)
        )
        val session = data.sessions.single()
        assertEquals(SessionKind.DISCHARGING, session.ref.kind)
        assertEquals(100, session.summary.firstPercentage)
        assertEquals(67, session.summary.lastPercentage)
        assertEquals(200L, session.duration)
    }
    @Test fun restartOnOppositePowerClosesObservedSessionAtGapAndStartsNext() {
        val data = snapshot(
            row(100, event = 2, capture = 1).recorded(1, 1_000),
            row(102, capture = 1).recorded(2, 3_000),
            row(150, 1, capture = 2).recorded(3, 51_000),
            row(200, 0, 2, capture = 2).recorded(4, 101_000)
        )
        assertEquals(2, data.sessions.size)
        assertEquals(SessionBoundary.GAP, data.sessions[0].ref.end)
        assertEquals(SessionBoundary.GAP, data.sessions[1].ref.start)
        assertEquals(SessionBoundary.STATE_CHANGE, data.sessions[1].ref.end)
    }
    @Test fun multipleLowMemoryRestartsPreserveCompleteDischargeSession() {
        val rows = listOf(
            row(1000, connected = 0, event = 2, percentage = 85, capture = 10).copy(bootCount = 103).recorded(1, 100_000),
            row(1002, connected = 0, percentage = 85, capture = 10).copy(bootCount = 103).recorded(2, 102_000),
            row(1800, connected = 0, percentage = 79, capture = 11).copy(bootCount = 103).recorded(3, 900_000),
            row(1810, connected = 0, percentage = 78, capture = 12).copy(bootCount = 103).recorded(4, 910_000),
            row(3900, connected = 0, percentage = 69, capture = 13).copy(bootCount = 103).recorded(5, 3_000_000),
            row(4000, connected = 0, percentage = 68, capture = 14).copy(bootCount = 103).recorded(6, 3_100_000),
            row(7180, connected = 1, event = 1, percentage = 60, capture = 14).copy(bootCount = 103).recorded(7, 6_280_000)
        )
        val data = HistorySnapshot.build(rows, now = 7200)
        val session = data.sessions.single()
        assertEquals(SessionKind.DISCHARGING, session.ref.kind)
        assertEquals(6180L, session.duration)
        assertEquals(85, session.summary.firstPercentage)
        assertEquals(60, session.summary.lastPercentage)
    }
    @Test fun offlineChargeWhileServiceDeadSplitsViaGap() {
        val rows = listOf(
            row(100, connected = 0, event = 2, percentage = 80, capture = 1).recorded(1, 1_000),
            row(1000, connected = 0, percentage = 75, capture = 1).recorded(2, 901_000),
            row(2500, connected = 0, percentage = 90, capture = 2).recorded(3, 2_401_000),
            row(5000, connected = 1, event = 1, percentage = 60, capture = 2).recorded(4, 4_901_000)
        )
        val data = HistorySnapshot.build(rows, now = 6000)
        assertEquals(2, data.sessions.size)
        assertEquals(80 to 75, data.sessions[0].summary.firstPercentage to data.sessions[0].summary.lastPercentage)
        assertEquals(SessionBoundary.GAP, data.sessions[0].ref.end)
        assertEquals(90 to 60, data.sessions[1].summary.firstPercentage to data.sessions[1].summary.lastPercentage)
        assertEquals(SessionBoundary.GAP, data.sessions[1].ref.start)
        assertEquals(SessionBoundary.STATE_CHANGE, data.sessions[1].ref.end)
    }
    @Test fun isolatedInvalidPercentageDoesNotClearOpenSession() {
        val rows = listOf(
            row(100, connected = 0, event = 2, percentage = 80, capture = 1).recorded(1, 1_000),
            row(102, connected = 0, percentage = 79, capture = 1).recorded(2, 3_000),
            row(104, connected = 0, percentage = -1, capture = 1).recorded(3, 5_000),
            row(106, connected = 0, percentage = 78, capture = 1).recorded(4, 7_000),
            row(108, connected = 1, event = 1, percentage = 78, capture = 1).recorded(5, 9_000)
        )
        val session = HistorySnapshot.build(rows, now = 200).sessions.single()
        assertEquals(listOf(1L, 2L, 4L), session.samples.map { it.sampleId })
        assertEquals(8L, session.duration)
    }
    @Test fun eventAfterRestartCanStartNewCompleteSession() {
        val data = snapshot(row(100, event = 2), row(102, 1, 1, capture = 2), row(104, 0, 2, capture = 2))
        assertEquals(1, data.sessions.size)
        assertEquals(102L, data.sessions.single().ref.firstTimestamp)
    }
    @Test fun thirtyDayRetentionCannotInventStart() {
        val now = HISTORY_WINDOW_SECONDS + 101
        assertTrue(snapshot(row(100, event = 2), row(102), row(104, 1, 1), now = now).sessions.isEmpty())
    }
    @Test fun thirtyDayBoundaryRetains29DaySessionAndDropsPreCutoffSession() {
        val now = 40L * 24 * 3600
        val preCutoffStart = now - 30L * 24 * 3600 - 1
        val retainedStart = now - 29L * 24 * 3600
        val preCutoffRows = listOf(
            row(preCutoffStart, connected = 0, event = 2, capture = 1).recorded(1, 1_000),
            row(preCutoffStart + 2, connected = 0, percentage = 49, capture = 1).recorded(2, 3_000),
            row(preCutoffStart + 4, connected = 1, event = 1, capture = 1).recorded(3, 5_000)
        )
        val retainedRows = listOf(
            row(retainedStart, connected = 0, event = 2, capture = 2).recorded(4, 1_000),
            row(retainedStart + 2, connected = 0, percentage = 49, capture = 2).recorded(5, 3_000),
            row(retainedStart + 4, connected = 1, event = 1, capture = 2).recorded(6, 5_000)
        )
        assertTrue(HistorySnapshot.build(preCutoffRows, now).sessions.isEmpty())
        val retained = HistorySnapshot.build(preCutoffRows + retainedRows, now)
        assertEquals(1, retained.sessions.size)
        assertEquals(retainedStart, retained.sessions.single().ref.firstTimestamp)
    }
    @Test fun mutationDeletionExpiryAndEndpointChangeRejectIdentity() {
        val rows = complete()
        val ref = HistorySnapshot.build(rows, 1000).sessions.single().ref
        assertNull(HistorySnapshot.build(rows.map { if (it.timestamp == 102L) it.copy(networkType = 2) else it }, 1000).resolve(ref))
        assertNull(HistorySnapshot.build(rows.map { if (it.timestamp == 102L) it.copy(pluggedType = 4) else it }, 1000).resolve(ref))
        assertNull(HistorySnapshot.build(rows.drop(1), 1000).resolve(ref))
        assertNull(HistorySnapshot.build(rows, HISTORY_WINDOW_SECONDS + 101).resolve(ref))
        assertNull(HistorySnapshot.build(rows.dropLast(1) + rows.last().copy(powerEvent = 0), 1000).resolve(ref))
        assertNull(HistorySnapshot.build(rows.dropLast(1) + rows.last().copy(batteryPercentage = 49), 1000).resolve(ref))
    }
    @Test fun futureSamplesCannotChangeCompletedSelectionOrHealth() {
        val rows = complete().map { if (it.powerEvent == 1) it.copy(batteryPercentage = 10) else it }
        val before = HistorySnapshot.build(rows, 1000)
        val future = (0..110).map { row(200L + it * 2, 1, percentage = 10 + it * 80 / 110, power = 20000) }
        val after = HistorySnapshot.build(rows + future, 1000)
        val selected = after.resolve(before.sessions.single().ref)!!
        assertEquals(0, after.analysis(selected).analyzeCharging().batteryHealth.sampleSize)
        assertTrue(BatteryStatsRecordAnalysis(rows + future).analyzeCharging().batteryHealth.sampleSize > 0)
    }
    @Test fun networkSwitchesSurviveLongChartSimplification() {
        val rows = (0..2000).map { row(100L + it * 2, event = if (it == 0) 2 else 0,
            network = if (it == 1001) 2 else 1) } + row(4102, 1, 1)
        val data = HistorySnapshot.build(rows, 5000)
        val chart = data.chart(data.sessions.single())
        assertEquals(listOf(1, 2, 1), chart.selectedRuns.map { it.first().networkType })
        assertTrue(chart.selectedRuns.flatten().any { it.timestamp == 2102L })
        assertTrue(chart.selectedRuns.flatten().size < rows.size)
    }
    @Test fun shortZeroChangeOnlyMatchesEqualLevelUnderTenMinutes() {
        for (duration in listOf(599L, 600L)) {
            for (endLevel in listOf(49, 50)) {
                val data = snapshot(row(100, event = 2), row(100 + duration, 1, 1, percentage = endLevel))
                val summary = data.sessions.single().summary
                assertEquals(duration < 600L && endLevel == 50, summary.isShortZeroChange)
                assertEquals(data.sessions.single(), data.resolve(summary.ref))
            }
        }
    }

    @Test fun visibleHistorySessionsFiltersShortZeroChangeSessions() {
        val data = snapshot(
            row(100, connected = 0, event = 2, percentage = 80),
            row(400, connected = 1, event = 1, percentage = 80),
            row(1100, connected = 0, event = 2, percentage = 80),
            row(1500, connected = 1, event = 1, percentage = 79),
            now = 2000
        )
        val unfiltered = HistoryData(data).sessions
        assertEquals(3, unfiltered.size)
        assertEquals(
            listOf(1100L, 400L),
            visibleHistorySessions(unfiltered, HistoryFilterSpec(tier = HistoryFilterTier.STANDARD)).map { it.ref.firstTimestamp }
        )
        assertEquals(
            listOf(1100L, 400L, 100L),
            visibleHistorySessions(unfiltered, HistoryFilterSpec(tier = HistoryFilterTier.OFF)).map { it.ref.firstTimestamp }
        )
    }

    @Test fun historySessionGroupsFiltersAndCountsShortZeroChangeSessions() {
        val data = snapshot(
            row(100, connected = 0, event = 2, percentage = 80),
            row(400, connected = 1, event = 1, percentage = 80),
            row(1100, connected = 0, event = 2, percentage = 80),
            row(1500, connected = 1, event = 1, percentage = 79),
            now = 2000
        )
        val unfiltered = HistoryData(data).sessions
        assertEquals(3, unfiltered.size)

        val filtered = historySessionGroups(unfiltered, HistoryFilterSpec(tier = HistoryFilterTier.STANDARD)) { "day-$it" }
        assertEquals(1, filtered.hiddenCount)
        assertEquals(listOf(1100L, 400L), filtered.groups.values.flatten().map { it.ref.firstTimestamp })

        val shownAll = historySessionGroups(unfiltered, HistoryFilterSpec(tier = HistoryFilterTier.OFF)) { "day-$it" }
        assertEquals(0, shownAll.hiddenCount)
        assertEquals(listOf(1100L, 400L, 100L), shownAll.groups.values.flatten().map { it.ref.firstTimestamp })
    }

    @Test fun chargeSourceFromSamplesClassifiesLegacyConnectLagWiredAndDischarging() {
        val sample = { plugged: Int -> HistorySample.from(row(100, connected = 1, pluggedType = plugged)) }
        assertEquals(ChargeSource.UNKNOWN, chargeSourceFromSamples(SessionKind.CHARGING, listOf(sample(0), sample(0))))
        assertEquals(ChargeSource.WIRELESS, chargeSourceFromSamples(SessionKind.CHARGING, listOf(sample(0), sample(4), sample(4))))
        assertEquals(ChargeSource.WIRED, chargeSourceFromSamples(SessionKind.CHARGING, listOf(sample(1), sample(1))))
        assertEquals(ChargeSource.WIRELESS, chargeSourceFromSamples(SessionKind.CHARGING, listOf(sample(1), sample(4))))
        assertEquals(ChargeSource.UNKNOWN, chargeSourceFromSamples(SessionKind.DISCHARGING, listOf(sample(4), sample(4))))
    }

    @Test fun filterSpecAppliesTiersAndWirelessChargingToggle() {
        fun makeSummary(
            kind: SessionKind,
            start: Long,
            duration: Long,
            firstPct: Int,
            lastPct: Int,
            source: ChargeSource = ChargeSource.WIRED
        ): HistorySessionSummary {
            val ref = SessionRef(
                kind = kind,
                firstTimestamp = start,
                lastTimestamp = start + duration,
                sampleCount = 2,
                digest = "d-$start",
                previousDigest = "p-$start",
                followingDigest = "f-$start",
                start = SessionBoundary.STATE_CHANGE,
                end = SessionBoundary.STATE_CHANGE
            )
            return HistorySessionSummary(ref, firstPct, lastPct, source)
        }

        val longTrickleZero = makeSummary(SessionKind.CHARGING, 100, 51 * 60L, 100, 100, ChargeSource.WIRED)
        val fastCharge = makeSummary(SessionKind.CHARGING, 200, 4 * 60L, 51, 61, ChargeSource.WIRED)
        val tinyCharge1 = makeSummary(SessionKind.CHARGING, 300, 6 * 60L, 66, 68, ChargeSource.WIRED)
        val tinyCharge2 = makeSummary(SessionKind.CHARGING, 400, 12 * 60L, 65, 69, ChargeSource.WIRED)
        val tinyDischarge = makeSummary(SessionKind.DISCHARGING, 500, 51 * 60L, 67, 63, ChargeSource.UNKNOWN)
        val overnightStandby = makeSummary(SessionKind.DISCHARGING, 600, 3 * 3600L, 80, 77, ChargeSource.UNKNOWN)
        val wirelessCharge = makeSummary(SessionKind.CHARGING, 700, 30 * 60L, 40, 70, ChargeSource.WIRELESS)
        val legacyCharge = makeSummary(SessionKind.CHARGING, 800, 30 * 60L, 40, 70, ChargeSource.UNKNOWN)
        val discharging = makeSummary(SessionKind.DISCHARGING, 900, 30 * 60L, 80, 60, ChargeSource.UNKNOWN)

        val defaults = HistoryFilterSpec()
        assertEquals(HistoryFilterTier.STANDARD, defaults.tier)
        assertFalse(defaults.hideWirelessCharging)
        assertTrue(defaults.matches(wirelessCharge))

        val off = HistoryFilterSpec(HistoryFilterTier.OFF, hideWirelessCharging = false)
        assertFalse(off.isFilteringActive)
        assertTrue(off.matches(wirelessCharge))

        val standard = HistoryFilterSpec(HistoryFilterTier.STANDARD, hideWirelessCharging = false)
        assertTrue(standard.isFilteringActive)
        assertTrue(standard.matches(longTrickleZero))
        assertTrue(standard.matches(fastCharge))
        assertTrue(standard.matches(tinyCharge1))
        assertTrue(standard.matches(tinyCharge2))
        assertTrue(standard.matches(tinyDischarge))
        assertTrue(standard.matches(overnightStandby))

        val extended = HistoryFilterSpec(HistoryFilterTier.EXTENDED, hideWirelessCharging = false)
        assertTrue(extended.isFilteringActive)
        assertFalse(extended.matches(longTrickleZero))
        assertTrue(extended.matches(fastCharge))
        assertFalse(extended.matches(tinyCharge1))
        assertFalse(extended.matches(tinyCharge2))
        assertFalse(extended.matches(tinyDischarge))
        assertTrue(extended.matches(overnightStandby))

        val hideWirelessOff = HistoryFilterSpec(HistoryFilterTier.OFF, hideWirelessCharging = true)
        assertTrue(hideWirelessOff.isFilteringActive)
        assertFalse(hideWirelessOff.matches(wirelessCharge))
        assertTrue(hideWirelessOff.matches(fastCharge))
        assertTrue(hideWirelessOff.matches(legacyCharge))
        assertTrue(hideWirelessOff.matches(discharging))
        assertTrue(hideWirelessOff.matches(longTrickleZero))
    }

    @Test fun filterTierFromStorageFallsBackToLegacyPreference() {
        assertEquals(HistoryFilterTier.OFF, HistoryFilterTier.fromStorage("off", legacyEnabled = true))
        assertEquals(HistoryFilterTier.STANDARD, HistoryFilterTier.fromStorage("standard", legacyEnabled = false))
        assertEquals(HistoryFilterTier.EXTENDED, HistoryFilterTier.fromStorage("extended", legacyEnabled = false))
        assertEquals(HistoryFilterTier.STANDARD, HistoryFilterTier.fromStorage(null, legacyEnabled = true))
        assertEquals(HistoryFilterTier.OFF, HistoryFilterTier.fromStorage(null, legacyEnabled = false))
    }

    @Test fun tombstoneDeletesMiddleSessionWithoutMutatingAdjacentSessionsOrChartContext() {
        val rows = listOf(
            row(100, connected = 0, event = 2, percentage = 90),
            row(160, connected = 0, percentage = 85),
            row(200, connected = 1, event = 1, percentage = 80, pluggedType = 4),
            row(260, connected = 1, percentage = 85, pluggedType = 4),
            row(300, connected = 0, event = 2, percentage = 90),
            row(360, connected = 0, percentage = 88),
            row(400, connected = 1, event = 1, percentage = 85, pluggedType = 1)
        )
        val full = HistorySnapshot.build(rows, now = 500)
        assertEquals(3, full.sessions.size)
        val prevBefore = full.sessions[0]
        val middle = full.sessions[1]
        val nextBefore = full.sessions[2]
        assertEquals(ChargeSource.WIRELESS, middle.summary.chargeSource)

        val after = HistorySnapshot.build(rows, now = 500, deletedSessions = setOf(middle.ref.toDeletedKey()))
        assertEquals(2, after.sessions.size)
        assertNull(after.resolve(middle.ref))

        val prevAfter = after.resolve(prevBefore.ref)!!
        val nextAfter = after.resolve(nextBefore.ref)!!
        assertEquals(prevBefore.ref.digest, prevAfter.ref.digest)
        assertEquals(prevBefore.samples, prevAfter.samples)
        assertEquals(prevBefore.endpoint, prevAfter.endpoint)
        assertEquals(nextBefore.ref.digest, nextAfter.ref.digest)
        assertEquals(nextBefore.samples, nextAfter.samples)
        assertEquals(nextBefore.endpoint, nextAfter.endpoint)

        val prevChartBefore = full.chart(prevBefore)
        val prevChartAfter = after.chart(prevAfter)
        assertEquals(prevChartBefore.contextRuns, prevChartAfter.contextRuns)
        assertEquals(prevChartBefore.selectedRuns, prevChartAfter.selectedRuns)

        val nextChartBefore = full.chart(nextBefore)
        val nextChartAfter = after.chart(nextAfter)
        assertEquals(nextChartBefore.contextRuns, nextChartAfter.contextRuns)
        assertEquals(nextChartBefore.selectedRuns, nextChartAfter.selectedRuns)
    }

    @Test fun selectionModeHandlesLifecycleBatchPruneAndDeletingLocks() {
        val k1 = DeletedSessionKey(SessionKind.CHARGING, 100, 200, "a")
        val k2 = DeletedSessionKey(SessionKind.DISCHARGING, 200, 300, "b")
        val k3 = DeletedSessionKey(SessionKind.CHARGING, 300, 400, "c")

        val idle: HistorySelectionMode = HistorySelectionMode.Idle
        assertFalse(idle.isActive)
        assertSame(idle, idle.toggle(k1))
        assertSame(idle, idle.toggleBatch(listOf(k1)))
        assertSame(idle, idle.requestDelete())
        assertSame(idle, idle.dismissDelete())
        assertNull(idle.beginDelete())
        assertSame(idle, idle.failDelete())
        assertSame(idle, idle.pruneToVisible(setOf(k1)))

        val entered = idle.enter(k1) as HistorySelectionMode.Editing
        assertTrue(entered.isActive)
        assertEquals(setOf(k1), entered.selectedKeys)
        assertNull(entered.beginDelete())

        val toggled = entered.toggle(k2) as HistorySelectionMode.Editing
        assertEquals(setOf(k1, k2), toggled.selectedKeys)
        assertEquals(setOf(k2), (toggled.toggle(k1) as HistorySelectionMode.Editing).selectedKeys)

        val batchAll = entered.toggleBatch(listOf(k1, k2)) as HistorySelectionMode.Editing
        assertEquals(setOf(k1, k2), batchAll.selectedKeys)
        val batchNone = batchAll.toggleBatch(listOf(k1, k2)) as HistorySelectionMode.Editing
        assertEquals(emptySet<DeletedSessionKey>(), batchNone.selectedKeys)
        assertSame(batchNone, batchNone.toggleBatch(emptyList()))
        assertSame(batchNone, batchNone.requestDelete())
        assertNull(batchNone.beginDelete())

        val allSelected = entered.toggleBatch(listOf(k1, k2, k3)) as HistorySelectionMode.Editing
        assertEquals(setOf(k1, k2, k3), allSelected.selectedKeys)

        val confirming = allSelected.requestDelete() as HistorySelectionMode.Confirming
        assertEquals(allSelected.selectedKeys, confirming.selectedKeys)
        assertSame(confirming, confirming.toggle(k1))
        assertSame(confirming, confirming.toggleBatch(listOf(k1, k2)))
        assertEquals(allSelected, confirming.dismissDelete())
        assertEquals(allSelected, confirming.exit())
        assertNull(confirming.dismissDelete().beginDelete())

        val prunedWithConfirm = confirming.pruneToVisible(setOf(k1, k3)) as HistorySelectionMode.Confirming
        assertEquals(setOf(k1, k3), prunedWithConfirm.selectedKeys)
        val prunedEmpty = confirming.pruneToVisible(emptySet()) as HistorySelectionMode.Editing
        assertTrue(prunedEmpty.selectedKeys.isEmpty())
        assertNull(prunedEmpty.beginDelete())

        val deleting = checkNotNull(confirming.beginDelete())
        assertEquals(confirming.selectedKeys, deleting.selectedKeys)
        assertSame(deleting, deleting.exit())
        assertSame(deleting, deleting.enter(k2))
        assertSame(deleting, deleting.toggle(k1))
        assertSame(deleting, deleting.toggleBatch(listOf(k1, k2)))
        assertSame(deleting, deleting.requestDelete())
        assertSame(deleting, deleting.dismissDelete())
        assertNull(deleting.beginDelete())
        assertSame(deleting, deleting.pruneToVisible(emptySet()))

        val recovered = deleting.failDelete() as HistorySelectionMode.Editing
        assertEquals(setOf(k1, k2, k3), recovered.selectedKeys)

        val exited = recovered.exit()
        assertEquals(HistorySelectionMode.Idle, exited)
        assertFalse(exited.isActive)
    }

    @Test fun historySessionTitleFormatsAllDeltaDirections() {
        assertEquals("充入 25%", historySessionTitle(SessionKind.CHARGING, 20, 45))
        assertEquals("回落 3%", historySessionTitle(SessionKind.CHARGING, 45, 42))
        assertEquals("充电 0%", historySessionTitle(SessionKind.CHARGING, 50, 50))
        assertEquals("使用 18%", historySessionTitle(SessionKind.DISCHARGING, 80, 62))
        assertEquals("回升 2%", historySessionTitle(SessionKind.DISCHARGING, 60, 62))
        assertEquals("放电 0%", historySessionTitle(SessionKind.DISCHARGING, 60, 60))
    }

    @Test fun historySessionHeadlineFormatsAllDeltaDirections() {
        assertEquals("充入了25%的电量", historySessionHeadline(SessionKind.CHARGING, 20, 45))
        assertEquals("电量回落了3%", historySessionHeadline(SessionKind.CHARGING, 45, 42))
        assertEquals("充入了0%的电量", historySessionHeadline(SessionKind.CHARGING, 50, 50))
        assertEquals("使用了18%的电量", historySessionHeadline(SessionKind.DISCHARGING, 80, 62))
        assertEquals("电量回升了2%", historySessionHeadline(SessionKind.DISCHARGING, 60, 62))
        assertEquals("使用了0%的电量", historySessionHeadline(SessionKind.DISCHARGING, 60, 60))
    }

    private fun utcSeconds(year: Int, month: Int, day: Int, hour: Int = 0, minute: Int = 0): Long =
        Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            clear()
            set(year, month - 1, day, hour, minute, 0)
        }.timeInMillis / 1000

    @Test fun historyDayHeadingFormatsRelativeDatesAndTimeZones() {
        val shanghai = TimeZone.getTimeZone("Asia/Shanghai")
        val utc = TimeZone.getTimeZone("UTC")
        val jan1NoonUtc = utcSeconds(2026, 1, 1, 12, 0)
        val dec31LateUtc = utcSeconds(2025, 12, 31, 23, 0)
        val dec30NoonUtc = utcSeconds(2025, 12, 30, 12, 0)
        val nov15NoonUtc = utcSeconds(2025, 11, 15, 12, 0)
        val mar5NoonUtc = utcSeconds(2026, 3, 5, 12, 0)
        val feb10NoonUtc = utcSeconds(2026, 2, 10, 12, 0)

        assertEquals("今天", historyDayHeading(jan1NoonUtc - 3600, jan1NoonUtc, true, shanghai))
        assertEquals("昨天", historyDayHeading(dec31LateUtc, jan1NoonUtc, true, shanghai))
        assertEquals("今天", historyDayHeading(dec31LateUtc, jan1NoonUtc, false, shanghai))
        assertEquals("2025年12月30日", historyDayHeading(dec30NoonUtc, jan1NoonUtc, true, utc))
        assertEquals("2025年11月15日", historyDayHeading(nov15NoonUtc, jan1NoonUtc, true, utc))
        assertEquals("2月10日", historyDayHeading(feb10NoonUtc, mar5NoonUtc, true, utc))
    }

    @Test fun historyDisplayDayChangesAtMidnightInBothTimestampEncodings() {
        val utc = TimeZone.getTimeZone("UTC")
        val shanghai = TimeZone.getTimeZone("Asia/Shanghai")
        val localMidnight = 1_767_225_600L
        val shanghaiMidnight = localMidnight - 8 * 3600L

        assertTrue(isSameHistoryDay(localMidnight - 60, localMidnight - 1, true, shanghai))
        assertFalse(isSameHistoryDay(localMidnight - 1, localMidnight, true, shanghai))
        assertFalse(isSameHistoryDay(shanghaiMidnight - 1, shanghaiMidnight, false, shanghai))
        assertTrue(isSameHistoryDay(shanghaiMidnight - 1, shanghaiMidnight, false, utc))
    }

    @Test fun historySessionTimeRangeFormatsSameNextAndMultiDaySpans() {
        val shanghai = TimeZone.getTimeZone("Asia/Shanghai")
        val utc = TimeZone.getTimeZone("UTC")
        assertEquals(
            "20:20 ~ 21:30",
            historySessionTimeRange(utcSeconds(2026, 1, 1, 20, 20), utcSeconds(2026, 1, 1, 21, 30), true, utc)
        )

        val startNext = utcSeconds(2026, 1, 1, 23, 50)
        val endNext = utcSeconds(2026, 1, 2, 1, 15)
        assertEquals("23:50 ~ 次日 01:15", historySessionTimeRange(startNext, endNext, true, shanghai))
        assertEquals("07:50 ~ 09:15", historySessionTimeRange(startNext, endNext, false, shanghai))

        assertEquals(
            "1月1日 10:00 ~ 1月3日 14:20",
            historySessionTimeRange(utcSeconds(2026, 1, 1, 10, 0), utcSeconds(2026, 1, 3, 14, 20), true, utc)
        )
    }

    @Test fun networkClassifyTightensToThreeStatesAndPreservesOnlineFallback() {
        assertEquals(
            HistoryNetwork.OFFLINE,
            HistoryNetwork.classify(hasInternet = false, wifi = true, cellular = false, other = false)
        )
        assertEquals(
            HistoryNetwork.OFFLINE,
            HistoryNetwork.classify(
                hasInternet = false,
                wifi = false,
                cellular = false,
                other = true,
                previousOnline = HistoryNetwork.CELLULAR
            )
        )
        assertEquals(
            HistoryNetwork.OFFLINE,
            HistoryNetwork.classify(hasInternet = true, wifi = false, cellular = false, other = false)
        )
        assertEquals(
            HistoryNetwork.WLAN,
            HistoryNetwork.classify(hasInternet = true, wifi = true, cellular = false, other = false)
        )
        assertEquals(
            HistoryNetwork.WLAN,
            HistoryNetwork.classify(hasInternet = true, wifi = true, cellular = true, other = false)
        )
        assertEquals(
            HistoryNetwork.CELLULAR,
            HistoryNetwork.classify(hasInternet = true, wifi = false, cellular = true, other = false)
        )
        assertEquals(
            HistoryNetwork.CELLULAR,
            HistoryNetwork.classify(hasInternet = true, wifi = false, cellular = true, other = true)
        )
        assertEquals(
            HistoryNetwork.WLAN,
            HistoryNetwork.classify(hasInternet = true, wifi = false, cellular = false, other = true)
        )
        assertEquals(
            HistoryNetwork.WLAN,
            HistoryNetwork.classify(
                hasInternet = true,
                wifi = false,
                cellular = false,
                other = true,
                previousOnline = HistoryNetwork.OFFLINE
            )
        )
        assertEquals(
            HistoryNetwork.WLAN,
            HistoryNetwork.classify(
                hasInternet = true,
                wifi = false,
                cellular = false,
                other = true,
                previousOnline = HistoryNetwork.WLAN
            )
        )
        assertEquals(
            HistoryNetwork.CELLULAR,
            HistoryNetwork.classify(
                hasInternet = true,
                wifi = false,
                cellular = false,
                other = true,
                previousOnline = HistoryNetwork.CELLULAR
            )
        )
        assertEquals(HistoryNetwork.WLAN, HistoryNetwork.fromCode(1))
        assertEquals(HistoryNetwork.CELLULAR, HistoryNetwork.fromCode(2))
        assertEquals(HistoryNetwork.OFFLINE, HistoryNetwork.fromCode(0))
        assertEquals(HistoryNetwork.OFFLINE, HistoryNetwork.fromCode(99))
    }

    @Test fun dateRangeIncludesBothDatesOnlyAcrossDays() {
        val label = { t: Long, p: String -> historyTime(t, true, TimeZone.getTimeZone("UTC"), p) }
        assertEquals("1月1日 20:20~21:30", historyRange(20 * 3600 + 20 * 60, 21 * 3600 + 30 * 60, label))
        assertEquals("1月1日 23:59~1月2日 00:01", historyRange(86340, 86460, label))
    }
    @Test fun legacyWallClockLabelsAvoidSecondOffset() {
        assertEquals("1970-01-01 00:00", historyTime(0, true, TimeZone.getTimeZone("Asia/Shanghai"), "yyyy-MM-dd HH:mm"))
        assertEquals("1970-01-02 01:00", historyTime(17 * 3600, false, TimeZone.getTimeZone("Asia/Shanghai"), "yyyy-MM-dd HH:mm"))
    }
    @Test fun inputMutationCannotChangeSnapshot() {
        val rows = complete()
        val data = HistorySnapshot.build(rows, 1000)
        rows.first().batteryPercentage = 1
        assertEquals(50, data.sessions.single().samples.first().percentage)
    }
    @Test fun emptySnapshotHasNoSessions() { assertTrue(snapshot().sessions.isEmpty()) }

    @Test fun streamingSessionScannerMatchesFullBuildAndIncrementalResume() {
        val rows = listOf(
            row(100, connected = 0, event = 2, percentage = 95, network = 1, capture = 1).recorded(1, 1_000),
            row(160, connected = 1, percentage = 94, network = 1, capture = 1).recorded(2, 3_000),
            row(220, connected = 0, percentage = 93, network = 2, capture = 1).recorded(3, 5_000),
            row(300, connected = 1, event = 1, percentage = 92, network = 2, capture = 1, pluggedType = 4).recorded(4, 200_000),
            row(360, connected = 1, percentage = 95, network = 1, capture = 1, pluggedType = 4).recorded(5, 260_000),
            row(420, connected = 0, event = 2, percentage = 96, network = 1, capture = 1).recorded(6, 320_000),
            row(410, connected = 0, percentage = 95, network = 2, capture = 1).recorded(7, 350_000),
            row(415, connected = 1, event = 1, percentage = 94, network = 2, capture = 1, pluggedType = 1).recorded(8, 380_000),
            row(430, connected = 1, percentage = 96, network = 1, capture = 2, pluggedType = 1).recorded(9, 1_000),
            row(440, connected = 1, event = 1, percentage = 50, network = 1, capture = 2, pluggedType = 1).recorded(10, 11_000),
            row(500, connected = 1, percentage = 70, network = 1, capture = 2, pluggedType = 1).recorded(11, 71_000),
            row(560, connected = 0, event = 2, percentage = 85, network = 1, capture = 2).recorded(12, 131_000)
        )
        val now = 600L
        val expected = HistorySnapshot.build(rows, now)

        val fullScanner = StreamingSessionScanner(collectSamples = true)
        val fullEmitted = rows.mapNotNull { fullScanner.accept(HistorySample.from(it)) }
        assertEquals(expected.sessions, fullEmitted.mapNotNull { it.session })
        assertEquals(expected.summaries, fullEmitted.map { it.indexed.summary })

        for (split in 1 until rows.size) {
            val prefixScanner = StreamingSessionScanner(collectSamples = true)
            val combined = mutableListOf<StreamingSessionScanner.EmittedSession>()
            for (i in 0 until split) {
                prefixScanner.accept(HistorySample.from(rows[i]))?.let(combined::add)
            }
            val resumeId = prefixScanner.openSessionStartSampleId ?: (rows[split - 1].sampleId + 1L)
            val resumeScanner = StreamingSessionScanner(
                collectSamples = true,
                initialOpenBoundary = prefixScanner.openSessionStartBoundary
            )
            for (item in rows) {
                if (item.sampleId >= resumeId) {
                    resumeScanner.accept(HistorySample.from(item))?.let(combined::add)
                }
            }
            assertEquals("split=$split sessions mismatch", expected.sessions, combined.mapNotNull { it.session })
            assertEquals("split=$split summaries mismatch", expected.summaries, combined.map { it.indexed.summary })
        }
    }

    @Test fun indexedSnapshotMatchesInMemorySnapshotForSummariesChartsAndAnalysis() {
        val rows = buildList {
            add(row(50, connected = 1, event = 1, percentage = 40, network = 1, capture = 1, pluggedType = 1).recorded(1, 1_000))
            for (i in 1..105) {
                add(row(50L + i * 10L, connected = 1, percentage = 40 + i / 2, power = 15000, network = 1, capture = 1, pluggedType = 1).recorded(1L + i, 1_000L + i * 10_000L))
            }
            add(row(1200, connected = 0, event = 2, percentage = 92, network = 1, capture = 1).recorded(107, 1_151_000))
            for (i in 1..15) {
                add(row(1200L + i * 10L, connected = 0, percentage = 92 - i / 5, power = -2500, network = if (i < 8) 1 else 2, capture = 1).recorded(107L + i, 1_151_000L + i * 10_000L))
            }
            add(row(1400, connected = 1, event = 1, percentage = 89, network = 2, capture = 1, pluggedType = 4).recorded(123, 1_351_000))
            add(row(1460, connected = 1, percentage = 91, network = 2, capture = 1, pluggedType = 4).recorded(124, 1_411_000))
        }
        val now = 1500L
        val inMemory = HistorySnapshot.build(rows, now)
        val scanner = StreamingSessionScanner(collectSamples = false)
        val indexedSessions = rows.mapNotNull { scanner.accept(HistorySample.from(it))?.indexed }
        val healthScanner = StreamingHealthScanner()
        val healthSegments = rows.mapNotNull { healthScanner.accept(it) } + listOfNotNull(healthScanner.finish())

        val s = StreamingSessionScanner(collectSamples = true)
        val fullFromScanner = rows.mapNotNull { s.accept(HistorySample.from(it)) }
        assertEquals(inMemory.sessions.size, fullFromScanner.size)
        val indexed = HistorySnapshot.fromIndex(
            indexedSessions = indexedSessions,
            now = now,
            lastSampleId = rows.maxOf { it.sampleId },
            loadSession = { target ->
                val loader = StreamingSessionScanner(
                    collectSamples = true,
                    initialOpenBoundary = target.summary.ref.start
                )
                val targetRows = rows.filter { it.sampleId in target.firstSampleId..target.endpointSampleId }
                var found: Session? = null
                for (item in targetRows) {
                    val emitted = loader.accept(HistorySample.from(item))
                    if (emitted?.indexed?.summary?.ref == target.summary.ref) {
                        found = emitted.session
                        break
                    }
                }
                if (found == null) {
                    found = loader.finishBoundary(target.summary.ref.end)
                        ?.takeIf { it.indexed.summary.ref == target.summary.ref }?.session
                }
                found
            },
            loadSlice = { target, start, end ->
                rows.filter {
                    it.captureId == target.captureId &&
                        it.elapsedRealtimeMs != null &&
                        it.elapsedRealtimeMs in start..end
                }.map(HistorySample::from)
            },
            loadHealth = { target, _ ->
                val segments = healthSegments.filter { it.endSampleId <= target.endpointSampleId }
                aggregateHealthSegments(segments)
            }
        )

        assertEquals(HistoryData(inMemory).sessions, HistoryData(indexed).sessions)
        assertEquals(inMemory.expiresAt, indexed.expiresAt)
        assertEquals(inMemory.chartTailEnd, indexed.chartTailEnd)
        assertEquals(inMemory.lastSampleId, indexed.lastSampleId)
        for (expectedSession in inMemory.sessions) {
            val ref = expectedSession.ref
            assertEquals(expectedSession.summary, indexed.resolveSummary(ref))
            val resolved = checkNotNull(indexed.resolve(ref))
            assertEquals(expectedSession, resolved)

            val expectedChart = inMemory.chart(expectedSession)
            val indexedChart = indexed.chart(resolved)
            assertEquals(expectedChart.start, indexedChart.start)
            assertEquals(expectedChart.end, indexedChart.end)
            assertEquals(expectedChart.contextRuns, indexedChart.contextRuns)
            assertEquals(expectedChart.selectedRuns, indexedChart.selectedRuns)
            assertEquals(expectedChart.layout(300f), indexedChart.layout(300f))

            if (ref.kind == SessionKind.CHARGING) {
                assertEquals(
                    inMemory.analysis(expectedSession, now).analyzeCharging(),
                    indexed.analysis(resolved, now).analyzeCharging()
                )
            } else {
                assertEquals(
                    inMemory.analysis(expectedSession, now).analyzePowerConsumption(5000),
                    indexed.analysis(resolved, now).analyzePowerConsumption(5000)
                )
            }
        }
    }

    @Test fun indexedGapAndMultiCaptureSessionsMatchInMemoryAndPreserveTombstones() {
        val rows = listOf(
            row(100, connected = 0, event = 2, percentage = 95, capture = 1).copy(bootCount = 50).recorded(1, 10_000),
            row(102, connected = 0, percentage = 94, capture = 1).copy(bootCount = 50).recorded(2, 12_000),
            row(400, connected = 0, percentage = 90, capture = 2).copy(bootCount = 50).recorded(3, 310_000),
            row(700, connected = 1, percentage = 85, capture = 3, pluggedType = 1).copy(bootCount = 50).recorded(4, 610_000),
            row(1000, connected = 1, percentage = 92, capture = 3, pluggedType = 1).copy(bootCount = 50).recorded(5, 910_000),
            row(1200, connected = 0, event = 2, percentage = 96, capture = 3).copy(bootCount = 50).recorded(6, 1_110_000)
        )
        val now = 1300L
        val inMemory = HistorySnapshot.build(rows, now)
        assertEquals(2, inMemory.sessions.size)

        val scanner = StreamingSessionScanner(collectSamples = false)
        val indexedSessions = rows.mapNotNull { scanner.accept(HistorySample.from(it))?.indexed }
        val indexed = HistorySnapshot.fromIndex(
            indexedSessions = indexedSessions,
            now = now,
            lastSampleId = rows.maxOf { it.sampleId },
            loadSession = { target ->
                val loader = StreamingSessionScanner(
                    collectSamples = true,
                    initialOpenBoundary = target.summary.ref.start
                )
                var found: Session? = null
                for (item in rows.filter { it.sampleId in target.firstSampleId..target.endpointSampleId }) {
                    val emitted = loader.accept(HistorySample.from(item))
                    if (emitted?.indexed?.summary?.ref == target.summary.ref) {
                        found = emitted.session
                        break
                    }
                }
                if (found == null) {
                    found = loader.finishBoundary(target.summary.ref.end)
                        ?.takeIf { it.indexed.summary.ref == target.summary.ref }?.session
                }
                found
            },
            loadSlice = { _, start, end ->
                rows.filter { it.elapsedRealtimeMs != null && it.elapsedRealtimeMs in start..end }.map(HistorySample::from)
            }
        )

        assertEquals(inMemory.summaries, indexed.summaries)
        for (expectedSession in inMemory.sessions) {
            val resolved = checkNotNull(indexed.resolve(expectedSession.ref))
            assertEquals(expectedSession, resolved)
            assertEquals(inMemory.chart(expectedSession).selectedRuns, indexed.chart(resolved).selectedRuns)
        }
        val firstKey = indexed.summaries.first().deletionKey
        assertEquals(1, HistorySnapshot.build(rows, now, deletedSessions = setOf(firstKey)).sessions.size)
    }
}
