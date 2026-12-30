package io.github.surpdeh.sheepcounter.app

import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.surpdeh.sheepcounter.app.ui.CountingActions
import io.github.surpdeh.sheepcounter.app.ui.LicenceText
import io.github.surpdeh.sheepcounter.app.ui.SavedTallyRow
import io.github.surpdeh.sheepcounter.app.ui.TalliesScreen
import io.github.surpdeh.sheepcounter.app.ui.TalliesUiState
import io.github.surpdeh.sheepcounter.app.ui.Timeout
import io.github.surpdeh.sheepcounter.app.ui.UndoTime
import io.github.surpdeh.sheepcounter.app.ui.formatCount
import io.github.surpdeh.sheepcounter.counting.Clock
import io.github.surpdeh.sheepcounter.feedback.FeedbackOwner
import java.time.Instant
import kotlin.time.Duration.Companion.seconds

private enum class AppPage { Camera, Tallies, Feedback, ChooseRecording, Reports, About, Licence, Components }

/**
 * [isRecorderIdle] is false from the start of a recording until its files are complete.
 */
@Composable
internal fun SheepCounterApp(
    count: LiveCount<*>,
    isRecorderIdle: Boolean = true,
    countingScreen: @Composable (message: String?, hasVideoForFeedback: Boolean, actions: CountingActions) -> Unit,
) {
    val saved = viewModel { SavedTallies(TallyStore(checkNotNull(this[APPLICATION_KEY])), Clock(Instant::now)) }
    val feedback = (LocalContext.current.applicationContext as FeedbackOwner).feedback
    val form = viewModel {
        val application = checkNotNull(this[APPLICATION_KEY])
        FeedbackForm(Recordings({ application.recordingsFolder() }), feedback, createSavedStateHandle())
    }
    val screens = rememberSaveableStateHolder()
    var page by rememberSaveable { mutableStateOf(AppPage.Camera) }
    var licence by rememberSaveable { mutableStateOf(LicenceText.App) }
    LaunchedEffect(isRecorderIdle) { form.onRecorderChange(isRecorderIdle) }
    LifecycleResumeEffect(feedback) {
        feedback.schedule()
        onPauseOrDispose {}
    }
    val back = {
        when (page) {
            AppPage.ChooseRecording -> page = AppPage.Feedback
            AppPage.About -> page = AppPage.Tallies
            AppPage.Licence, AppPage.Components -> page = AppPage.About
            else -> {
                saved.forgetDeleted()
                page = AppPage.Camera
            }
        }
    }
    BackHandler(enabled = page != AppPage.Camera, back)
    when (page) {
        AppPage.Tallies -> SavedTalliesScreen(
            saved,
            onAbout = {
                saved.forgetDeleted()
                page = AppPage.About
            },
            onBack = back,
        )
        AppPage.About -> AboutPage(
            onShowLicence = {
                licence = it
                page = AppPage.Licence
            },
            onShowComponents = { page = AppPage.Components },
            onBack = back,
        )
        AppPage.Licence -> LicencePage(licence, back)
        AppPage.Components -> ComponentsPage(back)
        AppPage.Feedback -> FeedbackPage(
            form,
            feedback,
            onChooseRecording = { page = AppPage.ChooseRecording },
            onShowReports = { page = AppPage.Reports },
            onBack = back,
        )
        AppPage.ChooseRecording -> ChooseRecordingPage(form, back)
        AppPage.Reports -> ReportsPage(form, feedback, back)
        // Keeps what the screen remembers while another page is open, such as that it has asked for the camera.
        AppPage.Camera -> screens.SaveableStateProvider("counting") {
            val notice by saved.notice.collectAsState()
            notice?.let { Timeout(it, 4.seconds, hasControls = false, saved::forgetNotice) }
            val actions = CountingActions(
                onSave = { saved.save(count) },
                onShowTallies = {
                    saved.forgetNotice()
                    page = AppPage.Tallies
                },
                onFeedback = {
                    saved.forgetNotice()
                    form.choose(null)
                    page = AppPage.Feedback
                },
                onAddOne = { count.correct(1) },
                onSubtractOne = { count.correct(-1) },
                onReset = count::reset,
                onUndoReset = count::undoReset,
                onUndoExpired = count::forgetReset,
            )
            countingScreen(notice?.text(), form.recordings.isNotEmpty(), actions)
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
private fun SavedTalliesScreen(saved: SavedTallies, onAbout: () -> Unit, onBack: () -> Unit) {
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
        onAbout = onAbout,
        onBack = onBack,
    )
}
