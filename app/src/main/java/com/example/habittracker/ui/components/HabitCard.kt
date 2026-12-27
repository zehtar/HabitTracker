package com.example.habittracker.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.habittracker.ui.model.HabitUiModel

@Composable
fun HabitCard(
    modifier: Modifier = Modifier,
    habit: HabitUiModel,
    completed: Boolean,
    onClick: () -> Unit,
    onMenuClick: () -> Unit
) {
    val borderColor by animateColorAsState(
        targetValue = if (completed) Color(habit.color).copy(alpha = 0.75f)
        else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f),
        animationSpec = tween(300),
        label = "HabitBorder"
    )
    val backgroundColor by animateColorAsState(
        targetValue = if (completed) Color(habit.color).copy(alpha = 0.07f)
        else MaterialTheme.colorScheme.surface,
        animationSpec = tween(300),
        label = "HabitBackground"
    )

    Card(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .border(1.dp, borderColor, RoundedCornerShape(18.dp)),
        shape = RoundedCornerShape(18.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        colors = CardDefaults.cardColors(containerColor = backgroundColor)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 13.dp, end = 5.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = habit.icon,
                style = MaterialTheme.typography.headlineSmall
            )
            Spacer(Modifier.width(9.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CategoryPriorityIndicators(
                        category = habit.category,
                        priority = habit.priority
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = habit.name,
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    HabitValue(habit)
                    Spacer(Modifier.weight(1f))
                    StatusIndicator(
                        completed = completed,
                        isPaused = habit.isPaused,
                        color = Color(habit.color)
                    )
                }
            }
            IconButton(onClick = onMenuClick) {
                Icon(Icons.Default.MoreVert, contentDescription = "Меню")
            }
        }
    }
}

@Composable
private fun HabitValue(habit: HabitUiModel) {
    when (habit.habitType.uppercase()) {
        "TIME" -> Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Default.Schedule,
                contentDescription = "Затраченное время",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(16.dp)
            )
            Spacer(Modifier.width(5.dp))
            Text(
                "${habit.minutesSpent} мин",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        "COUNTER" -> Text(
            "Количество: ${habit.count}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        else -> Spacer(Modifier.height(1.dp))
    }
}

@Composable
private fun CategoryPriorityIndicators(
    category: String?,
    priority: String
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ColorIndicator(categoryColor(category))
        ColorIndicator(priorityColor(priority))
    }
}

@Composable
private fun ColorIndicator(color: Color) {
    Box(
        modifier = Modifier
            .size(8.dp)
            .background(color, CircleShape)
            .border(
                width = 0.5.dp,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.18f),
                shape = CircleShape
            )
    )
}

private fun categoryColor(category: String?): Color = when (category?.uppercase()) {
    "WORK_DEVELOPMENT" -> Color(0xFF4285F4)
    "HEALTH" -> Color(0xFF34A853)
    "LEARNING" -> Color(0xFF9C27B0)
    "HOBBY" -> Color(0xFF00A6A6)
    "HOME_EVERYDAY" -> Color(0xFF8D6E63)
    "PERSONAL_DEVELOPMENT" -> Color(0xFF29B6F6)
    else -> Color(0xFF9E9E9E)
}

private fun priorityColor(priority: String): Color = when (priority.uppercase()) {
    "MANDATORY" -> Color(0xFFE53935)
    "IMPORTANT" -> Color(0xFFFF9800)
    "ADDITIONAL" -> Color(0xFF9E9E9E)
    else -> Color(0xFF9E9E9E)
}

@Composable
private fun StatusIndicator(
    completed: Boolean,
    isPaused: Boolean,
    color: Color
) {
    val statusColor = when {
        isPaused -> MaterialTheme.colorScheme.tertiary
        completed -> color
        else -> MaterialTheme.colorScheme.outline
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(statusColor)
        )
        Spacer(Modifier.width(5.dp))
        Text(
            text = when {
                isPaused -> "Пауза"
                completed -> "Выполнено"
                else -> "Не выполнено"
            },
            color = if (completed || isPaused) statusColor else MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.labelSmall
        )
    }
}
