package io.github.yaskorinov.yamusic.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.yaskorinov.yamusic.api.Playlist
import io.github.yaskorinov.yamusic.api.Track
import io.github.yaskorinov.yamusic.api.YearResultsBanner
import io.github.yaskorinov.yamusic.data.Library
import io.github.yaskorinov.yamusic.data.ListeningStats

private data class TopArtist(
    val id: String,
    val name: String,
    val coverUri: String,
    val playCount: Int,
    val totalSeconds: Double,
    val isFromStats: Boolean,
    val isServerTop: Boolean = false,
)

private val ARTIST_SHAPES = listOf(
    Shapes.Cookie9,
    Shapes.Flower8,
    Shapes.Sunny,
    Shapes.Clover4,
    Shapes.Cookie12,
    Shapes.Scallop,
    Shapes.Blob,
    Shapes.Cookie6,
    Shapes.Flower6,
    Shapes.Cookie4,
)

internal fun formatListeningTimeSeconds(totalSec: Double): String {
    val totalSeconds = totalSec.toLong()
    val totalMinutes = totalSeconds / 60
    val hours = totalMinutes / 60
    val minutes = totalMinutes % 60
    return when {
        hours > 0 -> {
            val decimal = (minutes * 10) / 60
            if (decimal > 0) "$hours.$decimal ч" else "$hours ч"
        }
        totalMinutes > 0 -> "$totalMinutes мин"
        else -> "$totalSeconds с"
    }
}

/**
 * Коллекция — то, что на десктопе живёт в боковой панели: «Мне нравится», скачанное и плейлисты
 * пользователя под волнистым разделителем. Аккаунт и настройки — в своём разделе нижней панели.
 */
@Composable
fun CollectionScreen(
    library: Library,
    stats: ListeningStats? = null,
    contentPadding: PaddingValues,
    onOpenLiked: () -> Unit,
    downloadedCount: Int,
    onOpenDownloaded: () -> Unit,
    onOpenPlaylist: (Playlist) -> Unit,
    onOpenArtist: (String) -> Unit = {},
    onOpenYearResults: () -> Unit = {},
) {
    val playlists by library.playlists.collectAsStateWithLifecycle()
    val liked by library.liked.collectAsStateWithLifecycle()
    val likedArtists by library.likedArtists.collectAsStateWithLifecycle()
    val serverTop by library.serverTopArtists.collectAsStateWithLifecycle()
    val yearResults by library.yearResults.collectAsStateWithLifecycle()
    val notice by library.notice.collectAsStateWithLifecycle()
    val recordedStats by (stats?.stats ?: kotlinx.coroutines.flow.MutableStateFlow(emptyMap())).collectAsStateWithLifecycle()
    val colors = MaterialTheme.colorScheme

    val topArtists = remember(serverTop, liked, likedArtists, recordedStats) {
        if (serverTop.isNotEmpty()) {
            serverTop.take(10).map { item ->
                val likedArt = likedArtists.firstOrNull { it.id == item.id || it.name.equals(item.name, ignoreCase = true) }
                val fallbackCover = likedArt?.coverUri?.ifEmpty { null } ?: liked.firstOrNull { t ->
                    t.artistRefs.any { it.id == item.id } || t.artists.equals(item.name, ignoreCase = true)
                }?.coverUri.orEmpty()
                TopArtist(
                    id = item.id,
                    name = item.name,
                    coverUri = item.coverUri.ifEmpty { fallbackCover },
                    playCount = 0,
                    totalSeconds = item.listenTimeSeconds,
                    isFromStats = false,
                    isServerTop = true,
                )
            }
        } else {
            val playedArtists = recordedStats.values
                .filter { it.playedSeconds >= 10.0 }
                .sortedByDescending { it.playedSeconds }
                .take(5)

            playedArtists.map { stat ->
                val serverArtist = likedArtists.firstOrNull { it.id == stat.id || it.name.equals(stat.name, ignoreCase = true) }
                val fallbackCover = serverArtist?.coverUri?.ifEmpty { null } ?: liked.firstOrNull { t ->
                    t.artistRefs.any { it.id == stat.id } || t.artists.equals(stat.name, ignoreCase = true)
                }?.coverUri.orEmpty()
                TopArtist(
                    id = stat.id,
                    name = stat.name,
                    coverUri = if (stat.coverUri.isNotEmpty()) stat.coverUri else fallbackCover,
                    playCount = stat.playCount,
                    totalSeconds = stat.playedSeconds,
                    isFromStats = true,
                )
            }
        }
    }

    var topArtistsExpanded by rememberSaveable { mutableStateOf(false) }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 8.dp, end = 8.dp,
            top = contentPadding.calculateTopPadding(), bottom = contentPadding.calculateBottomPadding() + 16.dp,
        ),
    ) {
        item(key = "header") {
            PageTitle("Коллекция", Modifier.padding(start = 8.dp))
        }
        yearResults?.let { banner ->
            item(key = "year_results") {
                YearResultsCard(
                    banner = banner,
                    onClick = onOpenYearResults,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp).animateItem(),
                )
            }
        }
        if (notice.isNotEmpty()) {
            item(key = "notice") {
                Text(notice, Modifier.padding(horizontal = 12.dp, vertical = 8.dp), style = MaterialTheme.typography.bodyMedium, color = colors.error)
            }
        }
        item(key = "liked") {
            Entry("Мне нравится", tracksCount(liked.size), onOpenLiked, Modifier.animateItem()) {
                MorphShape(Shapes.Clover4, colors.primaryContainer, Modifier.size(48.dp)) {
                    Symbol("favorite", size = 22.dp, filled = true, tint = colors.onPrimaryContainer)
                }
            }
        }

        if (topArtists.isNotEmpty()) {
            item(key = "top_artists_section") {
                TopArtistsCard(
                    artists = topArtists,
                    expanded = topArtistsExpanded,
                    onToggle = { topArtistsExpanded = !topArtistsExpanded },
                    onOpenArtist = onOpenArtist,
                    onOpenYearResults = onOpenYearResults,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp).animateItem(),
                )
            }
        }

        if (downloadedCount > 0) {
            item(key = "downloaded") {
                Entry("Скачанные", "${tracksCount(downloadedCount)} · играют без сети", onOpenDownloaded, Modifier.animateItem()) {
                    MorphShape(Shapes.Cookie6, colors.secondaryContainer, Modifier.size(48.dp)) {
                        Symbol("download_done", size = 22.dp, tint = colors.onSecondaryContainer)
                    }
                }
            }
        }
        if (playlists.isNotEmpty()) {
            item(key = "playlists") {
                Row(
                    Modifier.fillMaxWidth().height(40.dp).padding(start = 12.dp, end = 12.dp, top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Плейлисты", style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                    WavyDivider(Modifier.weight(1f))
                }
            }
        }
        items(playlists, key = { it.id }) { playlist ->
            Entry(playlist.title, tracksCount(playlist.trackCount), { onOpenPlaylist(playlist) }, Modifier.animateItem()) {
                MorphImage(playlist.cover(200), Shapes.SoftSquare, Modifier.size(48.dp), placeholder = "queue_music")
            }
        }
    }
}

@Composable
private fun TopArtistsCard(
    artists: List<TopArtist>,
    expanded: Boolean,
    onToggle: () -> Unit,
    onOpenArtist: (String) -> Unit,
    onOpenYearResults: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val arrowRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = spring(dampingRatio = 0.8f, stiffness = 400f),
        label = "arrowRotation",
    )

    Card(
        modifier = modifier.fillMaxWidth().animateContentSize(),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(
            containerColor = colors.surfaceContainerLow,
        ),
    ) {
        Column(Modifier.fillMaxWidth()) {
            // Заголовок карточки
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .clickable(onClick = onToggle)
                    .padding(horizontal = 12.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MorphShape(Shapes.Sunny, colors.tertiaryContainer, Modifier.size(48.dp)) {
                    Symbol("artist", size = 24.dp, filled = true, tint = colors.onTertiaryContainer)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        "Ваш топ месяца",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        if (artists.isNotEmpty()) {
                            val first = artists.first()
                            val time = if (first.totalSeconds > 0) " · ${formatListeningTimeSeconds(first.totalSeconds)}" else ""
                            "${first.name}$time"
                        } else "Любимые исполнители",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Box(
                    Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .rotate(arrowRotation),
                    contentAlignment = Alignment.Center,
                ) {
                    Symbol("keyboard_arrow_down", size = 24.dp, tint = colors.onSurfaceVariant)
                }
            }

            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically(spring(dampingRatio = 0.85f, stiffness = 380f)) + fadeIn(),
                exit = shrinkVertically(spring(dampingRatio = 0.85f, stiffness = 380f)) + fadeOut(),
            ) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    artists.forEachIndexed { index, artist ->
                        val shape = ARTIST_SHAPES[index % ARTIST_SHAPES.size]
                        val isNumericId = artist.id.all { it.isDigit() }
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .clickable {
                                    if (isNumericId) onOpenArtist(artist.id)
                                }
                                .padding(horizontal = 8.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "#${index + 1}",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = if (index < 3) colors.primary else colors.onSurfaceVariant,
                                modifier = Modifier.width(30.dp),
                            )
                            val cover = if (artist.coverUri.isNotEmpty()) {
                                if (artist.coverUri.startsWith("http://") || artist.coverUri.startsWith("https://")) {
                                    artist.coverUri.replace("%%", "200x200")
                                } else {
                                    "https://${artist.coverUri}".replace("%%", "200x200")
                                }
                            } else ""
                            MorphImage(
                                cover,
                                shape,
                                Modifier.size(44.dp),
                                placeholder = "person",
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    artist.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    when {
                                        artist.isServerTop -> "Серверный топ Яндекса"
                                        artist.isFromStats -> "${artist.playCount} прослушиваний"
                                        else -> "Любимый исполнитель"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.onSurfaceVariant,
                                )
                            }
                            if (artist.totalSeconds > 0) {
                                Surface(
                                    shape = CircleShape,
                                    color = colors.secondaryContainer.copy(alpha = 0.7f),
                                ) {
                                    Text(
                                        formatListeningTimeSeconds(artist.totalSeconds),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = colors.onSecondaryContainer,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                    )
                                }
                            }
                        }
                    }
                    androidx.compose.material3.TextButton(
                        onClick = onOpenYearResults,
                        modifier = Modifier.align(Alignment.End),
                    ) {
                        Text("Вся статистика и история")
                        Spacer(Modifier.width(4.dp))
                        Symbol("chevron_right", size = 18.dp)
                    }
                }
            }
        }
    }
}

@Composable
private fun YearResultsCard(
    banner: YearResultsBanner,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Card(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = colors.primaryContainer),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MorphShape(Shapes.Cookie12, colors.primary, Modifier.size(48.dp)) {
                Symbol("sunny", size = 24.dp, filled = true, tint = colors.onPrimary)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    banner.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = colors.onPrimaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "Итоги года уже доступны — открыть",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onPrimaryContainer.copy(alpha = 0.8f),
                )
            }
            Symbol("chevron_right", size = 22.dp, tint = colors.onPrimaryContainer)
        }
    }
}

/** Строка раздела — той же геометрии, что строка трека. */
@Composable
private fun Entry(title: String, subtitle: String, onClick: () -> Unit, modifier: Modifier = Modifier, leading: @Composable () -> Unit) {
    Row(
        modifier.fillMaxWidth().height(64.dp).clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leading()
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }
}
