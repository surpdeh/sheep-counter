package io.github.surpdeh.sheepcounter.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.surpdeh.sheepcounter.app.R

internal val ControlShape = RoundedCornerShape(10.dp)

/** The white button for the main action on a screen. */
@Composable
internal fun PrimaryButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Button(
        onClick = onClick,
        modifier = modifier.heightIn(min = 52.dp),
        shape = ControlShape,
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
        Text(label, Modifier.clearAndSetSemantics {}, style = style, maxLines = 1)
    }
}

@Composable
internal fun secondaryButtonColors(container: Color = MaterialTheme.colorScheme.surfaceContainerHigh) =
    ButtonDefaults.buttonColors(
        containerColor = container,
        contentColor = MaterialTheme.colorScheme.onSurface,
        disabledContainerColor = container,
        disabledContentColor = Color(0xFF98A2B0),
    )

@Composable
internal fun controlBorder() = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)

/** The page behind the tallies and feedback screens: a way back to the camera, a title and scrolling content. */
@Composable
internal fun Page(title: String, onBack: () -> Unit, content: @Composable ColumnScope.(isWide: Boolean) -> Unit) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        BoxWithConstraints(Modifier.safeDrawingPadding()) {
            val isWide = maxWidth > maxHeight
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = if (isWide) 28.dp else 20.dp, vertical = if (isWide) 16.dp else 24.dp),
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    SecondaryButton(
                        label = stringResource(R.string.camera),
                        description = stringResource(R.string.back_to_camera),
                        onClick = onBack,
                    ) {
                        Icon(painterResource(R.drawable.ic_arrow_right), null, Modifier.size(20.dp).rotate(180f))
                    }
                    Text(
                        title,
                        Modifier.semantics { heading() },
                        style = MaterialTheme.typography.headlineSmall,
                    )
                }
                content(isWide)
            }
        }
    }
}
