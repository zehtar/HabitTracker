package com.example.habittracker.ui.components

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
fun HabitFilterBar(
    selectedCategory: String,
    selectedPriority: String,
    selectedType: String,
    selectedStatus: String,
    onCategorySelected: (String) -> Unit,
    onPrioritySelected: (String) -> Unit,
    onTypeSelected: (String) -> Unit,
    onStatusSelected: (String) -> Unit,
    onClear: () -> Unit,
    hasActiveFilters: Boolean
) {
    val categories = listOf(
        "ALL" to "Все категории",
        "NONE" to "Без категории",
        "WORK_DEVELOPMENT" to "Работа и развитие",
        "HEALTH" to "Здоровье",
        "LEARNING" to "Обучение",
        "HOBBY" to "Хобби",
        "HOME_EVERYDAY" to "Быт",
        "PERSONAL_DEVELOPMENT" to "Личное развитие"
    )
    val priorities = listOf(
        "ALL" to "Любой приоритет",
        "MANDATORY" to "Обязательная",
        "IMPORTANT" to "Важная",
        "ADDITIONAL" to "Дополнительная"
    )
    val types = listOf(
        "ALL" to "Любой тип",
        "CHECK" to "Выполнение",
        "TIME" to "Время",
        "COUNTER" to "Количество"
    )
    val statuses = listOf(
        "ALL" to "Без архива",
        "ACTIVE" to "Активные",
        "PAUSED" to "На паузе",
        "ARCHIVED" to "Архив"
    )

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .widthIn(min = maxWidth)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically
            ) {
                HabitFilterDropdown(selectedCategory, categories, onCategorySelected)
                HabitFilterDropdown(selectedPriority, priorities, onPrioritySelected)
                HabitFilterDropdown(selectedType, types, onTypeSelected)
                HabitFilterDropdown(selectedStatus, statuses, onStatusSelected)
            }
        }
        if (hasActiveFilters) {
            TextButton(onClick = onClear) {
                Text("Сбросить фильтры", style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
private fun HabitFilterDropdown(
    value: String,
    options: List<Pair<String, String>>,
    onSelected: (String) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val selectedLabel = options.firstOrNull { it.first == value }?.second.orEmpty()
    val shortLabel = when (value) {
        "ALL" -> when (options.getOrNull(1)?.first) {
            "NONE" -> "Категория"
            "MANDATORY" -> "Приоритет"
            "CHECK" -> "Тип"
            else -> "Статус"
        }
        "WORK_DEVELOPMENT" -> "Работа"
        "PERSONAL_DEVELOPMENT" -> "Личное развитие"
        "STRONG_SHORTAGE" -> selectedLabel
        else -> selectedLabel
    }

    Box {
        FilterChip(
            selected = value != "ALL",
            onClick = { expanded = true },
            label = {
                Text(
                    shortLabel,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelMedium
                )
            }
        )
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false }
        ) {
            options.forEach { (key, title) ->
                DropdownMenuItem(
                    text = { Text(title) },
                    onClick = {
                        onSelected(key)
                        expanded = false
                    }
                )
            }
        }
    }
}
