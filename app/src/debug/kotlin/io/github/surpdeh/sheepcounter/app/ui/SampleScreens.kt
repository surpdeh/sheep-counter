package io.github.surpdeh.sheepcounter.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import io.github.surpdeh.sheepcounter.app.R
import io.github.surpdeh.sheepcounter.app.Reset
import io.github.surpdeh.sheepcounter.counting.BoundingBox
import io.github.surpdeh.sheepcounter.counting.Tally
import kotlin.time.Duration.Companion.seconds

private fun sheep(left: Float, top: Float, right: Float, bottom: Float, isCounted: Boolean) =
    ObjectMark(BoundingBox(left, top, right, bottom), "sheep", isCounted)

private val MovingRight = CameraState.Live(
    objects = listOf(
        sheep(.02f, .30f, .18f, .52f, isCounted = false),
        sheep(.20f, .33f, .37f, .56f, isCounted = false),
        sheep(.39f, .31f, .55f, .59f, isCounted = false),
        sheep(.57f, .34f, .72f, .60f, isCounted = true),
        sheep(.74f, .31f, .86f, .52f, isCounted = true),
        sheep(.88f, .33f, .98f, .50f, isCounted = true),
    ),
    travelDegrees = 0f,
)

private val MovingDownLeft = CameraState.Live(
    objects = listOf(
        sheep(.72f, .27f, .88f, .47f, isCounted = false),
        sheep(.50f, .34f, .66f, .56f, isCounted = false),
        sheep(.26f, .44f, .42f, .66f, isCounted = true),
        sheep(.04f, .48f, .20f, .70f, isCounted = true),
    ),
    travelDegrees = 150f,
)

private val CountingFortySeven = CountingUiState(camera = MovingRight, tally = Tally(47))

private val SavedTallies = listOf(
    SavedTallyRow(4, "Today, 3:12 pm", Tally(101, 1)),
    SavedTallyRow(3, "Today, 2:40 pm", Tally(88)),
    SavedTallyRow(2, "Fri 25 Dec, 7:55 am", Tally(216, -2)),
    SavedTallyRow(1, "Wed 23 Dec, 5:20 pm", Tally(97)),
)

private const val SampleLicence = """
                      A SAMPLE LICENCE
                 Version 3, 19 November 2007

Copyright 2026 The Sample Authors. All rights reserved.

Redistribution and use in source and binary forms, with or without
modification, are permitted provided that the following conditions are
met:

  1. Redistributions of source code must keep the copyright notice above, this
     list of conditions and the disclaimer below.

THIS SOFTWARE IS PROVIDED "AS IS" AND WITHOUT WARRANTY OF ANY KIND.
"""

/** Every state of every screen. The previews and the screenshot tests both run over this list. */
enum class SampleScreen(internal val content: @Composable () -> Unit) {
    Counting({ SampleCounting(CountingFortySeven) }),
    CountingEmpty({ SampleCounting(CountingUiState(CameraState.Live(), Tally())) }),
    CountingTurnedLine({ SampleCounting(CountingFortySeven.copy(camera = MovingDownLeft)) }),
    CountingRecording({
        SampleCounting(CountingFortySeven.copy(tally = Tally(1286, -2), recording = 754.seconds, hasVideoForFeedback = true))
    }),
    CountingRecordingEnded({
        SampleCounting(CountingFortySeven.copy(message = stringResource(R.string.recording_saved_storage_full), hasVideoForFeedback = true))
    }),
    CountingMessage({
        SampleCounting(CountingFortySeven.copy(tally = Tally(), message = "Saved 47", hasVideoForFeedback = true))
    }),
    CountingUndo({
        SampleCounting(
            CountingUiState(CameraState.Live(MovingRight.objects.map { it.copy(isCounted = false) }), Tally(), undoableReset = Reset(Tally(1286, -2))),
        )
    }),
    CountingBelowZero({
        SampleCounting(CountingFortySeven.copy(tally = Tally(-31), undoableReset = Reset(Tally(47))))
    }),
    CountingSpeed({
        SampleCounting(CountingFortySeven.copy(speed = DetectionSpeed(24.4f, 38, "GPU", Heat.Light)))
    }),
    CameraPermissionRefused({ SampleCounting(CountingUiState(CameraState.PermissionRefused, Tally())) }),
    CameraUnavailable({ SampleCounting(CountingUiState(CameraState.Unavailable, Tally(47))) }),
    Tallies({ SampleTallies(TalliesUiState(SavedTallies)) }),
    TalliesUndo({
        SampleTallies(TalliesUiState(SavedTallies.map { if (it.id == 3L) it.copy(tally = Tally(-14, 2)) else it }, deleted = Tally(1286, -2)))
    }),
    TalliesEmpty({ SampleTallies(TalliesUiState(emptyList())) }),
    About({ AboutScreen(AboutUiState.Overview("1.2.3", ModelFacts("YOLO26s", "Ultralytics", 640, 80, "AGPL-3.0")), AboutActions()) }),
    AboutLicence({ AboutScreen(AboutUiState.Licence(LicenceText.Barlow, SampleLicence.lines()), AboutActions()) }),
    AboutComponents({
        AboutScreen(
            AboutUiState.Components(
                listOf(
                    Component("Sample font", "OFL-1.1"),
                    Component("sample.camera:camera", "1.2.3, Apache-2.0 and BSD-3-Clause"),
                    Component("sample.group:library", "4.5.6, Apache-2.0"),
                ),
            ),
            AboutActions(),
        )
    }),
    Feedback({
        SampleFeedback(
            FeedbackUiState.Editing(
                comment = "Two sheep went through together and it added one.",
                video = FeedbackVideo("Today, 3:46 pm", 72.seconds, counted = 47),
            ),
        )
    }),
    FeedbackFirst({ SampleFeedback(FeedbackUiState.Editing(comment = "", video = AttachedVideo.Reading, key = KeyEntry())) }),
    FeedbackFull({
        SampleFeedback(
            FeedbackUiState.Editing(
                comment = "It missed two lambs at the gate.",
                video = FeedbackVideo("Fri 25 Dec, 7:55 am", 1503.seconds, counted = -31, sentMinutes = 11),
                key = KeyEntry("3f9c2a7be1", wasRefused = true),
                usesMobileData = true,
                hasOtherRecordings = true,
                hasReports = true,
                couldNotStore = true,
            ),
        )
    }),
    FeedbackNoVideo({ SampleFeedback(FeedbackUiState.Editing(comment = "It added one.", video = AttachedVideo.None, hasReports = true)) }),
    FeedbackChoosing({
        SampleFeedback(
            FeedbackUiState.Choosing(
                listOf(
                    RecordingRow("c", "Today, 3:46 pm", 54, isChosen = true),
                    RecordingRow("b", "Today, 2:10 pm", 1120, isChosen = false),
                    RecordingRow("a", "Fri 25 Dec, 7:55 am", 9, isChosen = false),
                ),
            ),
        )
    }),
    FeedbackQueued({ SampleFeedback(FeedbackUiState.Reports(listOf(sampleReport(1, ReportStatus.Waiting(needsWiFi = true))))) }),
    FeedbackReports({
        SampleFeedback(
            FeedbackUiState.Reports(
                listOf(
                    sampleReport(5, ReportStatus.Waiting(needsWiFi = false)),
                    sampleReport(4, ReportStatus.Sending),
                    sampleReport(3, ReportStatus.Sent(issue = 12)),
                    sampleReport(2, ReportStatus.Sent(issue = null)),
                    sampleReport(1, ReportStatus.Failed(R.string.report_video_missing)),
                ),
                usesMobileData = true,
            ),
        )
    }),
    FeedbackFailed({
        SampleFeedback(
            FeedbackUiState.Reports(
                listOf(
                    sampleReport(3, ReportStatus.Failed(R.string.report_key_refused, canRetry = false)),
                    sampleReport(2, ReportStatus.Failed(R.string.report_no_space)),
                    sampleReport(1, ReportStatus.Failed(R.string.report_refused)),
                ),
                key = KeyEntry(wasRefused = true),
            ),
        )
    }),
}

@Composable
private fun SampleCounting(state: CountingUiState) {
    val objects = (state.camera as? CameraState.Live)?.objects.orEmpty()
    CountingScreen(state, CountingActions()) { SampleScene(objects.map { it.box }) }
}

@Composable
private fun SampleTallies(state: TalliesUiState) {
    TalliesScreen(state, onDelete = {}, onUndoDelete = {}, onAbout = {}, onBack = {})
}

@Composable
private fun SampleFeedback(state: FeedbackUiState) {
    FeedbackScreen(state, FeedbackActions())
}

private fun sampleReport(id: Long, status: ReportStatus) =
    ReportRow(id, "Today, 3:5$id pm", "Two sheep went through together and it added one.", status)
