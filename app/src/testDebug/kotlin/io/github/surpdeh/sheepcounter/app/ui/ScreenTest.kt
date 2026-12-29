package io.github.surpdeh.sheepcounter.app.ui

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.WindowInsets
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.core.graphics.Insets
import androidx.core.view.WindowInsetsCompat
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.ParameterizedRobolectricTestRunner.Parameters
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode
import kotlin.math.roundToInt

/** Every sample screen, sideways and upright, at normal and 200% text, sized as a Galaxy S22 Ultra. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreenTest(private val screen: SampleScreen, private val layout: Layout) {

    enum class Layout(val qualifiers: String, val fontScale: Float) {
        Sideways("w823dp-h384dp-land-xhdpi", 1f),
        Upright("w384dp-h823dp-port-xhdpi", 1f),
        SidewaysLargeText("w823dp-h384dp-land-xhdpi", 2f),
        UprightLargeText("w384dp-h823dp-port-xhdpi", 2f),
        ;

        val isSideways get() = "land" in qualifiers
    }

    companion object {
        @JvmStatic
        @Parameters(name = "{0} {1}")
        fun parameters() = SampleScreen.entries.flatMap { screen ->
            Layout.entries.map { arrayOf(screen, it) }
        }
    }

    private val compose = createComposeRule()

    private val phone = object : ExternalResource() {
        override fun before() {
            RuntimeEnvironment.setQualifiers(layout.qualifiers)
            RuntimeEnvironment.setFontScale(layout.fontScale)
        }
    }

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(phone).around(compose)

    @Test
    fun looksAsApproved() {
        show()
        compose.onRoot().captureRoboImage(
            "src/testDebug/screenshots/$screen-$layout.png",
            RoborazziOptions(compareOptions = RoborazziOptions.CompareOptions(changeThreshold = 0.001f)),
        )
    }

    @Test
    fun textFitsWithoutCuttingOrSplittingWords() {
        show()
        val problems = texts().mapNotNull { node ->
            val text = node.textLayout()
            val content = text.layoutInput.text.text
            val splitsWord = (0 until text.lineCount - 1).any { line ->
                val end = text.getLineEnd(line)
                !content[end - 1].isWhitespace() && !content[end].isWhitespace()
            }
            val isTooBig = text.multiParagraph.didExceedMaxLines ||
                text.multiParagraph.height > node.size.height + 1 ||
                (0 until text.lineCount).any { line ->
                    val left = text.getBoundingBox(text.getLineStart(line)).left
                    val right = text.getBoundingBox(text.getLineEnd(line, visibleEnd = true) - 1).right
                    right - left > node.size.width + 1
                }
            when {
                isTooBig || (!node.isFullyVisible() && !node.canScrollIntoView()) -> "cut off: $content"
                splitsWord -> "splits a word: $content"
                else -> null
            }
        }
        assertEquals(emptyList<String>(), problems)
    }

    @Test
    fun touchTargetsAreAtLeast48Dp() {
        show()
        val minimum = with(compose.density) { 48.dp.toPx() }
        val tooSmall = nodes(hasClickAction()).filter {
            // The bounds of a control that is partly scrolled out of view leave out that part.
            val isCutOff = !it.isFullyVisible() && it.canScrollIntoView()
            val touch = if (isCutOff) it.size.toSize() else it.touchBoundsInRoot.size
            touch.width < minimum || touch.height < minimum
        }
        assertEquals(emptyList<SemanticsNode>(), tooSmall)
    }

    @Test
    fun textMeetsAaContrast() {
        show()
        val picture = compose.onRoot().captureToImage().asAndroidBitmap()
        val tooFaint = texts().mapNotNull { node ->
            if (!node.isFullyVisible()) return@mapNotNull null
            val ratio = textContrast(picture, node)
            if (ratio < 4.5) "%.2f: %s".format(ratio, node.textLayout().layoutInput.text) else null
        }
        assertEquals(emptyList<String>(), tooFaint)
    }

    @Test
    fun textAndControlsStayClearOfSystemBarsAndCameraCutout() {
        val insets = if (layout.isSideways) Insets.of(80, 0, 96, 48) else Insets.of(0, 80, 0, 96)
        val bars = WindowInsetsCompat.Builder().setInsets(WindowInsetsCompat.Type.systemBars(), insets).build()
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.WindowInsets(bars)) {
                SheepCounterTheme { screen.content() }
            }
        }
        val window = nodes(isRoot()).first().boundsInRoot
        val safe = Rect(
            window.left + insets.left,
            window.top + insets.top,
            window.right - insets.right,
            window.bottom - insets.bottom,
        )
        val covered = nodes(hasClickAction() or SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult))
            .filter { it.boundsInRoot.intersect(safe) != it.boundsInRoot && !it.canScrollIntoView() }
            .map { "${it.config} at ${it.boundsInRoot}" }
        assertEquals(emptyList<String>(), covered)
    }

    private fun show() = compose.setContent { SheepCounterTheme { screen.content() } }

    private fun nodes(matcher: SemanticsMatcher) =
        compose.onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes()

    /** Leaves out a text field that is still empty. */
    private fun texts() =
        nodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult)).filter { it.textLayout().layoutInput.text.isNotEmpty() }

    private fun SemanticsNode.textLayout(): TextLayoutResult = buildList {
        config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(this)
    }.single()

    private fun SemanticsNode.isFullyVisible() =
        boundsInRoot.width.roundToInt() >= size.width && boundsInRoot.height.roundToInt() >= size.height

    private fun SemanticsNode.canScrollIntoView() =
        generateSequence(parent) { it.parent }.any { SemanticsProperties.VerticalScrollAxisRange in it.config }

    /** The most common colour behind the text against the colour that stands out most from it. */
    private fun textContrast(picture: Bitmap, node: SemanticsNode): Double {
        val bounds = node.boundsInRoot
        val pixels = (bounds.top.roundToInt() until bounds.bottom.roundToInt()).flatMap { y ->
            (bounds.left.roundToInt() until bounds.right.roundToInt()).map { x -> picture.getPixel(x, y) }
        }
        val background = pixels.groupingBy { it }.eachCount().maxBy { it.value }.key
        return pixels.distinct().maxOf { contrast(it, background) }
    }
}
