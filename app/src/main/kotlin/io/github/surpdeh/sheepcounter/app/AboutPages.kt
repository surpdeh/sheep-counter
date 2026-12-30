package io.github.surpdeh.sheepcounter.app

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import io.github.surpdeh.sheepcounter.app.ui.AboutActions
import io.github.surpdeh.sheepcounter.app.ui.AboutScreen
import io.github.surpdeh.sheepcounter.app.ui.AboutUiState
import io.github.surpdeh.sheepcounter.app.ui.Component
import io.github.surpdeh.sheepcounter.app.ui.LicenceText
import io.github.surpdeh.sheepcounter.app.ui.ModelFacts
import io.github.surpdeh.sheepcounter.detect.YoloModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val SOURCE = "https://github.com/surpdeh/sheep-counter/tree/v"

private val Model = YoloModel.YOLO26S.run { ModelFacts(title, maker, inputSize, labelCount, licence) }

@Composable
internal fun AboutPage(onShowLicence: (LicenceText) -> Unit, onShowComponents: () -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val version = remember { context.versionName() }
    AboutScreen(
        AboutUiState.Overview(version, Model),
        AboutActions(
            onOpenSource = { context.openPage(SOURCE + version) },
            onShowLicence = onShowLicence,
            onShowComponents = onShowComponents,
            onBack = onBack,
        ),
    )
}

@Composable
internal fun LicencePage(licence: LicenceText, onBack: () -> Unit) {
    AboutScreen(AboutUiState.Licence(licence, rememberLines(licence.file)), AboutActions(onBack = onBack))
}

@Composable
internal fun ComponentsPage(onBack: () -> Unit) {
    val lines = rememberLines("components.tsv")
    val components = remember(lines) {
        lines.map { line ->
            val (name, version, licence) = line.split('\t')
            Component(name, listOf(version, licence).filter(String::isNotEmpty).joinToString())
        }
    }
    AboutScreen(AboutUiState.Components(components), AboutActions(onBack = onBack))
}

@Composable
private fun rememberLines(file: String): List<String> {
    val context = LocalContext.current
    val lines by produceState(emptyList<String>(), file) {
        value = withContext(Dispatchers.IO) { context.assets.open("licences/$file").bufferedReader().use { it.readLines() } }
    }
    return lines
}

internal fun Context.versionName() = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
