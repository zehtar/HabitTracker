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

class SyncActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        setContent { HabitTrackerTheme { SyncScreen { finish() } } }
    }
}

class SyncViewModel(app: Application) : AndroidViewModel(app) {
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

    private val lab = QueueLab(app)
    var pendingCount by mutableStateOf<Int?>(null)
        private set
    var labStatus by mutableStateOf("Только искусственные данные. Связь с ПК не используется.")
        private set
    var labBusy by mutableStateOf(false)
        private set

    fun labStep(advance: Boolean = true) {
        if (labBusy) return
        labBusy = true
        viewModelScope.launch {
            try {
                if (advance) labStatus = withContext(Dispatchers.IO) { lab.step() }
                pendingCount = withContext(Dispatchers.IO) { lab.count() }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                pendingCount = null
                labStatus = "Проверка очереди остановлена. Дневник не затронут."
            } finally { labBusy = false }
        }
    }

    init {
        labStep(false)
        runCheck {
            access = withContext(Dispatchers.IO) { vault.load() }
            address = access?.endpoint?.origin
            access?.let { refreshManual(it, "read"); refreshBootstrap(it, "read") }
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
                detail = "Не удалось выполнить проверку. Дневник не изменён."
            } finally {
                busy = false
            }
        }
    }

    internal var report by mutableStateOf(ManualReport())
        private set
    var lastSync by mutableStateOf<String?>(null)
        private set
    var ready by mutableStateOf(false)
        private set

    private suspend fun refreshManual(saved: Access, action: String) {
        val store = ManualStore(getApplication(), saved)
        try {
            val result = withContext(Dispatchers.IO) { store.run(action) }
            report = result
            ready = result.text.isNotEmpty()
        } finally {
            lastSync = store.last
        }
    }

    fun manual(send: Boolean, sample: Boolean = false, trial: String? = null) {
        val saved = access ?: return
        runCheck {
            status = if (send) "Обмен…" else "Подготовка…"
            detail = "Только отдельная тестовая база."
            try {
                refreshManual(saved, trial ?: if (send) "send" else if (sample) "sample" else "prepare")
            } catch (e: Stopped) {
                refreshManual(saved, "read")
                if (report.blocked) {
                    status = "Нужно выбрать вариант"
                    detail = "Оба значения сохранены. Выберите вариант в разделе «Ручной обмен»."
                    return@runCheck
                }
                throw e
            }
            status = if (trial != null) "Выбор сохранён" else if (send) "Обмен завершён" else if (sample) "Тест недели подготовлен" else "Операция в очереди"
            detail = if (send) "ПК подтвердил получение." else "Нажмите «Синхронизировать», чтобы завершить обмен."
        }
    }

    internal var bootstrap by mutableStateOf(BootstrapView())
        private set

    private suspend fun refreshBootstrap(saved: Access, action: String) {
        bootstrap = withContext(Dispatchers.IO) { BootstrapStore(getApplication(), saved).run(action) }
    }

    fun transfer(action: String) {
        val saved = access ?: return
        runCheck {
            status = "Тест переноса…"
            detail = "Только искусственные данные."
            try {
                refreshBootstrap(saved, action)
            } catch (e: Exception) {
                refreshBootstrap(saved, "read")
                throw e
            }
            status = "Тест переноса"
            detail = bootstrap.text.substringBefore('\n')
        }
    }

    var audit by mutableStateOf("")
        private set

    fun inspectCopy(uri: android.net.Uri) = runCheck {
        audit = "Проверка копии…"
        try {
            audit = withContext(Dispatchers.IO) { rehearse(getApplication(), uri) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            audit = "Не удалось восстановить копию в памяти. Дневник не изменён."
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
            if (bootstrap.stage in setOf("sending", "received")) stop(Failure.MORE)
            val registered = withContext(Dispatchers.IO) {
                diagnostics.pair(request).also { vault.save(it, lostKey) }
            }
            lostKey = false
            access = registered
            address = registered.endpoint.origin
            ready = false
            report = ManualReport()
            bootstrap = BootstrapView()
            refreshBootstrap(registered, "read")
            refreshManual(registered, "read")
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
private fun SyncScreen(onBack: () -> Unit) {
    val model: SyncViewModel = viewModel()
    val context = LocalContext.current
    var scanning by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (allowed) scanning = true
        else model.scanError("Для сканирования разрешите доступ к камере в настройках Android.")
    }
    val openCopy = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) model.inspectCopy(uri)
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
                Scanner(onCode = { scanning = false; model.scanned(it) }, onError = {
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
                    Text("Последний тестовый обмен — ${model.lastSync ?: "не выполнялся"}")
                    Text("Обмен дневником отключён.")
                    Text("Проверка подключения только читает журнал. Ручной обмен работает с одной тестовой карточкой.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                    }, enabled = !model.busy && model.bootstrap.stage !in setOf("sending", "received"),
                        modifier = Modifier.fillMaxWidth()) {
                        Text(if (model.address == null) "Сканировать QR" else "Привязать заново по QR")
                    }
                    if (model.address != null && model.bootstrap.stage !in setOf("ready", "sending", "received", "done")) {
                        var confirm by remember { mutableStateOf(false) }
                        HorizontalDivider()
                        Text("Ручной обмен", style = MaterialTheme.typography.titleLarge)
                        Text(model.report.text.ifEmpty { "Создайте тестовую привычку в отдельной базе." })
                        OutlinedButton(onClick = { model.manual(false) }, enabled = !model.busy) {
                            Text(if (model.ready) "Подготовить правку" else "Создать тестовую привычку")
                        }
                        OutlinedButton(onClick = { model.manual(false, sample = true) }, enabled = !model.busy) {
                            Text("Подготовить тест недели")
                        }
                        model.report.actions.forEach { (action, label) ->
                            OutlinedButton(onClick = { model.manual(false, trial = action) }, enabled = !model.busy) {
                                Text(label)
                            }
                        }
                        Button(onClick = { confirm = true }, enabled = !model.busy && model.ready && !model.report.blocked) {
                            Text("Синхронизировать")
                        }
                        if (confirm) AlertDialog(
                            onDismissRequest = { confirm = false },
                            title = { Text("Обмен с тестовым сервером?") },
                            text = { Text("ПК — ${model.address}\n${model.report.warning}\n\nПодтвердите, что выбран тестовый профиль. Приложение прочитает журнал, отправит очередь тестовых данных (включая пороги 45/75/100, если подготовлена неделя) и подтвердит обмен. Записи личного дневника не передаются.") },
                            confirmButton = { TextButton(onClick = { confirm = false; model.manual(true) }) { Text("Подтверждаю") } },
                            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Отмена") } }
                        )
                    }
                    HorizontalDivider()
                    if (model.address != null) {
                        HorizontalDivider()
                        Text("Перенос искусственного дневника", style = MaterialTheme.typography.titleLarge)
                        Text("Нужен отдельный пустой тестовый профиль. Файлы .habit не используются.")
                        val boot = model.bootstrap
                        if (boot.text.isNotBlank()) Text(boot.text)
                        val action = when (boot.stage) {
                            "new" -> "prepare" to "Собрать тестовый снимок"
                            "prepared" -> "preview" to "Проверить снимок на ПК"
                            "ready" -> "commit" to "Подтвердить перенос"
                            "sending" -> "commit" to "Повторить отправку"
                            "received" -> "finish" to "Завершить сверку"
                            else -> null
                        }
                        var confirmImport by remember(boot, model.address) { mutableStateOf(false) }
                        if (action != null) {
                            Button(onClick = {
                                if (action.first == "prepare") model.transfer("prepare")
                                else confirmImport = true
                            }, enabled = !model.busy) { Text(action.second) }
                            if (confirmImport) AlertDialog(
                                onDismissRequest = { confirmImport = false },
                                title = { Text(action.second + "?") },
                                text = {
                                    val step = if (action.first == "preview")
                                        "Только проверка. В дневник ПК записи не добавятся."
                                    else "Данные сохранятся на ПК. Будут отправлены и ожидающие тестовые правки."
                                    Text("Тестовый ПК — ${model.address}\n\n${boot.text}\n\n$step")
                                },
                                confirmButton = { TextButton(onClick = {
                                    confirmImport = false
                                    model.transfer(action.first)
                                }) { Text("Подтверждаю") } },
                                dismissButton = { TextButton(onClick = { confirmImport = false }) { Text("Отмена") } }
                            )
                        }
                        if (boot.stage in setOf("prepared", "ready", "sending")) {
                            OutlinedButton(onClick = { model.transfer("edit") }, enabled = !model.busy) {
                                Text("Изменить тестовую отметку")
                            }
                        }
                    }
                    HorizontalDivider()
                    Text("Проверка копии", style = MaterialTheme.typography.titleLarge)
                    Text("Выберите локальный файл .habit до 8 МиБ. Проверка выполняется в памяти без замены дневника и отправки на ПК.")
                    OutlinedButton(onClick = { openCopy.launch("*/*") }, enabled = !model.busy && !model.labBusy) {
                        Text("Проверить копию .habit")
                    }
                    if (model.audit.isNotEmpty()) Text(model.audit)
                    HorizontalDivider()
                    Text("Имитатор очереди", style = MaterialTheme.typography.titleLarge)
                    Text("Ожидают в тестовой базе — ${model.pendingCount ?: "…"}")
                    Text(model.labStatus)
                    OutlinedButton(onClick = { model.labStep() }, enabled = !model.labBusy && !model.busy,
                        modifier = Modifier.fillMaxWidth()) {
                        Text(if (model.pendingCount == 0) "Создать тестовую запись" else "Продолжить проверку")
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

@Composable
private fun Scanner(onCode: (String) -> Unit, onError: () -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val scanner = remember(context) { BarcodeView(context) }
    AndroidView(factory = { scanner }, modifier = Modifier.fillMaxSize().padding(vertical = 16.dp))
    DisposableEffect(scanner, owner) {
        var active = true
        scanner.decoderFactory = DefaultDecoderFactory(listOf(BarcodeFormat.QR_CODE))
        scanner.addStateListener(object : CameraPreview.StateListener {
            override fun previewSized() {}
            override fun previewStarted() {}
            override fun previewStopped() {}
            override fun cameraClosed() {}
            override fun cameraError(error: Exception) { if (active) onError() }
        })
        scanner.decodeSingle { result -> if (active) onCode(result.text) }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> try { scanner.resume() } catch (_: Exception) { onError() }
                Lifecycle.Event.ON_PAUSE -> scanner.pause()
                else -> Unit
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose {
            active = false
            owner.lifecycle.removeObserver(observer)
            scanner.stopDecoding()
            scanner.pause()
        }
    }
}
