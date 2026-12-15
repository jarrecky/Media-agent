package com.jarrecky.mediaagent.ui.storage

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** A tool listed on the Storage screen. */
data class StorageTool(val title: String, val description: String, val open: () -> Unit)

@Composable
fun StorageTools(tools: List<StorageTool>) {
    if (tools.isEmpty()) return
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text("Tools", style = MaterialTheme.typography.titleMedium)
            tools.forEach { t ->
                Row(Modifier.fillMaxWidth().clickable(onClick = t.open).padding(vertical = 8.dp)) {
                    Column {
                        Text(t.title, style = MaterialTheme.typography.bodyLarge)
                        Text(t.description, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}
