package io.github.surpdeh.sheepcounter.app

import android.Manifest
import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.waitUntilExactlyOneExists
import androidx.test.core.app.ApplicationProvider
import io.github.surpdeh.sheepcounter.app.ui.SheepCounterTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w384dp-h823dp-port-xhdpi")
class LiveCountingScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val restoration = StateRestorationTester(compose)

    @Test
    fun missingPermissionShowsHowToAllowTheCamera() {
        show()
        control("Allow camera").assertIsDisplayed()
    }

    @Test
    fun cameraThatCannotStartIsUnavailable() {
        shadowOf(ApplicationProvider.getApplicationContext<Application>()).grantPermissions(Manifest.permission.CAMERA)
        show()
        compose.waitUntilExactlyOneExists(hasText("Try again"), timeoutMillis = 30_000)
    }

    @Test
    fun correctedTallySurvivesTheAppBeingClosedInTheBackground() {
        show()
        repeat(3) { control("Add one").performClick() }
        control("Subtract one").performClick()

        restoration.emulateSavedInstanceStateRestore()

        compose.onNodeWithText("2").assertIsDisplayed()
        compose.onNodeWithText("Corrected +2").assertIsDisplayed()
    }

    @Test
    fun resetClearsTheTallyAndItsCorrection() {
        show()
        control("Add one").performClick()
        control("Reset").performClick()
        compose.onNodeWithText("0").assertIsDisplayed()
        compose.onNodeWithText("Objects counted").assertIsDisplayed()
    }

    private fun show() = restoration.setContent { SheepCounterTheme { LiveCountingScreen() } }

    private fun control(name: String) =
        compose.onNode(hasClickAction() and (hasText(name) or hasContentDescription(name)))
}
