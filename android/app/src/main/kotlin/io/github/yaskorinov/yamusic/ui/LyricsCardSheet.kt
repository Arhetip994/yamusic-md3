package io.github.yaskorinov.yamusic.ui

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.allowHardware
import io.github.yaskorinov.yamusic.api.Track
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class CardStyle(
    val name: String,
    val bgTop: Color,
    val bgBottom: Color,
    val textColor: Color,
    val subtextColor: Color,
    val accentColor: Color,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LyricsCardSheet(
    track: Track,
    selectedLines: List<String>,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val graphicsLayer = rememberGraphicsLayer()

    val styles = remember(colors) {
        listOf(
            CardStyle(
                name = "Обложка",
                bgTop = colors.primary,
                bgBottom = colors.tertiary,
                textColor = colors.onPrimary,
                subtextColor = colors.onPrimary.copy(alpha = 0.78f),
                accentColor = colors.onPrimary.copy(alpha = 0.9f),
            ),
            CardStyle(
                name = "Глубокий",
                bgTop = colors.primaryContainer,
                bgBottom = colors.secondaryContainer,
                textColor = colors.onPrimaryContainer,
                subtextColor = colors.onPrimaryContainer.copy(alpha = 0.75f),
                accentColor = colors.primary,
            ),
            CardStyle(
                name = "Тёмный",
                bgTop = Color(0xFF1E1E26),
                bgBottom = Color(0xFF0E0E13),
                textColor = Color(0xFFF5F5F7),
                subtextColor = Color(0xFFA0A0B0),
                accentColor = colors.primary,
            ),
            CardStyle(
                name = "Светлый",
                bgTop = Color(0xFFFDFBF7),
                bgBottom = Color(0xFFEDE8DF),
                textColor = Color(0xFF18181B),
                subtextColor = Color(0xFF52525B),
                accentColor = colors.primary,
            ),
            CardStyle(
                name = "Яркий",
                bgTop = colors.tertiaryContainer,
                bgBottom = colors.primaryContainer,
                textColor = colors.onTertiaryContainer,
                subtextColor = colors.onTertiaryContainer.copy(alpha = 0.75f),
                accentColor = colors.tertiary,
            ),
        )
    }

    var selectedStyleIdx by remember { mutableIntStateOf(0) }
    val activeStyle = styles[selectedStyleIdx]

    val bgTop by animateColorAsState(activeStyle.bgTop, tween(300), label = "bgTop")
    val bgBottom by animateColorAsState(activeStyle.bgBottom, tween(300), label = "bgBottom")
    val textColor by animateColorAsState(activeStyle.textColor, tween(300), label = "textColor")
    val subtextColor by animateColorAsState(activeStyle.subtextColor, tween(300), label = "subtextColor")
    var busy by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                "Карточка с текстом",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(16.dp))

            // Захватываемая область карточки
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .drawWithContent {
                        graphicsLayer.record {
                            this@drawWithContent.drawContent()
                        }
                        drawLayer(graphicsLayer)
                    },
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(28.dp))
                        .background(
                            Brush.linearGradient(
                                colors = listOf(bgTop, bgBottom),
                                start = Offset(0f, 0f),
                                end = Offset(Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY),
                            ),
                        )
                        .padding(24.dp),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(20.dp),
                    ) {
                        // Шапка с обложкой, названием и артистом
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            AsyncImage(
                                model = ImageRequest.Builder(context)
                                    .data(track.cover(600))
                                    .allowHardware(false)
                                    .build(),
                                contentDescription = track.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(54.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(textColor.copy(alpha = 0.1f)),
                            )
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = track.title,
                                    color = textColor,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = track.artists,
                                    color = subtextColor,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }

                        // Строки текста песни
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            for (line in selectedLines) {
                                Text(
                                    text = line,
                                    color = textColor,
                                    fontSize = when {
                                        selectedLines.size <= 2 -> 24.sp
                                        selectedLines.size <= 4 -> 21.sp
                                        else -> 18.sp
                                    },
                                    lineHeight = when {
                                        selectedLines.size <= 2 -> 31.sp
                                        selectedLines.size <= 4 -> 28.sp
                                        else -> 24.sp
                                    },
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }

                        // Нижний брендинг
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Symbol("music_note", size = 16.dp, tint = subtextColor)
                                Text(
                                    text = "Яндекс Музыка",
                                    color = subtextColor,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                            Text(
                                text = "MD3",
                                color = subtextColor.copy(alpha = 0.6f),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(20.dp))

            // Переключатель цветов
            Row(
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                styles.forEachIndexed { index, style ->
                    val selected = index == selectedStyleIdx
                    Box(
                        modifier = Modifier
                            .size(if (selected) 38.dp else 32.dp)
                            .clip(CircleShape)
                            .background(Brush.linearGradient(listOf(style.bgTop, style.bgBottom)))
                            .then(
                                if (selected) {
                                    Modifier.border(2.5.dp, colors.onSurface, CircleShape)
                                } else {
                                    Modifier.border(1.dp, colors.outlineVariant, CircleShape)
                                },
                            )
                            .clickable { selectedStyleIdx = index },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (selected) {
                            Symbol("check", size = 18.dp, tint = style.textColor)
                        }
                    }
                }
            }

            Spacer(Modifier.height(22.dp))

            // Кнопки действий
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                FilledTonalButton(
                    onClick = {
                        if (busy) return@FilledTonalButton
                        busy = true
                        scope.launch {
                            val ok = runCatching {
                                val bmp = graphicsLayer.toImageBitmap().asAndroidBitmap()
                                saveToGallery(context, bmp, track.title)
                            }.getOrDefault(false)
                            busy = false
                            Toast.makeText(
                                context,
                                if (ok) "Сохранено в галерею" else "Не удалось сохранить",
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    },
                    modifier = Modifier.weight(1f).height(48.dp),
                    enabled = !busy,
                ) {
                    Symbol("download", size = 18.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("Сохранить")
                }

                Button(
                    onClick = {
                        if (busy) return@Button
                        busy = true
                        scope.launch {
                            val shared = runCatching {
                                val bmp = graphicsLayer.toImageBitmap().asAndroidBitmap()
                                shareBitmap(context, bmp, track)
                            }.getOrDefault(false)
                            busy = false
                            if (!shared) {
                                Toast.makeText(context, "Не удалось поделиться", Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    modifier = Modifier.weight(1f).height(48.dp),
                    enabled = !busy,
                ) {
                    Symbol("share", size = 18.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("Поделиться")
                }
            }
        }
    }
}

private suspend fun shareBitmap(context: Context, bitmap: Bitmap, track: Track): Boolean = withContext(Dispatchers.IO) {
    val dir = File(context.cacheDir, "shared_lyrics").apply { mkdirs() }
    val file = File(dir, "lyrics_${System.currentTimeMillis()}.png")
    FileOutputStream(file).use { out ->
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
    }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "image/png"
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_TEXT, "${track.title} — ${track.artists}")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    withContext(Dispatchers.Main) {
        context.startActivity(Intent.createChooser(intent, "Поделиться текстом"))
    }
    true
}

private suspend fun saveToGallery(context: Context, bitmap: Bitmap, title: String): Boolean = withContext(Dispatchers.IO) {
    val safeName = title.replace(Regex("[^a-zA-Zа-яА-Я0-9._ -]"), "_").take(40)
    val filename = "YaMusic_${safeName}_${System.currentTimeMillis()}.png"
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, filename)
        put(MediaStore.Images.Media.MIME_TYPE, "image/png")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/YaMusic")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
    }
    val resolver = context.contentResolver
    val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return@withContext false
    try {
        resolver.openOutputStream(uri)?.use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        } ?: return@withContext false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        }
        true
    } catch (_: Exception) {
        resolver.delete(uri, null, null)
        false
    }
}
