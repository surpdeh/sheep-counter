package io.github.surpdeh.sheepcounter.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.surpdeh.sheepcounter.app.R
import io.github.surpdeh.sheepcounter.counting.Tally

/** [savedAt] is ready to show, such as "Today, 3:12 pm". */
data class SavedTallyRow(val id: Long, val savedAt: String, val tally: Tally)

/** [deleted] is the last deleted tally, while it can be undone. */
data class TalliesUiState(val tallies: List<SavedTallyRow>, val deleted: Tally? = null)

@Composable
fun TalliesScreen(state: TalliesUiState, onDelete: (id: Long) -> Unit, onUndoDelete: () -> Unit, onAbout: () -> Unit, onBack: () -> Unit) {
    Page(
        stringResource(R.string.saved_tallies),
        onBack,
        action = { SecondaryButton(stringResource(R.string.about), onAbout) },
        footer = state.deleted?.let {
            { UndoNotice(stringResource(R.string.deleted_count, formatCount(it.total)), onUndoDelete) }
        },
    ) {
        if (state.tallies.isEmpty()) {
            item { NoTallies() }
        } else {
            item { Spacer(Modifier.height(10.dp)) }
            items(state.tallies, key = { it.id }) { TallyRow(it) { onDelete(it.id) } }
        }
    }
}

@Composable
private fun NoTallies() {
    Column(Modifier.padding(top = 24.dp), Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.no_tallies_title), style = MaterialTheme.typography.titleMedium)
        Text(
            stringResource(R.string.no_tallies_body),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
private fun TallyRow(row: SavedTallyRow, onDelete: () -> Unit) {
    HorizontalDivider()
    Row(
        Modifier.padding(start = 4.dp, top = 9.dp, bottom = 9.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f).semantics(mergeDescendants = true) {},
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(row.savedAt, style = MaterialTheme.typography.titleMedium)
                Text(
                    tallyDetail(row.tally),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Text(formatCount(row.tally.total), style = MaterialTheme.typography.displaySmall)
        }
        IconButton(onDelete, Modifier.size(48.dp)) {
            Icon(
                painterResource(R.drawable.ic_delete),
                contentDescription = stringResource(R.string.delete_tally, formatCount(row.tally.total)),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
