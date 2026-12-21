package com.jarrecky.mediaagent.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage

/** Small caption sitting on a print, like a sticker on a slide mount. */
@Composable
fun PrintCaption(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        color = Color.White,
        style = MaterialTheme.typography.labelSmall,
        modifier = modifier
            .padding(4.dp)
            .background(Color(0xCC1E3348), RoundedCornerShape(2.dp))
            .padding(horizontal = 5.dp, vertical = 1.dp),
    )
}

/**
 * Title of a top-level tab: a big condensed word set flush left, not centred in an app bar. The
 * optional line under it says where things stand (home, scan progress) in plain words.
 */
@Composable
fun TabHeader(title: String, modifier: Modifier = Modifier, subtitle: String? = null, actions: @Composable RowScope.() -> Unit = {}) {
    Column(modifier.fillMaxWidth().statusBarsPadding().padding(start = 20.dp, end = 8.dp, top = 20.dp, bottom = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                title,
                style = MaterialTheme.typography.displaySmall,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            actions()
        }
        subtitle?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(end = 12.dp))
        }
    }
}

/** Section heading inside a screen: condensed, with an optional explanation underneath. */
@Composable
fun SectionHeading(title: String, modifier: Modifier = Modifier, subtitle: String? = null) {
    Column(modifier.padding(top = 20.dp, bottom = 6.dp)) {
        Text(title, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onBackground, modifier = Modifier.semantics { heading() })
        subtitle?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp))
        }
    }
}

/** A number with its unit underneath: the condensed face makes counts and sizes scannable. */
@Composable
fun Figure(value: String, unit: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(value, style = MaterialTheme.typography.headlineSmall, maxLines = 1)
        Text(unit, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** A strip of prints from one roll: up to [count] photos picked evenly across the event. */
@Composable
fun ThumbStrip(uris: List<String>, modifier: Modifier = Modifier, count: Int = 4, height: Dp = 92.dp) {
    // Fewer photos than slots: the prints share the width instead of leaving empty frames.
    val picked = if (uris.size <= count) uris else List(count) { i -> uris[i * (uris.size - 1) / (count - 1)] }
    val slots = picked.size.coerceAtLeast(1)
    Row(modifier.fillMaxWidth().height(height), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        repeat(slots) { i ->
            val uri = picked.getOrNull(i)
            Box(
                Modifier.weight(1f).fillMaxHeight().clip(PrintShape).background(MaterialTheme.colorScheme.surfaceVariant),
            ) {
                if (uri != null) {
                    AsyncImage(model = uri, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
                }
            }
        }
    }
}

/**
 * A flat group of rows on a print-coloured sheet. Used instead of a stack of identical cards: rows
 * inside one sheet are separated by hairlines, so a list reads as one list.
 */
@Composable
fun Sheet(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Surface(
        modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) { Column { content() } }
}

/** One tappable row of a [Sheet]. [trailing] usually holds a size or a count in condensed type. */
@Composable
fun SheetRow(
    title: String,
    modifier: Modifier = Modifier,
    description: String? = null,
    divider: Boolean = true,
    onClick: (() -> Unit)? = null,
    trailing: @Composable (() -> Unit)? = null,
) {
    Column {
        Row(
            modifier
                .fillMaxWidth()
                .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
                .padding(horizontal = 18.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                description?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            trailing?.invoke()
        }
        if (divider) HorizontalDivider(Modifier.padding(start = 18.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
    }
}

/** Trailing value of a [SheetRow]: a size or count set in the condensed face. */
@Composable
fun RowFigure(text: String, color: Color = MaterialTheme.colorScheme.primary) {
    Text(text, style = MaterialTheme.typography.titleLarge, color = color, maxLines = 1)
}

/**
 * A photo or video thumbnail on a tinted tile, so a print that is still loading reads as a print
 * and one that can't be shown says so instead of leaving a hole in the grid.
 */
@Composable
fun MediaThumb(uri: String, contentDescription: String?, modifier: Modifier = Modifier) {
    var failed by androidx.compose.runtime.remember(uri) { androidx.compose.runtime.mutableStateOf(false) }
    Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant)) {
        AsyncImage(
            model = uri, contentDescription = contentDescription, contentScale = ContentScale.Crop,
            modifier = Modifier.matchParentSize(),
            onSuccess = { failed = false }, onError = { failed = true },
        )
        if (failed) {
            Text(
                "No preview", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.align(Alignment.Center),
            )
        }
    }
}
