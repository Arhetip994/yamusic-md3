import QtQuick
import QtQuick.Layouts
import Md3
import YaMusic.Core

// Строка трека: номер · обложка · название/исполнители · альбом · лайк · длительность.
Item {
    id: root

    property int number: 0
    property string trackId
    property string title
    property string version
    property string artists
    property var artistRefs: []        // [{ id, name }] — для перехода к исполнителю
    property string albumId
    property string album
    property string cover
    property int durationMs: 0
    property bool explicit: false
    property bool available: true
    property bool liked: false
    property bool current: false       // играет сейчас (этап 4)
    property bool wide: _wideAuto
    // колонка альбома появляется с запасом ±20 px, чтобы не мигать у самой границы при растягивании
    property bool _wideAuto: width > 720
    onWidthChanged: _wideAuto = _wideAuto ? width > 700 : width > 740
    property real _albumT: wide ? 1 : 0
    Behavior on _albumT { NumberAnimation { duration: Theme.motion.spatialDefault; easing.type: Easing.BezierSpline; easing.bezierCurve: Theme.motion.emphasized } }
    property var track: null           // полный словарь трека для меню; без него — собирается из полей
    property bool highlighted: false   // вспышка «перейти к треку»
    property bool canRemoveFromPlaylist: false
    property int playlistKind: 0
    property int playlistIndex: -1

    signal activated()                 // клик — воспроизвести
    signal likeClicked()               // клик по сердцу
    signal removeClicked()             // клик по «Удалить из плейлиста»

    implicitHeight: 64

    function trackData() {
        if (track)
            return track
        return {
            trackId: trackId, albumId: albumId, title: title, version: version, artists: artists,
            artistRefs: artistRefs ?? [], album: album, cover: cover, durationMs: durationMs,
            explicit: explicit, available: available
        }
    }

    function openMenu(item, x, y) {
        const p = item.mapToItem(null, x, y)
        let data = trackData()
        if (canRemoveFromPlaylist && playlistKind > 0) {
            data = Object.assign({}, data, { _playlistKind: playlistKind, _playlistIndex: playlistIndex })
        }
        Catalog.requestTrackMenu(data, p.x, p.y)
    }

    function _time(ms) {
        const s = Math.round(ms / 1000)
        return Math.floor(s / 60) + ":" + String(s % 60).padStart(2, "0")
    }

    Rectangle {
        anchors.fill: parent
        radius: Theme.shape.large
        color: root.current ? Qt.alpha(Theme.primary, 0.12) : "transparent"
    }

    Rectangle {
        id: flash
        anchors.fill: parent
        radius: Theme.shape.large
        color: Theme.primary
        opacity: 0
        SequentialAnimation {
            running: root.highlighted
            loops: 2
            NumberAnimation { target: flash; property: "opacity"; to: 0.18; duration: Theme.motion.effectsDefault }
            NumberAnimation { target: flash; property: "opacity"; to: 0; duration: Theme.motion.effectsDefault * 2 }
        }
    }

    RowLayout {
        anchors.fill: parent
        anchors.leftMargin: 12
        anchors.rightMargin: 16
        spacing: 16
        opacity: root.available ? 1 : Theme.stateLayer.disabledContent

        Label {
            visible: root.number > 0
            Layout.preferredWidth: Math.max(28, implicitWidth)
            text: root.number
            type: "bodyMedium"
            color: Theme.fgSurfaceVariant
            horizontalAlignment: Text.AlignRight
        }

        MorphImage {
            Layout.preferredWidth: 48
            Layout.preferredHeight: 48
            source: root.cover
            shape: root.current ? "cookie9" : "softSquare"
        }

        ColumnLayout {
            Layout.fillWidth: true
            Layout.preferredWidth: 3
            spacing: 2
            RowLayout {
                Layout.fillWidth: true
                spacing: 6
                clip: true
                Label {
                    Layout.fillWidth: true
                    Layout.minimumWidth: 0
                    text: root.title
                    type: "bodyLarge"
                    weight: 500
                    color: root.current ? Theme.primary : Theme.fgSurface
                }
                Label {
                    visible: root.version !== ""
                    Layout.fillWidth: true
                    Layout.minimumWidth: 0
                    text: root.version
                    type: "bodyLarge"
                    color: Theme.fgSurfaceVariant
                }
                Rectangle {
                    visible: root.explicit
                    implicitWidth: 16
                    implicitHeight: 16
                    radius: 4
                    color: Theme.surfaceContainerHighest
                    Label { anchors.centerIn: parent; text: "E"; type: "labelSmall"; color: Theme.fgSurfaceVariant }
                }
            }
            LinkLabel {
                Layout.fillWidth: true
                text: root.artists
                type: "bodyMedium"
                color: Theme.fgSurfaceVariant
                linkEnabled: (root.artistRefs ?? []).length > 0
                previewArtistId: (root.artistRefs ?? []).length === 1 ? root.artistRefs[0].id : ""
                onClicked: Catalog.openArtists(root.artistRefs)
            }
        }

        LinkLabel {
            visible: root._albumT > 0.01
            opacity: root._albumT
            Layout.fillWidth: true
            Layout.preferredWidth: 2 * root._albumT
            linkEnabled: root.albumId !== ""
            onClicked: Catalog.openAlbum(root.albumId)
            text: root.album
            type: "bodyMedium"
            color: Theme.fgSurfaceVariant
        }

        // Сердце: залитое у лайкнутых, контур — при наведении на строку
        Item {
            implicitWidth: 32
            implicitHeight: 32
            visible: root.available
            Icon {
                anchors.centerIn: parent
                name: "favorite"
                size: 20
                fill: root.liked ? 1 : 0
                color: root.liked ? Theme.primary : heartArea.containsMouse ? Theme.fgSurface : Theme.fgSurfaceVariant
                opacity: root.liked || rowHover.hovered ? 1 : 0
                scale: heartArea.pressed ? 0.85 : 1
                Behavior on scale { NumberAnimation { duration: Theme.motion.spatialFast; easing.type: Easing.OutBack } }
            }
            StateLayer {
                id: heartArea
                anchors.fill: parent
                radius: width / 2
                visible: root.liked || rowHover.hovered
                onClicked: root.likeClicked()
            }
        }

        Item {
            implicitWidth: 32
            implicitHeight: 32
            visible: root.canRemoveFromPlaylist
            IconButton {
                id: removeButton
                anchors.fill: parent
                icon: "delete_outline"
                size: "xs"
                iconSize: 20
                opacity: rowHover.hovered || pressed ? 1 : 0
                visible: opacity > 0
                onClicked: root.removeClicked()
            }
        }

        Item {
            implicitWidth: 32
            implicitHeight: 32
            IconButton {
                id: moreButton
                anchors.fill: parent
                icon: "more_horiz"
                size: "xs"
                iconSize: 26
                iconWeight: 700
                opacity: rowHover.hovered || pressed ? 1 : 0
                visible: opacity > 0
                onClicked: root.openMenu(moreButton, 0, moreButton.height)
            }
        }

        Label {
            Layout.preferredWidth: 44
            text: root._time(root.durationMs)
            type: "bodyMedium"
            color: Theme.fgSurfaceVariant
            horizontalAlignment: Text.AlignRight
        }
    }

    HoverHandler { id: rowHover }

    TapHandler {
        acceptedButtons: Qt.RightButton
        onTapped: (point) => root.openMenu(root, point.position.x, point.position.y)
    }

    // Под содержимым: клики по сердцу достаются ему, по остальной строке — сюда
    StateLayer {
        z: -1
        anchors.fill: parent
        radius: Theme.shape.large
        onClicked: root.activated()
    }
}
