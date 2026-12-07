package com.bigmoe.onedge.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.bigmoe.onedge.i18n.tr

/**
 * Fades and grows its content in the first time it is composed. A card that is drawn while the model is still writing it gets
 * new items on every update; each one appears by itself and the ones already there do not move or blink (they keep their
 * position in the list, so their transition state is kept).
 */
@Composable
internal fun AppearIn(content: @Composable () -> Unit) {
    val state = remember { MutableTransitionState(false).apply { targetState = true } }
    AnimatedVisibility(
        visibleState = state,
        enter = fadeIn(tween(240)) + expandVertically(tween(240))
    ) { content() }
}

@Composable
private fun SectionTitle(text: String) =
    Text(text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)

@Composable
internal fun NativeUiTableView(table: NativeUiTable) {
    Column(Modifier.horizontalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            table.columns.forEach { col -> TableCell(col, header = true) }
        }
        table.rows.forEachIndexed { index, row ->
            androidx.compose.runtime.key(index) {
                AppearIn {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        row.forEach { cell -> TableCell(cell, header = false) }
                    }
                }
            }
        }
    }
}

@Composable
private fun TableCell(text: String, header: Boolean) {
    Surface(
        modifier = Modifier.width(118.dp),
        color = if (header) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest,
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Text(
            text.ifBlank { "\u2014" }, modifier = Modifier.padding(8.dp),
            style = if (header) MaterialTheme.typography.labelMedium else MaterialTheme.typography.bodySmall,
            fontWeight = if (header) FontWeight.SemiBold else FontWeight.Normal
        )
    }
}

@Composable
internal fun NativeUiStepsView(steps: List<NativeUiStep>) {
    Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
        SectionTitle(tr("Steps"))
        steps.forEachIndexed { index, step ->
            androidx.compose.runtime.key(index) {
                AppearIn {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
                        Surface(color = if (step.done) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.primaryContainer, shape = CircleShape) {
                            Box(Modifier.size(27.dp), contentAlignment = Alignment.Center) {
                                Text(if (step.done) "\u2713" else "${index + 1}", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                            }
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(step.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                            if (step.detail.isNotBlank()) Text(step.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun NativeUiChecklistView(items: List<NativeUiCheckItem>) {
    // What the person ticked is theirs: kept by position, so new items arriving while the model writes do not reset it.
    val ticked = remember { mutableStateMapOf<Int, Boolean>() }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        SectionTitle(tr("Checklist"))
        items.forEachIndexed { index, item ->
            androidx.compose.runtime.key(index) {
                AppearIn {
                    val checked = ticked[index] ?: item.done
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = checked, onCheckedChange = { ticked[index] = it })
                        Text(
                            item.text, style = MaterialTheme.typography.bodyMedium,
                            color = if (checked) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun NativeUiQuizView(quiz: NativeUiQuiz) {
    var picked by remember(quiz.question) { mutableIntStateOf(-1) }
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Text(quiz.question, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        quiz.options.forEachIndexed { index, option ->
            val isPicked = picked == index
            val correct = quiz.answer == index
            val reveal = picked >= 0
            val container = when {
                reveal && correct -> MaterialTheme.colorScheme.tertiaryContainer
                isPicked -> MaterialTheme.colorScheme.errorContainer
                else -> MaterialTheme.colorScheme.surface
            }
            Surface(
                modifier = Modifier.fillMaxWidth(), color = container, shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, if (isPicked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
                onClick = { if (picked < 0) picked = index }
            ) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${'A' + index}", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    Text(option, modifier = Modifier.weight(1f))
                    if (reveal && correct) Text("\u2713", fontWeight = FontWeight.Bold)
                }
            }
        }
        if (picked >= 0) {
            val verdict = when {
                quiz.answer < 0 -> ""
                picked == quiz.answer -> tr("Correct.")
                else -> tr("Not quite.")
            }
            val text = listOf(verdict, quiz.explanation).filter { it.isNotBlank() }.joinToString(" ")
            if (text.isNotBlank()) Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun NativeUiProsConsView(pc: NativeUiProsCons) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        ProsConsColumn(tr("Pros"), pc.pros, MaterialTheme.colorScheme.tertiaryContainer, "+", Modifier.weight(1f))
        ProsConsColumn(tr("Cons"), pc.cons, MaterialTheme.colorScheme.errorContainer, "\u2212", Modifier.weight(1f))
    }
}

@Composable
private fun ProsConsColumn(title: String, items: List<String>, container: androidx.compose.ui.graphics.Color, mark: String, modifier: Modifier) {
    Surface(modifier = modifier, color = container, shape = RoundedCornerShape(13.dp)) {
        Column(Modifier.padding(11.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            items.forEachIndexed { index, item ->
                androidx.compose.runtime.key(index) {
                    AppearIn {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(mark, fontWeight = FontWeight.Bold)
                            Text(item, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun NativeUiFaqView(items: List<NativeUiFaq>) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        items.forEachIndexed { index, item ->
            androidx.compose.runtime.key(index) {
                AppearIn {
                    var open by remember { mutableStateOf(false) }
                    Surface(onClick = { open = !open }, modifier = Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceContainerHighest, shape = RoundedCornerShape(12.dp)) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(item.question, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                Text(if (open) "\u2212" else "+", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                            }
                            if (open) Text(item.answer, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun NativeUiFactsView(facts: List<NativeUiFact>) {
    Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceContainerHighest, shape = RoundedCornerShape(13.dp)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            facts.forEachIndexed { index, fact ->
                androidx.compose.runtime.key(index) {
                    AppearIn {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(fact.label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(0.4f))
                            Text(fact.value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, modifier = Modifier.weight(0.6f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun NativeUiCalloutsView(items: List<NativeUiCallout>) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items.forEachIndexed { index, item ->
            androidx.compose.runtime.key(index) {
                AppearIn {
                    val container = when (item.tone) {
                        "success", "good", "tip" -> MaterialTheme.colorScheme.tertiaryContainer
                        "warning", "caution" -> MaterialTheme.colorScheme.secondaryContainer
                        "danger", "error" -> MaterialTheme.colorScheme.errorContainer
                        else -> MaterialTheme.colorScheme.primaryContainer
                    }
                    Surface(Modifier.fillMaxWidth(), color = container, shape = RoundedCornerShape(13.dp)) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            if (item.title.isNotBlank()) Text(item.title, fontWeight = FontWeight.Bold)
                            if (item.text.isNotBlank()) Text(item.text, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }
}

/** "★★★★☆" for a score from 0 to 5, rounded to the nearest whole star. */
internal fun starString(score: Double): String {
    val full = Math.round(score.coerceIn(0.0, 5.0)).toInt()
    return "\u2605".repeat(full) + "\u2606".repeat(5 - full)
}

@Composable
internal fun NativeUiRatingsView(items: List<NativeUiRating>) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items.forEachIndexed { index, item ->
            androidx.compose.runtime.key(index) {
                AppearIn {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text(item.label, fontWeight = FontWeight.SemiBold)
                            if (item.note.isNotBlank()) Text(item.note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(starString(item.score), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
        }
    }
}

@Composable
internal fun NativeUiBoardView(columns: List<NativeUiBoardColumn>) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        columns.forEachIndexed { index, column ->
            androidx.compose.runtime.key(index) {
                AppearIn {
                    Surface(Modifier.width(150.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest, shape = RoundedCornerShape(13.dp)) {
                        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(column.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            column.items.forEach { item ->
                                Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(9.dp), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
                                    Text(item, modifier = Modifier.padding(8.dp), style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
