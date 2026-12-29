package io.github.surpdeh.sheepcounter.app

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import io.github.surpdeh.sheepcounter.counting.Tally
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
class TallyStoreTest {
    private val application = ApplicationProvider.getApplicationContext<Application>()
    private var store = TallyStore(application)
    private val monday = Instant.parse("2026-12-28T04:12:00.123Z")
    private val tuesday = Instant.parse("2026-12-29T04:12:00Z")

    private val shown get() = store.all().map { it.savedAt to it.tally }

    @After
    fun close() = store.close()

    @Test
    fun talliesSurviveARestartNewestFirst() {
        store.save(tuesday, Tally(-3, 1))
        store.save(monday, Tally(101, -2))
        store.save(tuesday, Tally(0, -7))
        store.close()
        store = TallyStore(application)
        assertEquals(listOf(tuesday to Tally(0, -7), tuesday to Tally(-3, 1), monday to Tally(101, -2)), shown)
    }

    @Test
    fun deletedTallyGoesAloneAndComesBackAsItWas() {
        repeat(3) { store.save(monday, Tally(it)) }
        val before = store.all()
        val deleted = before[1]
        store.delete(deleted.id)
        assertEquals(before - deleted, store.all())
        store.restore(deleted)
        store.restore(deleted)
        assertEquals(before, store.all())
    }

    @Test
    fun tallySavedAfterADeleteDoesNotStopItComingBack() {
        store.save(monday, Tally(1))
        val deleted = store.all().single()
        store.delete(deleted.id)
        store.save(tuesday, Tally(2))
        store.restore(deleted)
        assertEquals(listOf(tuesday to Tally(2), monday to Tally(1)), shown)
    }
}
