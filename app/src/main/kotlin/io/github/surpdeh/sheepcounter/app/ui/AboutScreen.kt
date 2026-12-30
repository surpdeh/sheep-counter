package io.github.surpdeh.sheepcounter.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.surpdeh.sheepcounter.app.R

enum class LicenceText(internal val file: String, internal val title: Int, internal val detail: Int) {
    App("AGPL-3.0.txt", R.string.agpl_title, R.string.agpl_detail),
    Libraries("Apache-2.0.txt", R.string.apache_title, R.string.apache_detail),
    LiteRt("LiteRT-notices.txt", R.string.litert_title, R.string.litert_detail),
    Libyuv("libyuv-BSD-3-Clause.txt", R.string.libyuv_title, R.string.libyuv_detail),
    Barlow("Barlow-OFL.txt", R.string.barlow_title, R.string.barlow_detail),
}

data class ModelFacts(val title: String, val maker: String, val inputSize: Int, val labelCount: Int, val licence: String)

data class Component(val name: String, val detail: String)

sealed interface AboutUiState {
    data class Overview(val version: String, val model: ModelFacts) : AboutUiState

    data class Licence(val licence: LicenceText, val lines: List<String>) : AboutUiState

    data class Components(val components: List<Component>) : AboutUiState
}

data class AboutActions(
    val onOpenSource: () -> Unit = {},
    val onShowLicence: (LicenceText) -> Unit = {},
    val onShowComponents: () -> Unit = {},
    val onBack: () -> Unit = {},
)

@Composable
fun AboutScreen(state: AboutUiState, actions: AboutActions) {
    when (state) {
        is AboutUiState.Overview -> Overview(state, actions)
        is AboutUiState.Licence -> Licence(state, actions)
        is AboutUiState.Components -> Components(state, actions)
    }
}

@Composable
private fun Overview(state: AboutUiState.Overview, actions: AboutActions) {
    Page(stringResource(R.string.about), actions.onBack, PageBack.Tallies) {
        item {
            Column(Modifier.padding(top = 16.dp).widthIn(max = 520.dp), Arrangement.spacedBy(14.dp)) {
                Column {
                    Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.app_version, state.version), style = MaterialTheme.typography.bodyMedium)
                }
                Text(stringResource(R.string.counts_every_object), style = MaterialTheme.typography.bodyMedium)
                Column {
                    Text(stringResource(R.string.model_by, state.model.title, state.model.maker), style = MaterialTheme.typography.titleSmall)
                    Note(stringResource(R.string.model_detail, state.model.inputSize, state.model.labelCount, state.model.licence))
                }
                Text(stringResource(R.string.free_software), style = MaterialTheme.typography.bodyMedium)
                SecondaryButton(stringResource(R.string.source_code), actions.onOpenSource)
            }
        }
        item {
            Text(
                stringResource(R.string.licences),
                Modifier.padding(top = 20.dp, bottom = 6.dp).semantics { heading() },
                style = MaterialTheme.typography.titleMedium,
            )
        }
        items(LicenceText.entries) { LinkRow(stringResource(it.title), stringResource(it.detail)) { actions.onShowLicence(it) } }
        item { LinkRow(stringResource(R.string.components), stringResource(R.string.components_detail), actions.onShowComponents) }
    }
}

@Composable
private fun LinkRow(title: String, detail: String, onClick: () -> Unit) {
    HorizontalDivider()
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 7.dp),
        Arrangement.Center,
    ) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        Note(detail)
    }
}

/** One item for each line, because a text can be 2 MB long. */
@Composable
private fun Licence(state: AboutUiState.Licence, actions: AboutActions) {
    Page(stringResource(state.licence.title), actions.onBack, PageBack.About) {
        item { Spacer(Modifier.height(10.dp)) }
        items(state.lines) { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
}

@Composable
private fun Components(state: AboutUiState.Components, actions: AboutActions) {
    Page(stringResource(R.string.components), actions.onBack, PageBack.About) {
        item { Spacer(Modifier.height(10.dp)) }
        items(state.components) {
            HorizontalDivider()
            Column(Modifier.semantics(mergeDescendants = true) {}.padding(horizontal = 4.dp, vertical = 7.dp)) {
                Text(it.name, style = MaterialTheme.typography.titleSmall)
                Note(it.detail)
            }
        }
    }
}
