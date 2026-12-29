package io.github.surpdeh.sheepcounter.app

import android.database.sqlite.SQLiteException
import android.util.Log
import androidx.lifecycle.ViewModel
import io.github.surpdeh.sheepcounter.counting.Clock
import io.github.surpdeh.sheepcounter.counting.Tally
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** What came of a tap on Save. Two of them are never equal, so each is shown for its own time. */
sealed interface SaveNotice {
    class Saved(val tally: Tally) : SaveNotice

    class NothingToSave : SaveNotice

    class Failed : SaveNotice
}

/** [deleted] is the last deleted tally, while it can be undone. */
data class TallyList(val tallies: List<SavedTally>, val deleted: SavedTally? = null)

/**
 * Saves counts and lists them. Use it on the main thread only.
 *
 * The database work runs right there on purpose. The rows are tiny, and "Saved 47" is only shown once 47 is stored.
 */
class SavedTallies(
    private val store: TallyStore,
    private val clock: Clock,
    private val time: TimeSource = TimeSource.Monotonic,
) : ViewModel() {
    private val lists by lazy { MutableStateFlow(TallyList(store.all())) }
    private val notices = MutableStateFlow<SaveNotice?>(null)
    private var ignoreTapsUntil: TimeMark? = null

    /** The first use reads the database. */
    val list: StateFlow<TallyList> get() = lists
    val notice: StateFlow<SaveNotice?> = notices.asStateFlow()

    /** Ignores the second tap of a double tap, because an animal that passes between the two would be saved on its own. */
    fun save(count: LiveCount<*>) {
        if (ignoreTapsUntil?.hasNotPassedNow() == true) return
        notices.value = try {
            val saved = count.save { store.save(clock.now(), it) }
            if (saved == null) SaveNotice.NothingToSave() else SaveNotice.Saved(saved)
        } catch (e: SQLiteException) {
            Log.e("SavedTallies", "Could not save the tally", e)
            SaveNotice.Failed()
        }
        if (notices.value is SaveNotice.Saved) {
            ignoreTapsUntil = time.markNow() + 1.seconds
            reload()
        }
    }

    fun forgetNotice() {
        notices.value = null
    }

    fun delete(saved: SavedTally) = orLeaveTheList {
        store.delete(saved.id)
        reload(deleted = saved)
    }

    fun undoDelete() {
        val deleted = list.value.deleted ?: return
        orLeaveTheList {
            store.restore(deleted)
            reload()
        }
    }

    fun forgetDeleted() = lists.update { it.copy(deleted = null) }

    /** On a full phone a change can fail. The list then stays as it was, and the count in progress is not lost to a crash. */
    private fun orLeaveTheList(change: () -> Unit) {
        try {
            change()
        } catch (e: SQLiteException) {
            Log.e("SavedTallies", "Could not change the saved tallies", e)
        }
    }

    private fun reload(deleted: SavedTally? = null) {
        lists.value = TallyList(store.all(), deleted)
    }

    override fun onCleared() = store.close()
}
