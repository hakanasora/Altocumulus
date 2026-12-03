package altocumulus.battery.stats.utils

import altocumulus.battery.stats.utils.HistorySnapshotStore.Refresh
import altocumulus.battery.stats.utils.HistorySnapshotStore.State
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

class HistorySnapshotStoreTest {
    private val records = listOf(row(100, event = 2), row(160), row(220, event = 1))

    @Test
    fun currentCaptureTailKeepsSameSecondSamplesAfterClockRollback() = runBlocking {
        val now = AtomicLong(222)
        val captured = records.mapIndexed { index, item ->
            item.copy(sampleId = index.toLong() + 1, elapsedRealtimeMs = item.timestamp * 1000)
        }
        withStore(now, { time -> HistorySnapshot.build(captured, time) }) { store ->
            store.warm()
            val original = ready(store)
            val session = original.snapshot.sessions.single()
            val first = row(200).copy(sampleId = 4, elapsedRealtimeMs = 220100, batteryPercentage = 49)
            val second = row(200).copy(sampleId = 5, elapsedRealtimeMs = 220400, batteryPercentage = 48)
            store.committed(first)
            store.committed(second)
            val input = checkNotNull(store.chartInput(original, session))
            assertEquals(listOf(4L, 5L), input.tail.map { it.sampleId })
            val chart = original.snapshot.chart(session, input)
            assertEquals(220400L, chart.end)
            assertEquals(200L, chart.wallTimeAt(chart.end))
        }
    }

    @Test
    fun lateOrdinarySampleRefreshesACompletedSession() = runBlocking {
        val recorded = AtomicReference(records.mapIndexed { index, item ->
            item.copy(sampleId = index + 1L, elapsedRealtimeMs = item.timestamp * 1000)
        })
        val lateSample = row(180).copy(sampleId = 4, elapsedRealtimeMs = 180_000)

        withStore(AtomicLong(222), { now -> HistorySnapshot.build(recorded.get(), now) }) { store ->
            store.warm()
            val original = ready(store)
            recorded.set(recorded.get() + lateSample)
            store.committed(lateSample)

            assertFalse("An ordinary sample inside a closed session must retire the old snapshot", store.isFresh(original))
            assertEquals(listOf(1L, 2L, 4L), fresh(store, original).snapshot.sessions.single().samples.map { it.sampleId })
        }
    }

    @Test
    fun inFlightReadCannotPublishASessionMissingALateSample() = runBlocking {
        val recorded = AtomicReference(records.mapIndexed { index, item ->
            item.copy(sampleId = index + 1L, elapsedRealtimeMs = item.timestamp * 1000)
        })
        val lateSample = row(180).copy(sampleId = 4, elapsedRealtimeMs = 180_000)
        val readStarted = CountDownLatch(1)
        val releaseRead = CountDownLatch(1)
        try {
            withStore(AtomicLong(222), { now ->
                val snapshot = HistorySnapshot.build(recorded.get(), now)
                readStarted.countDown()
                check(releaseRead.await(5, TimeUnit.SECONDS))
                snapshot
            }) { store ->
                store.warm()
                assertTrue(readStarted.await(5, TimeUnit.SECONDS))
                recorded.set(recorded.get() + lateSample)
                store.committed(lateSample)
                releaseRead.countDown()

                assertEquals(listOf(1L, 2L, 4L), ready(store).snapshot.sessions.single().samples.map { it.sampleId })
            }
        } finally {
            releaseRead.countDown()
        }
    }

    @Test
    fun legacyZoneChangeRefreshesTheWindowEvenWhenUtcTimeStaysFixed() = runBlocking {
        val legacyOffset = AtomicLong(0)
        val legacyTime = { now: Long -> now + legacyOffset.get() }
        withStore(AtomicLong(90), { now ->
            HistorySnapshot.build(records, now, legacyNow = legacyTime(now))
        }, legacyTime) { store ->
            store.warm()
            val original = ready(store)
            assertTrue(original.snapshot.sessions.isEmpty())
            assertEquals(Long.MAX_VALUE, original.snapshot.expiresAt)

            legacyOffset.set(3600)
            store.warm()

            assertFalse(store.isFresh(original))
            assertEquals(1, fresh(store, original).snapshot.sessions.size)
        }
    }

    @Test
    fun inFlightReadCannotPublishASnapshotOfThePreviousLegacyZone() = runBlocking {
        val legacyOffset = AtomicLong(0)
        val legacyTime = { now: Long -> now + legacyOffset.get() }
        val readStarted = CountDownLatch(1)
        val releaseRead = CountDownLatch(1)
        try {
            withStore(AtomicLong(90), { now ->
                val snapshot = HistorySnapshot.build(records, now, legacyNow = legacyTime(now))
                readStarted.countDown()
                check(releaseRead.await(5, TimeUnit.SECONDS))
                snapshot
            }, legacyTime) { store ->
                store.warm()
                assertTrue(readStarted.await(5, TimeUnit.SECONDS))
                legacyOffset.set(3600)
                releaseRead.countDown()

                assertEquals(1, ready(store).snapshot.sessions.size)
            }
        } finally {
            releaseRead.countDown()
        }
    }

    @Test
    fun readersShareSnapshotAndOrdinaryTailSurvivesPastChartPadding() = runBlocking {
        val time = AtomicLong(220)
        val reads = AtomicInteger()
        withStore(time, { now ->
            reads.incrementAndGet()
            HistorySnapshot.build(records, now)
        }) { store ->
            store.warm()
            val original = ready(store)
            repeat(5) { assertSame(original, (store.warm() as State.Content).loaded) }
            time.set(225)
            store.committed(row(225))
            time.set(226)
            store.committed(row(225).copy(batteryPercentage = 48))
            time.set(4000)
            store.committed(row(4000))
            assertSame(original, (store.current() as State.Content).loaded)
            assertEquals(1, reads.get())
            val session = original.snapshot.sessions.single()
            val chart = original.snapshot.chart(session, checkNotNull(store.chartInput(original, session)))
            assertEquals(225L, chart.end)
            assertEquals(48, chart.contextRuns.last().last().percentage)
        }
    }

    @Test
    fun expiryInvalidatesSnapshotAndReferenceWithoutNewWrites() = runBlocking {
        val time = AtomicLong(100 + HISTORY_WINDOW_SECONDS)
        val releaseRead = CountDownLatch(1)
        try {
            withStore(time, { now ->
                if (now > 100 + HISTORY_WINDOW_SECONDS) check(releaseRead.await(5, TimeUnit.SECONDS))
                HistorySnapshot.build(records, now)
            }) { store ->
                store.warm()
                val original = ready(store)
                val ref = original.snapshot.sessions.single().ref
                val prepared = prepare(store, original)
                assertTrue(store.handOff(prepared))
                time.incrementAndGet()
                awaitState(store) { it is State.Content && it.refresh == Refresh.Refreshing }
                assertRefreshing(store, original)
                assertNull(store.resolve(original, ref))
                assertNull(store.takePreparedOverview(original, ref))
                assertFalse(store.handOff(prepared))
                releaseRead.countDown()
                assertNull(store.resolve(fresh(store, original), ref))
            }
        } finally {
            releaseRead.countDown()
        }
    }

    @Test
    fun deletionAndCommittedTransitionsCannotPublishAnOldReadOrHandoff() = runBlocking {
        val time = AtomicLong(220)
        val readStarted = CountDownLatch(1)
        val releaseRead = CountDownLatch(1)
        val reads = AtomicInteger()
        try {
            withStore(time, { now ->
                when (reads.incrementAndGet()) {
                    1 -> HistorySnapshot.build(records, now)
                    2 -> {
                        readStarted.countDown()
                        check(releaseRead.await(5, TimeUnit.SECONDS))
                        HistorySnapshot.build(records, now)
                    }
                    else -> HistorySnapshot.build(emptyList(), now)
                }
            }) { store ->
                store.warm()
                val original = ready(store)
                val session = original.snapshot.sessions.single()
                val prepared = prepare(store, original)
                assertTrue(store.handOff(prepared))
                time.incrementAndGet()
                store.committed(row(221, event = 2))
                assertTrue(readStarted.await(5, TimeUnit.SECONDS))
                assertRefreshing(store, original)
                repeat(5) { store.warm() }
                assertEquals(2, reads.get())
                store.beginMutation()
                assertSame(State.InitialLoading, store.current())
                assertFalse(store.isFresh(original))
                assertNull(store.takePreparedOverview(original, session.ref))
                assertFalse(store.handOff(prepared))
                store.finishMutation(succeeded = true)
                releaseRead.countDown()
                assertNull(ready(store).snapshot.resolve(session.ref))
                assertEquals(3, reads.get())
            }
        } finally {
            releaseRead.countDown()
        }
    }

    @Test
    fun firstReadFailureIsDistinctFromEmptyAndWarmRetries() = runBlocking {
        val reads = AtomicInteger()
        withStore(AtomicLong(220), { now ->
            check(reads.incrementAndGet() > 1)
            HistorySnapshot.build(emptyList(), now)
        }) { store ->
            assertSame(State.InitialLoading, store.current())
            assertEquals(0, reads.get())
            store.warm()
            awaitState(store) { it == State.InitialFailure }
            repeat(5) { assertSame(State.InitialFailure, store.current()) }
            assertEquals(1, reads.get())
            store.warm()
            assertTrue(ready(store).data.sessions.isEmpty())
            assertEquals(2, reads.get())
        }
    }

    @Test
    fun failedRefreshKeepsDisplayedRowsAndOnlyWarmRetriesWithoutNewEvents() = runBlocking {
        val reads = AtomicInteger()
        withStore(AtomicLong(220), { now ->
            check(reads.incrementAndGet() != 2)
            HistorySnapshot.build(records, now)
        }) { store ->
            store.warm()
            val original = ready(store)
            val ref = original.data.sessions.single().ref
            store.committed(row(220, event = 1))
            val failed = awaitState(store) { it is State.Content && it.refresh == Refresh.RefreshFailed } as State.Content
            assertSame(original.data.sessions, failed.sessions)
            repeat(5) { assertSame(failed, store.current()) }
            assertEquals(2, reads.get())
            assertNull(store.resolve(original, ref))
            assertFalse(store.isFresh(original))
            store.warm()
            assertEquals(ref, store.resolve(fresh(store, original), ref)?.ref)
            assertEquals(3, reads.get())
        }
    }

    @Test
    fun detailReferenceMustMatchFreshSessionEvenIfItsFirstBoundaryIsUnchanged() = runBlocking {
        val time = AtomicLong(225)
        val reads = AtomicInteger()
        withStore(time, { now ->
            when (reads.incrementAndGet()) {
                1 -> HistorySnapshot.build(records, now)
                2 -> error("history read failed")
                else -> HistorySnapshot.build(records.dropLast(1) + row(225, event = 1), now)
            }
        }) { store ->
            store.warm()
            val original = ready(store)
            val ref = original.data.sessions.single().ref
            assertEquals(ref, store.resolve(original, ref)?.ref)

            store.committed(row(225, event = 1))
            val failed = awaitState(store) { it is State.Content && it.refresh == Refresh.RefreshFailed } as State.Content
            assertEquals(ref, failed.sessions.single().ref)
            assertNull(store.resolve(failed.loaded, ref))

            store.warm()
            val replacement = fresh(store, original)
            val newRef = replacement.data.sessions.single().ref
            assertEquals(ref.firstTimestamp, newRef.firstTimestamp)
            assertNull(store.resolve(replacement, ref))
            assertEquals(newRef, store.resolve(replacement, newRef)?.ref)
        }
    }

    @Test
    fun ordinarySampleCommittedDuringReadIsAvailableInThePublishedChartTail() = runBlocking {
        val time = AtomicLong(220)
        val readStarted = CountDownLatch(1)
        val releaseRead = CountDownLatch(1)
        try {
            withStore(time, { now ->
                readStarted.countDown()
                check(releaseRead.await(5, TimeUnit.SECONDS))
                HistorySnapshot.build(records, now)
            }) { store ->
                store.warm()
                assertTrue(readStarted.await(5, TimeUnit.SECONDS))
                time.set(225)
                store.committed(row(225))
                releaseRead.countDown()

                val loaded = ready(store)
                val session = loaded.snapshot.sessions.single()
                val input = checkNotNull(store.chartInput(loaded, session))
                assertEquals(listOf(225L), input.tail.map { it.timestamp })
            }
        } finally {
            releaseRead.countDown()
        }
    }

    @Test
    fun confirmedDeletionStaysHiddenAcrossRepeatedRefreshFailures() = runBlocking {
        val reads = AtomicInteger()
        val time = AtomicLong(220)
        val sessionKey = HistorySnapshot.build(records, time.get()).sessions.single().ref.toDeletedKey()
        withStore(time, { now ->
            when (reads.incrementAndGet()) {
                1 -> HistorySnapshot.build(records, now)
                2, 3 -> error("history read failed")
                else -> HistorySnapshot.build(records, now, setOf(sessionKey))
            }
        }) { store ->
            store.warm()
            val original = ready(store)
            val ref = original.data.sessions.single().ref
            store.beginMutation(clearVisible = false)
            assertRefreshing(store, original)
            store.finishMutation(succeeded = true, deletedKeys = listOf(sessionKey))
            repeat(2) { index ->
                val failed = awaitState(store) { it is State.Content && it.refresh == Refresh.RefreshFailed } as State.Content
                assertTrue(failed.sessions.isEmpty())
                assertEquals(setOf(sessionKey), failed.deletedKeys)
                assertNull(store.resolve(original, ref))
                assertEquals(index + 2, reads.get())
                store.warm()
            }
            val refreshed = fresh(store, original)
            assertTrue(refreshed.data.sessions.isEmpty())
            assertTrue((store.current() as State.Content).deletedKeys.isEmpty())
            assertEquals(4, reads.get())
        }
    }

    @Test
    fun failedHardClearRestoresDatabaseContentsAfterHidingThem() = runBlocking {
        val releaseRead = CountDownLatch(1)
        val reads = AtomicInteger()
        try {
            withStore(AtomicLong(220), { now ->
                if (reads.incrementAndGet() == 2) check(releaseRead.await(5, TimeUnit.SECONDS))
                HistorySnapshot.build(records, now)
            }) { store ->
                store.warm()
                val original = ready(store)
                val prepared = prepare(store, original)
                val ref = prepared.source.session.ref
                assertTrue(store.handOff(prepared))
                store.beginMutation()
                assertSame(State.InitialLoading, store.current())
                store.finishMutation(succeeded = false)
                assertSame(State.InitialLoading, store.current())
                assertFalse(store.isCurrent(prepared.source))
                releaseRead.countDown()
                assertEquals(ref, store.resolve(fresh(store, original), ref)?.ref)
                assertNull(store.takePreparedOverview(original, ref))
                assertEquals(2, reads.get())
            }
        } finally {
            releaseRead.countDown()
        }
    }

    @Test
    fun detailReusesIdenticalChartSamplesAcrossSnapshotsButDetectsChangedContext() = runBlocking {
        val time = AtomicLong(220)
        val reads = AtomicInteger()
        withStore(time, { now ->
            val context = when (reads.incrementAndGet()) {
                1 -> listOf(row(20), row(90))
                2 -> listOf(row(90))
                else -> listOf(row(90).copy(batteryPercentage = 49))
            }
            HistorySnapshot.build(context + records, now)
        }) { store ->
            store.warm()
            val original = ready(store)
            val originalSource = source(store, original)
            store.committed(row(time.incrementAndGet(), event = 2))
            val shifted = fresh(store, original)
            val shiftedSource = source(store, shifted)
            assertFalse(originalSource.input.baseRows == shiftedSource.input.baseRows)
            assertTrue(originalSource.hasSameData(shiftedSource))
            store.committed(row(time.incrementAndGet(), event = 2))
            val changedSource = source(store, fresh(store, shifted))
            assertEquals(shiftedSource.input.baseRows, changedSource.input.baseRows)
            assertFalse(shiftedSource.hasSameData(changedSource))
        }
    }

    @Test
    fun analysisIgnoresLaterWritesButTracksHealthSamplesOutsideTheChart() {
        val time = 225L
        val context = row(20)
        val original = HistorySnapshot.build(listOf(context) + records, time)
        val laterWrite = HistorySnapshot.build(listOf(context) + records + row(225), time)
        val changedHealth = HistorySnapshot.build(listOf(context.copy(batteryPower = 500)) + records, time)
        val originalInput = original.analysisInput(original.sessions.single(), time)
        assertTrue(originalInput.hasSameData(laterWrite.analysisInput(laterWrite.sessions.single(), time)))
        assertFalse(originalInput.hasSameData(changedHealth.analysisInput(changedHealth.sessions.single(), time)))
    }

    @Test
    fun handoffAcceptsSameChartInputsAndRejectsAnOrdinaryTailChange() = runBlocking {
        val time = AtomicLong(220)
        withStore(time, { now -> HistorySnapshot.build(records, now) }) { store ->
            store.warm()
            val original = ready(store)
            val prepared = prepare(store, original)
            val ref = prepared.source.session.ref
            time.incrementAndGet()
            assertTrue(store.handOff(prepared))
            assertSame(prepared, store.takePreparedOverview(original, ref))
            assertNull(store.takePreparedOverview(original, ref))

            assertTrue(store.handOff(prepared))
            store.committed(row(221))
            assertSame(original, (store.current() as State.Content).loaded)
            assertNull(store.takePreparedOverview(original, ref))
            assertFalse(store.handOff(prepared))

            val updated = prepare(store, original)
            time.set(300)
            store.committed(row(300))
            assertTrue(store.handOff(updated))
            assertEquals(221L, store.takePreparedOverview(original, ref)?.chart?.end)
        }
    }

    @Test
    fun handoffExpiresWhenTheRetentionCutoffRemovesChartContextBeforeTheSession() = runBlocking {
        val time = AtomicLong(75 + HISTORY_WINDOW_SECONDS)
        withStore(time, { now -> HistorySnapshot.build(listOf(row(75)) + records, now) }) { store ->
            store.warm()
            val original = ready(store)
            val prepared = prepare(store, original)
            assertEquals(75L, prepared.chart.start)
            assertTrue(store.handOff(prepared))

            time.incrementAndGet()
            assertSame(original, (store.current() as State.Content).loaded)
            assertNull(store.takePreparedOverview(original, prepared.source.session.ref))
            assertEquals(100L, prepare(store, original).chart.start)
        }
    }

    @Test
    fun nonDestructiveMutationKeepsReadyMountedRejectsStaleReadsAndHandoffsAndRefreshes() = runBlocking {
        val time = AtomicLong(220)
        val staleReadStarted = CountDownLatch(1)
        val releaseStaleRead = CountDownLatch(1)
        val reads = AtomicInteger()
        val observed = java.util.Collections.synchronizedList(mutableListOf<State>())
        try {
            withStore(time, { now ->
                when (reads.incrementAndGet()) {
                    1 -> HistorySnapshot.build(records, now)
                    2 -> {
                        staleReadStarted.countDown()
                        check(releaseStaleRead.await(5, TimeUnit.SECONDS))
                        HistorySnapshot.build(records, now)
                    }
                    else -> HistorySnapshot.build(emptyList(), now)
                }
            }) { store ->
                store.warm()
                val original = ready(store)
                val collector = launch {
                    store.states.collect { observed.add(it) }
                }
                try {
                    val session = original.snapshot.sessions.single()
                    val prepared = prepare(store, original)
                    assertTrue(store.handOff(prepared))

                    store.beginMutation(clearVisible = false)
                    assertRefreshing(store, original)
                    assertNull(store.takePreparedOverview(original, session.ref))
                    assertFalse(store.handOff(prepared))
                    assertNull(store.chartInput(original, session))
                    assertNull(store.resolve(original, session.ref))
                    store.finishMutation(succeeded = true)
                    assertTrue(staleReadStarted.await(5, TimeUnit.SECONDS))

                    store.beginMutation(clearVisible = false)
                    assertRefreshing(store, original)
                    assertFalse(store.handOff(prepared))
                    store.finishMutation(succeeded = true)
                    releaseStaleRead.countDown()

                    val refreshed = fresh(store, original)
                    assertNull(refreshed.snapshot.resolve(session.ref))
                    assertEquals(3, reads.get())
                    assertTrue(observed.none { it is State.InitialLoading })
                } finally {
                    collector.cancel()
                }
            }
        } finally {
            releaseStaleRead.countDown()
        }
    }

    @Test
    fun indexedSnapshotSupportsStoreResolveSummaryHandoffAndLiveTail() = runBlocking {
        val time = AtomicLong(222)
        val captured = records.mapIndexed { index, item ->
            item.copy(sampleId = index.toLong() + 1, elapsedRealtimeMs = item.timestamp * 1000)
        }
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        try {
            val store = HistorySnapshotStore(scope, time::get) { now ->
                val scanner = StreamingSessionScanner(collectSamples = false)
                val indexedSessions = captured.mapNotNull { scanner.accept(HistorySample.from(it))?.indexed }
                HistoryData(
                    HistorySnapshot.fromIndex(
                        indexedSessions = indexedSessions,
                        now = now,
                        lastSampleId = captured.maxOf { it.sampleId },
                        loadSession = { target ->
                            val s = StreamingSessionScanner(collectSamples = true)
                            captured.asSequence()
                                .mapNotNull { s.accept(HistorySample.from(it))?.session }
                                .firstOrNull { it.ref == target.summary.ref }
                        },
                        loadSlice = { target, start, end ->
                            captured.filter {
                                it.captureId == target.captureId &&
                                    it.elapsedRealtimeMs != null &&
                                    it.elapsedRealtimeMs in start..end
                            }.map(HistorySample::from)
                        }
                    )
                )
            }
            store.warm()
            val original = ready(store)
            val summary = original.data.sessions.single()
            assertEquals(summary, store.resolveSummary(original, summary.ref))
            val initialInput = checkNotNull(store.chartInput(original, summary))
            val initialSource = HistoryDetailSource(original, summary, initialInput)
            assertTrue(store.isCurrent(initialSource))

            val prepared = PreparedHistoryOverview(
                HistoryDetailSource(original, checkNotNull(store.resolve(original, summary.ref)), initialInput),
                original.snapshot.chart(checkNotNull(store.resolve(original, summary.ref)), initialInput)
            )
            assertTrue(store.handOff(prepared))

            store.committed(row(223).copy(sampleId = 4, elapsedRealtimeMs = 220100, batteryPercentage = 49))
            assertFalse(store.isCurrent(initialSource))
            assertNull(store.takePreparedOverview(original, summary.ref))

            val updatedInput = checkNotNull(store.chartInput(original, summary))
            assertEquals(listOf(4L), updatedInput.tail.map { it.sampleId })
            val updatedChart = original.snapshot.chart(checkNotNull(store.resolve(original, summary.ref)), updatedInput)
            assertEquals(220100L, updatedChart.end)
        } finally {
            scope.cancel()
        }
    }

    private fun prepare(store: HistorySnapshotStore, ready: HistorySnapshotStore.Loaded): PreparedHistoryOverview {
        val source = source(store, ready)
        return PreparedHistoryOverview(source, ready.snapshot.chart(source.session, source.input))
    }

    private fun source(store: HistorySnapshotStore, loaded: HistorySnapshotStore.Loaded): HistoryDetailSource {
        val session = loaded.snapshot.sessions.single()
        return HistoryDetailSource(loaded, session, checkNotNull(store.chartInput(loaded, session)))
    }

    private suspend fun ready(store: HistorySnapshotStore): HistorySnapshotStore.Loaded = fresh(store)

    private suspend fun awaitState(store: HistorySnapshotStore, matches: (State) -> Boolean): State =
        withTimeout(5000) { store.states.first(matches) }

    private suspend fun fresh(
        store: HistorySnapshotStore,
        previous: HistorySnapshotStore.Loaded? = null
    ): HistorySnapshotStore.Loaded = withTimeout(5000) {
        store.states.filterIsInstance<State.Content>().first { it.refresh == Refresh.Fresh && it.loaded !== previous }.loaded
    }

    private fun assertRefreshing(store: HistorySnapshotStore, original: HistorySnapshotStore.Loaded) {
        val retained = store.current() as State.Content
        assertEquals(Refresh.Refreshing, retained.refresh)
        assertSame(original, retained.loaded)
        assertSame(original.data.sessions, retained.sessions)
    }

    private suspend fun withStore(
        time: AtomicLong,
        read: (Long) -> HistorySnapshot,
        legacyTime: (Long) -> Long = ::legacyClock,
        block: suspend (HistorySnapshotStore) -> Unit
    ) {
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        try {
            block(HistorySnapshotStore(scope, time::get, legacyTime) { now -> HistoryData(read(now)) })
        } finally {
            scope.cancel()
        }
    }

    private fun row(time: Long, event: Int = 0) = BatteryStatsItem(
        time, "app", 3, 50, -2000, 30, 1, if (time >= 220) 1 else 0, event, 1
    )
}
