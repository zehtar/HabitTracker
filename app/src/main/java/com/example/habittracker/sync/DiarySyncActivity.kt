package com.example.habittracker.sync

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.*
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.habittracker.ui.theme.HabitTrackerTheme
import com.google.zxing.BarcodeFormat
import com.journeyapps.barcodescanner.BarcodeView
import com.journeyapps.barcodescanner.CameraPreview
import com.journeyapps.barcodescanner.DefaultDecoderFactory
import kotlinx.coroutines.*

class DiarySyncActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        setContent { HabitTrackerTheme { DiarySyncScreen { finish() } } }
    }
}

class DiarySyncViewModel(app: Application) : AndroidViewModel(app) {
    private val vault = AccessVault(app)
    private val diagnostics = Diagnostics(HomeTransport())
    private var access: Access? = null
    private var invitation: Invitation? = null
    private var lostKey = false
    var pending by mutableStateOf<String?>(null)
        private set
    var address by mutableStateOf<String?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var status by mutableStateOf("Нет привязки")
        private set
    var detail by mutableStateOf("Создайте на ПК приглашение с правом sync.")
        private set

    internal var diary by mutableStateOf(DiaryState())
        private set

    private suspend fun refresh(saved: Access) {
        diary = withContext(Dispatchers.IO) { DiaryTransfer(getApplication(), saved).view() }
    }

    internal fun transfer(action: String, expected: DiaryState) {
        val saved = access ?: return
        runCheck {
            status = "Обмен с ПК…"
            detail = "Дождитесь результата."
            try {
                withContext(Dispatchers.IO) { DiaryTransfer(getApplication(), saved).execute(action, expected) }
            } finally { refresh(saved) }
            status = "Подключено"
            detail = diary.summary.substringBefore('\n')
        }
    }

    init {
        runCheck {
            access = withContext(Dispatchers.IO) { vault.load() }
            address = access?.endpoint?.origin
            access?.let { refresh(it) }
            if (address != null) {
                status = "Привязано"
                detail = "После запуска доступ ещё не проверялся."
            }
        }
    }

    private fun runCheck(work: suspend () -> Unit) {
        if (busy) return
        busy = true
        viewModelScope.launch {
            try {
                work()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Stopped) {
                if (e.reason == Failure.KEY) lostKey = true
                status = "Проверка остановлена"
                detail = e.reason.messageRu
            } catch (_: Exception) {
                status = "Проверка остановлена"
                detail = "Не удалось завершить обмен. Проверьте состояние переноса."
            } finally {
                busy = false
            }
        }
    }
    fun scanError(message: String) { detail = message }

    fun scanned(raw: String) {
        try {
            invitation = parseInvitation(raw)
            pending = invitation?.endpoint?.origin
        } catch (_: Stopped) {
            detail = Failure.QR.messageRu
        }
    }

    fun cancelPair() {
        invitation = null
        pending = null
    }

    fun confirmPair() {
        val request = invitation ?: return
        cancelPair()
        runCheck {
            status = "Привязка…"
            detail = "Проверяем сертификат и приглашение."
            check(diary.stage == "new")
            val registered = withContext(Dispatchers.IO) {
                diagnostics.pair(request).also { vault.save(it, lostKey) }
            }
            lostKey = false
            access = registered
            address = registered.endpoint.origin
            refresh(registered)
            probe(registered)
        }
    }

    fun checkConnection() {
        val saved = access ?: return
        runCheck { probe(saved) }
    }

    private suspend fun probe(saved: Access) {
        status = "Проверяем доступ…"
        detail = "Запрашиваем одну запись без сохранения."
        val found = withContext(Dispatchers.IO) { diagnostics.hasChanges(saved) }
        status = "Подключено"
        detail = if (found) "В журнале есть изменения. Данные не применялись." else "Журнал сервера пуст."
    }
}

@Composable
private fun DiarySyncScreen(onBack: () -> Unit) {
    val model: DiarySyncViewModel = viewModel()
    val context = LocalContext.current
    var scanning by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (allowed) scanning = true
        else model.scanError("Для сканирования разрешите доступ к камере в настройках Android.")
    }
    BackHandler(enabled = scanning || model.busy) { if (scanning) scanning = false }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding().padding(horizontal = 20.dp)) {
            TextButton(onClick = { if (scanning) scanning = false else onBack() }, enabled = !model.busy) {
                Text(if (scanning) "Отменить сканирование" else "Назад")
            }
            Text("Синхронизация", style = MaterialTheme.typography.headlineMedium)
            Spacer(Modifier.height(16.dp))
            if (scanning) {
                Text("Наведите камеру на QR в панели Tailap OS. Изображение остаётся на телефоне.")
                DiaryScanner(onCode = { scanning = false; model.scanned(it) }, onError = {
                    scanning = false
                    model.scanError("Не удалось открыть камеру. Проверьте разрешение и закройте другие приложения камеры.")
                })
            } else {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(model.status, style = MaterialTheme.typography.titleLarge)
                            if (model.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                            Text(model.address ?: "Адрес ПК не задан")
                            Text(model.detail)
                        }
                    }
                    if (model.address != null) {
                        Button(onClick = model::checkConnection, enabled = !model.busy, modifier = Modifier.fillMaxWidth()) {
                            Text("Проверить подключение")
                        }
                    }
                    FilledTonalButton(onClick = {
                        when {
                            !context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY) ->
                                model.scanError("На устройстве нет камеры. Дневник доступен без привязки.")
                            context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED ->
                                scanning = true
                            else -> permission.launch(Manifest.permission.CAMERA)
                        }
                    }, enabled = !model.busy && model.diary.stage == "new",
                        modifier = Modifier.fillMaxWidth()) {
                        Text(if (model.address == null) "Сканировать QR" else "Привязать заново по QR")
                    }
                    if (model.address != null) {
                        val state = model.diary
                        HorizontalDivider()
                        Text("Первичный перенос", style = MaterialTheme.typography.titleLarge)
                        Text("Только в пустой профиль. Даже предварительная проверка отправит на выбранный ПК весь дневник, включая заметки, напоминания и историю.")
                        if (state.summary.isNotEmpty()) Text(state.summary)
                        var action by remember(state, model.address) { mutableStateOf("") }
                        if (state.stage in setOf("new", "ready")) {
                            OutlinedButton(onClick = { action = "preview" }, enabled = !model.busy) {
                                Text("Проверить дневник на ПК")
                            }
                        }
                        if (state.stage in setOf("ready", "sending", "received")) {
                            Button(onClick = { action = if (state.stage == "received") "finish" else "commit" },
                                enabled = !model.busy) {
                                Text(when (state.stage) {
                                    "ready" -> "Подтвердить перенос"
                                    "sending" -> "Повторить исходный запрос"
                                    else -> "Завершить проверку"
                                })
                            }
                        }
                        if (action.isNotEmpty()) AlertDialog(
                            onDismissRequest = { action = "" },
                            title = { Text(when (action) {
                                "preview" -> "Отправить дневник на проверку?"
                                "finish" -> "Проверить и подтвердить курсор?"
                                else -> "Сохранить дневник на ПК?"
                            }) },
                            text = {
                                val note = when (action) {
                                    "preview" -> "Весь дневник и заметки будут переданы для проверки. Записи в профиль не добавятся."
                                    "finish" -> "Повторной отправки дневника не будет."
                                    else -> state.summary + "\n\nПроверенная копия сохранится на ПК. Последующие правки пока останутся на телефоне."
                                }
                                Text("${model.address}\n\n$note")
                            },
                            confirmButton = { TextButton(onClick = {
                                val selected = action
                                action = ""
                                model.transfer(selected, state)
                            }) { Text("Подтверждаю") } },
                            dismissButton = { TextButton(onClick = { action = "" }) { Text("Отмена") } }
                        )
                    }
                }
            }
        }
    }
    model.pending?.let { server ->
        AlertDialog(
            onDismissRequest = model::cancelPair,
            title = { Text("Подключиться к ПК?") },
            text = { Text("Сверьте адрес с панелью на своём ПК.\n\n$server\n\n" +
                "После проверки сертификата приложение отправит одноразовый код и проверит доступ к журналу." +
                if (model.address != null) " Новая привязка заменит старую на телефоне. Старый доступ отзовите на ПК." else "") },
            confirmButton = { TextButton(onClick = model::confirmPair) { Text("Подключиться") } },
            dismissButton = { TextButton(onClick = model::cancelPair) { Text("Отмена") } }
        )
    }
}
