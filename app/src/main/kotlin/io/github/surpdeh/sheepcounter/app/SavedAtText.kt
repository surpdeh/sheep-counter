package io.github.surpdeh.sheepcounter.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleStartEffect
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.temporal.ChronoField
import java.util.Locale

/** The time in the phone's zone. It follows a change of the clock or the zone, and moves on every minute. */
@Composable
internal fun rememberNow(): ZonedDateTime {
    val context = LocalContext.current
    var now by remember { mutableStateOf(ZonedDateTime.now()) }
    LifecycleStartEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                now = ZonedDateTime.now()
            }
        }
        val changes = IntentFilter(Intent.ACTION_TIME_TICK).apply {
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        context.registerReceiver(receiver, changes)
        now = ZonedDateTime.now()
        onStopOrDispose { context.unregisterReceiver(receiver) }
    }
    return now
}

/** Such as "Today, 3:12 pm", "Fri 25 Dec, 7:55 am" or "Fri 25 Dec 2026, 07:55". In English, like the rest of the app. */
internal fun savedAtText(savedAt: Instant, now: ZonedDateTime, is24Hour: Boolean): String {
    val at = savedAt.atZone(now.zone)
    val day = when {
        at.toLocalDate() == now.toLocalDate() -> "Today"
        at.year == now.year -> DayFormat.format(at)
        else -> DayAndYearFormat.format(at)
    }
    return "$day, ${(if (is24Hour) Time24Format else Time12Format).format(at)}"
}

private val DayFormat = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)
private val DayAndYearFormat = DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.ENGLISH)
private val Time24Format = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)
private val Time12Format = DateTimeFormatterBuilder()
    .appendPattern("h:mm ")
    .appendText(ChronoField.AMPM_OF_DAY, mapOf(0L to "am", 1L to "pm"))
    .toFormatter(Locale.ENGLISH)
