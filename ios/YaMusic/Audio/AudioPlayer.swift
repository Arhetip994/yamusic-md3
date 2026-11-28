import Foundation
import AVFoundation
import MediaPlayer
import UIKit

extension Notification.Name {
    static let playerStateChanged = Notification.Name("ymPlayerStateChanged")
    static let libraryDidChange = Notification.Name("ymLibraryDidChange")
    static let statsDidChange = Notification.Name("ymStatsDidChange")
}

final class AudioPlayer {
    static let shared = AudioPlayer()

    private let player = AVPlayer()
    private var timeObserver: Any?

    private(set) var queue: [Track] = []
    private(set) var currentIndex: Int = -1
    private(set) var isPlaying: Bool = false
    private(set) var isWaveMode: Bool = false
    private(set) var currentPosition: Double = 0
    private(set) var currentDuration: Double = 0
    private(set) var lastError: String?

    var currentTrack: Track? {
        guard currentIndex >= 0 && currentIndex < queue.count else { return nil }
        return queue[currentIndex]
    }

    var account: Account?
    var likedTracks: [Track] = []
    var likedIds: Set<String> = []
    var playlists: [Playlist] = []
    private(set) var stats: [String: ArtistListeningStat] = [:]

    private var waveSessionId: String = ""
    private var waveBatchId: String = ""
    private var trackPlayStart: Date?
    private var accumulatedPlayed: Double = 0

    var quality: String {
        get { UserDefaults.standard.string(forKey: "ym_quality") ?? "lossless" }
        set { UserDefaults.standard.set(newValue, forKey: "ym_quality") }
    }

    private init() {
        setupAudioSession()
        setupRemoteCommands()
        loadStats()

        let interval = CMTime(seconds: 0.25, preferredTimescale: CMTimeScale(NSEC_PER_SEC))
        timeObserver = player.addPeriodicTimeObserver(forInterval: interval, queue: .main) { [weak self] time in
            guard let self = self else { return }
            self.currentPosition = time.seconds.isFinite ? time.seconds : 0
            if let dur = self.player.currentItem?.duration.seconds, dur.isFinite, dur > 0 {
                self.currentDuration = dur
            } else if let t = self.currentTrack {
                self.currentDuration = Double(t.durationMs) / 1000.0
            }
            self.updateNowPlayingElapsed()
            NotificationCenter.default.post(name: .playerStateChanged, object: nil)
        }

        NotificationCenter.default.addObserver(
            self,
            selector: #selector(playerDidFinish),
            name: .AVPlayerItemDidPlayToEndTime,
            object: nil
        )
    }

    private func setupAudioSession() {
        let session = AVAudioSession.sharedInstance()
        try? session.setCategory(.playback, mode: .default)
        try? session.setActive(true)
    }

    private func setupRemoteCommands() {
        let center = MPRemoteCommandCenter.shared()
        center.playCommand.addTarget { [weak self] _ in
            self?.resume()
            return .success
        }
        center.pauseCommand.addTarget { [weak self] _ in
            self?.pause()
            return .success
        }
        center.nextTrackCommand.addTarget { [weak self] _ in
            self?.next()
            return .success
        }
        center.previousTrackCommand.addTarget { [weak self] _ in
            self?.previous()
            return .success
        }
        center.changePlaybackPositionCommand.addTarget { [weak self] event in
            if let e = event as? MPChangePlaybackPositionCommandEvent {
                self?.seek(to: e.positionTime)
                return .success
            }
            return .commandFailed
        }
    }

    // MARK: - Library

    func refreshLibrary() {
        YandexApi.shared.accountStatus { [weak self] res in
            guard let self = self else { return }
            if case .success(let acc) = res {
                self.account = acc
                YandexApi.shared.playlists(uid: acc.uid) { pRes in
                    if case .success(let list) = pRes {
                        self.playlists = list
                        NotificationCenter.default.post(name: .libraryDidChange, object: nil)
                    }
                }
                YandexApi.shared.likedTrackIds(uid: acc.uid) { lRes in
                    if case .success(let ids) = lRes {
                        self.likedIds = Set(ids.map { String($0.split(separator: ":").first ?? "") })
                        YandexApi.shared.tracks(ids: Array(ids.prefix(200))) { tRes in
                            if case .success(let tracks) = tRes {
                                self.likedTracks = tracks
                                NotificationCenter.default.post(name: .libraryDidChange, object: nil)
                            }
                        }
                    }
                }
            }
        }
    }

    func toggleLike(_ track: Track) {
        guard let uid = account?.uid else { return }
        let currentlyLiked = likedIds.contains(track.id)
        if currentlyLiked {
            likedIds.remove(track.id)
            likedTracks.removeAll { $0.id == track.id }
        } else {
            likedIds.insert(track.id)
            likedTracks.insert(track, at: 0)
        }
        NotificationCenter.default.post(name: .libraryDidChange, object: nil)
        NotificationCenter.default.post(name: .playerStateChanged, object: nil)
        YandexApi.shared.setLiked(uid: uid, fullId: track.fullId, liked: !currentlyLiked)
    }

    // MARK: - Playback

    func startWave() {
        isWaveMode = true
        YandexApi.shared.rotorSessionNew { [weak self] res in
            guard let self = self else { return }
            if case .success(let batch) = res, !batch.tracks.isEmpty {
                self.waveSessionId = batch.sessionId
                self.waveBatchId = batch.batchId
                self.playQueue(batch.tracks, startAt: 0, wave: true)
            }
        }
    }

    func playQueue(_ tracks: [Track], startAt index: Int, wave: Bool = false) {
        guard index >= 0 && index < tracks.count else { return }
        finishCurrentTrackStat()
        self.queue = tracks
        self.currentIndex = index
        self.isWaveMode = wave
        playCurrentItem()
    }

    private func playCurrentItem() {
        guard let track = currentTrack else { return }
        lastError = nil
        currentPosition = 0
        currentDuration = Double(track.durationMs) / 1000.0
        accumulatedPlayed = 0
        trackPlayStart = Date()

        ImageLoader.shared.load(track.coverUrl(size: 400)) { img in
            ThemeManager.shared.updateFromCover(img)
            self.updateNowPlayingInfo(cover: img)
        }
        updateNowPlayingInfo(cover: nil)
        NotificationCenter.default.post(name: .playerStateChanged, object: nil)

        loadStream(track: track, requestedQuality: quality, allowFallback: true)

        if isWaveMode && currentIndex >= queue.count - 2 && !waveSessionId.isEmpty {
            let recent = queue.suffix(5).map { $0.fullId }
            YandexApi.shared.rotorSessionTracks(sessionId: waveSessionId, queue: recent) { [weak self] res in
                if case .success(let batch) = res {
                    self?.waveBatchId = batch.batchId
                    self?.queue.append(contentsOf: batch.tracks)
                }
            }
        }
    }

    private func loadStream(track: Track, requestedQuality: String, allowFallback: Bool) {
        YandexApi.shared.streamInfo(trackId: track.id, quality: requestedQuality) { [weak self] res in
            guard let self = self, self.currentTrack?.id == track.id else { return }
            switch res {
            case .success(let info):
                let item = AVPlayerItem(url: info.url)
                self.player.replaceCurrentItem(with: item)
                self.player.play()
                self.isPlaying = true
                self.lastError = nil
                self.trackPlayStart = Date()
                if self.isWaveMode, !self.waveSessionId.isEmpty {
                    YandexApi.shared.rotorFeedback(sessionId: self.waveSessionId, type: "trackStarted", batchId: self.waveBatchId, trackId: track.fullId)
                }
                NotificationCenter.default.post(name: .playerStateChanged, object: nil)
            case .failure(let err):
                if allowFallback && requestedQuality != "high" {
                    self.loadStream(track: track, requestedQuality: "high", allowFallback: false)
                } else {
                    self.isPlaying = false
                    self.lastError = err.localizedDescription
                    NotificationCenter.default.post(name: .playerStateChanged, object: nil)
                }
            }
        }
    }

    func togglePlayPause() {
        if isPlaying { pause() } else { resume() }
    }

    func pause() {
        if let start = trackPlayStart {
            accumulatedPlayed += Date().timeIntervalSince(start)
            trackPlayStart = nil
        }
        player.pause()
        isPlaying = false
        updateNowPlayingElapsed()
        NotificationCenter.default.post(name: .playerStateChanged, object: nil)
    }

    func resume() {
        if currentTrack == nil {
            startWave()
            return
        }
        trackPlayStart = Date()
        player.play()
        isPlaying = true
        updateNowPlayingElapsed()
        NotificationCenter.default.post(name: .playerStateChanged, object: nil)
    }

    func next() {
        finishCurrentTrackStat()
        if currentIndex + 1 < queue.count {
            currentIndex += 1
            playCurrentItem()
        } else if isWaveMode {
            startWave()
        }
    }

    func previous() {
        if currentPosition > 3.0 {
            seek(to: 0)
            return
        }
        finishCurrentTrackStat()
        if currentIndex > 0 {
            currentIndex -= 1
            playCurrentItem()
        } else {
            seek(to: 0)
        }
    }

    func seek(to seconds: Double) {
        let cm = CMTime(seconds: max(0, seconds), preferredTimescale: CMTimeScale(NSEC_PER_SEC))
        player.seek(to: cm)
        currentPosition = seconds
        updateNowPlayingElapsed()
        NotificationCenter.default.post(name: .playerStateChanged, object: nil)
    }

    @objc private func playerDidFinish() {
        next()
    }

    // MARK: - Listening Stats

    private func finishCurrentTrackStat() {
        guard let track = currentTrack else { return }
        var total = accumulatedPlayed
        if let start = trackPlayStart {
            total += Date().timeIntervalSince(start)
        }
        trackPlayStart = nil
        accumulatedPlayed = 0
        guard total >= 3.0 else { return }

        if let uid = account?.uid {
            YandexApi.shared.playAudio(uid: uid, track: track, playedSeconds: total, endSeconds: currentPosition)
        }

        if !track.artistRefs.isEmpty {
            for ref in track.artistRefs {
                var stat = stats[ref.id] ?? ArtistListeningStat(id: ref.id, name: ref.name, coverUri: track.coverUri, playedSeconds: 0, playCount: 0)
                stat.playedSeconds += total
                stat.playCount += 1
                if stat.coverUri.isEmpty { stat.coverUri = track.coverUri }
                stats[ref.id] = stat
            }
        } else {
            var stat = stats[track.artists] ?? ArtistListeningStat(id: track.artists, name: track.artists, coverUri: track.coverUri, playedSeconds: 0, playCount: 0)
            stat.playedSeconds += total
            stat.playCount += 1
            stats[track.artists] = stat
        }
        saveStats()
        NotificationCenter.default.post(name: .statsDidChange, object: nil)
    }

    private func statsFileUrl() -> URL {
        let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask).first!
        return docs.appendingPathComponent("listening_stats.json")
    }

    private func loadStats() {
        guard let data = try? Data(contentsOf: statsFileUrl()),
              let decoded = try? JSONDecoder().decode([String: ArtistListeningStat].self, from: data) else { return }
        stats = decoded
    }

    private func saveStats() {
        if let data = try? JSONEncoder().encode(stats) {
            try? data.write(to: statsFileUrl())
        }
    }

    // MARK: - Lock Screen / Control Center

    private func updateNowPlayingInfo(cover: UIImage?) {
        guard let track = currentTrack else { return }
        var info: [String: Any] = [
            MPMediaItemPropertyTitle: track.title,
            MPMediaItemPropertyArtist: track.artists,
            MPMediaItemPropertyPlaybackDuration: currentDuration,
            MPNowPlayingInfoPropertyElapsedPlaybackTime: currentPosition,
            MPNowPlayingInfoPropertyPlaybackRate: isPlaying ? 1.0 : 0.0
        ]
        if let cover = cover {
            info[MPMediaItemPropertyArtwork] = MPMediaItemArtwork(boundsSize: cover.size) { _ in cover }
        }
        MPNowPlayingInfoCenter.default().nowPlayingInfo = info
    }

    private func updateNowPlayingElapsed() {
        guard var info = MPNowPlayingInfoCenter.default().nowPlayingInfo else { return }
        info[MPNowPlayingInfoPropertyElapsedPlaybackTime] = currentPosition
        info[MPNowPlayingInfoPropertyPlaybackRate] = isPlaying ? 1.0 : 0.0
        MPNowPlayingInfoCenter.default().nowPlayingInfo = info
    }
}
