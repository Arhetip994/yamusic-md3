import QtQuick
import Md3
import YaMusic.Core
import ".."

TrackListPage {
    id: page

    property string artistId
    readonly property QtObject artist: Catalog.artist(artistId)
    readonly property var info: artist ? artist.info : ({})

    Component.onCompleted: Catalog.loadArtistAllTracks(artistId)
    onArtistIdChanged: Catalog.loadArtistAllTracks(artistId)

    title: info.name ?? ""
    overline: "ВСЕ ПЕСНИ"
    heroImage: info.cover ?? ""
    heroIcon: "music_note"
    heroShape: "cookie9"
    subtitle: {
        if (!artist || artist.allTracksLoading)
            return "Загружаем дискографию…"
        const n = artist.allTracks.count
        return n + " " + plural(n)
    }
    model: artist ? artist.allTracks : null
    emptyIcon: "music_note"
    emptyTitle: artist && artist.allTracksError !== "" ? "Не удалось загрузить треки" : "У исполнителя нет треков"
    emptyText: artist ? artist.allTracksError : ""

    function plural(n) {
        const m10 = n % 10, m100 = n % 100
        if (m10 === 1 && m100 !== 11) return "трек"
        if (m10 >= 2 && m10 <= 4 && (m100 < 12 || m100 > 14)) return "трека"
        return "треков"
    }
}
