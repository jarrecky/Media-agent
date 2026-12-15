@file:OptIn(ExperimentalMaterial3Api::class)

package com.jarrecky.mediaagent.ui.categories

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.jarrecky.mediaagent.AppContainer
import com.jarrecky.mediaagent.MediaAgentApp
import com.jarrecky.mediaagent.data.db.CategoryExampleEntity
import com.jarrecky.mediaagent.data.db.VideoCategoryEntity
import com.jarrecky.mediaagent.domain.ai.Vectors
import com.jarrecky.mediaagent.domain.compression.VideoAction
import com.jarrecky.mediaagent.ui.label
import kotlinx.coroutines.launch
import java.io.File

private const val MAX_EXAMPLES = 5

/** The user's video categories, each defined by a few example videos and a compression level. */
@Composable
fun CategoriesScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val c = remember { MediaAgentApp.container(context) }
    val scope = rememberCoroutineScope()
    val categories by c.db.categories().observeAll().collectAsState(initial = emptyList())
    val examples by c.db.categories().observeExamples().collectAsState(initial = emptyList())
    val settings by c.settings.settings.collectAsState(initial = null)
    val protectedIds = settings?.protectedCategoryIds.orEmpty()
    val modelStatus by c.models.status.collectAsState()
    val modelReady = remember(modelStatus) { c.fingerprinter.available }

    var creating by remember { mutableStateOf(false) }
    var pickingFor by remember { mutableStateOf<Long?>(null) }
    var working by remember { mutableStateOf<String?>(null) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(MAX_EXAMPLES)) { uris ->
        val categoryId = pickingFor ?: return@rememberLauncherForActivityResult
        pickingFor = null
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            val added = addExamples(c, categoryId, uris) { done -> working = "Analysing video $done of ${uris.size}…" }
            working = null
            if (added < uris.size) {
                Toast.makeText(context, "${uris.size - added} of the videos couldn't be read.", Toast.LENGTH_LONG).show()
            }
        }
    }
    fun pickFor(id: Long) {
        pickingFor = id
        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Video categories") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } },
            )
        },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { Guide() }
            if (!modelReady) {
                item {
                    Card(Modifier.fillMaxWidth()) {
                        Text(
                            "Categories need the smart detection models. Turn on smart detection in Settings and let " +
                                "the models download, then come back here.",
                            Modifier.padding(16.dp),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
            working?.let { text ->
                item {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Text(text)
                    }
                }
            }
            items(categories, key = { it.id }) { cat ->
                CategoryCard(
                    category = cat,
                    examples = examples.filter { it.categoryId == cat.id },
                    canAdd = modelReady && working == null,
                    onAddExamples = { pickFor(cat.id) },
                    onRemoveExample = { ex ->
                        scope.launch {
                            ex.thumbnailPath?.let { File(it).delete() }
                            c.db.categories().deleteExample(ex.id)
                            c.db.media().resetRuleChecked()
                        }
                    },
                    onChangeAction = { a -> scope.launch { c.db.categories().update(cat.copy(action = a.name)); c.db.media().resetRuleChecked() } },
                    onDelete = { scope.launch { deleteCategory(c, cat.id); c.db.media().resetRuleChecked() } },
                    isProtected = cat.id in protectedIds,
                    onProtect = { on ->
                        scope.launch {
                            c.settings.update { s -> s.copy(protectedCategoryIds = if (on) s.protectedCategoryIds + cat.id else s.protectedCategoryIds - cat.id) }
                            c.db.media().resetRuleChecked()
                        }
                    },
                )
            }
            item {
                Button(enabled = modelReady && working == null, onClick = { creating = true }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Filled.Add, contentDescription = null)
                    Text("  New category")
                }
            }
        }
    }

    if (creating) {
        NewCategoryDialog(onDismiss = { creating = false }) { name, action ->
            creating = false
            scope.launch {
                val id = c.db.categories().insert(VideoCategoryEntity(name = name, action = action.name, createdAt = System.currentTimeMillis()))
                pickFor(id)
            }
        }
    }
}

@Composable
private fun Guide() {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            "Show the app what a category looks like by picking 2–3 example videos. New videos that look like " +
                "the examples get the category's compression level.",
            style = MaterialTheme.typography.bodyMedium,
        )
        Text("For example:", style = MaterialTheme.typography.labelLarge)
        Text(
            "• Dance classes → High: 2–3 class recaps, ideally from different studios.\n" +
                "• Dance showcases → Original: performances on stage, filmed from the audience.\n" +
                "• Family videos → Medium: a birthday, a dinner at home, the kids playing.",
            style = MaterialTheme.typography.bodySmall,
        )
        Text(
            "Pick examples that differ from each other but share what defines the category. If a video lands in " +
                "the wrong category, add one like it as an example to the right one. The app judges by what the " +
                "videos look like, not by sound or by who is in them.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun CategoryCard(
    category: VideoCategoryEntity,
    examples: List<CategoryExampleEntity>,
    canAdd: Boolean,
    onAddExamples: () -> Unit,
    onRemoveExample: (CategoryExampleEntity) -> Unit,
    onChangeAction: (VideoAction) -> Unit,
    onDelete: () -> Unit,
    isProtected: Boolean,
    onProtect: (Boolean) -> Unit,
) {
    var confirmDelete by remember { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(category.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = { confirmDelete = true }) { Text("Delete") }
            }
            LevelPicker(VideoAction.valueOf(category.action), onChangeAction)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Protect", style = MaterialTheme.typography.bodyMedium)
                    Text("Matching videos are never compressed or deleted automatically.", style = MaterialTheme.typography.bodySmall)
                }
                Switch(checked = isProtected, onCheckedChange = onProtect)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                examples.forEach { ex ->
                    Box(Modifier.size(72.dp).clip(RoundedCornerShape(6.dp))) {
                        AsyncImage(model = ex.thumbnailPath?.let(::File), contentDescription = "Example", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                        IconButton(
                            onClick = { onRemoveExample(ex) },
                            modifier = Modifier.align(Alignment.TopEnd).size(24.dp).background(Color(0x99000000), CircleShape),
                        ) { Icon(Icons.Filled.Close, contentDescription = "Remove example", tint = Color.White, modifier = Modifier.size(14.dp)) }
                    }
                }
            }
            Text(
                when (examples.size) {
                    0 -> "No examples yet: this category isn't used until you add some."
                    1 -> "1 example. Adding 1–2 more makes matching more reliable."
                    else -> "${examples.size} examples."
                },
                style = MaterialTheme.typography.bodySmall,
            )
            if (examples.size < MAX_EXAMPLES) {
                OutlinedButton(enabled = canAdd, onClick = onAddExamples) { Text("Add example videos") }
            }
        }
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete \"${category.name}\"?") },
            text = { Text("Videos are not affected; new ones just won't be matched against this category.") },
            confirmButton = { TextButton(onClick = { confirmDelete = false; onDelete() }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun LevelPicker(current: VideoAction, onChange: (VideoAction) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }) { Text(current.label()) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            VideoAction.entries.filter { it != VideoAction.DELETE }.forEach { a ->
                DropdownMenuItem(text = { Text(a.label()) }, onClick = { open = false; onChange(a) })
            }
        }
    }
}

@Composable
private fun NewCategoryDialog(onDismiss: () -> Unit, onCreate: (String, VideoAction) -> Unit) {
    var name by remember { mutableStateOf("") }
    var action by remember { mutableStateOf(VideoAction.COMPRESS_HIGH) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New category") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Name, e.g. Dance classes") }, singleLine = true)
                Text("Compression level", style = MaterialTheme.typography.labelLarge)
                LevelPicker(action) { action = it }
                Text("Next, pick 2–3 example videos.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { onCreate(name.trim(), action) }) { Text("Pick examples") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Returns how many of the videos were added. */
private suspend fun addExamples(c: AppContainer, categoryId: Long, uris: List<Uri>, onProgress: (Int) -> Unit): Int {
    val now = System.currentTimeMillis()
    val results = c.fingerprinter.fingerprint(uris, onProgress).filterNotNull()
    c.db.categories().insertExamples(
        results.map { CategoryExampleEntity(categoryId = categoryId, embedding = Vectors.toBytes(it.embedding), thumbnailPath = it.thumbnail?.absolutePath, addedAt = now) },
    )
    // The old-videos rule should look again at videos it already decided about.
    c.db.media().resetRuleChecked()
    return results.size
}

private suspend fun deleteCategory(c: AppContainer, id: Long) {
    c.db.categories().examplesOf(id).forEach { ex -> ex.thumbnailPath?.let { File(it).delete() } }
    c.db.categories().deleteExamplesOf(id)
    c.db.categories().delete(id)
}
