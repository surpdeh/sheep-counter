package io.github.surpdeh.sheepcounter.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.tooling.preview.PreviewParameterProvider

private const val SIDEWAYS = "spec:width=823dp,height=384dp"
private const val UPRIGHT = "spec:width=384dp,height=823dp"

internal class SampleScreens : PreviewParameterProvider<SampleScreen> {
    override val values = SampleScreen.entries.asSequence()
}

@Preview(name = "Sideways", device = SIDEWAYS)
@Preview(name = "Upright", device = UPRIGHT)
@Preview(name = "Sideways, 200% text", device = SIDEWAYS, fontScale = 2f)
@Preview(name = "Upright, 200% text", device = UPRIGHT, fontScale = 2f)
@Composable
private fun ScreenPreview(@PreviewParameter(SampleScreens::class) screen: SampleScreen) {
    SheepCounterTheme { screen.content() }
}
