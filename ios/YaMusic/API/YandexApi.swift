import Foundation
import CommonCrypto

final class YandexApi {
    static let shared = YandexApi()

    private let baseUrl = "https://api.music.yandex.net"
    private let oauthUrl = "https://oauth.yandex.ru"
    private let userAgent = "Yandex-Music-API"
    private let clientHeader = "YandexMusicAndroid/24023621"
    private let clientId = "23cabbbdc6cd418abb4b39c32c41195d"
    private let clientSecret = "53bc75238f0c4d08a118e51fe9203300"

    private let signKey = "kzqU4XhfCaY6B6JTHODeq5"
    private let signClient = "YandexMusicDesktopAppWindows/5.95.0"
    private let lyricsSignKey = "p93jhgh689SBReK6ghtw62"
    private let codecs = ["flac-mp4", "aac-mp4", "he-aac-mp4", "aac", "mp3"]
    private let transport = "raw"

    private let session: URLSession
    var token: String? {
        get { UserDefaults.standard.string(forKey: "ym_oauth_token") }
        set {
            if let v = newValue {
                UserDefaults.standard.set(v, forKey: "ym_oauth_token")
            } else {
                UserDefaults.standard.removeObject(forKey: "ym_oauth_token")
            }
        }
    }

    private init() {
        let cfg = URLSessionConfiguration.default
        cfg.timeoutIntervalForRequest = 20
        cfg.timeoutIntervalForResource = 30
        self.session = URLSession(configuration: cfg)
    }

    // MARK: - Auth (OAuth Device Flow)

    func requestDeviceCode(completion: @escaping (Result<DeviceCode, Error>) -> Void) {
        let deviceId = UUID().uuidString.replacingOccurrences(of: "-", with: "").prefix(10)
        let params = [
            "client_id": clientId,
            "device_id": String(deviceId),
            "device_name": "iPhone YaMusic"
        ]
        postForm(url: "\(oauthUrl)/device/code", params: params) { result in
            switch result {
            case .success(let data):
                do {
                    let code = try JSONDecoder().decode(DeviceCode.self, from: data)
                    completion(.success(code))
                } catch {
                    completion(.failure(error))
                }
            case .failure(let err):
                completion(.failure(err))
            }
        }
    }

    func pollDeviceToken(deviceCode: String, completion: @escaping (Result<String?, Error>) -> Void) {
        let params = [
            "grant_type": "device_code",
            "code": deviceCode,
            "client_id": clientId,
            "client_secret": clientSecret
        ]
        postForm(url: "\(oauthUrl)/token", params: params) { result in
            switch result {
            case .success(let data):
                if let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] {
                    if let token = obj["access_token"] as? String {
                        completion(.success(token))
                        return
                    }
                    if let err = obj["error"] as? String, err == "authorization_pending" {
                        completion(.success(nil))
                        return
                    }
                    let desc = (obj["error_description"] as? String) ?? (obj["error"] as? String) ?? "Ошибка авторизации"
                    completion(.failure(NSError(domain: "YandexApi", code: 400, userInfo: [NSLocalizedDescriptionKey: desc])))
                } else {
                    completion(.success(nil))
                }
            case .failure(let err):
                completion(.failure(err))
            }
        }
    }

    // MARK: - Account & Library

    func accountStatus(completion: @escaping (Result<Account, Error>) -> Void) {
        requestJson(path: "/account/status") { result in
            switch result {
            case .success(let dict):
                guard let acc = dict["account"] as? [String: Any] else {
                    completion(.failure(self.apiError("Неверный ответ аккаунта")))
                    return
                }
                let uid = self.strId(acc["uid"])
                let login = (acc["login"] as? String) ?? ""
                let display = (acc["displayName"] as? String) ?? (acc["fullName"] as? String) ?? login
                let plusDict = dict["plus"] as? [String: Any]
                let hasPlus = (plusDict?["hasPlus"] as? Bool) ?? false
                completion(.success(Account(uid: uid, login: login, displayName: display.isEmpty ? "Пользователь" : display, plus: hasPlus)))
            case .failure(let err):
                completion(.failure(err))
            }
        }
    }

    func likedTrackIds(uid: String, completion: @escaping (Result<[String], Error>) -> Void) {
        requestJson(path: "/users/\(uid)/likes/tracks") { result in
            switch result {
            case .success(let dict):
                let lib = dict["library"] as? [String: Any]
                let rawTracks = (lib?["tracks"] as? [[String: Any]]) ?? []
                let ids = rawTracks.compactMap { item -> String? in
                    let id = self.strId(item["id"])
                    guard !id.isEmpty else { return nil }
                    let albumId = self.strId(item["albumId"])
                    return albumId.isEmpty ? id : "\(id):\(albumId)"
                }
                completion(.success(ids))
            case .failure(let err):
                completion(.failure(err))
            }
        }
    }

    func tracks(ids: [String], completion: @escaping (Result<[Track], Error>) -> Void) {
        guard !ids.isEmpty else { completion(.success([])); return }
        let chunk = Array(ids.prefix(200))
        let form = ["track-ids": chunk.joined(separator: ","), "with-positions": "True"]
        requestJsonArray(path: "/tracks", form: form) { result in
            switch result {
            case .success(let arr):
                completion(.success(arr.compactMap { self.parseTrack($0) }))
            case .failure(let err):
                completion(.failure(err))
            }
        }
    }

    func setLiked(uid: String, fullId: String, liked: Bool, completion: ((Error?) -> Void)? = nil) {
        let action = liked ? "add-multiple" : "remove"
        requestJsonAny(path: "/users/\(uid)/likes/tracks/\(action)", form: ["track-ids": fullId]) { res in
            switch res {
            case .success: completion?(nil)
            case .failure(let e): completion?(e)
            }
        }
    }

    func playlists(uid: String, completion: @escaping (Result<[Playlist], Error>) -> Void) {
        requestJsonArray(path: "/users/\(uid)/playlists/list") { result in
            switch result {
            case .success(let arr):
                let list = arr.compactMap { item -> Playlist? in
                    let kind = self.strId(item["kind"])
                    let pUid = self.strId(item["uid"])
                    let title = (item["title"] as? String) ?? "Плейлист"
                    let count = (item["trackCount"] as? Int) ?? 0
                    let cover = (item["cover"] as? [String: Any])?["uri"] as? String ?? (item["ogImage"] as? String ?? "")
                    guard !kind.isEmpty else { return nil }
                    return Playlist(uid: pUid.isEmpty ? uid : pUid, kind: kind, title: title, trackCount: count, coverUri: cover)
                }
                completion(.success(list))
            case .failure(let err):
                completion(.failure(err))
            }
        }
    }

    func playlistTracks(uid: String, kind: String, completion: @escaping (Result<[Track], Error>) -> Void) {
        requestJson(path: "/users/\(uid)/playlists/\(kind)") { result in
            switch result {
            case .success(let dict):
                let items = (dict["tracks"] as? [[String: Any]]) ?? []
                let tracks = items.compactMap { item -> Track? in
                    if let t = item["track"] as? [String: Any] {
                        return self.parseTrack(t)
                    }
                    return nil
                }
                if !tracks.isEmpty || items.isEmpty {
                    completion(.success(tracks))
                } else {
                    let missingIds = items.compactMap { self.strId($0["id"]) }.filter { !$0.isEmpty }
                    self.tracks(ids: missingIds, completion: completion)
                }
            case .failure(let err):
                completion(.failure(err))
            }
        }
    }

    func search(query: String, completion: @escaping (Result<[Track], Error>) -> Void) {
        let q = ["text": query, "type": "track", "page": "0", "nocorrect": "false"]
        requestJson(path: "/search", query: q) { result in
            switch result {
            case .success(let dict):
                let tracksBlock = dict["tracks"] as? [String: Any]
                let results = (tracksBlock?["results"] as? [[String: Any]]) ?? []
                completion(.success(results.compactMap { self.parseTrack($0) }))
            case .failure(let err):
                completion(.failure(err))
            }
        }
    }

    // MARK: - Wave (Моя волна)

    func rotorSessionNew(seeds: [String] = ["user:onyourwave"], queue: [String] = [], completion: @escaping (Result<RotorBatch, Error>) -> Void) {
        var body: [String: Any] = [
            "seeds": seeds,
            "includeTracksInResponse": true
        ]
        if !queue.isEmpty { body["queue"] = queue }
        requestJson(path: "/rotor/session/new", jsonBody: body) { result in
            switch result {
            case .success(let dict):
                completion(.success(self.parseRotor(dict)))
            case .failure(let err):
                completion(.failure(err))
            }
        }
    }

    func rotorSessionTracks(sessionId: String, queue: [String], completion: @escaping (Result<RotorBatch, Error>) -> Void) {
        let body: [String: Any] = ["queue": queue]
        requestJson(path: "/rotor/session/\(sessionId)/tracks", jsonBody: body) { result in
            switch result {
            case .success(let dict):
                completion(.success(self.parseRotor(dict)))
            case .failure(let err):
                completion(.failure(err))
            }
        }
    }

    func rotorFeedback(sessionId: String, type: String, batchId: String, trackId: String? = nil, playedSeconds: Double? = nil) {
        var event: [String: Any] = [
            "type": type,
            "timestamp": isoTimestamp()
        ]
        if let tid = trackId { event["trackId"] = tid }
        if let sec = playedSeconds { event["totalPlayedSeconds"] = sec }
        let body: [String: Any] = [
            "event": event,
            "batchId": batchId
        ]
        requestJsonAny(path: "/rotor/session/\(sessionId)/feedback", jsonBody: body) { _ in }
    }

    // MARK: - Stream & Lyrics

    func streamInfo(trackId: String, quality: String = "lossless", completion: @escaping (Result<StreamInfo, Error>) -> Void) {
        let ts = String(Int(Date().timeIntervalSince1970))
        let message = ts + trackId + quality + codecs.joined() + transport
        let rawSign = hmacSha256Base64(key: signKey, message: message)
        let sign = rawSign.isEmpty ? "" : String(rawSign.dropLast())

        let query = [
            "ts": ts,
            "trackId": trackId,
            "quality": quality,
            "codecs": codecs.joined(separator: ","),
            "transports": transport,
            "sign": sign
        ]
        requestJson(path: "/get-file-info", query: query, client: signClient) { result in
            switch result {
            case .success(let dict):
                let dl = (dict["downloadInfo"] as? [String: Any]) ?? [:]
                let urls = (dl["urls"] as? [String]) ?? []
                let single = (dl["url"] as? String) ?? ""
                let chosen = urls.first ?? single
                guard !chosen.isEmpty, let url = URL(string: chosen) else {
                    completion(.failure(self.apiError("Яндекс не дал ссылку на трек")))
                    return
                }
                let codec = (dl["codec"] as? String) ?? ""
                let bitrate = (dl["bitrate"] as? Int) ?? 0
                completion(.success(StreamInfo(url: url, codec: codec, bitrate: bitrate)))
            case .failure(let err):
                completion(.failure(err))
            }
        }
    }

    func fetchLyrics(track: Track, completion: @escaping ([LyricLine]) -> Void) {
        let ts = String(Int(Date().timeIntervalSince1970))
        let sign = hmacSha256Base64(key: lyricsSignKey, message: track.id + ts)
        let query = ["format": "LRC", "timeStamp": ts, "sign": sign]

        requestJson(path: "/tracks/\(track.id)/lyrics", query: query) { result in
            if case .success(let dict) = result,
               let urlStr = dict["downloadUrl"] as? String,
               let url = URL(string: urlStr) {
                self.session.dataTask(with: url) { data, _, _ in
                    if let data = data, let text = String(data: data, encoding: .utf8) {
                        let parsed = self.parseLrc(text)
                        if !parsed.isEmpty {
                            DispatchQueue.main.async { completion(parsed) }
                            return
                        }
                    }
                    self.fetchLrclib(track: track, completion: completion)
                }.resume()
            } else {
                self.fetchLrclib(track: track, completion: completion)
            }
        }
    }

    private func fetchLrclib(track: Track, completion: @escaping ([LyricLine]) -> Void) {
        var comps = URLComponents(string: "https://lrclib.net/api/get")!
        comps.queryItems = [
            URLQueryItem(name: "track_name", value: track.title),
            URLQueryItem(name: "artist_name", value: track.artists),
            URLQueryItem(name: "duration", value: String(track.durationMs / 1000))
        ]
        guard let url = comps.url else {
            DispatchQueue.main.async { completion([]) }
            return
        }
        session.dataTask(with: url) { data, _, _ in
            guard let data = data,
                  let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
                DispatchQueue.main.async { completion([]) }
                return
            }
            if let synced = obj["syncedLyrics"] as? String, !synced.isEmpty {
                let parsed = self.parseLrc(synced)
                DispatchQueue.main.async { completion(parsed) }
            } else if let plain = obj["plainLyrics"] as? String, !plain.isEmpty {
                let lines = plain.components(separatedBy: .newlines)
                    .map { $0.trimmingCharacters(in: .whitespaces) }
                    .filter { !$0.isEmpty }
                    .map { LyricLine(start: 0, text: $0, isGap: false) }
                DispatchQueue.main.async { completion(lines) }
            } else {
                DispatchQueue.main.async { completion([]) }
            }
        }.resume()
    }

    func playAudio(uid: String, track: Track, playedSeconds: Double, endSeconds: Double) {
        let now = isoTimestamp()
        var form: [String: String] = [
            "track-id": track.id,
            "from-cache": "False",
            "from": "ios-md3",
            "play-id": UUID().uuidString,
            "uid": uid,
            "timestamp": now,
            "track-length-seconds": String(track.durationMs / 1000),
            "total-played-seconds": String(format: "%.1f", playedSeconds),
            "end-position-seconds": String(format: "%.1f", endSeconds),
            "client-now": now
        ]
        if !track.albumId.isEmpty { form["album-id"] = track.albumId }
        requestJsonAny(path: "/play-audio", form: form) { _ in }
    }

    // MARK: - Helpers

    private func parseTrack(_ dict: [String: Any]) -> Track? {
        let id = strId(dict["id"])
        guard !id.isEmpty else { return nil }
        let title = (dict["title"] as? String) ?? "Без названия"
        let version = (dict["version"] as? String) ?? ""
        let fullTitle = version.isEmpty ? title : "\(title) (\(version))"
        let durationMs = (dict["durationMs"] as? Int64) ?? Int64((dict["durationMs"] as? Int) ?? 0)
        let available = (dict["available"] as? Bool) ?? true

        var albumId = ""
        var coverUri = (dict["coverUri"] as? String) ?? ""
        if let albums = dict["albums"] as? [[String: Any]], let first = albums.first {
            albumId = strId(first["id"])
            if coverUri.isEmpty {
                coverUri = (first["coverUri"] as? String) ?? ""
            }
        }
        if coverUri.isEmpty {
            coverUri = (dict["ogImage"] as? String) ?? ""
        }

        let rawArtists = (dict["artists"] as? [[String: Any]]) ?? []
        let refs = rawArtists.compactMap { art -> ArtistRef? in
            let aid = strId(art["id"])
            let name = (art["name"] as? String) ?? ""
            return name.isEmpty ? nil : ArtistRef(id: aid, name: name)
        }
        let artistsText = refs.map { $0.name }.joined(separator: ", ")

        return Track(
            id: id,
            albumId: albumId,
            title: fullTitle,
            artists: artistsText.isEmpty ? "Неизвестный исполнитель" : artistsText,
            artistRefs: refs,
            durationMs: durationMs,
            coverUri: coverUri,
            available: available
        )
    }

    private func parseRotor(_ dict: [String: Any]) -> RotorBatch {
        let sessionId = (dict["radioSessionId"] as? String) ?? ""
        let batchId = (dict["batchId"] as? String) ?? ""
        let sequence = (dict["sequence"] as? [[String: Any]]) ?? []
        let tracks = sequence.compactMap { item -> Track? in
            if let t = item["track"] as? [String: Any] {
                return parseTrack(t)
            }
            return nil
        }
        return RotorBatch(sessionId: sessionId, batchId: batchId, tracks: tracks)
    }

    private func parseLrc(_ text: String) -> [LyricLine] {
        var result: [LyricLine] = []
        let pattern = #"\[(\d+):(\d+(?:\.\d+)?)\](.*)"#
        let regex = try? NSRegularExpression(pattern: pattern)
        for rawLine in text.components(separatedBy: .newlines) {
            let line = rawLine.trimmingCharacters(in: .whitespacesAndNewlines)
            guard let regex = regex,
                  let match = regex.firstMatch(in: line, range: NSRange(line.startIndex..., in: line)),
                  let rMin = Range(match.range(at: 1), in: line),
                  let rSec = Range(match.range(at: 2), in: line),
                  let rTxt = Range(match.range(at: 3), in: line) else { continue }
            let min = Double(line[rMin]) ?? 0
            let sec = Double(line[rSec]) ?? 0
            let start = min * 60 + sec
            let body = String(line[rTxt]).trimmingCharacters(in: .whitespaces)
            result.append(LyricLine(start: start, text: body, isGap: body.isEmpty))
        }
        return result.sorted { $0.start < $1.start }
    }

    private func hmacSha256Base64(key: String, message: String) -> String {
        guard let keyData = key.data(using: .utf8),
              let msgData = message.data(using: .utf8) else { return "" }
        var mac = [UInt8](repeating: 0, count: Int(CC_SHA256_DIGEST_LENGTH))
        keyData.withUnsafeBytes { keyBytes in
            msgData.withUnsafeBytes { msgBytes in
                CCHmac(CCHmacAlgorithm(kCCHmacAlgSHA256), keyBytes.baseAddress, keyData.count, msgBytes.baseAddress, msgData.count, &mac)
            }
        }
        return Data(mac).base64EncodedString()
    }

    private func requestJson(
        path: String,
        query: [String: String] = [:],
        form: [String: String]? = nil,
        jsonBody: [String: Any]? = nil,
        client: String? = nil,
        completion: @escaping (Result<[String: Any], Error>) -> Void
    ) {
        requestJsonAny(path: path, query: query, form: form, jsonBody: jsonBody, client: client) { res in
            switch res {
            case .success(let any):
                if let dict = any as? [String: Any] {
                    completion(.success(dict))
                } else {
                    completion(.failure(self.apiError("Ожидался JSON-объект")))
                }
            case .failure(let err):
                completion(.failure(err))
            }
        }
    }

    private func requestJsonArray(
        path: String,
        query: [String: String] = [:],
        form: [String: String]? = nil,
        completion: @escaping (Result<[[String: Any]], Error>) -> Void
    ) {
        requestJsonAny(path: path, query: query, form: form) { res in
            switch res {
            case .success(let any):
                if let arr = any as? [[String: Any]] {
                    completion(.success(arr))
                } else {
                    completion(.failure(self.apiError("Ожидался JSON-массив")))
                }
            case .failure(let err):
                completion(.failure(err))
            }
        }
    }

    private func requestJsonAny(
        path: String,
        query: [String: String] = [:],
        form: [String: String]? = nil,
        jsonBody: [String: Any]? = nil,
        client: String? = nil,
        completion: @escaping (Result<Any, Error>) -> Void
    ) {
        var comps = URLComponents(string: baseUrl + path)!
        if !query.isEmpty {
            let allowed = CharacterSet.alphanumerics.union(CharacterSet(charactersIn: "-._~"))
            comps.percentEncodedQuery = query.map { key, value in
                let k = key.addingPercentEncoding(withAllowedCharacters: allowed) ?? key
                let v = value.addingPercentEncoding(withAllowedCharacters: allowed) ?? value
                return "\(k)=\(v)"
            }.joined(separator: "&")
        }
        var req = URLRequest(url: comps.url!)
        req.setValue(userAgent, forHTTPHeaderField: "User-Agent")
        req.setValue(client ?? clientHeader, forHTTPHeaderField: "X-Yandex-Music-Client")
        req.setValue("ru", forHTTPHeaderField: "Accept-Language")
        if let t = token, !t.isEmpty {
            req.setValue("OAuth \(t)", forHTTPHeaderField: "Authorization")
        }
        if let form = form {
            req.httpMethod = "POST"
            req.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
            req.httpBody = formEncode(form)
        } else if let jsonBody = jsonBody {
            req.httpMethod = "POST"
            req.setValue("application/json", forHTTPHeaderField: "Content-Type")
            req.httpBody = try? JSONSerialization.data(withJSONObject: jsonBody)
        }

        session.dataTask(with: req) { data, response, error in
            if let error = error {
                DispatchQueue.main.async { completion(.failure(error)) }
                return
            }
            let status = (response as? HTTPURLResponse)?.statusCode ?? 0
            guard let data = data,
                  let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
                DispatchQueue.main.async { completion(.failure(self.apiError("HTTP \(status)"))) }
                return
            }
            if (200...299).contains(status), let res = root["result"] {
                DispatchQueue.main.async { completion(.success(res)) }
            } else {
                let errObj = root["error"] as? [String: Any]
                let msg = (errObj?["message"] as? String) ?? (errObj?["name"] as? String) ?? "HTTP \(status)"
                DispatchQueue.main.async { completion(.failure(self.apiError(msg, code: status))) }
            }
        }.resume()
    }

    private func postForm(url: String, params: [String: String], completion: @escaping (Result<Data, Error>) -> Void) {
        var req = URLRequest(url: URL(string: url)!)
        req.httpMethod = "POST"
        req.setValue(userAgent, forHTTPHeaderField: "User-Agent")
        req.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
        req.httpBody = formEncode(params)
        session.dataTask(with: req) { data, _, error in
            DispatchQueue.main.async {
                if let error = error { completion(.failure(error)) }
                else if let data = data { completion(.success(data)) }
                else { completion(.failure(self.apiError("Пустой ответ"))) }
            }
        }.resume()
    }

    private func formEncode(_ params: [String: String]) -> Data? {
        let allowed = CharacterSet.alphanumerics.union(CharacterSet(charactersIn: "-._~"))
        let body = params.map { key, value in
            let k = key.addingPercentEncoding(withAllowedCharacters: allowed) ?? key
            let v = value.addingPercentEncoding(withAllowedCharacters: allowed) ?? value
            return "\(k)=\(v)"
        }.joined(separator: "&")
        return body.data(using: .utf8)
    }

    private func strId(_ val: Any?) -> String {
        if let s = val as? String { return s }
        if let i = val as? Int { return String(i) }
        if let n = val as? NSNumber { return n.stringValue }
        return ""
    }

    private func isoTimestamp() -> String {
        let fmt = DateFormatter()
        fmt.locale = Locale(identifier: "en_US_POSIX")
        fmt.timeZone = TimeZone(secondsFromGMT: 0)
        fmt.dateFormat = "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'"
        return fmt.string(from: Date())
    }

    private func apiError(_ msg: String, code: Int = 0) -> NSError {
        NSError(domain: "YandexApi", code: code, userInfo: [NSLocalizedDescriptionKey: msg])
    }
}
