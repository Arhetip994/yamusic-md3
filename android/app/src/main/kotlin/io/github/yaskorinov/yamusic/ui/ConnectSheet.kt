package io.github.yaskorinov.yamusic.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import io.github.yaskorinov.yamusic.App
import io.github.yaskorinov.yamusic.connect.DiscoveredDevice
import java.nio.ByteBuffer
import java.util.concurrent.Executors

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ConnectSheet(
    app: App,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val connect = app.connect
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current

    val activeDevice by connect.activeDevice.collectAsStateWithLifecycle()
    val remoteState by connect.remoteState.collectAsStateWithLifecycle()
    val discovered by connect.discoveredDevices.collectAsStateWithLifecycle()
    val isDiscovering by connect.isDiscovering.collectAsStateWithLifecycle()

    var showManualIpDialog by remember { mutableStateOf(false) }
    var showCameraScanner by remember { mutableStateOf(false) }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            showCameraScanner = true
        } else {
            showManualIpDialog = true
        }
    }

    LaunchedEffect(Unit) {
        connect.startDiscovery()
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.surfaceContainerHigh,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp)
                .padding(bottom = 24.dp)
        ) {
            // Заголовок
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(
                        Modifier
                            .size(42.dp)
                            .clip(CircleShape)
                            .background(colors.primaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Symbol("devices", tint = colors.onPrimaryContainer)
                    }
                    Column {
                        Text(
                            "YaMusic Connect",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            if (activeDevice != null) "Устройство подключено" else "Трансляция и управление",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                }
                IconButton(onClick = onDismiss) {
                    Symbol("close", tint = colors.onSurfaceVariant)
                }
            }

            Spacer(Modifier.height(20.dp))

            if (activeDevice == null) {
                // НЕ ПОДКЛЮЧЕНО
                // Кнопка сканирования QR-кода
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(24.dp))
                        .clickable {
                            if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                                showCameraScanner = true
                            } else {
                                cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                            }
                        },
                    colors = CardDefaults.cardColors(containerColor = colors.primaryContainer),
                    shape = RoundedCornerShape(24.dp),
                ) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        Box(
                            Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(colors.primary),
                            contentAlignment = Alignment.Center
                        ) {
                            Symbol("qr_code_scanner", tint = colors.onPrimary)
                        }
                        Column(Modifier.weight(1f)) {
                            Text(
                                "Сканировать QR-код",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = colors.onPrimaryContainer,
                            )
                            Text(
                                "Наведите камеру на QR-код на экране компьютера",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onPrimaryContainer.copy(alpha = 0.8f),
                            )
                        }
                    }
                }

                Spacer(Modifier.height(24.dp))

                // Секция устройств в локальной сети
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Устройства в сети",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.onSurfaceVariant
                    )
                    IconButton(
                        onClick = { connect.startDiscovery() },
                        enabled = !isDiscovering
                    ) {
                        if (isDiscovering) {
                            LoadingIndicator(Modifier.size(18.dp), color = colors.primary)
                        } else {
                            Symbol("refresh", tint = colors.primary)
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))

                if (discovered.isEmpty()) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            LoadingIndicator(Modifier.size(24.dp), color = colors.primary)
                            Text(
                                "Поиск компьютеров в Wi-Fi сети...",
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.onSurfaceVariant
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(discovered, key = { it.host + it.port }) { dev ->
                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(16.dp))
                                    .clickable {
                                        connect.connect(dev)
                                        if (app.player.state.value.playing) {
                                            connect.transferToDesktop(app.player)
                                        }
                                    },
                                colors = CardDefaults.cardColors(containerColor = colors.surfaceContainerHighest),
                                shape = RoundedCornerShape(16.dp),
                            ) {
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(16.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                                ) {
                                    Box(
                                        Modifier
                                            .size(40.dp)
                                            .clip(CircleShape)
                                            .background(colors.surfaceContainer),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Symbol("desktop_windows", tint = colors.primary)
                                    }
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            dev.name,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold,
                                        )
                                        Text(
                                            "${dev.host}:${dev.port}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.onSurfaceVariant
                                        )
                                    }
                                    FilledTonalButton(onClick = {
                                        connect.connect(dev)
                                        if (app.player.state.value.playing) {
                                            connect.transferToDesktop(app.player)
                                        }
                                    }) {
                                        Text("Подключить")
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))

                TextButton(
                    onClick = { showManualIpDialog = true },
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                ) {
                    Symbol("edit", tint = colors.primary)
                    Spacer(Modifier.width(8.dp))
                    Text("Ввести IP вручную")
                }

            } else {
                // ПОДКЛЮЧЕНО К ПК
                val dev = activeDevice!!
                val rState = remoteState

                // Карточка активного устройства
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = colors.surfaceContainerHighest),
                    shape = RoundedCornerShape(20.dp),
                ) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Box(
                            Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(colors.primaryContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            Symbol("desktop_windows", tint = colors.primary)
                        }
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    dev.name,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                )
                                Box(
                                    Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(Color(0xFF4CAF50))
                                )
                            }
                            Text(
                                "${dev.host}:${dev.port} · Подключено",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant
                            )
                        }
                        FilledTonalButton(onClick = { connect.disconnect() }) {
                            Text("Отключить")
                        }
                    }
                }

                Spacer(Modifier.height(16.dp))

                // Пульт управления удалённым ПК
                if (rState?.track != null) {
                    val track = rState.track
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = colors.surfaceContainerLowest),
                        shape = RoundedCornerShape(20.dp),
                    ) {
                        Column(Modifier.padding(16.dp)) {
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                MorphImage(
                                    url = track.coverUri,
                                    shape = Shapes.Square,
                                    modifier = Modifier.size(56.dp).clip(RoundedCornerShape(12.dp))
                                )
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        track.title,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        track.artists,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = colors.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }

                            Spacer(Modifier.height(12.dp))

                            // Ползунок позиции
                            val progress = if (rState.durationMs > 0) {
                                (rState.positionMs.toFloat() / rState.durationMs.toFloat()).coerceIn(0f, 1f)
                            } else 0f

                            var seekingProgress by remember { mutableFloatStateOf(-1f) }
                            val effectiveProgress = if (seekingProgress >= 0f) seekingProgress else progress

                            Slider(
                                value = effectiveProgress,
                                onValueChange = { seekingProgress = it },
                                onValueChangeFinished = {
                                    if (seekingProgress >= 0f && rState.durationMs > 0) {
                                        connect.sendSeek((seekingProgress * rState.durationMs).toLong())
                                    }
                                    seekingProgress = -1f
                                },
                                modifier = Modifier.fillMaxWidth()
                            )

                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    formatTime(if (seekingProgress >= 0f && rState.durationMs > 0) (seekingProgress * rState.durationMs).toLong() else rState.positionMs),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.onSurfaceVariant
                                )
                                Text(
                                    formatTime(rState.durationMs),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.onSurfaceVariant
                                )
                            }

                            // Кнопки управления (назад, пауза/плей, вперёд)
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                IconButton(onClick = { connect.sendPrevious() }) {
                                    Symbol("skip_previous", tint = colors.onSurface)
                                }
                                Spacer(Modifier.width(16.dp))
                                FilledTonalIconButton(
                                    onClick = { connect.sendToggle() },
                                    modifier = Modifier.size(56.dp)
                                ) {
                                    Symbol(
                                        if (rState.isPlaying) "pause" else "play_arrow",
                                        tint = colors.primary,
                                        filled = true
                                    )
                                }
                                Spacer(Modifier.width(16.dp))
                                IconButton(onClick = { connect.sendNext() }) {
                                    Symbol("skip_next", tint = colors.onSurface)
                                }
                            }

                            // Громкость ПК
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Symbol("volume_up", tint = colors.onSurfaceVariant)
                                Slider(
                                    value = rState.volume.toFloat().coerceIn(0f, 1f),
                                    onValueChange = { connect.sendVolume(it.toDouble()) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.height(20.dp))

                // Кнопки передачи воспроизведения (Handover)
                Text(
                    "Передача воспроизведения",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onSurfaceVariant
                )

                Spacer(Modifier.height(10.dp))

                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    FilledTonalButton(
                        onClick = {
                            connect.transferToPhone(app.player)
                            onDismiss()
                        },
                        modifier = Modifier.weight(1f),
                        enabled = rState?.track != null
                    ) {
                        Symbol("smartphone")
                        Spacer(Modifier.width(8.dp))
                        Text("На телефон")
                    }

                    Button(
                        onClick = {
                            connect.transferToDesktop(app.player)
                            onDismiss()
                        },
                        modifier = Modifier.weight(1f),
                        enabled = app.player.state.value.track != null
                    ) {
                        Symbol("desktop_windows")
                        Spacer(Modifier.width(8.dp))
                        Text("На компьютер")
                    }
                }
            }
        }
    }

    if (showCameraScanner) {
        QrScannerDialog(
            onDismiss = { showCameraScanner = false },
            onQrDetected = { qr ->
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                showCameraScanner = false
                val ok = connect.connectFromQr(qr)
                if (ok && app.player.state.value.playing) {
                    connect.transferToDesktop(app.player)
                }
            }
        )
    }

    if (showManualIpDialog) {
        var ipInput by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showManualIpDialog = false },
            title = { Text("Подключение по IP") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Введите IP-адрес компьютера из окна YaMusic Connect на ПК:")
                    OutlinedTextField(
                        value = ipInput,
                        onValueChange = { ipInput = it },
                        placeholder = { Text("192.168.1.100") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val host = ipInput.trim().substringBefore(":")
                        val port = ipInput.trim().substringAfter(":", "43825").toIntOrNull() ?: 43825
                        if (host.isNotEmpty()) {
                            connect.connect(DiscoveredDevice(id = host, name = "Компьютер", host = host, port = port))
                            if (app.player.state.value.playing) {
                                connect.transferToDesktop(app.player)
                            }
                            showManualIpDialog = false
                        }
                    }
                ) {
                    Text("Подключить")
                }
            },
            dismissButton = {
                TextButton(onClick = { showManualIpDialog = false }) {
                    Text("Отмена")
                }
            }
        )
    }
}

@Composable
private fun QrScannerDialog(
    onDismiss: () -> Unit,
    onQrDetected: (String) -> Unit,
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val colors = MaterialTheme.colorScheme
    val cameraExecutor = remember { Executors.newSingleThreadExecutor() }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            AndroidView(
                factory = { ctx ->
                    val previewView = PreviewView(ctx)
                    val cameraProviderFuture = ProcessCameraProvider.getInstance(ctx)
                    cameraProviderFuture.addListener({
                        val cameraProvider = cameraProviderFuture.get()
                        val preview = Preview.Builder().build().also {
                            it.surfaceProvider = previewView.surfaceProvider
                        }
                        val imageAnalysis = ImageAnalysis.Builder()
                            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                            .build()
                            .also {
                                it.setAnalyzer(cameraExecutor, QrCodeAnalyzer { qr ->
                                    onQrDetected(qr)
                                })
                            }
                        try {
                            cameraProvider.unbindAll()
                            cameraProvider.bindToLifecycle(
                                lifecycleOwner,
                                CameraSelector.DEFAULT_BACK_CAMERA,
                                preview,
                                imageAnalysis
                            )
                        } catch (_: Exception) {}
                    }, ContextCompat.getMainExecutor(ctx))
                    previewView
                },
                modifier = Modifier.fillMaxSize()
            )

            // Полупрозрачный оверлей с рамкой
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .statusBarsPadding(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Сканирование QR-кода",
                        style = MaterialTheme.typography.titleLarge,
                        color = Color.White,
                        fontWeight = FontWeight.Bold
                    )
                    IconButton(onClick = onDismiss) {
                        Symbol("close", tint = Color.White)
                    }
                }

                // Квадрат видоискателя
                Box(
                    Modifier
                        .size(260.dp)
                        .clip(RoundedCornerShape(32.dp))
                        .border(3.dp, colors.primary, RoundedCornerShape(32.dp))
                )

                Text(
                    "Наведите камеру на QR-код на экране ПК",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White.copy(alpha = 0.85f),
                    modifier = Modifier
                        .navigationBarsPadding()
                        .padding(bottom = 32.dp)
                )
            }
        }
    }
}

private class QrCodeAnalyzer(
    private val onQrDetected: (String) -> Unit
) : ImageAnalysis.Analyzer {
    private val reader = MultiFormatReader().apply {
        setHints(mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE)))
    }
    private var isDone = false

    override fun analyze(image: ImageProxy) {
        if (isDone) {
            image.close()
            return
        }
        val buffer: ByteBuffer = image.planes[0].buffer
        val data = ByteArray(buffer.remaining())
        buffer.get(data)
        val width = image.width
        val height = image.height

        val source = PlanarYUVLuminanceSource(
            data, width, height, 0, 0, width, height, false
        )
        val bitmap = BinaryBitmap(HybridBinarizer(source))

        try {
            val result = reader.decodeWithState(bitmap)
            if (result != null && result.text.isNotEmpty()) {
                isDone = true
                onQrDetected(result.text)
            }
        } catch (_: Exception) {
        } finally {
            image.close()
        }
    }
}
