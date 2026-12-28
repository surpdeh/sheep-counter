package io.github.surpdeh.sheepcounter.app

import android.app.Application
import android.os.Looper
import android.os.Vibrator
import androidx.test.core.app.ApplicationProvider
import io.github.surpdeh.sheepcounter.counting.CountedFrame
import io.github.surpdeh.sheepcounter.counting.Crossing
import io.github.surpdeh.sheepcounter.counting.Direction
import io.github.surpdeh.sheepcounter.counting.FrameTime
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
class CountVibrationTest {
    private val application = ApplicationProvider.getApplicationContext<Application>()
    private val vibration = CountVibration(application)

    private fun vibrates(action: () -> Unit): Boolean {
        val vibrator = shadowOf(application.getSystemService(Vibrator::class.java))
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
        check(!vibrator.isVibrating) { "Still vibrating" }
        action()
        return vibrator.isVibrating
    }

    private fun frame(vararg passes: Direction) = CountedFrame(
        tracks = emptyList(),
        countedTracks = emptySet(),
        travelDegrees = 0f,
        isLocked = true,
        tally = 1,
        events = passes.mapIndexed { id, direction -> Crossing(FrameTime(0), id, direction) },
    )

    @Test
    fun offUntilTurnedOn() {
        assertEquals(false, vibrates { vibration.follow(frame(Direction.FORWARD)) })
        assertEquals(true, vibrates { vibration.toggle() })
        assertEquals(true, vibrates { vibration.follow(frame(Direction.FORWARD)) })
        assertEquals(false, vibrates { vibration.toggle() })
        assertEquals(false, vibrates { vibration.follow(frame(Direction.FORWARD)) })
    }

    @Test
    fun onlyAnAddedCountVibrates() {
        vibration.toggle()
        assertEquals(false, vibrates { vibration.follow(frame()) })
        assertEquals(false, vibrates { vibration.follow(frame(Direction.BACKWARD)) })
        assertEquals(true, vibrates { vibration.follow(frame(Direction.BACKWARD, Direction.FORWARD)) })
    }

    @Test
    fun choiceIsRemembered() {
        vibration.toggle()
        assertEquals(true, CountVibration(application).isOn.value)
    }
}
