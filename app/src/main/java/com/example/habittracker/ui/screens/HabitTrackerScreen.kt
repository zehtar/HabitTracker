package com.example.habittracker.ui.screens


import com.example.habittracker.data.repository.completionPercent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.example.habittracker.ui.theme.HabitTrackerTheme
import com.example.habittracker.ui.components.HabitCard
import com.example.habittracker.ui.components.HabitFilterBar
import com.example.habittracker.ui.components.HabitActionsSheet
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.Image
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.layout.ContentScale
import com.example.habittracker.R
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Button
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.runtime.*
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.habittracker.viewmodel.HabitViewModel
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import com.example.habittracker.ui.components.AddHabitDialog
import com.example.habittracker.ui.components.HabitBottomSheet
import com.example.habittracker.ui.components.WeekSelector
import com.example.habittracker.ui.model.HabitUiModel
import com.example.habittracker.viewmodel.HabitViewModelFactory
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.ui.Alignment
import com.example.habittracker.widget.WidgetUpdater
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.time.ZoneOffset


@Composable
fun HabitTrackerScreen(
    modifier: Modifier = Modifier,
    initialHabitId: Int = -1
) {
    var showHabitMenu by remember {
        mutableStateOf(false)
    }

    var archiveTarget by remember { mutableStateOf<HabitUiModel?>(null) }

    var showPauseDialog by remember {
        mutableStateOf(false)
    }

    var showResetStreakDialog by remember {
        mutableStateOf(false)
    }

    var pauseIndefinitely by remember {
        mutableStateOf(false)
    }

    var showDialog by remember {
        mutableStateOf(false)
    }

    var selectedHabit by remember {
        mutableStateOf<HabitUiModel?>(null)
    }

    val context = LocalContext.current

    val viewModel: HabitViewModel = viewModel(
        factory = HabitViewModelFactory(context)
    )

    val weekStart by viewModel.weekStart.collectAsState()
    val selectedDate by viewModel.selectedDate.collectAsState()

    var showBottomSheet by remember {
        mutableStateOf(false)
    }
    val habits by viewModel.habits.collectAsState(emptyList())

    var selectedCategoryFilter by remember { mutableStateOf("ALL") }
    var selectedPriorityFilter by remember { mutableStateOf("ALL") }
    var selectedTypeFilter by remember { mutableStateOf("ALL") }
    var selectedStatusFilter by remember { mutableStateOf("ALL") }

    val filteredHabits = habits.filter { habit ->
        val categoryMatches = when (selectedCategoryFilter) {
            "ALL" -> true
            "NONE" -> habit.category.isNullOrBlank()
            else -> habit.category == selectedCategoryFilter
        }
        val priorityMatches =
            selectedPriorityFilter == "ALL" ||
                habit.priority == selectedPriorityFilter
        val typeMatches =
            selectedTypeFilter == "ALL" ||
                habit.habitType.equals(selectedTypeFilter, ignoreCase = true)
        val statusMatches = when (selectedStatusFilter) {
                "ARCHIVED" -> habit.isArchived
                "ACTIVE" -> !habit.isArchived && !habit.isPaused
                "PAUSED" -> !habit.isArchived && habit.isPaused
                else -> !habit.isArchived
        }
        categoryMatches && priorityMatches && typeMatches && statusMatches
    }

    LaunchedEffect(initialHabitId, habits) {

        if (
            initialHabitId != -1 &&
            selectedHabit == null
        ) {
            habits.find {
                it.id == initialHabitId && !it.isArchived && !it.isPaused
            }?.let { habit ->

                selectedHabit = habit
                showBottomSheet = true

            }
        }

    }
    Scaffold(

        floatingActionButton = {

            FloatingActionButton(
                onClick = {
                    selectedHabit = null
                    showDialog = true
                }
            ) {
                Icon(
                    imageVector = Icons.Default.Add,
                    contentDescription = "Добавить привычку"
                )
            }

        }

    ) { innerPadding ->

        Column(
            modifier = modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp)
                .padding(top = 8.dp, bottom = 16.dp)
        ) {
            WeekSelector(
                weekStart = weekStart,
                selectedDate = selectedDate,
                onPreviousWeek = viewModel::previousWeek,
                onNextWeek = viewModel::nextWeek,
                onDateSelected = viewModel::selectDate
            )

            Spacer(modifier = Modifier.height(10.dp))

            val activeHabits = habits.filterNot { it.isPaused || it.isArchived }
            val completedHabits = activeHabits.count { it.completed }
            val progress = if (activeHabits.isEmpty()) 0f
            else completedHabits.toFloat() / activeHabits.size

            val heroShape = androidx.compose.foundation.shape.RoundedCornerShape(20.dp)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(154.dp)
                    .clip(heroShape)
                    .background(
                        androidx.compose.ui.graphics.Brush.horizontalGradient(
                            colors = listOf(
                                androidx.compose.ui.graphics.Color(0xFF21182D),
                                androidx.compose.ui.graphics.Color(0xFF211C2C),
                                androidx.compose.ui.graphics.Color(0xFF292438)
                            )
                        )
                    )
                    .border(
                        width = 1.dp,
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                        shape = heroShape
                    )
            ) {
                Image(
                    painter = painterResource(id = R.drawable.castle_banner),
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                    alpha = 0.88f
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            androidx.compose.ui.graphics.Brush.horizontalGradient(
                                colorStops = arrayOf(
                                    0.0f to androidx.compose.ui.graphics.Color(0xFF21182D),
                                    0.42f to androidx.compose.ui.graphics.Color(0xE621182D),
                                    0.72f to androidx.compose.ui.graphics.Color(0x7021182D),
                                    1.0f to androidx.compose.ui.graphics.Color(0x1821182D)
                                )
                            )
                        )
                )
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(start = 16.dp, top = 14.dp, bottom = 14.dp, end = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        Text(
                            text = "Привычки",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                            color = androidx.compose.ui.graphics.Color(0xFFF4EFFA)
                        )
                        Text(
                            text = if (selectedDate == LocalDate.now()) "Сегодня" else selectedDate.format(DateTimeFormatter.ofPattern("d MMMM", Locale("ru"))),
                            style = MaterialTheme.typography.bodySmall,
                            color = androidx.compose.ui.graphics.Color(0xFFBEB2CC)
                        )
                        Spacer(modifier = Modifier.height(1.dp))
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(
                                text = "$completedHabits",
                                style = MaterialTheme.typography.headlineMedium,
                                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                                color = androidx.compose.ui.graphics.Color(0xFFF4EFFA)
                            )
                            Text(
                                text = " / ${activeHabits.size} выполнено",
                                modifier = Modifier.padding(start = 5.dp, bottom = 4.dp),
                                style = MaterialTheme.typography.bodySmall,
                                color = androidx.compose.ui.graphics.Color(0xFFBEB2CC)
                            )
                            Spacer(modifier = Modifier.weight(1f))
                            Text(
                                text = "${completionPercent(completedHabits, activeHabits.size)}%",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                                color = androidx.compose.ui.graphics.Color(0xFFD9B8FF)
                            )
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(7.dp)
                                .clip(androidx.compose.foundation.shape.CircleShape)
                                .background(androidx.compose.ui.graphics.Color.White.copy(alpha = 0.13f))
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(progress)
                                    .fillMaxHeight()
                                    .clip(androidx.compose.foundation.shape.CircleShape)
                                    .background(androidx.compose.ui.graphics.Color(0xFFC49AF2))
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            HabitFilterBar(
                selectedCategory = selectedCategoryFilter,
                selectedPriority = selectedPriorityFilter,
                selectedType = selectedTypeFilter,
                selectedStatus = selectedStatusFilter,
                onCategorySelected = { selectedCategoryFilter = it },
                onPrioritySelected = { selectedPriorityFilter = it },
                onTypeSelected = { selectedTypeFilter = it },
                onStatusSelected = { selectedStatusFilter = it },
                onClear = {
                    selectedCategoryFilter = "ALL"
                    selectedPriorityFilter = "ALL"
                    selectedTypeFilter = "ALL"
                    selectedStatusFilter = "ALL"
                },
                hasActiveFilters =
                    selectedCategoryFilter != "ALL" ||
                    selectedPriorityFilter != "ALL" ||
                    selectedTypeFilter != "ALL" ||
                    selectedStatusFilter != "ALL"
            )
            Spacer(modifier = Modifier.height(4.dp))

            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),

                contentPadding = PaddingValues(
                    vertical = 4.dp
                )
            ) {

                val sortedHabits = filteredHabits.sortedByDescending {
                    it.completed
                }

                if (sortedHabits.isEmpty()) {
                    item {
                        androidx.compose.material3.Card(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 18.dp),
                            shape = androidx.compose.foundation.shape.RoundedCornerShape(18.dp),
                            colors = androidx.compose.material3.CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                            )
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(22.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(7.dp)
                            ) {
                                Text(
                                    when {
                                        selectedDate > LocalDate.now() -> "Будущий день"
                                        selectedStatusFilter == "ARCHIVED" && habits.none { it.isArchived } -> "Архив пуст"
                                        habits.isEmpty() -> "На эту дату нет привычек"
                                        else -> "Ничего не найдено"
                                    },
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold
                                )
                                Text(
                                    when {
                                        selectedDate > LocalDate.now() -> "Отметки доступны до сегодняшнего дня включительно."
                                        selectedStatusFilter == "ARCHIVED" && habits.none { it.isArchived } ->
                                            "Чтобы убрать привычку из списка, выберите «В архив» в её меню."
                                        habits.isEmpty() -> "Новые привычки появятся с даты создания."
                                        else -> "Измените фильтры или сбросьте их, чтобы увидеть привычки."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                itemsIndexed(
                    items = sortedHabits,
                    key = { _, habit ->
                        habit.id
                    }
                ) { index, habit ->

                    val nextHabit =
                        sortedHabits.getOrNull(index + 1)

                    HabitCard(
                        modifier = Modifier
                            .animateItem(),

                        habit = habit,

                        completed = habit.completed,

                        onClick = {
                            selectedHabit = habit
                            if (habit.isPaused || habit.isArchived) showHabitMenu = true else showBottomSheet = true
                        },

                        onMenuClick = {
                            selectedHabit = habit
                            showHabitMenu = true
                        }
                    )

                    if (
                        habit.completed &&
                        nextHabit != null &&
                        !nextHabit.completed
                    ) {

                        HorizontalDivider(
                            modifier = Modifier
                                .padding(
                                    horizontal = 24.dp,
                                    vertical = 8.dp
                                ),

                            color = MaterialTheme
                                .colorScheme
                                .outlineVariant
                        )
                    }
                }
            }


            if (showDialog) {
                AddHabitDialog(
                    habit = selectedHabit,
                    onDismiss = {
                        showDialog = false
                    },

                    onConfirm = {
                            name,
                            icon,
                            color,
                            habitType,
                            guideline,
                            category,
                            priority
                        ->
                        if (selectedHabit == null) {
                            viewModel.addHabit(
                                name = name,
                                icon = icon,
                                color = color,
                                habitType = habitType,
                                guideline = guideline,
                                category = category,
                                priority = priority
                            )
                        } else {
                            viewModel.updateHabit(
                                id = selectedHabit!!.id,
                                name = name,
                                icon = icon,
                                color = color,
                                guideline = guideline,
                                category = category,
                                priority = priority
                            )
                        }

                        showDialog = false
                    },

                    onDelete = {
                        selectedHabit?.let {
                            viewModel.deleteHabit(it.id)
                        }
                        showDialog = false
                    }
                )
            }
            archiveTarget?.let { target ->
                val restoring = target.isArchived
                AlertDialog(
                    onDismissRequest = { archiveTarget = null },
                    title = { Text(if (restoring) "Вернуть «${target.name}»?" else "Убрать «${target.name}» в архив?") },
                    text = {
                        Text(if (restoring)
                            "Привычка снова появится в списке. Серия начнётся сегодня, прежний рекорд сохранится. Включённые напоминания возобновятся."
                        else
                            "С сегодняшнего дня привычка не учитывается в прогрессе дня и исчезнет из виджета. " +
                            "История сохранится, напоминания остановятся. Вернуть привычку можно через фильтр «Архив».")
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            archiveTarget = null
                            viewModel.setArchived(target.id, !restoring)
                            if (restoring) selectedStatusFilter = "ALL"
                        }) { Text(if (restoring) "Вернуть" else "В архив") }
                    },
                    dismissButton = {
                        TextButton(onClick = { archiveTarget = null }) { Text("Отмена") }
                    }
                )
            }

            if (showHabitMenu && selectedHabit != null) {
                val habit = selectedHabit!!

                HabitActionsSheet(
                    habit = habit,
                    isToday = selectedDate == LocalDate.now(),
                    onDismiss = { showHabitMenu = false },
                    onEdit = {
                        showHabitMenu = false
                        showDialog = true
                    },
                    onPause = {
                        showHabitMenu = false
                        pauseIndefinitely = false
                        showPauseDialog = true
                    },
                    onResume = {
                        showHabitMenu = false
                        viewModel.resumeHabit(habit.id)
                    },
                    onArchive = {
                        showHabitMenu = false
                        archiveTarget = habit
                    },
                    onReset = {
                        showHabitMenu = false
                        showResetStreakDialog = true
                    }
                )
            }
            if (showPauseDialog && selectedHabit != null) {
                val todayMillis = LocalDate.now()
                    .atStartOfDay(ZoneOffset.UTC)
                    .toInstant()
                    .toEpochMilli()

                val datePickerState = rememberDatePickerState(
                    initialSelectedDateMillis = todayMillis
                )

                val selectedEndDate = datePickerState.selectedDateMillis?.let {
                    LocalDate.ofEpochDay(it / 86_400_000L)
                }

                DatePickerDialog(
                    onDismissRequest = {
                        showPauseDialog = false
                    },
                    confirmButton = {
                        TextButton(
                            enabled = pauseIndefinitely ||
                                    (selectedEndDate != null &&
                                            !selectedEndDate.isBefore(LocalDate.now())),
                            onClick = {
                                val endDate = if (pauseIndefinitely) {
                                    null
                                } else {
                                    selectedEndDate
                                }

                                viewModel.pauseHabit(
                                    habitId = selectedHabit!!.id,
                                    endDate = endDate
                                )

                                showPauseDialog = false
                            }
                        ) {
                            Text("Приостановить")
                        }
                    },
                    dismissButton = {
                        TextButton(
                            onClick = {
                                showPauseDialog = false
                            }
                        ) {
                            Text("Отмена")
                        }
                    }
                ) {
                    Column {
                        DatePicker(
                            state = datePickerState
                        )

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 24.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = pauseIndefinitely,
                                onCheckedChange = {
                                    pauseIndefinitely = it
                                }
                            )

                            Text("Бессрочная пауза")
                        }
                    }
                }
            }
            if (showResetStreakDialog && selectedHabit != null) {
                AlertDialog(
                    onDismissRequest = {
                        showResetStreakDialog = false
                    },
                    title = {
                        Text("Сбросить серию?")
                    },
                    text = {
                        Text(
                            "Текущая серия будет сброшена. " +
                                    "История выполнений и лучшая серия сохранятся."
                        )
                    },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                viewModel.resetHabitStreak(
                                    selectedHabit!!.id
                                )
                                showResetStreakDialog = false
                            }
                        ) {
                            Text("Сбросить")
                        }
                    },
                    dismissButton = {
                        TextButton(
                            onClick = {
                                showResetStreakDialog = false
                            }
                        ) {
                            Text("Отмена")
                        }
                    }
                )
            }
            if (showBottomSheet && selectedHabit != null) {
                HabitBottomSheet(
                    habit = selectedHabit!!,
                    onDismiss = {
                        showBottomSheet = false
                    },

                    onEntryChanged = { completed, minutes, count ->
                        viewModel.updateHabitEntry(
                            habitId = selectedHabit!!.id,
                            completed = completed,
                            minutesSpent = minutes,
                            count = count
                        )
                    }
                )
            }
        }
    }
}


@Preview(showBackground = true)
@Composable
fun HabitTrackerScreenPreview() {
    HabitTrackerTheme {
        HabitTrackerScreen()
    }
}