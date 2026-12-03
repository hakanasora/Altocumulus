package altocumulus.battery.stats.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HistoryRetentionTest {
    private val dayMs = 24 * 3600 * 1000L

    @Test fun currentBootUsesElapsedAgeAndDoesNotReadOlderBoots() {
        val previous = sequence<Pair<Int, Long>> { error("Current uptime already covers the retention window") }

        assertEquals(HistoryRetentionCutoff(12, 10 * dayMs), historyRetentionCutoff(12, 40 * dayMs, previous))
    }

    @Test fun previousBootUsesOnlyObservedUptime() {
        val previous = sequenceOf(11 to 12 * dayMs, 8 to 18 * dayMs)

        assertEquals(HistoryRetentionCutoff(8, 6 * dayMs), historyRetentionCutoff(12, 6 * dayMs, previous))
    }

    @Test fun elapsedWindowMustBeExceededBeforePruning() {
        val previous = sequenceOf(11 to 26 * dayMs)

        assertNull(historyRetentionCutoff(12, 4 * dayMs, previous))
        assertNull(historyRetentionCutoff(12, 4 * dayMs, emptySequence()))
    }
}
