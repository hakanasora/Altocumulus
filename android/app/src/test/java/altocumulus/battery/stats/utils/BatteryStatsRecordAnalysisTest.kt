package altocumulus.battery.stats.utils

import android.os.BatteryManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BatteryStatsRecordAnalysisTest {
    @Test fun missingAppPowerCannotInflateAttributedBatteryUse() {
        val now = GetTimeStamp()
        val rows = (0..30).map { index ->
            val appA = index < 15
            BatteryStatsItem(
                timestamp = now - 60 + index * 2,
                packageName = if (appA) "appA" else "appB",
                batteryStatus = BatteryManager.BATTERY_STATUS_DISCHARGING,
                batteryPercentage = 80 - index / 10,
                batteryPower = when {
                    !appA -> -100
                    index == 0 -> -1000
                    else -> UNAVAILABLE_POWER_MW
                },
                powerConnected = 0
            )
        }
        val report = BatteryStatsRecordAnalysis(rows).analyzePowerConsumption(5000)
        val a = report.appStats.getValue("appA")
        val b = report.appStats.getValue("appB")
        assertEquals(2000.0, a.observedEnergy!!, 0.01)
        assertEquals(3000.0, b.observedEnergy!!, 0.01)
        assertEquals(1.2, report.appUsagePercentage(a)!!, 0.01)
        assertEquals(1.8, report.appUsagePercentage(b)!!, 0.01)
    }
    @Test fun screenAndAppEnergyUseTheSameObservedIntervals() {
        val now = GetTimeStamp()
        val rows = (0..12).map { index ->
            BatteryStatsItem(
                timestamp = now - 36 + if (index == 0) 0 else index * 2 + 12,
                packageName = "app",
                batteryStatus = BatteryManager.BATTERY_STATUS_DISCHARGING,
                batteryPercentage = 90 - index,
                batteryPower = when (index) {
                    0 -> -1000
                    12 -> -90000
                    else -> -5000
                },
                powerConnected = 0
            )
        }
        val report = BatteryStatsRecordAnalysis(rows).analyzePowerConsumption(5000)
        val app = report.appStats.getValue("app")
        assertEquals(report.screenOn.duration, app.duration)
        assertEquals(app.averagePower, report.screenOn.averagePower)
    }

    @Test fun overviewChartMarksMissingObservationsEvenWhenLevelDidNotChange() {
        val now = GetTimeStamp()
        val rows = listOf(
            BatteryStatsItem(timestamp = now - 300, batteryPercentage = 80, captureId = 3, elapsedRealtimeMs = 5000),
            BatteryStatsItem(timestamp = now - 290, batteryPercentage = 80, captureId = 3, elapsedRealtimeMs = 15000),
            BatteryStatsItem(timestamp = now - 30, batteryPercentage = 80, captureId = 3, elapsedRealtimeMs = 275000),
            BatteryStatsItem(timestamp = now - 5, batteryPercentage = 77, captureId = 4, elapsedRealtimeMs = 4000)
        )
        val points = BatteryStatsRecordAnalysis(rows).calculateUsagePercentageDataPoints()
        assertEquals(listOf(80f, 80f, null, 80f, null, 77f), points.map { it.second })
    }

    @Test fun unavailablePowerDoesNotMakeUpAnAverageOrEraseLevelChanges() {
        val now = GetTimeStamp()
        val rows = (0..10).map { index ->
            BatteryStatsItem(
                timestamp = now - 100 + index * 10,
                batteryStatus = BatteryManager.BATTERY_STATUS_CHARGING,
                batteryPercentage = 40 + index,
                batteryPower = UNAVAILABLE_POWER_MW,
                powerConnected = 1
            )
        }
        val analysis = BatteryStatsRecordAnalysis(rows)
        val report = analysis.analyzeCharging().chargingStats
        assertEquals(100L, report.duration)
        assertEquals(10, report.percentageDifference)
        assertNull(report.averagePower)
        assertNull(report.maxPower)
        assertEquals(emptyList<Pair<Float, Float>>(), report.powerDataPoints)
        assertNull(analysis.analyzeActiveCharging(now)!!.averagePower)

        val partial = BatteryStatsRecordAnalysis(rows.mapIndexed { index, row ->
            if (index < 2) row.copy(batteryPower = 2000) else row
        }).analyzeCharging().chargingStats
        assertEquals(2000, partial.averagePower)
        assertEquals(2000, partial.maxPower)
    }

    @Test fun overviewAndChargingAnalysisUseTheSameTimeWeightedAverage() {
        val now = GetTimeStamp()
        val rows = (0..10).map { i ->
            val seconds = if (i == 0) 0L else 8L + 2L * i
            BatteryStatsItem(
                timestamp = now - 28 + seconds,
                batteryStatus = BatteryManager.BATTERY_STATUS_CHARGING,
                batteryPercentage = 40 + i,
                batteryPower = if (i == 0) 10000 else 1000,
                powerConnected = 1,
                captureId = 7,
                elapsedRealtimeMs = seconds * 1000
            )
        }
        val report = BatteryStatsRecordAnalysis(rows)
        val expected = (5500 * 10 + 1000 * 18) / 28
        assertEquals(expected, report.analyzeActiveCharging(now)!!.averagePower)
        assertEquals(expected, report.analyzeCharging().chargingStats.averagePower)
    }

    @Test fun liveDischargeDoesNotCountUnobservedTimeOrBatteryDrop() {
        val rows = listOf(
            BatteryStatsItem(100, "standby", 3, 80, -2000, 32),
            BatteryStatsItem(7300, "standby", 3, 60, -2000, 32),
            BatteryStatsItem(7310, "standby", 3, 60, -2000, 32)
        )
        val report = BatteryStatsRecordAnalysis(rows).analyzePowerConsumption(5000)
        assertEquals(10L, report.screenOff.duration)
        assertEquals(0, report.screenOff.usedPercentage)
    }

    @Test fun fallbackChargingNeverJoinsSeparateCaptures() {
        val now = GetTimeStamp()
        val rows = (0..11).map { i ->
            BatteryStatsItem(now - 1500 + i * 2L, "app", 2, 20 + i, 4000, 32, captureId = 1)
        } + (0..11).map { i ->
            BatteryStatsItem(now - 500 + i * 2L, "app", 2, 45 + i, 4000, 32, captureId = 2)
        }
        val report = BatteryStatsRecordAnalysis(rows).analyzeCharging().chargingStats
        assertEquals(22L, report.duration)
        assertEquals(11, report.percentageDifference)
    }

    @Test fun disconnectWithStaleChargingStateDoesNotContributeToBatteryHealth() {
        val rows = (0..100).map { i ->
            BatteryStatsItem(
                timestamp = 1000 + i * 2L,
                batteryStatus = BatteryManager.BATTERY_STATUS_CHARGING,
                batteryPercentage = 20 + i / 2,
                batteryPower = 6000,
                powerConnected = 1
            )
        }
        val disconnect = rows.last().copy(
            timestamp = 1202,
            batteryPercentage = 71,
            powerConnected = 0,
            powerEvent = 2
        )
        val report = BatteryStatsRecordAnalysis(rows + disconnect).analyzeCharging().batteryHealth
        assertEquals(0, report.sampleSize)
        assertEquals(0, report.totalChargedCapacity)
    }

    @Test fun appAttributionAssignsEachObservedIntervalOnlyOnce() {
        val samples = (0..23).map { i ->
            BatteryStatsItem(
                timestamp = 1000 + i * 2L,
                packageName = if (i % 2 == 0) "first" else "second",
                batteryStatus = BatteryManager.BATTERY_STATUS_DISCHARGING,
                batteryPercentage = 80,
                batteryPower = -2000,
                powerConnected = 0,
                powerEvent = if (i == 0) 2 else 0,
                captureId = 1,
                elapsedRealtimeMs = i * 2000L,
                sampleId = i + 1L
            )
        }
        val endpoint = samples.last().copy(
            timestamp = 1048,
            batteryStatus = BatteryManager.BATTERY_STATUS_CHARGING,
            powerConnected = 1,
            powerEvent = 1,
            elapsedRealtimeMs = 48000L,
            sampleId = 25L
        )
        val snapshot = HistorySnapshot.build(samples + endpoint, now = 1050)
        val report = snapshot.analysis(snapshot.sessions.single()).analyzePowerConsumption(5000)
        assertEquals(48L, report.screenOn.duration)
        assertEquals(mapOf("first" to 24L, "second" to 24L), report.appStats.mapValues { it.value.duration })
    }

    @Test fun healthIndexUsesFullTimeRangeWhenClockChangesDuringCharge() {
        val rows = (0..105).map { i ->
            BatteryStatsItem(
                timestamp = 1000 + i * 10L,
                batteryStatus = BatteryManager.BATTERY_STATUS_CHARGING,
                batteryPercentage = 20 + i * 60 / 105,
                batteryPower = 3000,
                powerConnected = 1,
                captureId = 1,
                elapsedRealtimeMs = i * 10000L,
                sampleId = i + 1L
            )
        }
        val clockReset = rows.last().copy(
            timestamp = 50,
            elapsedRealtimeMs = 1060000L,
            sampleId = 107L
        )
        val scanner = StreamingHealthScanner()
        (rows + clockReset).forEach { scanner.accept(it) }
        val segment = scanner.finish()!!
        assertEquals(50L, segment.startTimestamp)
        assertEquals(2050L, segment.endTimestamp)
    }

    @Test fun latestDischargeIncludesBothEndpointsAndExcludesCharging() {
        val rows = listOf(
            BatteryStatsItem(100, "app", 2, 20, 5000, 30),
            BatteryStatsItem(102, "app", 3, 90, -2000, 30),
            BatteryStatsItem(104, "app", 3, 89, -2000, 30),
            BatteryStatsItem(106, "app", 3, 88, -2000, 30)
        )
        val report = BatteryStatsRecordAnalysis(rows).analyzePowerConsumption(5000)
        assertEquals(4L, report.screenOn.duration)
        assertEquals(2, report.screenOn.usedPercentage)
    }

    @Test fun pluggedBatteryDropIsNotReportedAsCharging() {
        val rows = (0..14).map { index ->
            BatteryStatsItem(
                timestamp = 100L + index * 30L,
                batteryStatus = BatteryManager.BATTERY_STATUS_NOT_CHARGING,
                batteryPercentage = 80 - index / 3,
                batteryPower = -2000,
                batteryTemperature = 32,
                powerConnected = 1,
                powerEvent = if (index == 0) 1 else 0
            )
        } + BatteryStatsItem(
            timestamp = 550,
            batteryPercentage = 75,
            batteryPower = 9000,
            batteryTemperature = 99,
            powerConnected = 0,
            powerEvent = 2
        )
        val history = HistorySnapshot.build(rows, now = 600)
        val report = history.analysis(history.sessions.single()).analyzeCharging().chargingStats

        assertEquals(-5, report.percentageDifference)
        assertEquals(0, report.averagePower)
        assertEquals(0, report.maxPower)
        assertEquals(32, report.maxTemperature)
        assertEquals(450L, report.duration)
        assertEquals(450f to 75f, report.percentageDataPoints.last())
        assertEquals(420f to 0f, report.powerDataPoints.last())
    }

    @Test fun chargingAverageIsWeightedByCoveredTimeAndLevelUsesEndpoints() {
        val rows = (0..10).map { index ->
            BatteryStatsItem(
                timestamp = 100L + index,
                batteryStatus = BatteryManager.BATTERY_STATUS_CHARGING,
                batteryPercentage = if (index == 0) 80 else 85,
                batteryPower = 6000,
                batteryTemperature = 32,
                powerConnected = 1,
                powerEvent = if (index == 0) 1 else 0
            )
        } + BatteryStatsItem(
            timestamp = 130,
            batteryPercentage = 80,
            powerConnected = 1,
            batteryPower = -2000
        ) + BatteryStatsItem(timestamp = 140, batteryPercentage = 80, powerConnected = 0, powerEvent = 2)
        val history = HistorySnapshot.build(rows, now = 200)
        val report = history.analysis(history.sessions.single()).analyzeCharging().chargingStats

        assertEquals(0, report.percentageDifference)
        assertEquals(4000, report.averagePower)
        assertEquals(6000, report.maxPower)
    }

    @Test fun chargingOnlyHasNoDischarge() {
        val rows = (0..12).map { BatteryStatsItem(100L + it * 2, "app", 2, 20 + it, 5000, 30) }
        val report = BatteryStatsRecordAnalysis(rows).analyzePowerConsumption(5000)
        assertEquals(0L, report.screenOn.duration)
        assertEquals(0, report.screenOn.usedPercentage)
    }

    @Test fun batterySessionKindMapsAllBatteryStatuses() {
        assertEquals(SessionKind.CHARGING, batterySessionKindFor(BatteryManager.BATTERY_STATUS_CHARGING))
        assertEquals(SessionKind.CHARGING, batterySessionKindFor(BatteryManager.BATTERY_STATUS_FULL))
        assertEquals(SessionKind.DISCHARGING, batterySessionKindFor(BatteryManager.BATTERY_STATUS_DISCHARGING))
        assertEquals(SessionKind.DISCHARGING, batterySessionKindFor(BatteryManager.BATTERY_STATUS_NOT_CHARGING))
        assertEquals(SessionKind.DISCHARGING, batterySessionKindFor(BatteryManager.BATTERY_STATUS_UNKNOWN))
    }

    @Test fun activeChargingUsesCurrentShortTailOverOlderLongSession() {
        val rows = listOf(
            BatteryStatsItem(100, "app", BatteryManager.BATTERY_STATUS_CHARGING, 20, 18000, 32),
            BatteryStatsItem(160, "app", BatteryManager.BATTERY_STATUS_CHARGING, 45, 18000, 33),
            BatteryStatsItem(220, "app", BatteryManager.BATTERY_STATUS_DISCHARGING, 44, -2000, 31),
            BatteryStatsItem(280, "app", BatteryManager.BATTERY_STATUS_CHARGING, 44, 10000, 32),
            BatteryStatsItem(340, "app", BatteryManager.BATTERY_STATUS_CHARGING, 47, 14000, 33)
        )
        val summary = BatteryStatsRecordAnalysis(rows).analyzeActiveCharging(now = 360L)
        assertEquals(ActiveChargingSummary(chargedPercentage = 3, duration = 60L, averagePower = 12000), summary)
    }

    @Test fun activeChargingIncludesFullRowsInContiguousTail() {
        val rows = listOf(
            BatteryStatsItem(100, "app", BatteryManager.BATTERY_STATUS_CHARGING, 98, 6000, 32),
            BatteryStatsItem(160, "app", BatteryManager.BATTERY_STATUS_CHARGING, 99, 4000, 32),
            BatteryStatsItem(220, "app", BatteryManager.BATTERY_STATUS_FULL, 100, 2000, 31),
            BatteryStatsItem(280, "app", BatteryManager.BATTERY_STATUS_FULL, 100, 0, 30)
        )
        val summary = BatteryStatsRecordAnalysis(rows).analyzeActiveCharging(now = 300L)
        assertEquals(ActiveChargingSummary(chargedPercentage = 2, duration = 180L, averagePower = 4000), summary)
    }

    @Test fun activeChargingHonorsExactGapAndNegativeIntervalBoundaries() {
        val exactGapRows = listOf(
            BatteryStatsItem(100, "app", BatteryManager.BATTERY_STATUS_CHARGING, 40, 10000, 32),
            BatteryStatsItem(100 + HISTORY_GAP_SECONDS, "app", BatteryManager.BATTERY_STATUS_CHARGING, 45, 14000, 33)
        )
        val exactGapSummary = BatteryStatsRecordAnalysis(exactGapRows)
            .analyzeActiveCharging(now = 100 + HISTORY_GAP_SECONDS)
        assertEquals(
            ActiveChargingSummary(chargedPercentage = 5, duration = HISTORY_GAP_SECONDS, averagePower = 12000),
            exactGapSummary
        )

        val exceededGapRows = listOf(
            BatteryStatsItem(100, "app", BatteryManager.BATTERY_STATUS_CHARGING, 30, 20000, 33),
            BatteryStatsItem(160, "app", BatteryManager.BATTERY_STATUS_CHARGING, 50, 20000, 34),
            BatteryStatsItem(160 + HISTORY_GAP_SECONDS + 1, "app", BatteryManager.BATTERY_STATUS_CHARGING, 52, 8000, 31),
            BatteryStatsItem(160 + HISTORY_GAP_SECONDS + 61, "app", BatteryManager.BATTERY_STATUS_CHARGING, 55, 10000, 32)
        )
        val exceededGapSummary = BatteryStatsRecordAnalysis(exceededGapRows)
            .analyzeActiveCharging(now = 160 + HISTORY_GAP_SECONDS + 61)
        assertEquals(
            ActiveChargingSummary(chargedPercentage = 3, duration = 60L, averagePower = 9000),
            exceededGapSummary
        )

        val negativeIntervalRows = listOf(
            BatteryStatsItem(300, "app", BatteryManager.BATTERY_STATUS_CHARGING, 40, 20000, 32),
            BatteryStatsItem(250, "app", BatteryManager.BATTERY_STATUS_CHARGING, 42, 10000, 32),
            BatteryStatsItem(280, "app", BatteryManager.BATTERY_STATUS_CHARGING, 44, 12000, 32)
        )
        val negativeIntervalSummary = BatteryStatsRecordAnalysis(negativeIntervalRows)
            .analyzeActiveCharging(now = 290L)
        assertEquals(
            ActiveChargingSummary(chargedPercentage = 2, duration = 30L, averagePower = 11000),
            negativeIntervalSummary
        )
    }

    @Test fun activeChargingRejectsStaleFutureEmptyAndDischargingTails() {
        assertNull(BatteryStatsRecordAnalysis(emptyList()).analyzeActiveCharging(now = 500L))

        val dischargingTail = listOf(
            BatteryStatsItem(100, "app", BatteryManager.BATTERY_STATUS_CHARGING, 50, 12000, 32),
            BatteryStatsItem(160, "app", BatteryManager.BATTERY_STATUS_DISCHARGING, 49, -1500, 31)
        )
        assertNull(BatteryStatsRecordAnalysis(dischargingTail).analyzeActiveCharging(now = 165L))

        val chargingTail = listOf(
            BatteryStatsItem(100, "app", BatteryManager.BATTERY_STATUS_CHARGING, 50, 12000, 32),
            BatteryStatsItem(160, "app", BatteryManager.BATTERY_STATUS_CHARGING, 52, 14000, 32)
        )
        assertNotNull(
            BatteryStatsRecordAnalysis(chargingTail).analyzeActiveCharging(now = 160L + HISTORY_GAP_SECONDS)
        )
        assertNull(
            BatteryStatsRecordAnalysis(chargingTail).analyzeActiveCharging(now = 160L + HISTORY_GAP_SECONDS + 1)
        )
        assertNull(BatteryStatsRecordAnalysis(chargingTail).analyzeActiveCharging(now = 159L))
    }

    @Test fun activeChargingExcludesDisconnectEventAndCaptureBoundary() {
        val laggingDisconnectLatest = listOf(
            BatteryStatsItem(100, "app", BatteryManager.BATTERY_STATUS_CHARGING, 50, 12000, 32, powerConnected = 1, powerEvent = 1),
            BatteryStatsItem(120, "app", BatteryManager.BATTERY_STATUS_CHARGING, 51, 12000, 32, powerConnected = 0, powerEvent = 2)
        )
        assertNull(BatteryStatsRecordAnalysis(laggingDisconnectLatest).analyzeActiveCharging(now = 125L))

        val disconnectSplitsPriorSession = listOf(
            BatteryStatsItem(100, "app", BatteryManager.BATTERY_STATUS_CHARGING, 30, 18000, 32, powerConnected = 1, powerEvent = 1),
            BatteryStatsItem(120, "app", BatteryManager.BATTERY_STATUS_CHARGING, 35, 18000, 32, powerConnected = 0, powerEvent = 2),
            BatteryStatsItem(140, "app", BatteryManager.BATTERY_STATUS_CHARGING, 35, 10000, 32, powerConnected = 1, powerEvent = 1),
            BatteryStatsItem(180, "app", BatteryManager.BATTERY_STATUS_CHARGING, 37, 14000, 32, powerConnected = 1, powerEvent = 0)
        )
        assertEquals(
            ActiveChargingSummary(chargedPercentage = 2, duration = 40L, averagePower = 12000),
            BatteryStatsRecordAnalysis(disconnectSplitsPriorSession).analyzeActiveCharging(now = 190L)
        )

        val captureIdBoundary = listOf(
            BatteryStatsItem(100, "app", BatteryManager.BATTERY_STATUS_CHARGING, 30, 18000, 32, captureId = 1L),
            BatteryStatsItem(120, "app", BatteryManager.BATTERY_STATUS_CHARGING, 35, 10000, 32, captureId = 2L),
            BatteryStatsItem(150, "app", BatteryManager.BATTERY_STATUS_CHARGING, 38, 14000, 32, captureId = 2L)
        )
        assertEquals(
            ActiveChargingSummary(chargedPercentage = 3, duration = 30L, averagePower = 12000),
            BatteryStatsRecordAnalysis(captureIdBoundary).analyzeActiveCharging(now = 160L)
        )
    }

    @Test fun activeChargingHandlesZeroOrNegativePowerAndLevelDrop() {
        val nonPositivePower = listOf(
            BatteryStatsItem(100, "app", BatteryManager.BATTERY_STATUS_CHARGING, 60, 0, 31),
            BatteryStatsItem(160, "app", BatteryManager.BATTERY_STATUS_CHARGING, 61, -500, 31)
        )
        assertEquals(
            ActiveChargingSummary(chargedPercentage = 1, duration = 60L, averagePower = 0),
            BatteryStatsRecordAnalysis(nonPositivePower).analyzeActiveCharging(now = 170L)
        )

        val levelDropWhileCharging = listOf(
            BatteryStatsItem(100, "app", BatteryManager.BATTERY_STATUS_CHARGING, 60, 5000, 35),
            BatteryStatsItem(160, "app", BatteryManager.BATTERY_STATUS_CHARGING, 58, 7000, 36)
        )
        assertEquals(
            ActiveChargingSummary(chargedPercentage = 0, duration = 60L, averagePower = 6000),
            BatteryStatsRecordAnalysis(levelDropWhileCharging).analyzeActiveCharging(now = 170L)
        )
    }

    @Test fun activeChargingHandlesSingleSampleTail() {
        val rows = listOf(
            BatteryStatsItem(100, "app", BatteryManager.BATTERY_STATUS_DISCHARGING, 60, -1500, 30),
            BatteryStatsItem(110, "app", BatteryManager.BATTERY_STATUS_CHARGING, 60, 15000, 31)
        )
        assertEquals(
            ActiveChargingSummary(chargedPercentage = 0, duration = 0L, averagePower = 15000),
            BatteryStatsRecordAnalysis(rows).analyzeActiveCharging(now = 120L)
        )
    }

    @Test fun analyzeChargingPrefersFreshActiveShortTailOverOlderLongSession() {
        val now = GetTimeStamp()
        val olderLongSession = (0..12).map { i ->
            BatteryStatsItem(now - 2000L + i * 10L, "app", BatteryManager.BATTERY_STATUS_CHARGING, 20 + i, 18000, 33)
        }
        val dischargeGap = listOf(
            BatteryStatsItem(now - 500L, "app", BatteryManager.BATTERY_STATUS_DISCHARGING, 32, -2000, 30)
        )
        val freshActiveShortTail = (0..11).map { i ->
            BatteryStatsItem(now - 22L + i * 2L, "app", BatteryManager.BATTERY_STATUS_CHARGING, 32 + (i / 4), 10000, 31)
        }
        val report = BatteryStatsRecordAnalysis(olderLongSession + dischargeGap + freshActiveShortTail)
            .analyzeCharging()
        assertEquals(2, report.chargingStats.percentageDifference)
        assertEquals(22L, report.chargingStats.duration)
        assertEquals(10000, report.chargingStats.averagePower)
    }

    @Test fun analyzeChargingFallsBackToOlderLongSessionWhenTailIsStale() {
        val now = GetTimeStamp()
        val olderLongSession = (0..12).map { i ->
            BatteryStatsItem(now - 2000L + i * 10L, "app", BatteryManager.BATTERY_STATUS_CHARGING, 20 + i, 18000, 33)
        }
        val dischargeGap = listOf(
            BatteryStatsItem(now - 1000L, "app", BatteryManager.BATTERY_STATUS_DISCHARGING, 32, -2000, 30)
        )
        val staleShortTail = (0..11).map { i ->
            BatteryStatsItem(now - 500L + i * 2L, "app", BatteryManager.BATTERY_STATUS_CHARGING, 32 + (i / 4), 10000, 31)
        }
        val report = BatteryStatsRecordAnalysis(olderLongSession + dischargeGap + staleShortTail)
            .analyzeCharging()
        assertEquals(12, report.chargingStats.percentageDifference)
        assertEquals(120L, report.chargingStats.duration)
        assertEquals(18000, report.chargingStats.averagePower)
    }

    @Test fun streamingHealthScannerAndBoundaryReEvalMatchFullCalculation() {
        val seg1 = (0..105).map { i ->
            BatteryStatsItem(
                timestamp = 1_000L + i * 30L,
                packageName = "app",
                batteryStatus = BatteryManager.BATTERY_STATUS_CHARGING,
                batteryPercentage = 10 + i * 60 / 105,
                batteryPower = 15_000 + i * 10,
                batteryTemperature = 33,
                captureId = 1L,
                sampleId = 1L + i,
                elapsedRealtimeMs = 1_000L + i * 30_000L
            )
        }
        val shortSeg = (0..50).map { i ->
            BatteryStatsItem(
                timestamp = 5_000L + i * 30L,
                packageName = "app",
                batteryStatus = BatteryManager.BATTERY_STATUS_CHARGING,
                batteryPercentage = 20 + i,
                batteryPower = 12_000,
                batteryTemperature = 32,
                captureId = 1L,
                sampleId = 200L + i,
                elapsedRealtimeMs = 4_001_000L + i * 30_000L
            )
        }
        val lowGainSeg = (0..110).map { i ->
            BatteryStatsItem(
                timestamp = 7_000L + i * 30L,
                packageName = "app",
                batteryStatus = BatteryManager.BATTERY_STATUS_CHARGING,
                batteryPercentage = 40 + i * 40 / 110,
                batteryPower = 12_000,
                batteryTemperature = 32,
                captureId = 1L,
                sampleId = 300L + i,
                elapsedRealtimeMs = 6_001_000L + i * 30_000L
            )
        }
        val gapSplitA = (0..105).map { i ->
            BatteryStatsItem(
                timestamp = 12_000L + i * 30L,
                packageName = "app",
                batteryStatus = BatteryManager.BATTERY_STATUS_CHARGING,
                batteryPercentage = 15 + i * 55 / 105,
                batteryPower = 18_000,
                batteryTemperature = 34,
                captureId = 1L,
                sampleId = 500L + i,
                elapsedRealtimeMs = 11_000_000L + i * 30_000L
            )
        }
        val gapSplitB = (0..105).map { i ->
            BatteryStatsItem(
                timestamp = 12_000L + 105 * 30L + 200L + i * 30L,
                packageName = "app",
                batteryStatus = BatteryManager.BATTERY_STATUS_CHARGING,
                batteryPercentage = 20 + i * 55 / 105,
                batteryPower = 16_000,
                batteryTemperature = 34,
                captureId = 2L,
                sampleId = 700L + i,
                elapsedRealtimeMs = 1_000L + i * 30_000L
            )
        }
        val allRows = seg1 + shortSeg + lowGainSeg + gapSplitA + gapSplitB
        val expectedFull = BatteryStatsRecordAnalysis(allRows).analyzeCharging().batteryHealth
        assertEquals(3, expectedFull.sampleSize)

        val scanner = StreamingHealthScanner()
        val fullSegments = allRows.mapNotNull { scanner.accept(it) } + listOfNotNull(scanner.finish())
        assertEquals(expectedFull, aggregateHealthSegments(fullSegments))

        val midSplit = seg1.size + shortSeg.size + 40
        val prefixScanner = StreamingHealthScanner()
        val combined = mutableListOf<IndexedHealthSegment>()
        for (i in 0 until midSplit) {
            prefixScanner.accept(allRows[i])?.let(combined::add)
        }
        val resumeId = prefixScanner.openRunStartSampleId ?: (allRows[midSplit - 1].sampleId + 1L)
        val resumeScanner = StreamingHealthScanner()
        for (item in allRows) {
            if (item.sampleId >= resumeId) {
                resumeScanner.accept(item)?.let(combined::add)
            }
        }
        resumeScanner.finish()?.let(combined::add)
        assertEquals(expectedFull, aggregateHealthSegments(combined))

        val cutoff = 1_000L + 10L * 30L
        val windowedRows = allRows.filter { it.timestamp >= cutoff }
        val expectedWindowed = BatteryStatsRecordAnalysis(windowedRows).analyzeCharging().batteryHealth
        val reEvalSegments = fullSegments.filter { it.endTimestamp >= cutoff }.flatMap { segment ->
            if (segment.startTimestamp >= cutoff) {
                listOf(segment)
            } else {
                val reScanner = StreamingHealthScanner()
                val res = allRows.asSequence()
                    .filter { it.sampleId in segment.startSampleId..segment.endSampleId && it.timestamp >= cutoff }
                    .mapNotNull { reScanner.accept(it) }
                    .toMutableList()
                reScanner.finish()?.let(res::add)
                res
            }
        }
        assertEquals(expectedWindowed, aggregateHealthSegments(reEvalSegments))
    }

    @Test fun boundedSuffixesAndPrecomputedHealthMatchFullHistoryAnalysis() {
        val now = GetTimeStamp()
        val olderCharge = (0..110).map { i ->
            BatteryStatsItem(
                timestamp = now - 5_000L + i * 20L,
                packageName = "app",
                batteryStatus = BatteryManager.BATTERY_STATUS_CHARGING,
                batteryPercentage = 15 + i * 70 / 110,
                batteryPower = 18_000,
                batteryTemperature = 33,
                powerConnected = 1,
                captureId = 1L,
                sampleId = 1L + i,
                elapsedRealtimeMs = 1_000L + i * 20_000L
            )
        }
        val discharge = (0..20).map { i ->
            BatteryStatsItem(
                timestamp = now - 2_000L + i * 30L,
                packageName = if (i % 4 == 0) "standby" else "com.example.app",
                batteryStatus = BatteryManager.BATTERY_STATUS_DISCHARGING,
                batteryPercentage = 85 - i / 2,
                batteryPower = -2_400,
                batteryTemperature = 31,
                powerConnected = 0,
                captureId = 1L,
                sampleId = 200L + i,
                elapsedRealtimeMs = 3_000_000L + i * 30_000L
            )
        }
        val tinyRecentCharge = (0..4).map { i ->
            BatteryStatsItem(
                timestamp = now - 20L + i * 4L,
                packageName = "app",
                batteryStatus = BatteryManager.BATTERY_STATUS_CHARGING,
                batteryPercentage = 75,
                batteryPower = 10_000,
                batteryTemperature = 31,
                powerConnected = 1,
                captureId = 1L,
                sampleId = 300L + i,
                elapsedRealtimeMs = 5_000_000L + i * 4_000L
            )
        }
        val allRows = olderCharge + discharge + tinyRecentCharge
        val fullAnalyzer = BatteryStatsRecordAnalysis(allRows)
        val expectedHealth = fullAnalyzer.analyzeCharging().batteryHealth

        assertEquals(
            fullAnalyzer.analyzePowerConsumption(5000),
            BatteryStatsRecordAnalysis(discharge, precomputedHealth = expectedHealth).analyzePowerConsumption(5000)
        )
        assertEquals(
            fullAnalyzer.analyzeCharging(),
            BatteryStatsRecordAnalysis(olderCharge, precomputedHealth = expectedHealth).analyzeCharging()
        )
        val usageSuffix = allRows.filter { it.timestamp >= now - 24L * 3600L }
        assertEquals(
            fullAnalyzer.analyzeUsage(),
            BatteryStatsRecordAnalysis(usageSuffix).analyzeUsage()
        )
        assertEquals(
            fullAnalyzer.calculateUsagePercentageDataPoints(),
            BatteryStatsRecordAnalysis(usageSuffix).calculateUsagePercentageDataPoints()
        )
    }

    @Test fun screenOffAveragePowerSurvivesMissingScreenOnSampleAndRequiresMeasuredScreenOnWhenActive() {
        val now = GetTimeStamp()
        val rows = listOf(
            BatteryStatsItem(now - 3606, "appA", 3, 100, -3000, 32, powerConnected = 0, captureId = 1, elapsedRealtimeMs = 1_000),
            BatteryStatsItem(now - 3604, "appA", 3, 100, UNAVAILABLE_POWER_MW, 32, powerConnected = 0, captureId = 1, elapsedRealtimeMs = 3_000),
            BatteryStatsItem(now - 3602, "appA", 3, 99, -3000, 32, powerConnected = 0, captureId = 1, elapsedRealtimeMs = 5_000),
            BatteryStatsItem(now - 3600, "standby", 3, 99, -200, 31, powerConnected = 0, captureId = 1, elapsedRealtimeMs = 7_000),
            BatteryStatsItem(now, "standby", 3, 94, -200, 30, powerConnected = 0, captureId = 1, elapsedRealtimeMs = 3_607_000)
        )
        val report = BatteryStatsRecordAnalysis(rows).analyzePowerConsumption(5000)
        assertEquals(4L, report.screenOn.duration)
        assertEquals(3000, report.screenOn.averagePower)
        assertEquals(3602L, report.screenOff.duration)
        assertNotNull(report.screenOff.averagePower)

        val unmeasuredScreenOn = rows.map { if (it.packageName == "appA") it.copy(batteryPower = UNAVAILABLE_POWER_MW) else it }
        val noScreenOnReport = BatteryStatsRecordAnalysis(unmeasuredScreenOn).analyzePowerConsumption(5000)
        assertNull(noScreenOnReport.screenOn.averagePower)
        assertNull(noScreenOnReport.screenOff.averagePower)
    }

    @Test fun overnightDozeStandbyIntervalsStayContinuousForChartAndScreenOffStats() {
        val now = GetTimeStamp()
        val rows = listOf(
            BatteryStatsItem(now - 3600, "standby", 3, 90, -100, 30, powerConnected = 0, captureId = 1, bootCount = 10, elapsedRealtimeMs = 10_000),
            BatteryStatsItem(now - 2700, "standby", 3, 89, -100, 29, powerConnected = 0, captureId = 1, bootCount = 10, elapsedRealtimeMs = 910_000),
            BatteryStatsItem(now - 1800, "standby", 3, 88, -100, 29, powerConnected = 0, captureId = 2, bootCount = 10, elapsedRealtimeMs = 1_810_000),
            BatteryStatsItem(now - 900, "standby", 3, 87, -100, 29, powerConnected = 0, captureId = 2, bootCount = 10, elapsedRealtimeMs = 2_710_000),
            BatteryStatsItem(now, "standby", 3, 86, -100, 29, powerConnected = 0, captureId = 2, bootCount = 10, elapsedRealtimeMs = 3_610_000)
        )
        val analyzer = BatteryStatsRecordAnalysis(rows)
        val chartPoints = analyzer.calculateUsagePercentageDataPoints()
        assertTrue(chartPoints.none { it.second == null })
        val power = analyzer.analyzePowerConsumption(5000)
        assertEquals(0L, power.screenOn.duration)
        assertEquals(3600L, power.screenOff.duration)
        assertEquals(4, power.screenOff.usedPercentage)
        assertTrue(power.appStats.isEmpty())
    }
}
