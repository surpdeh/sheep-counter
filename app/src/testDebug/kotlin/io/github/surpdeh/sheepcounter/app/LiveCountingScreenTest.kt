package io.github.surpdeh.sheepcounter.app

import android.Manifest
import android.app.Application
import android.graphics.Matrix
import android.os.Bundle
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
import io.github.surpdeh.sheepcounter.testing.SyntheticClips
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config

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
