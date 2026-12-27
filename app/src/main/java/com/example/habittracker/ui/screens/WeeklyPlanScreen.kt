package com.example.habittracker.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.ui.platform.LocalContext
import com.example.habittracker.data.repository.WeeklyPlanCategoryDetails
import com.example.habittracker.data.repository.WeeklyPlanTargetInput
import com.example.habittracker.data.repository.WeeklyPlanEvaluationPreferences
import com.example.habittracker.data.repository.WeeklyPlanThresholds
import com.example.habittracker.data.repository.calculateWeeklyPlanProgress
import com.example.habittracker.data.repository.calculateCategoryProgress
import com.example.habittracker.data.repository.calculateTargetOutcome
import com.example.habittracker.data.repository.summarizeTargetOutcomes
import com.example.habittracker.data.repository.WeeklyPlanTargetStatus
import com.example.habittracker.viewmodel.WeeklyPlanViewModel
import com.example.habittracker.viewmodel.WeeklyPlanViewModelFactory
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

private val PlanIndigo = Color(0xFFA5A0FF)
private val PlanViolet = Color(0xFF786BD0)
private val PlanPale = Color(0xFF35314F)
private val PlanGreen = Color(0xFF69D6A2)

@Composable
fun WeeklyPlanScreen(onOpenHistory: () -> Unit) {
    val context = LocalContext.current
    val viewModel: WeeklyPlanViewModel = viewModel(factory = WeeklyPlanViewModelFactory(context))
    val uiState by viewModel.uiState.collectAsState()
    val evaluationThresholds = WeeklyPlanEvaluationPreferences.get(context)

    LaunchedEffect(Unit) { viewModel.loadPlan() }

    val pendingReport = uiState.pendingReport
    if (pendingReport != null && uiState.isReportVisible) {
        WeeklyPlanReportDialog(
            report = pendingReport,
            isApproving = uiState.isApproving,
            isTestReport = uiState.isTestReport,
            thresholds = evaluationThresholds,
            onContinue = if (uiState.isTestReport) viewModel::finishTestReport else viewModel::dismissReport,
            onApprove = viewModel::approveReport
        )
    }

    val monday = LocalDate.now().with(java.time.DayOfWeek.MONDAY)
    val sunday = monday.plusDays(6)
    val dateFormatter = DateTimeFormatter.ofPattern("d MMM", Locale("ru"))

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF17161F))
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "Недельный план",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFFF1F0FA)
                )
                Text(
                    "${monday.format(dateFormatter)} — ${sunday.format(dateFormatter)}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color(0xFFAAA7C0)
                )
            }
        }
        Spacer(Modifier.height(16.dp))

        when {
            uiState.isLoading -> {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    CircularProgressIndicator(color = PlanIndigo)
                    Spacer(Modifier.height(12.dp))
                    Text("Загружаем план недели…", color = Color(0xFFAAA7C0))
                }
            }

            uiState.details != null -> {
                val details = uiState.details!!
                val isDraft = details.plan.status == "DRAFT"

                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    item {
                        PlanHeroCard(
                            isDraft = isDraft,
                            onCheck = viewModel::finishTestWeek,
                            onEditPlan = if (!isDraft) viewModel::reopenCurrentPlanForEditing else null,
                            onHistory = onOpenHistory,
                            onPreviousReport = if (pendingReport != null && !uiState.isTestReport) viewModel::showReportAgain else null,
                            isBusy = uiState.isApproving
                        )
                    }

                    if (details.uncategorizedHabitCount > 0) {
                        item {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(Color(0xFF292733))
                                    .padding(horizontal = 14.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    "ⓘ",
                                    color = PlanIndigo,
                                    fontWeight = FontWeight.Bold
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    "Без категории: ${details.uncategorizedHabitCount}. Эти привычки пока не входят в план.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFFB8B4CE)
                                )
                            }
                        }
                    }

                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "Цели на неделю",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFFECEBFA),
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                "${details.categories.size} катег.",
                                style = MaterialTheme.typography.labelMedium,
                                color = PlanIndigo,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(PlanPale)
                                    .padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                    }

                    if (details.categories.isEmpty()) {
                        item {
                            Card(
                                shape = RoundedCornerShape(22.dp),
                                colors = CardDefaults.cardColors(containerColor = Color(0xFF25232F)),
                                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
                            ) {
                                Column(Modifier.padding(20.dp)) {
                                    Text("Пока нет категорий", fontWeight = FontWeight.Bold, color = Color(0xFFECEBFA))
                                    Spacer(Modifier.height(6.dp))
                                    Text(
                                        "Назначьте категорию хотя бы одной привычке на главном экране. После этого она появится здесь.",
                                        color = Color(0xFFAAA7C0)
                                    )
                                }
                            }
                        }
                    } else {
                        items(details.categories, key = { it.category.id }) { category ->
                            WeeklyPlanCategoryCard(
                                category = category,
                                editable = isDraft && !uiState.isSaving,
                                onEdit = viewModel::dismissError,
                                onSave = { targets -> viewModel.saveCategoryTargets(category, targets) },
                                isSaving = uiState.isSaving
                            )
                        }
                    }

                    if (uiState.error != null) {
                        item {
                            Text(
                                uiState.error!!,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.padding(4.dp)
                            )
                        }
                    }
                    item { Spacer(Modifier.height(8.dp)) }
                }
            }

            uiState.error != null -> {
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(uiState.error.orEmpty(), color = MaterialTheme.colorScheme.error)
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = { viewModel.loadPlan(force = true) }) { Text("Повторить") }
                }
            }

            else -> {
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        "План на эту неделю ещё не составлен",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFFECEBFA)
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Создайте план, чтобы задать недельные цели для своих категорий.",
                        color = Color(0xFFAAA7C0)
                    )
                    Spacer(Modifier.height(18.dp))
                    Button(
                        onClick = viewModel::createPlan,
                        enabled = !uiState.isSaving
                    ) {
                        Text(if (uiState.isSaving) "Создание…" else "Составить план")
                    }
                    TextButton(onClick = onOpenHistory) {
                        Text("История планов")
                    }
                }
            }
        }
    }
}

@Composable
private fun PlanHeroCard(
    isDraft: Boolean,
    onCheck: () -> Unit,
    onEditPlan: (() -> Unit)?,
    onHistory: () -> Unit,
    onPreviousReport: (() -> Unit)?,
    isBusy: Boolean
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(26.dp))
            .background(Brush.linearGradient(listOf(Color(0xFF514C91), Color(0xFF665AA8))))
            .padding(18.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    if (isDraft) "Эта неделя" else "План на эту неделю",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    if (isDraft) "Время задать ориентиры и распределить нагрузку" else "План утверждён и сохранён",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFFE0DDF8)
                )
            }
            Box(
                modifier = Modifier.size(54.dp).clip(CircleShape).background(Color(0xFFBDB6FF).copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    if (isDraft) Icons.Default.Schedule else Icons.Default.CheckCircle,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(30.dp)
                )
            }
        }
        Spacer(Modifier.height(18.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            if (isDraft) {
                Button(
                    onClick = onCheck,
                    enabled = !isBusy,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(15.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color.White,
                        contentColor = PlanIndigo
                    )
                ) {
                    Icon(Icons.Default.BarChart, contentDescription = null)
                    Spacer(Modifier.width(7.dp))
                    Text("Проверить план", fontWeight = FontWeight.SemiBold)
                }
            } else if (onEditPlan != null) {
                Button(
                    onClick = onEditPlan,
                    enabled = !isBusy,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(15.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color.White,
                        contentColor = PlanIndigo
                    )
                ) {
                    Icon(Icons.Default.Edit, contentDescription = null)
                    Spacer(Modifier.width(7.dp))
                    Text("Редактировать план", fontWeight = FontWeight.SemiBold)
                }
            }
            Button(
                onClick = onHistory,
                modifier = Modifier.weight(if (isDraft) 1f else 1f),
                shape = RoundedCornerShape(15.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color.White.copy(alpha = 0.18f),
                    contentColor = Color.White
                )
            ) {
                Icon(Icons.Default.History, contentDescription = null)
                Spacer(Modifier.width(7.dp))
                Text("История")
            }
        }
        if (onPreviousReport != null) {
            Spacer(Modifier.height(10.dp))
            TextButton(onClick = onPreviousReport) {
                Text("Посмотреть итоги прошлой недели", color = Color.White)
            }
        }
    }
}

@Composable
private fun WeeklyPlanCategoryCard(
    category: WeeklyPlanCategoryDetails,
    editable: Boolean,
    onEdit: () -> Unit,
    onSave: (List<WeeklyPlanTargetInput>) -> Unit,
    isSaving: Boolean
) {
    var showEditor by remember(category.category.id) { mutableStateOf(false) }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF25232F)),
        elevation = CardDefaults.cardElevation(defaultElevation = 3.dp)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(11.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CategoryGlyph(category.category.categoryName)
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        category.category.categoryName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFFECEBFA)
                    )
                    Text(
                        "${category.habits.size} привычек",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF9693AD)
                    )
                }
                if (editable) {
                    TextButton(onClick = {
                        onEdit()
                        showEditor = true
                    }) {
                        Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Изменить")
                    }
                }
            }

            Text(
                category.habits.joinToString { it.habitName },
                style = MaterialTheme.typography.bodySmall,
                color = Color(0xFFAAA7C0)
            )

            if (category.targets.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(13.dp))
                        .background(Color(0xFF302E3C)).padding(12.dp)
                ) {
                    Text("Цели на неделю пока не заданы", color = Color(0xFF9693AD), style = MaterialTheme.typography.bodySmall)
                }
            } else {
                category.targets.forEach { target ->
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(13.dp))
                            .background(Color(0xFF2B2936))
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            targetTypeLabel(target.targetType),
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color(0xFFB8B4CE),
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            formatTarget(target.targetType, target.targetValue, target.unit),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = PlanIndigo
                        )
                    }
                }
            }
        }
    }

    if (showEditor) {
        WeeklyPlanTargetDialog(
            category = category,
            isSaving = isSaving,
            onDismiss = { showEditor = false },
            onSave = {
                onSave(it)
                showEditor = false
            }
        )
    }
}

@Composable
private fun CategoryGlyph(name: String) {
    val normalized = name.lowercase()
    val glyph = when {
        "здоров" in normalized -> "♥"
        "работ" in normalized || "развити" in normalized -> "▣"
        "обуч" in normalized || "учёб" in normalized || "учеб" in normalized -> "✦"
        "хобби" in normalized -> "✿"
        "дом" in normalized -> "⌂"
        else -> "●"
    }
    val tint = when {
        "здоров" in normalized -> Color(0xFFFF8EAF)
        "работ" in normalized || "развити" in normalized -> Color(0xFF8FA8FF)
        "обуч" in normalized || "учёб" in normalized || "учеб" in normalized -> Color(0xFFB7A1FF)
        else -> Color(0xFF82C9C1)
    }
    Box(
        modifier = Modifier.size(42.dp).clip(RoundedCornerShape(14.dp)).background(tint.copy(alpha = 0.12f)),
        contentAlignment = Alignment.Center
    ) {
        Text(glyph, color = tint, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun WeeklyPlanTargetDialog(
    category: WeeklyPlanCategoryDetails,
    isSaving: Boolean,
    onDismiss: () -> Unit,
    onSave: (List<WeeklyPlanTargetInput>) -> Unit
) {
    val availableTypes = remember(category.category.id) {
        category.habits.map { it.habitType.uppercase() }.distinct().sorted()
    }
    val values = remember(category.category.id) {
        mutableStateMapOf<String, String>().apply {
            category.targets.forEach { target ->
                val initialValue = if (target.targetType.equals("TIME", true)) {
                    (target.targetValue / 60.0).toString()
                } else target.targetValue.toString()
                put(target.targetType.uppercase(), initialValue)
            }
        }
    }
    var validationError by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(26.dp),
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Настройка целей", fontWeight = FontWeight.Bold)
                Text(
                    category.category.categoryName,
                    style = MaterialTheme.typography.bodyMedium,
                    color = PlanIndigo
                )
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(13.dp)
            ) {
                Text(
                    "Задайте ориентиры на всю неделю. Поле можно оставить пустым, если этот тип цели не нужен.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFFAAA7C0)
                )
                availableTypes.forEach { type ->
                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(targetTypeLabel(type), fontWeight = FontWeight.SemiBold, color = Color(0xFFE0DDF4))
                        OutlinedTextField(
                            value = values[type].orEmpty(),
                            onValueChange = {
                                values[type] = it
                                validationError = null
                            },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            shape = RoundedCornerShape(15.dp),
                            label = {
                                Text(
                                    when (type) {
                                        "TIME" -> "Часов за неделю"
                                        "CHECK" -> "Количество отметок"
                                        else -> "Общее количество"
                                    }
                                )
                            },
                            suffix = {
                                Text(when (type) {
                                    "TIME" -> "ч"
                                    "CHECK" -> "раз"
                                    else -> "ед."
                                })
                            },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                        )
                    }
                }
                if (validationError != null) {
                    Text(validationError!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !isSaving,
                shape = RoundedCornerShape(13.dp),
                onClick = {
                    val targets = mutableListOf<WeeklyPlanTargetInput>()
                    for (type in availableTypes) {
                        val rawValue = values[type].orEmpty().trim().replace(',', '.')
                        if (rawValue.isBlank()) continue
                        val numericValue = rawValue.toDoubleOrNull()
                        if (numericValue == null || numericValue <= 0.0) {
                            validationError = "Введите положительное число для «${targetTypeLabel(type).lowercase()}»."
                            return@Button
                        }
                        val storedValue = if (type == "TIME") (numericValue * 60.0).roundToInt() else numericValue.roundToInt()
                        if (storedValue <= 0) {
                            validationError = "Значение слишком мало."
                            return@Button
                        }
                        targets += WeeklyPlanTargetInput(
                            targetType = type,
                            targetValue = storedValue,
                            unit = if (type == "TIME") "мин" else if (type == "CHECK") "раз" else "ед."
                        )
                    }
                    onSave(targets)
                }
            ) {
                Text(if (isSaving) "Сохранение…" else "Сохранить цели")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isSaving) { Text("Отмена") }
        }
    )
}

private fun targetTypeLabel(type: String): String = when (type.uppercase()) {
    "TIME" -> "Время"
    "CHECK" -> "Отметки"
    "COUNTER" -> "Счётчик"
    else -> type
}

private fun formatTarget(type: String, value: Int, unit: String): String = when (type.uppercase()) {
    "TIME" -> {
        val hours = value / 60
        val minutes = value % 60
        when {
            hours > 0 && minutes > 0 -> "${hours} ч ${minutes} мин"
            hours > 0 -> "${hours} ч"
            else -> "${minutes} мин"
        }
    }
    else -> "$value $unit"
}

@Composable
private fun WeeklyPlanReportDialog(
    report: com.example.habittracker.data.repository.WeeklyPlanDetails,
    isApproving: Boolean,
    isTestReport: Boolean,
    onContinue: () -> Unit,
    onApprove: (String?, String, Int) -> Unit,
    thresholds: WeeklyPlanThresholds
) {
    var note by remember(report.plan.id) { mutableStateOf(report.plan.note.orEmpty()) }
    var selectedRating by remember(report.plan.id) { mutableStateOf(report.plan.loadRating ?: "NORMAL") }
    var selectedSelfAssessment by remember(report.plan.id) { mutableStateOf(report.plan.selfAssessment ?: 3) }
    val start = LocalDate.parse(report.plan.weekStartDate)
    val end = LocalDate.parse(report.plan.weekEndDate)
    val formatter = DateTimeFormatter.ofPattern("d MMM", Locale("ru"))

    val progress = calculateWeeklyPlanProgress(report.categories.flatMap { it.targets })
    val targetCount = progress.targetCount
    val completedCount = progress.completedTargets
    val overallPercent = progress.averagePercent

    AlertDialog(
        onDismissRequest = { if (!isApproving) onContinue() },
        shape = RoundedCornerShape(26.dp),
        title = {
            Text(
                if (isTestReport) "Прогресс текущей недели" else "Итоги прошлой недели",
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(13.dp)
            ) {
                Text("${start.format(formatter)} — ${end.format(formatter)}", color = Color(0xFFAAA7C0))
                Card(
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = PlanPale)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier.size(58.dp).clip(CircleShape).background(Color(0xFF25232F)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("$overallPercent%", color = PlanIndigo, fontWeight = FontWeight.Bold)
                        }
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text("Общий прогресс", fontWeight = FontWeight.Bold, color = Color(0xFFECEBFA))
                            Text(
                                if (targetCount == 0) "Цели пока не заданы" else "$completedCount из $targetCount целей достигнуто · ${thresholds.label(overallPercent)}",
                                color = Color(0xFFAAA7C0),
                                style = MaterialTheme.typography.bodySmall
                            )
                            if (targetCount > 0) {
                                Text(
                                    formatOutcomeSummary(summarizeTargetOutcomes(report.categories.flatMap { it.targets })),
                                    color = Color(0xFFAAA7C0),
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                        }
                    }
                }

                if (report.categories.isEmpty()) {
                    Text("На этой неделе не было категорийных планов.")
                }

                report.categories.forEach { category ->
                    Column(
                        modifier = Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(17.dp))
                            .background(Color(0xFF2B2936))
                            .padding(13.dp),
                        verticalArrangement = Arrangement.spacedBy(9.dp)
                    ) {
                        Text(category.category.categoryName, fontWeight = FontWeight.Bold, color = Color(0xFFECEBFA))
                        if (category.targets.isEmpty()) {
                            Text("Цели не были заданы", color = Color(0xFF9693AD))
                        } else {
                            val categoryPercent = calculateCategoryProgress(category.targets)
                            Text(
                                "Прогресс категории: $categoryPercent% · ${thresholds.label(categoryPercent)}",
                                color = PlanIndigo,
                                style = MaterialTheme.typography.labelMedium
                            )
                            val categoryOutcomes = summarizeTargetOutcomes(category.targets)
                            Text(
                                formatOutcomeSummary(categoryOutcomes),
                                color = Color(0xFFAAA7C0),
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                        category.targets.forEach { target ->
                            val actual = target.actualValue ?: 0
                            val percent = (actual * 100.0 / target.targetValue).roundToInt()
                            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(targetTypeLabel(target.targetType), modifier = Modifier.weight(1f), color = Color(0xFFB8B4CE))
                                    Text(
                                        "${formatTarget(target.targetType, actual, target.unit)} / ${formatTarget(target.targetType, target.targetValue, target.unit)}",
                                        fontWeight = FontWeight.SemiBold,
                                        color = Color(0xFFE0DDF4)
                                    )
                                }
                                PlanProgressBar(percent.coerceIn(0, 100))
                                val outcome = calculateTargetOutcome(target)
                                Text(
                                    "$percent% выполнения",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (percent >= 100) PlanGreen else Color(0xFFAAA7C0)
                                )
                                Text(
                                    formatTargetDeviation(target.targetType, outcome.difference, target.unit, outcome.status),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = when (outcome.status) {
                                        WeeklyPlanTargetStatus.EXCEEDED, WeeklyPlanTargetStatus.ACHIEVED -> PlanGreen
                                        WeeklyPlanTargetStatus.PARTIAL -> Color(0xFFE6BD79)
                                        WeeklyPlanTargetStatus.MISSED -> Color(0xFFAAA7C0)
                                    }
                                )
                            }
                        }
                    }
                }

                if (!isTestReport) {
                    Text("Как прошла неделя?", fontWeight = FontWeight.SemiBold)
                    Text("Самооценка результата", fontWeight = FontWeight.SemiBold)
                    Text("Насколько вы довольны тем, что удалось выполнить?", color = Color(0xFFAAA7C0), style = MaterialTheme.typography.bodySmall)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        (1..5).forEach { value ->
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                androidx.compose.material3.RadioButton(
                                    selected = selectedSelfAssessment == value,
                                    onClick = { selectedSelfAssessment = value },
                                    enabled = !isApproving
                                )
                                Text(value.toString(), color = if (selectedSelfAssessment == value) PlanIndigo else Color(0xFFAAA7C0))
                            }
                        }
                    }
                    Text(
                        "1 — совсем не доволен · 5 — полностью доволен",
                        color = Color(0xFFAAA7C0),
                        style = MaterialTheme.typography.labelSmall
                    )
                    Text("Оценка нагрузки", fontWeight = FontWeight.SemiBold)
                    val ratings = listOf(
                        "STRONG_SHORTAGE" to "Сильный недобор",
                        "SHORTAGE" to "Недобор",
                        "NORMAL" to "Нормально",
                        "ABOVE_NORMAL" to "Выше нормы",
                        "EXCESSIVE" to "Чрезмерная нагрузка"
                    )
                    ratings.forEach { (value, label) ->
                        Row(
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                                .background(if (selectedRating == value) PlanPale else Color.Transparent)
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            androidx.compose.material3.RadioButton(
                                selected = selectedRating == value,
                                onClick = { selectedRating = value },
                                enabled = !isApproving
                            )
                            Text(label, modifier = Modifier.weight(1f).padding(start = 4.dp))
                        }
                    }
                    OutlinedTextField(
                        value = note,
                        onValueChange = { note = it },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(15.dp),
                        label = { Text("Заметка за неделю (необязательно)") },
                        minLines = 2,
                        maxLines = 4,
                        enabled = !isApproving
                    )
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !isApproving,
                shape = RoundedCornerShape(13.dp),
                onClick = { if (isTestReport) onContinue() else onApprove(note, selectedRating, selectedSelfAssessment) }
            ) {
                Text(
                    when {
                        isApproving -> "Обработка…"
                        isTestReport -> "Закрыть"
                        else -> "Утвердить и составить новый план"
                    }
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onContinue, enabled = !isApproving) {
                Text(if (isTestReport) "Закрыть" else "Продолжить позже")
            }
        }
    )
}

private fun formatOutcomeSummary(summary: com.example.habittracker.data.repository.WeeklyPlanOutcomeSummary): String =
    "Перевыполнено: ${summary.exceeded} · достигнуто: ${summary.achieved} · частично: ${summary.partial} · не выполнено: ${summary.missed}"

private fun formatTargetDeviation(
    type: String,
    difference: Int,
    unit: String,
    status: WeeklyPlanTargetStatus
): String = when (status) {
    WeeklyPlanTargetStatus.EXCEEDED -> "Превышение: +${formatTarget(type, difference, unit)}"
    WeeklyPlanTargetStatus.ACHIEVED -> "Цель выполнена точно"
    WeeklyPlanTargetStatus.PARTIAL -> "Недобор: ${formatTarget(type, -difference, unit)}"
    WeeklyPlanTargetStatus.MISSED -> "Нет прогресса · недобор: ${formatTarget(type, -difference, unit)}"
}

@Composable
private fun PlanProgressBar(percent: Int) {
    Box(
        modifier = Modifier.fillMaxWidth().height(8.dp).clip(CircleShape).background(Color(0xFF454252))
    ) {
        Box(
            modifier = Modifier.fillMaxWidth(percent / 100f).height(8.dp)
                .clip(CircleShape).background(Brush.horizontalGradient(listOf(PlanIndigo, PlanGreen)))
        )
    }
}
