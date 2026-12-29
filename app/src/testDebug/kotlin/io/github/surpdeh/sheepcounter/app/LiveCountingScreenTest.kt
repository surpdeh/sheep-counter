package io.github.surpdeh.sheepcounter.app

import android.Manifest
import android.app.Activity
import android.app.Application
import android.content.Intent
import android.graphics.Matrix
import android.os.Bundle
import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.waitUntilExactlyOneExists
import androidx.core.graphics.createBitmap
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import io.github.surpdeh.sheepcounter.capture.CameraFrame
import io.github.surpdeh.sheepcounter.counting.Tally
import io.github.surpdeh.sheepcounter.testing.SyntheticClips
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter
import java.time.Instant
import java.util.TimeZone

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w384dp-h823dp-port-xhdpi")
class LiveCountingScreenTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val application = ApplicationProvider.getApplicationContext<Application>()
    private lateinit var app: ActivityController<MainActivity>
    private val count get() = ViewModelProvider(app.get())[LiveDetection::class.java].count

    @After
    fun close() {
        app.close()
    }

    @Test
    fun missingPermissionShowsHowToAllowTheCamera() {
        open()
        control("Allow camera").assertIsDisplayed()
    }

    @Test
    fun cameraThatCannotStartIsUnavailable() {
        shadowOf(application).grantPermissions(Manifest.permission.CAMERA)
        open()
        compose.waitUntilExactlyOneExists(hasText("Try again"), timeoutMillis = 30_000)
    }

    @Test
    fun countAndCorrectionSurviveAndroidClosingTheApp() {
        open()
        countThree()
        repeat(3) { control("Add one").performClick() }
        control("Subtract one").performClick()
        val before = count.saved

        val saved = Bundle()
        app.pause().stop().saveInstanceState(saved).destroy()
        open(saved)

        compose.onNodeWithText("5").assertIsDisplayed()
        compose.onNodeWithText("Corrected +2").assertIsDisplayed()
        assertEquals(before, count.saved)
    }

    @Test
    fun resetClearsTheTallyAndUndoBringsItBack() {
        open()
        countThree()
        control("Add one").performClick()
        control("Reset").performClick()
        compose.onNodeWithText("0").assertIsDisplayed()
        compose.onNodeWithText("Objects counted").assertIsDisplayed()
        compose.onNodeWithText("Reset from 4").assertIsDisplayed()

        control("Undo").performClick()
        compose.onNodeWithText("4").assertIsDisplayed()
        compose.onNodeWithText("Corrected +1").assertIsDisplayed()
        compose.onNodeWithText("Reset from 4").assertDoesNotExist()
    }

    @Test
    fun savedTallyIsListedAndSurvivesARestart() {
        open()
        countThree()
        control("Add one").performClick()
        control("Save tally").performClick()
        compose.onNodeWithText("Saved 4").assertIsDisplayed()
        compose.onNodeWithText("0").assertIsDisplayed()
        compose.onNodeWithText("Objects counted").assertIsDisplayed()

        control("Tallies").performClick()
        assertFourIsListed()
        control("Back to camera").performClick()
        compose.onNodeWithText("Saved 4").assertDoesNotExist()
        control("Save tally").assertIsDisplayed()

        app.close()
        open()
        control("Tallies").performClick()
        assertFourIsListed()
    }

    @Test
    fun saveMessageGoesAfterFourSeconds() {
        open()
        compose.mainClock.autoAdvance = false
        control("Save tally").performClick()
        compose.mainClock.advanceTimeBy(3_900)
        compose.onNodeWithText("Nothing to save").assertIsDisplayed()
        compose.mainClock.advanceTimeBy(200)
        compose.onNodeWithText("Nothing to save").assertDoesNotExist()
    }

    @Test
    fun countStaysWhileTheListIsOpen() {
        open()
        countThree()
        control("Subtract one").performClick()
        val before = count.saved
        control("Tallies").performClick()
        compose.onNodeWithText("No saved tallies yet").assertIsDisplayed()
        compose.runOnUiThread { app.get().onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("2").assertIsDisplayed()
        assertEquals(before, count.saved)
    }

    @Test
    fun refusedCameraIsNotAskedForAgainAfterTheList() {
        open()
        refuseCamera()
        control("Tallies").performClick()
        control("Back to camera").performClick()
        control("Allow camera").assertIsDisplayed()
        assertNull(shadowOf(app.get()).nextStartedActivityForResult)
    }

    @Test
    fun deletedTallyComesBackWithUndo() {
        store { save(Instant.now(), Tally(47)) }
        open()
        control("Tallies").performClick()
        control("Delete tally of 47").performClick()
        compose.onNodeWithText("No saved tallies yet").assertIsDisplayed()
        compose.onNodeWithText("Deleted 47").assertIsDisplayed()
        control("Undo").performClick()
        compose.onNodeWithText("Deleted 47").assertDoesNotExist()
        control("Delete tally of 47").assertIsDisplayed()

        compose.mainClock.autoAdvance = false
        control("Delete tally of 47").performClick()
        compose.mainClock.advanceTimeBy(7_900)
        control("Undo").assertIsDisplayed()
        compose.mainClock.advanceTimeBy(200)
        control("Undo").assertDoesNotExist()
        store { assertEquals(emptyList<SavedTally>(), all()) }
    }

    @Test
    fun leavingTheListEndsTheUndo() {
        store { save(Instant.now(), Tally(47)) }
        open()
        control("Tallies").performClick()
        control("Delete tally of 47").performClick()
        control("Back to camera").performClick()
        control("Tallies").performClick()
        compose.onNodeWithText("No saved tallies yet").assertIsDisplayed()
        compose.onNodeWithText("Deleted 47").assertDoesNotExist()
    }

    @Test
    fun openListFollowsTheTimeZone() {
        val before = TimeZone.getDefault()
        try {
            val savedAt = Instant.parse("2020-06-10T21:05:00Z")
            store { save(savedAt, Tally(47)) }
            TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
            open()
            control("Tallies").performClick()
            compose.onNodeWithText("Wed 10 Jun 2020, 9:05 pm").assertIsDisplayed()

            TimeZone.setDefault(TimeZone.getTimeZone("Asia/Kathmandu"))
            application.sendBroadcast(Intent(Intent.ACTION_TIMEZONE_CHANGED))
            shadowOf(Looper.getMainLooper()).idle()
            compose.onNodeWithText("Thu 11 Jun 2020, 2:50 am").assertIsDisplayed()
        } finally {
            TimeZone.setDefault(before)
        }
    }

    private fun refuseCamera() {
        val request = shadowOf(app.get()).nextStartedActivityForResult
        compose.runOnUiThread {
            ReflectionHelpers.callInstanceMethod<Unit>(
                app.get(),
                "dispatchActivityResult",
                ClassParameter.from(String::class.java, "@android:requestPermissions:"),
                ClassParameter.from(Int::class.java, request.requestCode),
                ClassParameter.from(Int::class.java, Activity.RESULT_CANCELED),
                ClassParameter.from(Intent::class.java, null),
                ClassParameter.from(String::class.java, "test"),
            )
        }
    }

    private fun assertFourIsListed() {
        compose.onNodeWithText("Counted 3, corrected +1", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("4", useUnmergedTree = true).assertIsDisplayed()
        control("Delete tally of 4").assertIsDisplayed()
    }

    private fun store(use: TallyStore.() -> Unit) = TallyStore(application).use(use)

    private fun open(saved: Bundle? = null) {
        app = Robolectric.buildActivity(MainActivity::class.java)
        if (saved == null) app.setup() else app.setup(saved)
        compose.waitForIdle()
    }

    private fun countThree() {
        compose.runOnUiThread {
            val scene = SyntheticClips.all.single { it.name == "crossing" }.scene
            val picture = createBitmap(4, 3)
            scene.forEach { count.update(CameraFrame(it.time, picture, Matrix()), it.detections) }
        }
        compose.onNodeWithText("3").assertIsDisplayed()
    }

    private fun control(name: String) =
        compose.onNode(hasClickAction() and (hasText(name) or hasContentDescription(name)))
}
