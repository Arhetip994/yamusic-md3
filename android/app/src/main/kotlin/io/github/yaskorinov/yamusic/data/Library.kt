package io.github.yaskorinov.yamusic.data

import android.util.Log
import io.github.yaskorinov.yamusic.api.ApiException
import io.github.yaskorinov.yamusic.api.Artist
import io.github.yaskorinov.yamusic.api.Playlist
import io.github.yaskorinov.yamusic.api.ServerTopArtist
import io.github.yaskorinov.yamusic.api.Track
import io.github.yaskorinov.yamusic.api.YandexApi
import io.github.yaskorinov.yamusic.api.YearResultsBanner
import io.github.yaskorinov.yamusic.api.toPlaylist
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Список треков, который заполняется асинхронно. */
class TrackList {
    val tracks = MutableStateFlow<List<Track>>(emptyList())
    val loading = MutableStateFlow(false)
    val error = MutableStateFlow("")
}

@Serializable
private class LibrarySnapshot(
    val liked: List<Track> = emptyList(),
    val playlists: List<Playlist> = emptyList(),
    val playlistTracks: Map<String, List<Track>> = emptyMap(),
    val likedArtists: List<Artist> = emptyList(),
    val serverTopArtists: List<ServerTopArtist> = emptyList(),
    val yearResults: YearResultsBanner? = null,
    val historyTracks: List<Track> = emptyList(),
)

/**
 * Библиотека пользователя: «Мне нравится», плейлисты и их треки. Копия лежит на диске ([dir]):
 * с неё списки показываются сразу при запуске и остаются доступны без сети.
 */
class Library(
    private val scope: CoroutineScope,
    private val api: YandexApi,
    private val session: Session,
    private val dir: File,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val disk = Dispatchers.IO.limitedParallelism(1)
    private var refreshFailed = false

    /** «Мне нравится» — такой же список, как у плейлистов. */
    val likedList = TrackList()
    private val _liked get() = likedList.tracks
    val liked = _liked.asStateFlow()

    /** Идентификаторы без альбома: по ним строки и плеер узнают, стоит ли лайк. */
    private val _likedIds = MutableStateFlow<Set<String>>(emptySet())
    val likedIds = _likedIds.asStateFlow()

    /** Сбой, не привязанный к одному списку (плейлисты, лайк) — показывает экран коллекции. */
    val notice = MutableStateFlow("")

    private val _loading get() = likedList.loading
    private val _error get() = likedList.error

    private val _playlists = MutableStateFlow<List<Playlist>>(emptyList())
    val playlists = _playlists.asStateFlow()

    private val _likedArtists = MutableStateFlow<List<Artist>>(emptyList())
    val likedArtists = _likedArtists.asStateFlow()

    private val _serverTopArtists = MutableStateFlow<List<ServerTopArtist>>(emptyList())
    val serverTopArtists = _serverTopArtists.asStateFlow()

    private val _yearResults = MutableStateFlow<YearResultsBanner?>(null)
    val yearResults = _yearResults.asStateFlow()

    private val _historyTracks = MutableStateFlow<List<Track>>(emptyList())
    val historyTracks = _historyTracks.asStateFlow()

    /** Короткие сообщения о сделанном («Добавлено в …», «Волна закреплена») — их показывает главный экран. */
    val messages = MutableSharedFlow<String>(extraBufferCapacity = 4)

    /** Сиды закреплённых волн ('track:123'). */
    private val _pins = MutableStateFlow<Set<String>>(emptySet())
    val pins = _pins.asStateFlow()

    /** Подсказка волне: (like | unlike | dislike, трек). */
    var onFeedback: ((String, Track) -> Unit)? = null

    /** Колбэк при добавлении лайка (для автоскачивания). */
    var onLiked: ((Track) -> Unit)? = null

    private val playlistTracks = HashMap<String, TrackList>()
    private val loadedPlaylists = HashSet<String>() // обновлены с сервера в этом запуске
    private val playlistLoads = HashMap<String, Any>()
    private var job: Job? = null
    private var playlistsJob: Job? = null

    init {
        scope.launch {
            session.state.map { (it as? AuthState.SignedIn)?.account?.uid }.distinctUntilChanged().collect { uid ->
                if (uid == null) {
                    clear()
                } else {
                    restore(uid)
                    refresh()
                }
            }
        }
    }

    fun refresh() {
        val uid = session.account?.uid ?: return
        refreshFailed = false
        notice.value = ""
        playlistsJob?.cancel()
        playlistsJob = scope.launch {
            try {
                val fresh = api.playlists(uid)
                _playlists.value = fresh
                // Список плейлистов содержит revision/trackCount, но его обновление не меняло
                // уже загруженные TrackList. Перечитываем открытые плейлисты после успешного ответа,
                // чтобы удалённые Яндексом треки исчезали, а оставшиеся ID для F_ckCensor появлялись.
                fresh.filter { it.id in loadedPlaylists }.forEach { tracksOf(it, reload = true) }
                save(uid)
            } catch (e: IOException) {
                offline(e, "плейлисты")
            }
        }
        scope.launch {
            try {
                _likedArtists.value = api.likedArtists(uid)
                save(uid)
            } catch (e: Exception) {
                Log.w(TAG, "любимые артисты не загрузились: ${e.message}")
            }
        }
        scope.launch {
            try {
                val top = api.personalTopArtists()
                _serverTopArtists.value = top
                save(uid)
            } catch (e: Exception) {
                Log.w(TAG, "серверный топ не загрузился: ${e.message}")
            }
        }
        scope.launch {
            try {
                val banner = api.yearResultsBanner()
                _yearResults.value = banner
                save(uid)
            } catch (e: Exception) {
                Log.w(TAG, "итоги года не загрузились: ${e.message}")
            }
        }
        scope.launch {
            try {
                val history = api.recentHistoryTracks()
                if (history.isNotEmpty()) {
                    _historyTracks.value = history
                    save(uid)
                }
            } catch (e: Exception) {
                Log.w(TAG, "история прослушиваний не загрузилась: ${e.message}")
            }
        }
        scope.launch {
            try {
                _pins.value = api.wavePins()
            } catch (e: IOException) {
                Log.w(TAG, "закреплённое не загрузилось: ${e.message}")
            }
        }
        job?.cancel()
        job = scope.launch {
            _loading.value = true
            _error.value = ""
            try {
                val ids = api.likedTrackIds(uid)
                _likedIds.value = ids.mapTo(HashSet()) { it.substringBefore(':') }
                // Порциями: первые строки видны сразу, даже если лайков тысячи. Если на экране уже
                // сохранённая копия, её не трогаем, пока не загрузится всё: иначе список мигнул бы
                val progressive = _liked.value.isEmpty()
                var loaded = emptyList<Track>()
                for (chunk in ids.chunked(CHUNK)) {
                    loaded = (loaded + api.tracks(chunk)).distinctBy { it.id }
                    if (progressive) _liked.value = loaded
                }
                _liked.value = loaded
                save(uid)
            } catch (e: IOException) {
                if (_liked.value.isEmpty()) _error.value = "Не удалось загрузить библиотеку: ${e.message}" else offline(e, "«Мне нравится»")
            } finally {
                _loading.value = false
            }
        }
    }

    /** Сеть вернулась: если прошлое обновление не удалось, повторить. */
    fun retryIfFailed() {
        if (refreshFailed) refresh()
    }

    private fun offline(e: IOException, what: String) {
        refreshFailed = true
        notice.value = if (e is ApiException) "Не удалось обновить $what: ${e.message}" else "Нет сети — показана сохранённая копия"
    }

    private suspend fun restore(uid: String) {
        val snapshot = withContext(disk) {
            runCatching { json.decodeFromString(LibrarySnapshot.serializer(), File(dir, "library-$uid.json").readText()) }.getOrNull()
        } ?: return
        _liked.value = snapshot.liked
        _likedIds.value = snapshot.liked.mapTo(HashSet()) { it.id }
        _playlists.value = snapshot.playlists
        _likedArtists.value = snapshot.likedArtists
        _serverTopArtists.value = snapshot.serverTopArtists
        _yearResults.value = snapshot.yearResults
        _historyTracks.value = snapshot.historyTracks
        for ((id, tracks) in snapshot.playlistTracks) playlistTracks.getOrPut(id) { TrackList() }.tracks.value = tracks
    }

    private fun save(uid: String) {
        val snapshot = LibrarySnapshot(
            liked = _liked.value,
            playlists = _playlists.value,
            playlistTracks = playlistTracks.mapValues { it.value.tracks.value }.filterValues { it.isNotEmpty() },
            likedArtists = _likedArtists.value,
            serverTopArtists = _serverTopArtists.value,
            yearResults = _yearResults.value,
            historyTracks = _historyTracks.value,
        )
        scope.launch(disk) {
            val file = File(dir, "library-$uid.json")
            val part = File(file.path + ".part")
            part.writeText(json.encodeToString(LibrarySnapshot.serializer(), snapshot))
            part.renameTo(file)
        }
    }

    /** Треки плейлиста: загружаются при первом обращении, [reload] — заново. */
    fun tracksOf(playlist: Playlist, reload: Boolean = false): TrackList {
        val known = playlistTracks[playlist.id]
        if (known != null && loadedPlaylists.contains(playlist.id) && !reload) return known
        val list = known ?: TrackList().also { playlistTracks[playlist.id] = it }
        loadedPlaylists += playlist.id
        val load = Any()
        playlistLoads[playlist.id] = load
        list.loading.value = true
        list.error.value = ""
        scope.launch {
            try {
                val tracks = api.playlistTracks(playlist.uid, playlist.kind).distinctBy { it.id }
                if (playlistLoads[playlist.id] !== load) return@launch
                list.tracks.value = tracks
                session.account?.uid?.let(::save)
            } catch (e: IOException) {
                if (playlistLoads[playlist.id] !== load) return@launch
                loadedPlaylists -= playlist.id // в следующий раз попробуем снова
                // без сети остаётся сохранённая копия, если она есть
                if (list.tracks.value.isEmpty()) list.error.value = "Не удалось загрузить плейлист: ${e.message}"
            } finally {
                if (playlistLoads[playlist.id] === load) list.loading.value = false
            }
        }
        return list
    }

    /** Лайк/снятие лайка. Интерфейс меняется сразу, при ошибке API — откат. */
    fun toggleLike(track: Track) {
        val uid = session.account?.uid ?: return
        val liked = track.id !in _likedIds.value
        apply(track, liked)
        onFeedback?.invoke(if (liked) "like" else "unlike", track)
        if (liked) onLiked?.invoke(track)
        scope.launch {
            try {
                api.setLiked(uid, track.fullId, liked)
                save(uid)
            } catch (e: IOException) {
                apply(track, !liked)
                notice.value = "Не удалось ${if (liked) "поставить" else "снять"} лайк: ${e.message}"
            }
        }
    }

    /** «Не рекомендовать»: трек пропадает из рекомендаций (и из «Мне нравится», если был там). */
    fun dislike(track: Track) {
        val uid = session.account?.uid ?: return
        if (track.id in _likedIds.value) apply(track, false)
        onFeedback?.invoke("dislike", track)
        scope.launch {
            try {
                api.setDisliked(uid, track.fullId)
            } catch (e: IOException) {
                notice.value = "Не удалось отметить «Не рекомендовать»: ${e.message}"
            }
        }
    }

    // --- меню трека: плейлисты и закрепление волны ---------------------------------

    /** Свои плейлисты: только в них можно добавлять треки. */
    fun ownPlaylists(all: List<Playlist>): List<Playlist> {
        val uid = session.account?.uid ?: return emptyList()
        return all.filter { it.uid == uid }
    }

    /** Добавить трек в начало своего плейлиста. */
    fun addToPlaylist(track: Track, playlist: Playlist) {
        scope.launch {
            try {
                insert(playlist, track, revision = null)
                messages.tryEmit("Добавлено в «${playlist.title}»")
            } catch (e: IOException) {
                messages.tryEmit("Не удалось добавить трек: ${e.message}")
            }
        }
    }

    /** Создать плейлист и, если передан [track], сразу положить его туда. */
    fun createPlaylist(title: String, track: Track?) {
        val uid = session.account?.uid ?: return
        val name = title.trim()
        if (name.isEmpty()) return
        scope.launch {
            val created = try {
                api.playlistCreate(uid, name)
            } catch (e: IOException) {
                messages.tryEmit("Не удалось создать плейлист: ${e.message}")
                return@launch
            }
            val playlist = created.toPlaylist().let { if (it.uid.isEmpty()) it.copy(uid = uid) else it }
            _playlists.update { listOf(playlist) + it.filterNot { old -> old.id == playlist.id } }
            var text = "Плейлист «${playlist.title.ifEmpty { name }}» создан"
            if (track != null) {
                text += try {
                    insert(playlist, track, created.revision)
                    " и трек добавлен"
                } catch (e: IOException) {
                    ", но трек не добавлен: ${e.message}"
                }
            }
            save(uid)
            messages.tryEmit(text)
        }
    }

    /** Вставка в начало; если ревизия устарела — перечитать её и повторить один раз. */
    private suspend fun insert(playlist: Playlist, track: Track, revision: Int?) {
        var current = revision ?: api.playlistRevision(playlist.uid, playlist.kind)
        val changed = try {
            api.playlistInsert(playlist.uid, playlist.kind, current, track)
        } catch (e: ApiException) {
            if (!e.staleRevision) throw e
            current = api.playlistRevision(playlist.uid, playlist.kind)
            api.playlistInsert(playlist.uid, playlist.kind, current, track)
        }
        _playlists.update { list ->
            list.map { if (it.id == playlist.id) it.copy(trackCount = changed.trackCount.takeIf { n -> n > 0 } ?: (it.trackCount + 1)) else it }
        }
        // если плейлист уже открыт — трек появляется в нём сразу
        playlistTracks[playlist.id]?.tracks?.update { tracks -> listOf(track) + tracks.filterNot { it.id == track.id } }
        session.account?.uid?.let(::save)
    }

    /** Закрепить или открепить волну по сиду. Состояние меняется сразу, при ошибке — откат. */
    fun toggleWavePin(seed: String) {
        val pin = seed !in _pins.value
        _pins.update { if (pin) it + seed else it - seed }
        scope.launch {
            try {
                api.setWavePinned(seed, pin)
                messages.tryEmit(if (pin) "Волна закреплена" else "Волна откреплена")
            } catch (e: IOException) {
                _pins.update { if (pin) it - seed else it + seed }
                messages.tryEmit("Не удалось ${if (pin) "закрепить" else "открепить"} волну: ${e.message}")
            }
        }
    }

    private fun apply(track: Track, liked: Boolean) {
        _likedIds.update { if (liked) it + track.id else it - track.id }
        _liked.update { list ->
            when {
                !liked -> list.filterNot { it.id == track.id }
                list.any { it.id == track.id } -> list
                else -> listOf(track) + list
            }
        }
    }

    private fun clear() {
        job?.cancel()
        playlistsJob?.cancel()
        _playlists.value = emptyList()
        playlistTracks.clear()
        loadedPlaylists.clear()
        playlistLoads.clear()
        _liked.value = emptyList()
        _likedIds.value = emptySet()
        _likedArtists.value = emptyList()
        _serverTopArtists.value = emptyList()
        _yearResults.value = null
        _historyTracks.value = emptyList()
        _pins.value = emptySet()
        _loading.value = false
        _error.value = ""
        notice.value = ""
    }

    private companion object {
        const val TAG = "YaMusic"
        const val CHUNK = 200
    }
}
