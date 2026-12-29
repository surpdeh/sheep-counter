package io.github.surpdeh.sheepcounter.app

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import io.github.surpdeh.sheepcounter.counting.Frame
import io.github.surpdeh.sheepcounter.counting.Tally
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Instant
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TestTimeSource

@RunWith(RobolectricTestRunner::class)
class SavedTalliesTest {
    private val application = ApplicationProvider.getApplicationContext<Application>()
    private val store = TallyStore(application)
    private val time = TestTimeSource()
    private val now = Instant.parse("2026-12-29T04:12:00Z")
    private val saved = SavedTallies(store, { now }, time)
    private val count = LiveCount<Frame>()

    private val tallies get() = saved.list.value.tallies.map { it.tally }
    private val savedTotal get() = (saved.notice.value as SaveNotice.Saved).tally.total

    @After
    fun close() = store.close()

    @Test
    fun doubleTapSavesOnceAndLosesNothing() {
        repeat(47) { count.correct(1) }
        saved.save(count)
        count.correct(1)
        time += 999.milliseconds
        saved.save(count)
        assertEquals(listOf(Tally(0, 47)), tallies)
        assertEquals(47, savedTotal)
        assertEquals(Tally(0, 1), count.state.value.tally)

        time += 1.milliseconds
        saved.save(count)
        assertEquals(listOf(Tally(0, 1), Tally(0, 47)), tallies)
        assertEquals(1, savedTotal)
        assertEquals(now, saved.list.value.tallies.first().savedAt)
    }

    @Test
    fun nothingToSaveSaysSo() {
        saved.save(count)
        assertTrue(saved.notice.value is SaveNotice.NothingToSave)
        assertEquals(emptyList<Tally>(), tallies)
        count.correct(1)
        saved.save(count)
        assertEquals(1, savedTotal)
    }

    @Test
    fun failedSaveKeepsTheCountAndCanBeTriedAgain() {
        // A folder in the place of the database file cannot be opened.
        val file = application.getDatabasePath("tallies.db")
        file.mkdirs()
        count.correct(-2)
        saved.save(count)
        assertTrue(saved.notice.value is SaveNotice.Failed)
        assertEquals(Tally(0, -2), count.state.value.tally)

        file.delete()
        saved.save(count)
        assertEquals(-2, savedTotal)
        assertEquals(listOf(Tally(0, -2)), tallies)
    }

    @Test
    fun failedDeleteAndUndoLeaveTheListAsItWas() {
        store.save(now, Tally(1))
        store.save(now, Tally(2))
        val before = saved.list.value
        val file = application.getDatabasePath("tallies.db")
        fun failing(change: () -> Unit) {
            store.close()
            val kept = file.readBytes()
            file.delete()
            file.mkdirs()
            change()
            file.delete()
            file.writeBytes(kept)
        }
        failing { saved.delete(before.tallies.first()) }
        assertEquals(before, saved.list.value)

        saved.delete(before.tallies.first())
        val deleted = saved.list.value
        failing { saved.undoDelete() }
        assertEquals(deleted, saved.list.value)
        saved.undoDelete()
        assertEquals(before, saved.list.value)
    }

    @Test
    fun deleteCanBeUndoneUntilItIsForgotten() {
        store.save(now, Tally(1))
        store.save(now, Tally(2))
        val before = saved.list.value.tallies
        saved.delete(before.first())
        assertEquals(before.first(), saved.list.value.deleted)
        assertEquals(before.drop(1), saved.list.value.tallies)
        saved.undoDelete()
        assertEquals(TallyList(before), saved.list.value)

        saved.delete(before.first())
        saved.forgetDeleted()
        saved.undoDelete()
        assertNull(saved.list.value.deleted)
        assertEquals(before.drop(1), store.all())
    }
}
