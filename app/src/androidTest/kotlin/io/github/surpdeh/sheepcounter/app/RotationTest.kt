package io.github.surpdeh.sheepcounter.app

import android.app.UiAutomation
import android.graphics.Rect
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RotationTest {
    private val automation = InstrumentationRegistry.getInstrumentation().uiAutomation

    @Before
    fun allowCamera() = grantCamera()

    @After
    fun turnUpright() {
        automation.setRotation(UiAutomation.ROTATION_FREEZE_0)
        automation.setRotation(UiAutomation.ROTATION_UNFREEZE)
    }

    /** Android restarts the activity between upright and sideways, but not between the two sideways positions. */
    @Test
    fun buttonsStayClearOfTheSystemBars() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val problems = listOf(0, 1, 3, 0, 3, 1, 0, 1, 0).mapIndexedNotNull { turn, rotation ->
                automation.setRotation(rotation)
                // The layout must stay right after the system bars have finished moving, so there is nothing to wait for.
                SystemClock.sleep(3000)
                var safe = Rect()
                scenario.onActivity { activity ->
                    val window = activity.window.decorView
                    val bars = checkNotNull(ViewCompat.getRootWindowInsets(window))
                        .getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
                    safe = Rect(bars.left, bars.top, window.width - bars.right, window.height - bars.bottom)
                }
                val buttons = buttons(automation.rootInActiveWindow)
                check(buttons.isNotEmpty()) { "No buttons on screen" }
                val covered = buttons.filterNot(safe::contains)
                if (covered.isEmpty()) null else "turn $turn, rotation $rotation: $covered are outside $safe"
            }
            assertEquals(emptyList<String>(), problems)
        }
    }

    private fun buttons(node: AccessibilityNodeInfo): List<Rect> {
        val own = if (node.isClickable) listOf(Rect().also(node::getBoundsInScreen)) else emptyList()
        return own + (0 until node.childCount).flatMap { node.getChild(it)?.let(::buttons).orEmpty() }
    }
}
