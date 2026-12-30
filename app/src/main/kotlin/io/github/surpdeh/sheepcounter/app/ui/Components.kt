package io.github.surpdeh.sheepcounter.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.surpdeh.sheepcounter.app.R
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay

internal val ControlShape = RoundedCornerShape(10.dp)

private val DisabledContent = Color(0xFF98A2B0)

/** Lets screen readers say why a button is disabled, when it is. */
internal fun Modifier.disabledReason(reason: String?) = if (reason == null) this else semantics { stateDescription = reason }

/** The white button for the main action on a screen. It is disabled while there is a [disabledReason]. */
@Composable
internal fun PrimaryButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, disabledReason: String? = null) {
    Button(
        onClick = onClick,
        modifier = modifier.heightIn(min = 52.dp).disabledReason(disabledReason),
        enabled = disabledReason == null,
        shape = ControlShape,
        colors = ButtonDefaults.buttonColors(
            disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            disabledContentColor = DisabledContent,
        ),
    ) {
        Text(label, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
    }
}

/** A dark, outlined button for everything else. [description] replaces the label for screen readers. */
@Composable
internal fun SecondaryButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    description: String = label,
    style: TextStyle = MaterialTheme.typography.titleSmall,
    maxLines: Int = 1,
    icon: (@Composable () -> Unit)? = null,
) {
    Button(
        onClick = onClick,
        modifier = modifier
            .heightIn(min = 48.dp)
            .semantics { contentDescription = description },
        shape = ControlShape,
        colors = secondaryButtonColors(),
        border = controlBorder(),
        contentPadding = PaddingValues(horizontal = 12.dp),
    ) {
        if (icon != null) {
            icon()
            Spacer(Modifier.width(6.dp))
        }
        Text(label, Modifier.clearAndSetSemantics {}, textAlign = TextAlign.Center.takeIf { maxLines > 1 }, style = style, maxLines = maxLines)
    }
}

@Composable
internal fun Note(text: String) {
    Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
}

@Composable
internal fun secondaryButtonColors(container: Color = MaterialTheme.colorScheme.surfaceContainerHigh) =
    ButtonDefaults.buttonColors(
        containerColor = container,
        contentColor = MaterialTheme.colorScheme.onSurface,
        disabledContainerColor = container,
        disabledContentColor = DisabledContent,
    )

@Composable
internal fun controlBorder() = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)

internal val UndoTime = 8.seconds

/** Runs [onExpired] once [notice] has been shown for [time], or for longer when the user asked Android for more time. */
@Composable
internal fun Timeout(notice: Any, time: Duration, hasControls: Boolean, onExpired: () -> Unit) {
    val accessibility = LocalAccessibilityManager.current
    val currentOnExpired by rememberUpdatedState(onExpired)
    LaunchedEffect(notice) {
        val millis = time.inWholeMilliseconds
        delay(accessibility?.calculateRecommendedTimeoutMillis(millis, containsText = true, containsControls = hasControls) ?: millis)
        currentOnExpired()
    }
}

@Composable
internal fun UndoNotice(text: String, onUndo: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier
            .background(MaterialTheme.colorScheme.primary, ControlShape)
            .padding(start = 14.dp, top = 4.dp, end = 4.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text,
            Modifier.weight(1f, fill = false).semantics { liveRegion = LiveRegionMode.Polite },
            color = MaterialTheme.colorScheme.onPrimary,
            style = MaterialTheme.typography.titleSmall,
        )
        SecondaryButton(stringResource(R.string.undo), onUndo)
    }
}

/**
 * The page behind the tallies and feedback screens: a way back to the camera, or to where [back] says, a title and
 * scrolling content. [footer] stays in view below the scrolling part.
 */
@Composable
internal fun Page(
    title: String,
    onBack: () -> Unit,
    back: PageBack = PageBack.Camera,
    action: (@Composable () -> Unit)? = null,
    footer: (@Composable () -> Unit)? = null,
    content: LazyListScope.(isWide: Boolean) -> Unit,
) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        BoxWithConstraints(Modifier.safeDrawingPadding()) {
            val isWide = maxWidth > maxHeight
            val side = if (isWide) 28.dp else 20.dp
            Column(Modifier.fillMaxSize()) {
                LazyColumn(
                    Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = side, vertical = if (isWide) 16.dp else 24.dp),
                ) {
                    item { PageHeader(title, back, onBack, action) }
                    content(isWide)
                }
                if (footer != null) Box(Modifier.padding(horizontal = side, vertical = 12.dp)) { footer() }
            }
        }
    }
}

internal enum class PageBack(val label: Int, val description: Int) {
    Camera(R.string.camera, R.string.back_to_camera),
    Feedback(R.string.back, R.string.back_to_feedback),
    Tallies(R.string.back, R.string.back_to_tallies),
    About(R.string.back, R.string.back_to_about),
}

@Composable
private fun PageHeader(title: String, back: PageBack, onBack: () -> Unit, action: (@Composable () -> Unit)?) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        SecondaryButton(
            label = stringResource(back.label),
            description = stringResource(back.description),
            onClick = onBack,
        ) {
            Icon(painterResource(R.drawable.ic_arrow_right), null, Modifier.size(20.dp).rotate(180f))
        }
        Text(
            title,
            Modifier.semantics { heading() },
            style = MaterialTheme.typography.headlineSmall,
        )
        action?.invoke()
    }
}
