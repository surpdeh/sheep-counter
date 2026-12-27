package io.github.surpdeh.sheepcounter.capture

import androidx.camera.core.CameraState
import androidx.camera.core.CameraState.Type
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class CameraHealthTest {
    private val opening = CameraState.create(Type.OPENING)
    private val open = CameraState.create(Type.OPEN)
    private val closing = CameraState.create(Type.CLOSING)
    private val closed = CameraState.create(Type.CLOSED)
    private val waiting = CameraState.create(Type.PENDING_OPEN)
    private val inUse = CameraState.StateError.create(CameraState.ERROR_CAMERA_IN_USE)
    private val broken = CameraState.StateError.create(CameraState.ERROR_CAMERA_FATAL_ERROR)

    @Test
    fun openCameraIsWorking() = assertHealth(
        0 to closed,
        0 to opening,
        500 to open,
        expected = listOf(500L to CameraHealth.Working),
    )

    @Test
    fun leavingAndReturningToTheAppChangesNothing() = assertHealth(
        0 to open,
        1000 to closing,
        100 to closed,
        60_000 to opening,
        expected = listOf(0L to CameraHealth.Working),
    )

    @Test
    fun cameraHeldByAnotherAppIsUnavailableAfterOneSecond() = assertHealth(
        0 to opening,
        100 to waiting,
        5000 to waiting,
        expected = listOf(1100L to CameraHealth.Unavailable),
    )

    @Test
    fun cameraLetGoWithinOneSecondIsNeverUnavailable() = assertHealth(
        0 to waiting,
        900 to opening,
        5000 to open,
        expected = listOf(5900L to CameraHealth.Working),
    )

    @Test
    fun repeatedFailedOpeningIsUnavailableAfterOneSecond() = assertHealth(
        0 to opening,
        600 to CameraState.create(Type.OPENING, inUse),
        600 to CameraState.create(Type.OPENING, CameraState.StateError.create(CameraState.ERROR_MAX_CAMERAS_IN_USE)),
        300 to CameraState.create(Type.PENDING_OPEN, inUse),
        5000 to closed,
        expected = listOf(1600L to CameraHealth.Unavailable),
    )

    @Test
    fun cameraRecoversByItself() = assertHealth(
        0 to open,
        1000 to CameraState.create(Type.PENDING_OPEN, inUse),
        9000 to opening,
        500 to open,
        expected = listOf(0L to CameraHealth.Working, 2000L to CameraHealth.Unavailable, 10_500L to CameraHealth.Working),
    )

    @Test
    fun brokenCameraIsUnavailableAtOnce() = assertHealth(
        0 to opening,
        100 to CameraState.create(Type.CLOSING, broken),
        100 to CameraState.create(Type.CLOSED, broken),
        expected = listOf(100L to CameraHealth.Unavailable),
    )

    /** [states] are the camera's states, each with the wait before it. [expected] are the changes and their times. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun assertHealth(vararg states: Pair<Int, CameraState>, expected: List<Pair<Long, CameraHealth>>) = runTest {
        val camera: Flow<CameraState> = flow {
            for ((wait, state) in states) {
                delay(wait.toLong())
                emit(state)
            }
        }
        val seen = mutableListOf<Pair<Long, CameraHealth>>()
        camera.toHealth().collect { seen += currentTime to it }
        assertEquals(expected, seen)
    }
}
