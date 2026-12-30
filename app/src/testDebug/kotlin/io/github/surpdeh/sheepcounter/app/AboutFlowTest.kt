package io.github.surpdeh.sheepcounter.app

import android.app.Application
import android.content.Intent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.waitUntilExactlyOneExists
import androidx.test.core.app.ApplicationProvider
import io.github.surpdeh.sheepcounter.app.ui.LicenceText
import io.github.surpdeh.sheepcounter.detect.YoloModel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
class AboutFlowTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val application = ApplicationProvider.getApplicationContext<Application>()
    private lateinit var app: ActivityController<MainActivity>

    @After
    fun close() {
        app.close()
    }

    @Test
    fun aboutShowsTheInstalledVersionAndOpensItsSource() {
        shadowOf(application.packageManager).getInternalMutablePackageInfo(application.packageName).versionName = "9.8.7"
        openAbout()
        compose.onNodeWithText("Version 9.8.7").assertIsDisplayed()
        control("Source code").performClick()
        val opened = shadowOf(app.get()).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, opened.action)
        assertEquals("https://github.com/surpdeh/sheep-counter/tree/v9.8.7", opened.dataString)
    }

    @Test
    fun everyLicenceOpensAndBackReturnsToTheTallies() {
        val firstWords = mapOf(
            LicenceText.App to "GNU AFFERO GENERAL PUBLIC LICENSE",
            LicenceText.Libraries to "Apache License",
            LicenceText.LiteRt to "Apache License",
            LicenceText.Libyuv to "LibYuv Project Authors",
            LicenceText.Barlow to "Barlow Project Authors",
        )
        openAbout()
        for (licence in LicenceText.entries) {
            control(application.getString(licence.title)).performClick()
            text(firstWords.getValue(licence))
            control("Back to About").performClick()
        }
        control("Back to saved tallies").performClick()
        compose.onNodeWithText("Saved tallies").assertIsDisplayed()
    }

    @Test
    fun systemBackGoesUpOnePageAtATime() {
        openAbout()
        control("Everything in the app").performClick()
        text("YOLO26s model")
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("com.google.ai.edge.litert:litert"))
        back()
        control("Source code").assertIsDisplayed()
        back()
        compose.onNodeWithText("Saved tallies").assertIsDisplayed()
        back()
        control("Save tally").assertIsDisplayed()
    }

    @Test
    fun liteRtNoticesAreWhole() {
        openAbout()
        val notices = application.assets.open("licences/${LicenceText.LiteRt.file}").use { it.readBytes().decodeToString() }
        for (part in listOf("Caffe", "Slinky", "Abseil")) assertTrue("$part is missing", part in notices)
        assertTrue("Only ${notices.length} characters", notices.length > 1_900_000)
    }

    @Test
    fun modelFindsAsManyKindsOfObjectAsAboutSays() {
        openAbout()
        text("finds ${YoloModel.YOLO26S.labelCount} kinds of object")
        val labels = application.assets.open("yolo26s_w8a32.tflite.labels.txt").bufferedReader().use { it.readLines() }
        assertEquals(labels.size, YoloModel.YOLO26S.labelCount)
    }

    private fun openAbout() {
        app = Robolectric.buildActivity(MainActivity::class.java, Intent()).setup()
        compose.waitForIdle()
        control("Tallies").performClick()
        control("About").performClick()
    }

    private fun back() {
        compose.runOnUiThread { app.get().onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun text(text: String) = compose.waitUntilExactlyOneExists(hasText(text, substring = true), 20_000)

    private fun control(name: String) =
        compose.onNode(hasClickAction() and (hasText(name) or hasContentDescription(name)))
}
