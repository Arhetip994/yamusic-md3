package io.github.yaskorinov.yamusic

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.EaseOutCubic
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.yaskorinov.yamusic.api.Track
import io.github.yaskorinov.yamusic.data.AuthState
import io.github.yaskorinov.yamusic.playback.PlayContext
import io.github.yaskorinov.yamusic.playback.PlayerState
import io.github.yaskorinov.yamusic.ui.ArtistScreen
import io.github.yaskorinov.yamusic.ui.Avatar
import io.github.yaskorinov.yamusic.ui.CollectionScreen
import io.github.yaskorinov.yamusic.ui.ConnectSheet
import io.github.yaskorinov.yamusic.ui.CoverBackdrop
import io.github.yaskorinov.yamusic.ui.LocalDownloaded
import io.github.yaskorinov.yamusic.ui.LocalLibrary
import io.github.yaskorinov.yamusic.ui.LocalTheme
import io.github.yaskorinov.yamusic.ui.LocalTrackMenu
import io.github.yaskorinov.yamusic.ui.LoginScreen
import io.github.yaskorinov.yamusic.ui.MiniPlayer
import io.github.yaskorinov.yamusic.ui.Motion
import io.github.yaskorinov.yamusic.ui.NavCircle
import io.github.yaskorinov.yamusic.ui.NavItem
import io.github.yaskorinov.yamusic.ui.NowPlaying
import io.github.yaskorinov.yamusic.ui.SearchScreen
import io.github.yaskorinov.yamusic.ui.SettingsScreen
import io.github.yaskorinov.yamusic.ui.Shapes
import io.github.yaskorinov.yamusic.ui.Symbol
import io.github.yaskorinov.yamusic.ui.TrackListScreen
import io.github.yaskorinov.yamusic.ui.TrackMenuActions
import io.github.yaskorinov.yamusic.ui.TrackMenuSheet
import io.github.yaskorinov.yamusic.ui.WaveScreen
import io.github.yaskorinov.yamusic.ui.YaTheme
import io.github.yaskorinov.yamusic.ui.YearResultsScreen

class MainActivity : ComponentActivity() {
    private val app get() = application as App

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        applyDebugExtras(intent)
        setContent {
            val auth by app.session.state.collectAsStateWithLifecycle()
            val playerState by app.player.state.collectAsStateWithLifecycle()
            val themeMode by app.settings.themeMode.flow.collectAsStateWithLifecycle()
            val dark = when (themeMode) {
                "dark" -> true
                "light" -> false
                else -> isSystemInDarkTheme()
            }
            // Значки системных панелей — под тему приложения, а не системы
            DisposableEffect(dark) {
                val style = if (dark) SystemBarStyle.dark(AndroidColor.TRANSPARENT) else SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
                onDispose { }
            }
            // Куда сменился трек: вперёд по очереди — шторка и обложка идут в одну сторону, назад — в другую
            val turn = remember { Turn(playerState.index) }
            val direction = turn.update(playerState.index)
            YaTheme(playerState.track?.cover(400).orEmpty(), dark, app.settings, direction) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
                    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
                        when (val state = auth) {
                            is AuthState.SignedIn -> Home(app, playerState, direction)
                            else -> LoginScreen(state, app.session)
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        applyDebugExtras(intent)
    }

    /** Только отладочная сборка: `--ez noReport true` выключает учёт прослушиваний и обратную связь волне. */
    private fun applyDebugExtras(intent: Intent?) {
        val debuggable = applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
        if (debuggable && intent?.hasExtra("noReport") == true) {
            app.settings.noReport.value = intent.getBooleanExtra("noReport", false)
        }
    }

    // Связь с сервисом держим, только пока окно видно: без неё и без музыки сервис сам завершится
    override fun onStart() {
        super.onStart()
        app.player.connect()
    }

    override fun onStop() {
        app.player.disconnect()
        super.onStop()
    }
}

/** Направление последней смены трека: +1 — вперёд по очереди, -1 — назад. */
private class Turn(private var index: Int) {
    private var direction = 1

    fun update(now: Int): Int {
        if (now != index) direction = if (now < index) -1 else 1
        index = now
        return direction
    }
}

// Разделы нижней панели: поиск — кружком слева, аккаунт с настройками — кружком справа, между ними — подписанные
private enum class Tab(val title: String, val icon: String) {
    Search("Поиск", "search"),
    Wave("Моя волна", "graphic_eq"),
    Collection("Коллекция", "favorite"),
    Account("Аккаунт", "person"),
}

// Страницы поверх корня вкладки; путь вкладки — они же через перевод строки (так он переживает поворот экрана)
private const val PAGE_LIKED = "liked"
private const val PAGE_DOWNLOADED = "downloaded"
private const val PAGE_PLAYLIST = "playlist:"
private const val PAGE_ALBUM = "album:"
private const val PAGE_ARTIST = "artist:"
private const val PAGE_ARTIST_TRACKS = "artist-tracks:"
private const val PAGE_YEAR_RESULTS = "year-results"

/** Что показано: раздел, верхняя страница его стека и глубина стека — по ним выбирается переход. */
private data class Shown(val tab: Tab, val page: String, val depth: Int)

/**
 * Главный экран: страница раздела, над ней плавает мини-плеер-пилюля, внизу — разделы. За всем этим —
 * атмосферный фон: размытая обложка играющего трека слабым цветным свечением.
 */
@Composable
private fun Home(app: App, playerState: PlayerState, direction: Int) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    var playerTab by rememberSaveable { mutableStateOf("") }
    var origin by remember { mutableStateOf(Offset.Zero) }
    var tab by rememberSaveable { mutableStateOf(Tab.Wave) }
    // У каждого раздела свой стек страниц
    var paths by rememberSaveable { mutableStateOf(List(Tab.entries.size) { "" }) }
    val hasTrack = playerState.track != null

    val path = paths[tab.ordinal]
    val setPath: (String) -> Unit = { value -> paths = paths.mapIndexed { index, old -> if (index == tab.ordinal) value else old } }
    val push: (String) -> Unit = { setPath(if (path.isEmpty()) it else "$path\n$it") }
    val pop: () -> Unit = { setPath(path.substringBeforeLast('\n', "")) }
    val select: (Tab) -> Unit = {
        if (tab == it) setPath("") // повторное нажатие — к корню раздела
        tab = it
    }

    val theme = LocalTheme.current
    // Меню трека (долгое нажатие) и короткие сообщения библиотеки — поверх всего, включая полноэкранный плеер
    var menuTrack by remember { mutableStateOf<Track?>(null) }
    var showConnectSheet by rememberSaveable { mutableStateOf(false) }
    val snackbars = remember { SnackbarHostState() }
    LaunchedEffect(Unit) { app.library.messages.collect { snackbars.showSnackbar(it) } }
    val menuActions = TrackMenuActions(
        openQueue = {
            playerTab = "queue"
            theme.coverCenter()?.let { origin = it }
            expanded = true
        },
        openLyrics = {
            playerTab = "lyrics"
            theme.coverCenter()?.let { origin = it }
            expanded = true
        },
        openSettings = {
            expanded = false
            paths = paths.mapIndexed { index, old -> if (index == Tab.Account.ordinal) "" else old }
            tab = Tab.Account
        },
        openPage = {
            expanded = false
            if (path.substringAfterLast('\n') != it) push(it)
        },
    )
    val settings = app.settings
    val ambient by settings.ambientBackground.flow.collectAsStateWithLifecycle()
    val mode by settings.backdropMode.flow.collectAsStateWithLifecycle()
    val drift by settings.nowPlayingDrift.flow.collectAsStateWithLifecycle()
    val downloadedIds by app.downloads.done.collectAsStateWithLifecycle()
    val density = LocalDensity.current
    CompositionLocalProvider(
        LocalDownloaded provides downloadedIds.keys,
        LocalLibrary provides app.library,
        LocalTrackMenu provides { menuTrack = it },
    ) {
        Box(Modifier.fillMaxSize()) {
            if (ambient && hasTrack) {
                CoverBackdrop(
                    // зерно «стекла» под всем интерфейсом — лишнее
                    mode = if (mode == "glass") "gauss" else mode,
                    blur = 1f,
                    flow = drift,
                    running = playerState.playing && !expanded,
                    modifier = Modifier.fillMaxSize(),
                    alpha = if (theme.dark) 0.3f else 0.35f,
                )
            }
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    val padding = PaddingValues(
                        top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding(),
                        bottom = if (hasTrack) 88.dp else 0.dp, // под плавающий мини-плеер
                    )
                    // Переходы — как у страниц десктопного клиента (Router.qml). Между разделами — fade through:
                    // новая страница всплывает снизу и чуть «дорастает» до размера. Вглубь и назад — shared axis X:
                    // страницы едут по горизонтали навстречу друг другу.
                    AnimatedContent(
                        targetState = Shown(tab, path.substringAfterLast('\n'), if (path.isEmpty()) 0 else path.count { it == '\n' } + 1),
                        transitionSpec = {
                            val into = tween<Float>(260, delayMillis = 60, easing = EaseOutCubic)
                            val out = tween<Float>(160, easing = EaseOutCubic)
                            val arrive = tween<IntOffset>(560, delayMillis = 60, easing = Motion.EmphasizedDecelerate)
                            val leave = tween<IntOffset>(300, easing = Motion.EmphasizedAccelerate)
                            with(density) {
                                if (initialState.tab != targetState.tab) {
                                    (fadeIn(into) + slideInVertically(arrive) { 72.dp.roundToPx() } +
                                        scaleIn(tween(560, delayMillis = 60, easing = Motion.EmphasizedDecelerate), initialScale = 0.94f)) togetherWith
                                        (fadeOut(out) + slideOutVertically(leave) { -24.dp.roundToPx() } + scaleOut(tween(300, easing = EaseOutCubic), targetScale = 0.97f))
                                } else {
                                    val way = if (targetState.depth >= initialState.depth) 1 else -1
                                    (fadeIn(into) + slideInHorizontally(arrive) { way * 140.dp.roundToPx() }) togetherWith
                                        (fadeOut(out) + slideOutHorizontally(leave) { -way * 70.dp.roundToPx() })
                                }
                            }
                        },
                        label = "page",
                    ) { shown ->
                        Page(app, playerState, shown.tab, shown.page, padding, push, pop, onOpenConnect = { showConnectSheet = true })
                    }
                    androidx.compose.animation.AnimatedVisibility(
                        visible = hasTrack,
                        modifier = Modifier.align(Alignment.BottomCenter),
                        enter = slideInVertically { it } + fadeIn(),
                        exit = slideOutVertically { it } + fadeOut(),
                    ) {
                        MiniPlayer(
                            state = playerState,
                            app = app,
                            onOpen = {
                                origin = it
                                expanded = true
                            },
                            modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 8.dp),
                        )
                    }
                }
                Row(
                    Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 12.dp).padding(top = 4.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    NavCircle(tab == Tab.Search, { select(Tab.Search) }) {
                        Symbol("search", filled = tab == Tab.Search, tint = if (tab == Tab.Search) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally)) {
                        for (item in listOf(Tab.Wave, Tab.Collection)) {
                            NavItem(icon = item.icon, text = item.title, selected = tab == item, onClick = { select(item) })
                        }
                    }
                    NavCircle(tab == Tab.Account, { select(Tab.Account) }) { Avatar(app.session.account?.displayName.orEmpty(), size = 36.dp) }
                }
            }
            NowPlaying(
                open = hasTrack && expanded,
                origin = origin,
                state = playerState,
                app = app,
                direction = direction,
                tab = playerTab,
                onTab = { playerTab = it },
                onClose = { expanded = false },
                onOpenPage = {
                    expanded = false
                    if (path.substringAfterLast('\n') != it) push(it)
                },
                onOpenConnect = { showConnectSheet = true },
            )
            SnackbarHost(snackbars, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 72.dp))
        }
        menuTrack?.let { track -> TrackMenuSheet(track, app, playerState, menuActions) { menuTrack = null } }
        if (showConnectSheet) {
            ConnectSheet(app) { showConnectSheet = false }
        }
    }
    BackHandler(enabled = expanded || path.isNotEmpty()) {
        if (expanded) expanded = false else pop()
    }
}

/** Страница [page] вкладки [tab]; пустая — корень вкладки. */
@Composable
private fun Page(
    app: App,
    playerState: PlayerState,
    tab: Tab,
    page: String,
    padding: PaddingValues,
    push: (String) -> Unit,
    pop: () -> Unit,
    onOpenConnect: () -> Unit = {},
) {
    val playlists by app.library.playlists.collectAsStateWithLifecycle()
    val downloaded by app.downloads.done.collectAsStateWithLifecycle()
    val playlist = playlists.firstOrNull { PAGE_PLAYLIST + it.id == page }
    when {
        page == PAGE_LIKED -> TrackListScreen(
            title = "Мне нравится",
            list = app.library.likedList,
            overline = "КОЛЛЕКЦИЯ",
            heroIcon = "favorite",
            heroShape = Shapes.Clover4,
            emptyIcon = "favorite",
            emptyTitle = "Пока пусто",
            emptyText = "Отмечайте треки сердечком — они появятся здесь",
            context = PlayContext.Liked,
            player = app.player,
            playerState = playerState,
            contentPadding = padding,
            onRetry = app.library::refresh,
            onBack = pop,
            downloads = app.downloads,
        )
        page == PAGE_DOWNLOADED -> TrackListScreen(
            title = "Скачанные",
            list = app.downloads.list,
            overline = "КОЛЛЕКЦИЯ",
            heroIcon = "download_done",
            heroShape = Shapes.Cookie6,
            emptyIcon = "download",
            emptyTitle = "Ничего не скачано",
            emptyText = "Кнопка скачивания — в шапке плейлиста или альбома",
            context = PlayContext.Liked,
            player = app.player,
            playerState = playerState,
            contentPadding = padding,
            onRetry = {},
            onBack = pop,
            downloads = app.downloads,
        )
        playlist != null -> TrackListScreen(
            title = playlist.title,
            list = remember(playlist.id) { app.library.tracksOf(playlist) },
            overline = "ПЛЕЙЛИСТ",
            heroImage = playlist.cover(400),
            emptyIcon = "queue_music",
            emptyTitle = "В плейлисте нет треков",
            context = PlayContext.playlist(playlist.id),
            player = app.player,
            playerState = playerState,
            contentPadding = padding,
            onRetry = { app.library.tracksOf(playlist, reload = true) },
            onBack = pop,
            downloads = app.downloads,
        )
        page.startsWith(PAGE_ALBUM) -> {
            // album:ID или album:ID#TRACK — «Перейти к треку» из меню
            val id = page.removePrefix(PAGE_ALBUM).substringBefore('#')
            val data = remember(id) { app.catalog.album(id) }
            val album by data.info.collectAsStateWithLifecycle()
            TrackListScreen(
                title = album?.let { it.title + if (it.version.isNotEmpty()) " (${it.version})" else "" }.orEmpty(),
                list = data.list,
                overline = (album?.kind ?: "Альбом").uppercase(),
                subtitle = album?.year?.takeIf { it > 0 }?.toString().orEmpty(),
                heroImage = album?.cover(400).orEmpty(),
                heroIcon = "album",
                artists = album?.artistRefs.orEmpty(),
                onOpenArtist = { push(PAGE_ARTIST + it) },
                numbered = true,
                emptyIcon = "album",
                emptyTitle = "В альбоме нет треков",
                context = PlayContext.Album,
                player = app.player,
                playerState = playerState,
                contentPadding = padding,
                onRetry = { app.catalog.album(id, reload = true) },
                onBack = pop,
                downloads = app.downloads,
                focusTrackId = page.substringAfter('#', ""),
            )
        }
        page == PAGE_YEAR_RESULTS -> YearResultsScreen(
            library = app.library,
            stats = app.stats,
            player = app.player,
            playerState = playerState,
            contentPadding = padding,
            onBack = pop,
            onOpenArtist = { push(PAGE_ARTIST + it) },
        )
        page.startsWith(PAGE_ARTIST_TRACKS) -> {
            val id = page.removePrefix(PAGE_ARTIST_TRACKS)
            val data = remember(id) { app.catalog.artistAllTracks(id) }
            val artist by data.info.collectAsStateWithLifecycle()
            TrackListScreen(
                title = "Все песни",
                list = data.allTracks,
                overline = artist?.name.orEmpty().uppercase().ifEmpty { "ИСПОЛНИТЕЛЬ" },
                heroImage = artist?.cover(400).orEmpty(),
                heroIcon = "person",
                heroShape = Shapes.Circle,
                numbered = true,
                emptyIcon = "music_note",
                emptyTitle = "Треки не найдены",
                context = PlayContext.Artist,
                player = app.player,
                playerState = playerState,
                contentPadding = padding,
                onRetry = { app.catalog.artistAllTracks(id, reload = true) },
                onBack = pop,
                downloads = app.downloads,
            )
        }
        page.startsWith(PAGE_ARTIST) -> {
            val id = page.removePrefix(PAGE_ARTIST)
            ArtistScreen(
                data = remember(id) { app.catalog.artist(id) },
                player = app.player,
                playerState = playerState,
                contentPadding = padding,
                onRetry = { app.catalog.artist(id, reload = true) },
                onBack = pop,
                onOpenAlbum = { push(PAGE_ALBUM + it.id) },
                onOpenAllTracks = { push(PAGE_ARTIST_TRACKS + id) },
            )
        }
        tab == Tab.Wave -> WaveScreen(app.wave, app.player, playerState, padding)
        tab == Tab.Account -> SettingsScreen(app, padding, onOpenConnect)
        tab == Tab.Search -> SearchScreen(
            catalog = app.catalog,
            player = app.player,
            playerState = playerState,
            contentPadding = padding,
            onOpenAlbum = { push(PAGE_ALBUM + it.id) },
            onOpenArtist = { push(PAGE_ARTIST + it.id) },
        )
        else -> CollectionScreen(
            library = app.library,
            stats = app.stats,
            contentPadding = padding,
            onOpenLiked = { push(PAGE_LIKED) },
            downloadedCount = downloaded.size,
            onOpenDownloaded = { push(PAGE_DOWNLOADED) },
            onOpenPlaylist = { push(PAGE_PLAYLIST + it.id) },
            onOpenArtist = { push(PAGE_ARTIST + it) },
            onOpenYearResults = { push(PAGE_YEAR_RESULTS) },
        )
    }
}
