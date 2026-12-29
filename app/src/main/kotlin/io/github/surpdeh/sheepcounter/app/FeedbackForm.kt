package io.github.surpdeh.sheepcounter.app

import android.database.sqlite.SQLiteException
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.surpdeh.sheepcounter.feedback.Feedback
import io.github.surpdeh.sheepcounter.feedback.MOST_COMMENT_CHARACTERS
import io.github.surpdeh.sheepcounter.feedback.NewReport
import io.github.surpdeh.sheepcounter.feedback.TesterKey
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The feedback that is being written. The comment and the chosen recording outlive the app's process. The key does not,
 * because it must not be in the saved state. Use it on the main thread only.
 */
class FeedbackForm(
    private val files: Recordings,
    private val feedback: Feedback,
    private val saved: SavedStateHandle,
    private val background: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {
    /** The finished recordings, newest first. */
    var recordings by mutableStateOf(emptyList<SavedRecording>())
        private set

    /** False while a recording ends or the files are being read, so there may be a newer one. */
    private var isUpToDate by mutableStateOf(false)

    private var chosenName by mutableStateOf(saved.get<String>(CHOSEN))
    private var contents by mutableStateOf<Pair<SavedRecording, RecordingContent>?>(null)
    private var finding: Job? = null
    private var reading: Pair<SavedRecording, Job>? = null

    var comment by mutableStateOf(saved.get<String>(COMMENT).orEmpty())
        private set
    var keyText by mutableStateOf("")
        private set
    var couldNotStore by mutableStateOf(false)
        private set

    /** The one that the tester chose, or else the latest. Null while that is not known. */
    val chosen: SavedRecording?
        get() = if (isUpToDate) recordings.find { it.name == chosenName } ?: recordings.firstOrNull() else null

    /** What is in the [chosen] recording, or null until it has been read. */
    val content: RecordingContent? get() = contents?.takeIf { it.first == chosen }?.second

    val hasNoRecording get() = isUpToDate && recordings.isEmpty()

    /** Looks for recordings once none is being made. A tester who is recording keeps the list from before. */
    fun onRecorderChange(isIdle: Boolean) {
        finding?.cancel()
        isUpToDate = false
        if (!isIdle) return
        finding = viewModelScope.launch {
            recordings = withContext(background) { files.all() }
            isUpToDate = true
        }
    }

    /** Starts to read a recording. One that cannot be read leaves the list. */
    fun read(recording: SavedRecording) {
        val isBeingRead = reading?.let { (it, job) -> it == recording && job.isActive } ?: false
        if (contents?.first == recording || isBeingRead) return
        reading?.second?.cancel()
        reading = recording to viewModelScope.launch {
            val content = withContext(background) { files.read(recording) }
            if (content == null) recordings -= recording else contents = recording to content
        }
    }

    /** Null chooses the latest. */
    fun choose(name: String?) {
        chosenName = name
        saved[CHOSEN] = name
    }

    fun changeComment(text: String) {
        comment = text.take(MOST_COMMENT_CHARACTERS)
        saved[COMMENT] = comment
        couldNotStore = false
    }

    fun changeKey(text: String) {
        keyText = text
    }

    /** Returns whether the feedback is stored, and so will be sent. A second tap finds the comment gone, and sends nothing. */
    fun send(): Boolean {
        val recording = chosen ?: return false
        val content = content ?: return false
        if (comment.isBlank()) return false
        if (feedback.key.value == null && !saveKey()) return false
        val report = NewReport(comment.trim(), recording.video, content.tally, recording.appVersion, recording.model)
        val isStored = tryToStore { feedback.send(report) }
        if (isStored) changeComment("")
        couldNotStore = !isStored
        return isStored
    }

    /** Returns false when what was typed cannot be a key. */
    fun saveKey(): Boolean {
        val key = TesterKey.parse(keyText) ?: return false
        if (!tryToStore { feedback.saveKey(key) }) return false
        keyText = ""
        return true
    }

    fun retry(id: Long) {
        tryToStore { feedback.retry(id) }
    }

    /** On a full phone a change can fail. The count in progress must not be lost to a crash then. */
    private fun tryToStore(change: () -> Unit) = try {
        change()
        true
    } catch (e: SQLiteException) {
        Log.e("FeedbackForm", "Could not store the feedback", e)
        false
    }

    private companion object {
        const val COMMENT = "comment"
        const val CHOSEN = "chosenRecording"
    }
}
