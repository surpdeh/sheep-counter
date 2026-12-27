package io.github.surpdeh.sheepcounter.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import io.github.surpdeh.sheepcounter.app.R
import io.github.surpdeh.sheepcounter.counting.Tally
import kotlin.math.absoluteValue

/** Uses a true minus sign, which is as wide as the plus. */
internal fun formatCount(count: Int): String = if (count < 0) "−${count.absoluteValue}" else "$count"

internal fun formatCorrection(correction: Int): String =
    if (correction > 0) "+$correction" else formatCount(correction)

@Composable
internal fun tallyDetail(tally: Tally): String =
    if (tally.correction == 0) {
        stringResource(R.string.counted, formatCount(tally.counted))
    } else {
        stringResource(R.string.counted_and_corrected, formatCount(tally.counted), formatCorrection(tally.correction))
    }
