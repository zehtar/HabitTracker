package com.example.habittracker.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.habittracker.ui.model.HabitUiModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HabitActionsSheet(
    habit: HabitUiModel,
    isToday: Boolean,
    onDismiss: () -> Unit,
    onEdit: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onArchive: () -> Unit,
    onReset: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val status = when {
        habit.isArchived -> "В архиве"
        habit.isPaused -> "На паузе"
        habit.completed -> "Выполнено"
        else -> "Активна"
    }
    val type = when (habit.habitType) {
        "TIME" -> "Время"
        "COUNTER" -> "Количество"
        else -> "Выполнение"
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.surfaceContainerLow
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, bottom = 20.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(52.dp).background(Color(habit.color).copy(alpha = 0.18f), RoundedCornerShape(16.dp)),
                    contentAlignment = Alignment.Center
                ) { Text(habit.icon, fontSize = 26.sp) }
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(habit.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text("$type · $status", style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                }
                IconButton(onClick = onDismiss) { Icon(Icons.Outlined.Close, "Закрыть меню") }
            }
            Spacer(Modifier.height(20.dp))
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(colors.surfaceContainerHigh)) {
                ActionRow(Icons.Outlined.Edit, "Редактировать", onClick = onEdit)
                if (isToday) {
                    if (!habit.isArchived) {
                        ActionDivider()
                        if (habit.isPaused) {
                            ActionRow(Icons.Outlined.PlayCircleOutline, "Возобновить", onClick = onResume)
                        } else {
                            ActionRow(Icons.Outlined.PauseCircleOutline, "Поставить на паузу", onClick = onPause)
                        }
                    }
                    ActionDivider()
                    if (habit.isArchived) {
                        ActionRow(Icons.Outlined.Unarchive, "Вернуть из архива", onClick = onArchive)
                    } else {
                        ActionRow(Icons.Outlined.Archive, "В архив", onClick = onArchive)
                    }
                }
            }
            if (isToday && !habit.isArchived) {
                Spacer(Modifier.height(12.dp))
                Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
                    .background(colors.errorContainer.copy(alpha = 0.28f))) {
                    ActionRow(Icons.Outlined.RestartAlt, "Сбросить серию", colors.error, onReset)
                }
            } else if (!isToday) {
                Text(
                    if (habit.isArchived) "Чтобы вернуть привычку, выберите сегодняшний день."
                    else "Пауза, архив и сброс серии доступны за сегодняшний день.",
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 12.dp),
                    style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun ActionDivider() {
    HorizontalDivider(Modifier.padding(start = 56.dp, end = 16.dp),
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
}

@Composable
private fun ActionRow(
    icon: ImageVector,
    label: String,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    onClick: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 60.dp).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(24.dp), tint = tint)
        Text(label, color = tint, style = MaterialTheme.typography.titleMedium)
    }
}
