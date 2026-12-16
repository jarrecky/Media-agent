package com.jarrecky.mediaagent.ui.storage

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import com.jarrecky.mediaagent.ui.theme.SectionHeading
import com.jarrecky.mediaagent.ui.theme.Sheet
import com.jarrecky.mediaagent.ui.theme.SheetRow

/** A tool listed on the Storage screen. */
data class StorageTool(val title: String, val description: String, val open: () -> Unit)

@Composable
fun StorageTools(tools: List<StorageTool>) {
    if (tools.isEmpty()) return
    Column {
        SectionHeading("Tools")
        Sheet {
            tools.forEachIndexed { i, t ->
                SheetRow(t.title, description = t.description, divider = i < tools.lastIndex, onClick = t.open)
            }
        }
    }
}
