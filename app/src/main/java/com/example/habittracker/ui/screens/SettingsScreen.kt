package com.example.habittracker.ui.screens

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.habittracker.data.backup.BackupManager
import com.example.habittracker.data.repository.WeeklyPlanEvaluationPreferences
import com.example.habittracker.data.repository.WeeklyPlanThresholds
import com.example.habittracker.widget.WidgetUpdater
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(
    modifier: Modifier = Modifier
) {

    val context = LocalContext.current

    val scope = rememberCoroutineScope()

    var snapshotReport by remember { mutableStateOf<String?>(null) }
    var preparing by remember { mutableStateOf(false) }
    snapshotReport?.let { report ->
        AlertDialog(onDismissRequest = { snapshotReport = null },
            title = { Text("Проверка дневника") }, text = { Text(report) },
            confirmButton = { TextButton(onClick = { snapshotReport = null }) { Text("Закрыть") } })
    }

    var savedThresholds by remember { mutableStateOf(WeeklyPlanEvaluationPreferences.get(context)) }
    var showThresholdDialog by remember { mutableStateOf(false) }
    var partialThreshold by remember { mutableStateOf(savedThresholds.partial.toString()) }
    var goodThreshold by remember { mutableStateOf(savedThresholds.good.toString()) }
    var completeThreshold by remember { mutableStateOf(savedThresholds.complete.toString()) }
    var thresholdError by remember { mutableStateOf<String?>(null) }

    var showResetDialog by remember {
        mutableStateOf(false)
    }

    var pendingImport by remember { mutableStateOf<BackupManager.PreparedImport?>(null) }
    var importProgress by remember { mutableStateOf<String?>(null) }

    val exportLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.CreateDocument(
                "application/octet-stream"
            )
        ) { uri ->

            if (uri != null) {

                scope.launch {

                    try {

                        BackupManager.export(
                            context,
                            uri
                        )

                        Toast.makeText(
                            context,
                            "Данные экспортированы",
                            Toast.LENGTH_SHORT
                        ).show()

                    } catch (e: Exception) {

                        Toast.makeText(
                            context,
                            "Ошибка экспорта: ${e.message}",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }
        }

    val importLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.OpenDocument()
        ) { uri ->

            if (uri != null) {

                importProgress = "Проверяем резервную копию…"
                scope.launch {
                    try {
                        pendingImport = BackupManager.prepare(context, uri)
                    } catch (e: Exception) {
                        Toast.makeText(context, "Данные не изменены. ${e.message}", Toast.LENGTH_LONG).show()
                    } finally {
                        importProgress = null
                    }
                }
            }
        }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
    ) {

        Text(
            text = "Настройки",
            modifier = Modifier.padding(
                horizontal = 16.dp,
                vertical = 20.dp
            )
        )

        SettingsItem(
            title = "Подготовка к синхронизации",
            subtitle = if (preparing) "Проверяем дневник…" else "Проверить размер и связи без отправки на ПК",
            onClick = {
                if (!preparing) scope.launch {
                    preparing = true
                    try {
                        snapshotReport = com.example.habittracker.sync.inspectLocalDiary(context.applicationContext)
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        snapshotReport = "Не удалось подготовить снимок. Передачи данных не было."
                    } finally {
                        preparing = false
                    }
                }
            }
        )
        if (context.packageName != "com.example.habittracker.synctest") {
            SettingsItem(
                title = "Синхронизация с ПК",
                subtitle = "Привязка по QR и первичный перенос в пустой профиль",
                onClick = {
                    context.startActivity(android.content.Intent(context,
                        com.example.habittracker.sync.DiarySyncActivity::class.java))
                }
            )
        } else {
            SettingsItem(
                title = "Синхронизация",
                subtitle = "Тест подключения к Tailap OS",
                onClick = {
                    context.startActivity(android.content.Intent().setClassName(
                        context, "com.example.habittracker.sync.SyncActivity"
                    ))
                }
            )
        }
        SettingsSection(
            title = "Оформление"
        )

        SettingsItem(
            title = "Тема",
            subtitle = "Системная",
            enabled = false
        )

        SettingsItem(
            title = "Цвет приложения",
            subtitle = "По умолчанию",
            enabled = false
        )

        HorizontalDivider(
            modifier = Modifier.padding(
                vertical = 8.dp
            )
        )

        SettingsSection(
            title = "Привычки"
        )

        SettingsItem(
            title = "Настройки привычек",
            subtitle = "Пока недоступно",
            enabled = false
        )

        SettingsItem(
            title = "Напоминания",
            subtitle = "Пока недоступно",
            enabled = false
        )

        HorizontalDivider(
            modifier = Modifier.padding(
                vertical = 8.dp
            )
        )

        SettingsSection(
            title = "Недельный план"
        )

        SettingsItem(
            title = "Пороги оценки прогресса",
            subtitle = "Частичный: ${savedThresholds.partial}%, хороший: ${savedThresholds.good}%, цель: ${savedThresholds.complete}%",
            onClick = {
                val current = WeeklyPlanEvaluationPreferences.get(context)
                partialThreshold = current.partial.toString()
                goodThreshold = current.good.toString()
                completeThreshold = current.complete.toString()
                thresholdError = null
                showThresholdDialog = true
            }
        )

        HorizontalDivider(
            modifier = Modifier.padding(
                vertical = 8.dp
            )
        )

        SettingsSection(
            title = "Данные"
        )

        SettingsItem(
            title = "Экспорт данных",
            subtitle = "Создать резервную копию",
            onClick = {

                exportLauncher.launch(
                    "habittracker_backup.habit"
                )
            }
        )

        SettingsItem(
            title = "Импорт данных",
            subtitle = "Восстановить данные из резервной копии",
            onClick = {

                importLauncher.launch(
                    arrayOf(
                        "application/octet-stream",
                        "application/json",
                        "*/*"
                    )
                )
            }
        )

        SettingsItem(
            title = "Сбросить все данные",
            subtitle = "Удалить все привычки и историю",
            onClick = {
                showResetDialog = true
            }
        )

        HorizontalDivider(
            modifier = Modifier.padding(
                vertical = 8.dp
            )
        )

        SettingsSection(
            title = "О приложении"
        )

        SettingsItem(
            title = "Версия",
            subtitle = "1.0.0",
            enabled = false
        )

        SettingsItem(
            title = "GitHub",
            subtitle = "HabitTracker",
            enabled = false
        )
    }

    if (showThresholdDialog) {
        AlertDialog(
            onDismissRequest = { showThresholdDialog = false },
            title = { Text("Пороги оценки прогресса") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Укажите минимальный процент для каждой оценки. Значения должны идти по возрастанию.")
                    OutlinedTextField(
                        value = partialThreshold,
                        onValueChange = { partialThreshold = it; thresholdError = null },
                        label = { Text("Частичный результат (%)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = goodThreshold,
                        onValueChange = { goodThreshold = it; thresholdError = null },
                        label = { Text("Хороший результат (%)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = completeThreshold,
                        onValueChange = { completeThreshold = it; thresholdError = null },
                        label = { Text("Цель достигнута (%)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true
                    )
                    if (thresholdError != null) {
                        Text(thresholdError!!, color = androidx.compose.material3.MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val partial = partialThreshold.toIntOrNull()
                    val good = goodThreshold.toIntOrNull()
                    val complete = completeThreshold.toIntOrNull()
                    if (partial == null || good == null || complete == null) {
                        thresholdError = "Введите целые числа."
                    } else {
                        val validated = runCatching { WeeklyPlanThresholds(partial, good, complete) }
                        if (validated.isFailure) {
                            thresholdError = "Пороги должны быть в диапазоне 1–100 и идти строго по возрастанию."
                        } else {
                            WeeklyPlanEvaluationPreferences.save(context, validated.getOrThrow())
                            savedThresholds = validated.getOrThrow()
                            showThresholdDialog = false
                            Toast.makeText(context, "Пороги сохранены", Toast.LENGTH_SHORT).show()
                        }
                    }
                }) { Text("Сохранить") }
            },
            dismissButton = {
                TextButton(onClick = { showThresholdDialog = false }) { Text("Отмена") }
            }
        )
    }

    importProgress?.let { message ->
        AlertDialog(
            onDismissRequest = {},
            text = { Text(message) },
            confirmButton = {}
        )
    }

    pendingImport?.let { prepared ->
        val data = prepared.data
        AlertDialog(
            onDismissRequest = { pendingImport = null },
            title = { Text("Заменить все данные?") },
            text = {
                Text(buildString {
                    append("Копия версии ${prepared.version}\n")
                    append("Привычек — ${data.habits.size}, записей — ${data.entries.size}, ")
                    append("недельных планов — ${data.weeklyPlans.size}.\n\n")
                    append("Текущие привычки, история, паузы, напоминания и все недельные планы будут удалены. ")
                    append("Останутся только данные из файла. ")
                    if (data.weeklyPlans.isEmpty()) append("В копии нет недельных планов. ")
                    if (prepared.defaultThresholds) append("Пороги оценки вернутся к стандартным значениям. ")
                    else append("Пороги оценки будут взяты из файла. ")
                    append("\n\nОтменить замену нельзя. Чтобы сохранить текущие данные, сначала экспортируйте их.")
                })
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingImport = null
                    importProgress = "Восстанавливаем данные…"
                    scope.launch {
                        try {
                            val complete = BackupManager.restore(context, prepared)
                            savedThresholds = WeeklyPlanEvaluationPreferences.get(context)
                            partialThreshold = savedThresholds.partial.toString()
                            goodThreshold = savedThresholds.good.toString()
                            completeThreshold = savedThresholds.complete.toString()
                            val result = if (complete) "Данные восстановлены"
                                else "База восстановлена. Проверьте пороги оценки, напоминания и виджет."
                            Toast.makeText(context, result, Toast.LENGTH_LONG).show()
                        } catch (e: Exception) {
                            Toast.makeText(context, "Ошибка импорта: ${e.message}", Toast.LENGTH_LONG).show()
                        } finally {
                            importProgress = null
                        }
                    }
                }) { Text("Заменить все данные", color = androidx.compose.material3.MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { pendingImport = null }) { Text("Отмена") }
            }
        )
    }

    if (showResetDialog) {

        AlertDialog(
            onDismissRequest = {
                showResetDialog = false
            },

            title = {
                Text("Сбросить данные?")
            },

            text = {
                Text(
                    "Все привычки и история их выполнения будут удалены. " +
                            "Это действие нельзя отменить."
                )
            },

            confirmButton = {

                TextButton(
                    onClick = {

                        showResetDialog = false

                        scope.launch {

                            try {

                                BackupManager.reset(
                                    context
                                )

                                WidgetUpdater.update(
                                    context
                                )

                                Toast.makeText(
                                    context,
                                    "Все данные удалены",
                                    Toast.LENGTH_SHORT
                                ).show()

                            } catch (e: Exception) {

                                Toast.makeText(
                                    context,
                                    "Ошибка сброса: ${e.message}",
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        }
                    }
                ) {
                    Text("Удалить")
                }
            },

            dismissButton = {

                TextButton(
                    onClick = {
                        showResetDialog = false
                    }
                ) {
                    Text("Отмена")
                }
            }
        )
    }
}

@Composable
private fun SettingsSection(
    title: String
) {

    Text(
        text = title,
        modifier = Modifier.padding(
            horizontal = 16.dp,
            vertical = 8.dp
        )
    )
}

@Composable
private fun SettingsItem(
    title: String,
    subtitle: String? = null,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null
) {

    ListItem(
        headlineContent = {
            Text(title)
        },

        supportingContent = subtitle?.let {
            {
                Text(it)
            }
        },

        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (enabled && onClick != null) {
                    Modifier.clickable(
                        onClick = onClick
                    )
                } else {
                    Modifier
                }
            )
    )
}
