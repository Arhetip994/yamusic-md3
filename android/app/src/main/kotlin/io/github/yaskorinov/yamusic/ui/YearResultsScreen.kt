package io.github.yaskorinov.yamusic.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.yaskorinov.yamusic.data.Library
import io.github.yaskorinov.yamusic.data.ListeningStats
import io.github.yaskorinov.yamusic.playback.PlayContext
import io.github.yaskorinov.yamusic.playback.PlayerConnection
import io.github.yaskorinov.yamusic.playback.PlayerState

private val RESULT_SHAPES = listOf(
    Shapes.Cookie12,
    Shapes.Flower8,
    Shapes.Sunny,
    Shapes.Clover4,
    Shapes.Cookie9,
    Shapes.Scallop,
    Shapes.Blob,
    Shapes.Cookie6,
    Shapes.Flower6,
    Shapes.Cookie4,
)

/**
 * Экран «Итоги и статистика» в нативном стиле Material 3 Expressive:
 * данные с сервера Яндекса (`personal/top/artists/month`, `music-history`, `Мне нравится`)
 * и встроенный просмотр веб-сторис Яндекса без выхода в браузер.
 */
@Composable
fun YearResultsScreen(
    library: Library,
    stats: ListeningStats,
    player: PlayerConnection,
    playerState: PlayerState,
    contentPadding: PaddingValues,
    onBack: () -> Unit,
    onOpenArtist: (String) -> Unit,
) {
    val serverTop by library.serverTopArtists.collectAsStateWithLifecycle()
    val historyTracks by library.historyTracks.collectAsStateWithLifecycle()
    val banner by library.yearResults.collectAsStateWithLifecycle()
    val liked by library.liked.collectAsStateWithLifecycle()
    val playlists by library.playlists.collectAsStateWithLifecycle()
    val likedArtists by library.likedArtists.collectAsStateWithLifecycle()
    val recordedStats by stats.stats.collectAsStateWithLifecycle()
    val colors = MaterialTheme.colorScheme

    val rankedArtists = remember(serverTop, recordedStats, likedArtists, liked) {
        if (serverTop.isNotEmpty()) {
            serverTop.map { item ->
                val fallback = likedArtists.firstOrNull { it.id == item.id || it.name.equals(item.name, ignoreCase = true) }
                    ?.coverUri?.ifEmpty { null }
                    ?: liked.firstOrNull { t -> t.artistRefs.any { it.id == item.id } }?.coverUri.orEmpty()
                item.copy(coverUri = item.coverUri.ifEmpty { fallback })
            }
        } else {
            recordedStats.values
                .filter { it.playedSeconds >= 10.0 }
                .sortedByDescending { it.playedSeconds }
                .take(10)
                .map { stat ->
                    io.github.yaskorinov.yamusic.api.ServerTopArtist(
                        id = stat.id,
                        name = stat.name,
                        coverUri = stat.coverUri,
                        listenTimeSeconds = stat.playedSeconds,
                    )
                }
        }
    }

    val totalTopSeconds = remember(rankedArtists) { rankedArtists.sumOf { it.listenTimeSeconds } }
    val heroArtist = rankedArtists.firstOrNull()
    val pageTitle = banner?.title?.takeIf { it.isNotBlank() } ?: "Итоги и статистика"
    val context = LocalContext.current

    val listState = rememberLazyListState()
    val threshold = with(LocalDensity.current) { 48.dp.toPx() }
    val scrolled by remember { derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > threshold } }
    var headerHeight by remember { mutableFloatStateOf(0f) }

    Box(Modifier.fillMaxSize().padding(top = contentPadding.calculateTopPadding())) {
        HeroShapes(
            seed = heroArtist?.name ?: pageTitle,
            top = 56.dp,
            headerHeight = { headerHeight },
            scroll = { if (listState.firstVisibleItemIndex == 0) listState.firstVisibleItemScrollOffset.toFloat() else Float.MAX_VALUE },
            opacity = 0.65f,
        )
        Column {
            TopBar(pageTitle, showTitle = scrolled, onBack = onBack)
            LazyColumn(
                Modifier.fillMaxSize(),
                state = listState,
                contentPadding = PaddingValues(bottom = contentPadding.calculateBottomPadding() + 20.dp),
            ) {
                item(key = "hero") {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .onSizeChanged { headerHeight = it.height.toFloat() }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Overline(if (serverTop.isNotEmpty()) "СЕРВЕРНАЯ СТАТИСТИКА ЯНДЕКСА" else "СТАТИСТИКА ПРОСЛУШИВАНИЯ")
                        Text(
                            pageTitle,
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold,
                        )

                        Card(
                            shape = RoundedCornerShape(28.dp),
                            colors = CardDefaults.cardColors(containerColor = colors.primaryContainer),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                Modifier.fillMaxWidth().padding(18.dp),
                                verticalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                if (heroArtist != null) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(20.dp))
                                            .clickable {
                                                if (heroArtist.id.all { it.isDigit() } && heroArtist.id.isNotEmpty()) {
                                                    onOpenArtist(heroArtist.id)
                                                }
                                            },
                                    ) {
                                        val coverUrl = if (heroArtist.coverUri.isNotEmpty()) {
                                            if (heroArtist.coverUri.startsWith("http")) heroArtist.coverUri.replace("%%", "400x400")
                                            else "https://${heroArtist.coverUri}".replace("%%", "400x400")
                                        } else ""
                                        MorphImage(
                                            coverUrl,
                                            Shapes.Cookie12,
                                            Modifier.size(88.dp),
                                            placeholder = "person",
                                            placeholderSize = 40.dp,
                                        )
                                        Spacer(Modifier.width(16.dp))
                                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Text(
                                                "АРТИСТ №1",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = colors.onPrimaryContainer.copy(alpha = 0.72f),
                                            )
                                            Text(
                                                heroArtist.name,
                                                style = MaterialTheme.typography.titleLarge,
                                                fontWeight = FontWeight.Bold,
                                                color = colors.onPrimaryContainer,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            if (heroArtist.listenTimeSeconds > 0) {
                                                Text(
                                                    "${formatListeningTimeSeconds(heroArtist.listenTimeSeconds)} прослушивания",
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    color = colors.onPrimaryContainer.copy(alpha = 0.85f),
                                                )
                                            }
                                        }
                                    }
                                }

                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    StatMetricPill(
                                        label = "В топе за месяц",
                                        value = if (totalTopSeconds > 0) formatListeningTimeSeconds(totalTopSeconds) else "${rankedArtists.size} артист.",
                                        modifier = Modifier.weight(1f),
                                    )
                                    StatMetricPill(
                                        label = "Мне нравится",
                                        value = liked.size.toString(),
                                        modifier = Modifier.weight(1f),
                                    )
                                    StatMetricPill(
                                        label = "Плейлистов",
                                        value = playlists.size.toString(),
                                        modifier = Modifier.weight(1f),
                                    )
                                }

                                banner?.let { activeBanner ->
                                    Button(
                                        onClick = { openInAppTab(context, activeBanner.url, colors.surface.toArgb()) },
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Symbol("sunny", size = 18.dp, filled = true)
                                        Spacer(Modifier.width(8.dp))
                                        Text("Открыть официальные сторис")
                                    }
                                }
                            }
                        }
                    }
                }

                if (rankedArtists.isNotEmpty()) {
                    item(key = "top_artists_header") {
                        SectionHeader(
                            if (serverTop.isNotEmpty()) "Топ артистов за месяц" else "Популярные у вас",
                            Modifier.animateItem(),
                        )
                    }
                    itemsIndexed(rankedArtists, key = { index, art -> "top:${art.id}:$index" }) { index, artist ->
                        val shape = RESULT_SHAPES[index % RESULT_SHAPES.size]
                        val isNumericId = artist.id.isNotEmpty() && artist.id.all { it.isDigit() }
                        val cover = if (artist.coverUri.isNotEmpty()) {
                            if (artist.coverUri.startsWith("http")) artist.coverUri.replace("%%", "200x200")
                            else "https://${artist.coverUri}".replace("%%", "200x200")
                        } else ""
                        Row(
                            Modifier
                                .animateItem()
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 2.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .clickable(enabled = isNumericId) { onOpenArtist(artist.id) }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "#${index + 1}",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = if (index < 3) colors.primary else colors.onSurfaceVariant,
                                modifier = Modifier.width(34.dp),
                            )
                            MorphImage(cover, shape, Modifier.size(48.dp), placeholder = "person")
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    artist.name,
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    if (serverTop.isNotEmpty()) "По данным сервера Яндекса" else "Локальная статистика",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.onSurfaceVariant,
                                )
                            }
                            if (artist.listenTimeSeconds > 0) {
                                Surface(
                                    shape = CircleShape,
                                    color = colors.secondaryContainer.copy(alpha = 0.8f),
                                ) {
                                    Text(
                                        formatListeningTimeSeconds(artist.listenTimeSeconds),
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = colors.onSecondaryContainer,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                    )
                                }
                            }
                        }
                    }
                }

                if (historyTracks.isNotEmpty()) {
                    item(key = "history_header") {
                        Row(
                            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "Недавно прослушано",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f),
                            )
                            FilledTonalButton(
                                onClick = { player.play(historyTracks, 0, PlayContext.Liked) },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            ) {
                                Symbol("play_arrow", size = 16.dp, filled = true)
                                Spacer(Modifier.width(4.dp))
                                Text("Слушать")
                            }
                            Spacer(Modifier.width(6.dp))
                            IconButton(onClick = { player.play(historyTracks, historyTracks.indices.random(), PlayContext.Liked, shuffle = true) }) {
                                Symbol("shuffle", size = 20.dp)
                            }
                        }
                    }
                    itemsIndexed(historyTracks, key = { index, track -> "hist:${track.id}:$index" }) { index, track ->
                        Box(Modifier.animateItem().padding(horizontal = 8.dp)) {
                            TrackRow(
                                track = track,
                                current = track.id == playerState.track?.id,
                                onClick = { player.play(historyTracks, index, PlayContext.Liked) },
                                number = index + 1,
                            )
                        }
                    }
                }

                if (rankedArtists.isEmpty() && historyTracks.isEmpty() && banner == null) {
                    item(key = "empty") {
                        EmptyState(
                            "sunny",
                            "Данных пока немного",
                            Modifier.fillMaxWidth().padding(top = 32.dp),
                            text = "Слушайте треки — здесь появятся ваш серверный топ артистов, история и итоги года.",
                        )
                    }
                }
            }
        }
    }
}

private fun openInAppTab(context: Context, url: String, toolbarColor: Int) {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
        putExtras(
            Bundle().apply {
                putBinder("android.support.customtabs.extra.SESSION", null)
            },
        )
        putExtra("android.support.customtabs.extra.TOOLBAR_COLOR", toolbarColor)
        putExtra("android.support.customtabs.extra.TITLE_VISIBILITY", 1)
    }
    runCatching { context.startActivity(intent) }
}

@Composable
private fun StatMetricPill(label: String, value: String, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = colors.surface.copy(alpha = 0.72f),
    ) {
        Column(
            Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                value,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = colors.onSurface,
                maxLines = 1,
            )
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
