package io.github.surpdeh.sheepcounter.app

import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.surpdeh.sheepcounter.app.ui.CountingActions
import io.github.surpdeh.sheepcounter.app.ui.SavedTallyRow
import io.github.surpdeh.sheepcounter.app.ui.TalliesScreen
import io.github.surpdeh.sheepcounter.app.ui.TalliesUiState
import io.github.surpdeh.sheepcounter.app.ui.Timeout
import io.github.surpdeh.sheepcounter.app.ui.UndoTime
import io.github.surpdeh.sheepcounter.app.ui.formatCount
import io.github.surpdeh.sheepcounter.counting.Clock
import java.time.Instant
import kotlin.time.Duration.Companion.seconds

/** Switches between [countingScreen], which shows [count], and the saved tallies. */
@Composable
internal fun SheepCounterApp(
    count: LiveCount<*>,
    countingScreen: @Composable (message: String?, actions: CountingActions) -> Unit,
) {
    val saved = viewModel { SavedTallies(TallyStore(checkNotNull(this[APPLICATION_KEY])), Clock(Instant::now)) }
    val screens = rememberSaveableStateHolder()
    var isListOpen by rememberSaveable { mutableStateOf(false) }
    if (isListOpen) {
        val close = {
            saved.forgetDeleted()
            isListOpen = false
        }
        BackHandler(onBack = close)
        SavedTalliesScreen(saved, onBack = close)
    } else {
        // Keeps what the screen remembers while the list is open, such as that it has asked for the camera.
        screens.SaveableStateProvider("counting") {
            val notice by saved.notice.collectAsState()
            notice?.let { Timeout(it, 4.seconds, hasControls = false, saved::forgetNotice) }
            val actions = CountingActions(
                onSave = { saved.save(count) },
                onShowTallies = {
                    saved.forgetNotice()
                    isListOpen = true
                },
                onAddOne = { count.correct(1) },
                onSubtractOne = { count.correct(-1) },
                onReset = count::reset,
                onUndoReset = count::undoReset,
                onUndoExpired = count::forgetReset,
            )
            countingScreen(notice?.text(), actions)
        }
    }
}

@Composable
private fun SaveNotice.text() = when (this) {
    is SaveNotice.Saved -> stringResource(R.string.saved_count, formatCount(tally.total))
    is SaveNotice.NothingToSave -> stringResource(R.string.nothing_to_save)
    is SaveNotice.Failed -> stringResource(R.string.save_failed)
}

@Composable
private fun SavedTalliesScreen(saved: SavedTallies, onBack: () -> Unit) {
    val list by saved.list.collectAsState()
    val context = LocalContext.current
    val now = rememberNow()
    val rows = remember(list.tallies, now) {
        val is24Hour = DateFormat.is24HourFormat(context)
        list.tallies.map { SavedTallyRow(it.id, savedAtText(it.savedAt, now, is24Hour), it.tally) }
    }
    list.deleted?.let { Timeout(it, UndoTime, hasControls = true, saved::forgetDeleted) }
    TalliesScreen(
        TalliesUiState(rows, list.deleted?.tally),
        onDelete = { id -> list.tallies.find { it.id == id }?.let(saved::delete) },
        onUndoDelete = saved::undoDelete,
        onBack = onBack,
    )
}
