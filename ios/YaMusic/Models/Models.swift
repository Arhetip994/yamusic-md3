import Foundation

struct ArtistRef: Codable, Equatable {
    let id: String
    let name: String
}

struct Track: Codable, Equatable {
    let id: String
    let albumId: String
    let title: String
    let artists: String
    let artistRefs: [ArtistRef]
    let durationMs: Int64
    let coverUri: String
    let available: Bool

    var fullId: String {
        albumId.isEmpty ? id : "\(id):\(albumId)"
    }

    func coverUrl(size: Int = 400) -> URL? {
        guard !coverUri.isEmpty else { return nil }
        let path = coverUri.replacingOccurrences(of: "%%", with: "\(size)x\(size)")
        let full = path.hasPrefix("http") ? path : "https://\(path)"
        return URL(string: full)
    }
}

struct Playlist: Codable, Equatable {
    let uid: String
    let kind: String
    let title: String
    let trackCount: Int
    let coverUri: String

    var id: String { "\(uid):\(kind)" }

    func coverUrl(size: Int = 300) -> URL? {
        guard !coverUri.isEmpty else { return nil }
        let path = coverUri.replacingOccurrences(of: "%%", with: "\(size)x\(size)")
        let full = path.hasPrefix("http") ? path : "https://\(path)"
        return URL(string: full)
    }
}

struct Account: Codable {
    let uid: String
    let login: String
    let displayName: String
    let plus: Bool
}

struct DeviceCode: Decodable {
    let device_code: String
    let user_code: String
    let verification_url: String
    let interval: Int
}

struct StreamInfo {
    let url: URL
    let codec: String
    let bitrate: Int
}

struct RotorBatch {
    let sessionId: String
    let batchId: String
    let tracks: [Track]
}

struct LyricLine: Equatable {
    let start: Double
    let text: String
    let isGap: Bool
}

struct ArtistListeningStat: Codable {
    let id: String
    let name: String
    var coverUri: String
    var playedSeconds: Double
    var playCount: Int
}
