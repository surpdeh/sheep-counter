package io.github.surpdeh.sheepcounter.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.surpdeh.sheepcounter.app.R
import io.github.surpdeh.sheepcounter.counting.Tally

/** [savedAt] is ready to show, such as "Today, 3:12 pm". */
data class SavedTallyRow(val savedAt: String, val tally: Tally)

@Composable
fun TalliesScreen(tallies: List<SavedTallyRow>, onBack: () -> Unit) {
    Page(stringResource(R.string.saved_tallies), onBack) {
        if (tallies.isEmpty()) {
            Column(Modifier.padding(top = 24.dp), Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.no_tallies_title), style = MaterialTheme.typography.titleMedium)
                Text(
                    stringResource(R.string.no_tallies_body),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        } else {
            Column(Modifier.padding(top = 10.dp)) { tallies.forEach { TallyRow(it) } }
        }
    }
}

@Composable
private fun TallyRow(row: SavedTallyRow) {
    HorizontalDivider()
    Row(
        Modifier.semantics(mergeDescendants = true) {}.padding(horizontal = 4.dp, vertical = 9.dp),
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
}
