package com.ultimate.messaging.about

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.ultimate.messaging.pdu.ThemePalette

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AboutUpdatesScreen(
    modifier: Modifier = Modifier,
    currentPalette: ThemePalette,
    onPaletteChange: (ThemePalette) -> Unit,
    repoSlug: String,
    versionName: String
) {
    Column(
        modifier = modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("About & Updates", style = MaterialTheme.typography.headlineSmall)
        Text("ULTIMATE MESSAGING • v$versionName")
        Text("GitHub Repo: $repoSlug", style = MaterialTheme.typography.bodySmall)
        Text("Theme Presets", style = MaterialTheme.typography.titleMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ThemePalette.entries.forEach { palette ->
                FilterChip(
                    selected = palette == currentPalette,
                    onClick = { onPaletteChange(palette) },
                    label = { Text(palette.label) }
                )
            }
        }
        Text("Auto-update checks GitHub Releases API and installs via FileProvider.")
    }
}
