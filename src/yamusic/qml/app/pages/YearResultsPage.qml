import QtQuick
import QtQuick.Layouts
import Md3
import YaMusic.Core
import ".."

// Итоги года: серверный топ артистов за месяц, сводка библиотеки, баннер официальных итогов (в браузере)
// и недавняя история прослушиваний в стиле Material 3 Expressive.
Page {
    id: page

    title: "Итоги года"
    subtitle: "Ваши персональные статистики и серверный топ артистов"

    readonly property var topArtists: Library.statsRevision >= 0 ? (Library.serverTopArtists ?? []) : []
    readonly property var banner: Library.statsRevision >= 0 ? (Library.yearResults ?? ({})) : ({})
    readonly property bool signedIn: Auth.state === "signedIn"

    function formatDuration(sec) {
        const totalMin = Math.max(1, Math.round((sec || 0) / 60))
        const h = Math.floor(totalMin / 60)
        const m = totalMin % 60
        if (h > 0 && m > 0) return h + " ч " + m + " мин"
        if (h > 0) return h + " ч"
        return totalMin + " мин"
    }

    function plural(n, one, few, many) {
        const m10 = n % 10, m100 = n % 100
        if (m10 === 1 && m100 !== 11) return one
        if (m10 >= 2 && m10 <= 4 && (m100 < 12 || m100 > 14)) return few
        return many
    }

    EmptyState {
        visible: !page.signedIn
        Layout.alignment: Qt.AlignHCenter
        Layout.topMargin: 32
        icon: "auto_awesome"
        shape: "cookie9"
        title: "Войдите в аккаунт"
        text: "Топ артистов месяца, недавние треки и Итоги года подтянутся с сервера Яндекс Музыки"
        actionText: "Войти"
        actionIcon: "login"
        onAction: page.router.reset("account")
    }

    // ---- Главный экспрессивный баннер ----
    Rectangle {
        visible: page.signedIn
        Layout.fillWidth: true
        implicitHeight: heroCol.implicitHeight + 48
        radius: Theme.shape.extraLarge
        clip: true
        gradient: Gradient {
            orientation: Gradient.Horizontal
            GradientStop { position: 0.0; color: Qt.alpha(Theme.primaryContainer, 0.92) }
            GradientStop { position: 1.0; color: Qt.alpha(Theme.tertiaryContainer, 0.85) }
        }

        ColumnLayout {
            id: heroCol
            anchors.left: parent.left
            anchors.right: parent.right
            anchors.verticalCenter: parent.verticalCenter
            anchors.margins: 28
            spacing: 12

            RowLayout {
                spacing: 8
                Icon { name: "auto_awesome"; size: 20; color: Theme.fgPrimaryContainer }
                Label {
                    text: "ПЕРСОНАЛЬНАЯ СВОДКА"
                    type: "labelLarge"
                    weight: 600
                    color: Theme.fgPrimaryContainer
                }
            }

            Label {
                Layout.fillWidth: true
                text: (page.banner.title && page.banner.title !== "") ? page.banner.title : "Музыкальные итоги"
                type: "headlineLarge"
                weight: 700
                wrapMode: Text.WordWrap
                elide: Text.ElideNone
                color: Theme.fgPrimaryContainer
            }

            Label {
                Layout.fillWidth: true
                text: "Топ артистов месяца по данным сервера, ваши лайки и последние прослушанные треки"
                type: "bodyLarge"
                wrapMode: Text.WordWrap
                elide: Text.ElideNone
                color: Qt.alpha(Theme.fgPrimaryContainer, 0.86)
            }

            Flow {
                Layout.fillWidth: true
                Layout.topMargin: 6
                spacing: 12

                Button {
                    visible: Library.liked.count > 0
                    text: "Слушать любимое"
                    icon: "play_arrow"
                    size: "m"
                    onClicked: Player.playFrom(Library.liked, 0)
                }

                Button {
                    visible: Library.historyTracks.count > 0
                    text: "Недавние треки"
                    icon: "history"
                    style: "tonal"
                    size: "m"
                    onClicked: Player.playFrom(Library.historyTracks, 0)
                }

                Button {
                    visible: Boolean(page.banner.url && page.banner.url !== "")
                    text: "Открыть истории в браузере"
                    icon: "open_in_new"
                    style: "outlined"
                    size: "m"
                    onClicked: Qt.openUrlExternally(page.banner.url)
                }
            }
        }
    }

    // ---- Карточки метрик ----
    RowLayout {
        visible: page.signedIn
        Layout.fillWidth: true
        spacing: 14

        Repeater {
            model: [
                { value: Library.liked.count, label: "Любимых треков", icon: "favorite", pageName: "liked" },
                { value: Library.playlists.count, label: "Плейлистов", icon: "queue_music", pageName: "" },
                { value: Library.historyTracks.count, label: "В недавней истории", icon: "history", pageName: "" }
            ]

            Rectangle {
                id: statCard
                required property var modelData
                Layout.fillWidth: true
                Layout.preferredWidth: 1
                implicitHeight: statRow.implicitHeight + 32
                radius: Theme.shape.large
                color: Theme.surfaceContainerHigh

                StateLayer {
                    anchors.fill: parent
                    radius: parent.radius
                    enabled: statCard.modelData.pageName !== ""
                    onClicked: if (statCard.modelData.pageName !== "") page.router.reset(statCard.modelData.pageName)
                }

                RowLayout {
                    id: statRow
                    anchors.fill: parent
                    anchors.margins: 18
                    spacing: 14

                    Rectangle {
                        Layout.preferredWidth: 44
                        Layout.preferredHeight: 44
                        radius: 22
                        color: Theme.secondaryContainer
                        Icon { anchors.centerIn: parent; name: statCard.modelData.icon; size: 22; color: Theme.fgSecondaryContainer }
                    }

                    ColumnLayout {
                        Layout.fillWidth: true
                        spacing: 2
                        Label { text: String(statCard.modelData.value); type: "headlineSmall"; weight: 700 }
                        Label { text: statCard.modelData.label; type: "bodySmall"; color: Theme.fgSurfaceVariant }
                    }
                }
            }
        }
    }

    // ---- Артист #1 месяца ----
    Rectangle {
        visible: page.signedIn && page.topArtists.length > 0
        Layout.fillWidth: true
        implicitHeight: leaderRow.implicitHeight + 40
        radius: Theme.shape.extraLarge
        color: Theme.surfaceContainer

        RowLayout {
            id: leaderRow
            anchors.left: parent.left
            anchors.right: parent.right
            anchors.verticalCenter: parent.verticalCenter
            anchors.margins: 22
            spacing: 20

            MorphImage {
                Layout.preferredWidth: 108
                Layout.preferredHeight: 108
                source: page.topArtists.length > 0 ? (page.topArtists[0].cover ?? "") : ""
                shape: "cookie9"
            }

            ColumnLayout {
                Layout.fillWidth: true
                spacing: 6

                Label {
                    text: "#1 АРТИСТ МЕСЯЦА"
                    type: "labelMedium"
                    weight: 600
                    color: Theme.primary
                }
                Label {
                    Layout.fillWidth: true
                    text: page.topArtists.length > 0 ? (page.topArtists[0].name ?? "") : ""
                    type: "headlineSmall"
                    weight: 700
                }
                Label {
                    visible: page.topArtists.length > 0 && (page.topArtists[0].listenTimeSeconds || 0) > 0
                    text: page.topArtists.length > 0 ? ("Прослушано: " + page.formatDuration(page.topArtists[0].listenTimeSeconds)) : ""
                    type: "bodyMedium"
                    color: Theme.fgSurfaceVariant
                }
                Flow {
                    Layout.fillWidth: true
                    Layout.topMargin: 4
                    spacing: 10
                    Button {
                        text: "Открыть профиль"
                        icon: "person"
                        style: "tonal"
                        size: "s"
                        onClicked: if (page.topArtists.length > 0) Catalog.openArtist(page.topArtists[0].artistId)
                    }
                    Button {
                        text: "Волна"
                        icon: "graphic_eq"
                        style: "text"
                        size: "s"
                        onClicked: if (page.topArtists.length > 0) Wave.playStation("artist:" + page.topArtists[0].artistId, page.topArtists[0].name ?? "")
                    }
                }
            }
        }
    }

    // ---- Серверный топ артистов ----
    ColumnLayout {
        visible: page.signedIn && page.topArtists.length > 0
        Layout.fillWidth: true
        spacing: 12

        SectionHeader { text: "Топ артистов месяца" }

        Flow {
            Layout.fillWidth: true
            spacing: 14

            Repeater {
                model: page.topArtists

                Rectangle {
                    id: artistCard
                    required property var modelData
                    required property int index

                    width: 224
                    height: 82
                    radius: Theme.shape.large
                    color: Theme.surfaceContainerLow
                    border.width: 1
                    border.color: Qt.alpha(Theme.outlineVariant, 0.35)

                    StateLayer {
                        anchors.fill: parent
                        radius: parent.radius
                        onClicked: if (artistCard.modelData.artistId) Catalog.openArtist(artistCard.modelData.artistId)
                    }

                    RowLayout {
                        anchors.fill: parent
                        anchors.margins: 12
                        spacing: 12

                        Label {
                            Layout.preferredWidth: 22
                            text: "#" + (artistCard.index + 1)
                            type: "titleSmall"
                            weight: 700
                            color: artistCard.index < 3 ? Theme.primary : Theme.fgSurfaceVariant
                        }

                        MorphImage {
                            Layout.preferredWidth: 52
                            Layout.preferredHeight: 52
                            source: artistCard.modelData.cover ?? ""
                            shape: artistCard.index === 0 ? "cookie9" : "circle"
                        }

                        ColumnLayout {
                            Layout.fillWidth: true
                            spacing: 2
                            Label {
                                Layout.fillWidth: true
                                text: artistCard.modelData.name ?? ""
                                type: "titleSmall"
                                weight: 600
                            }
                            Label {
                                visible: (artistCard.modelData.listenTimeSeconds || 0) > 0
                                Layout.fillWidth: true
                                text: page.formatDuration(artistCard.modelData.listenTimeSeconds)
                                type: "bodySmall"
                                color: Theme.fgSurfaceVariant
                            }
                        }
                    }
                }
            }
        }
    }

    // ---- Недавняя история ----
    ColumnLayout {
        visible: page.signedIn && Library.historyTracks.count > 0
        Layout.fillWidth: true
        spacing: 6

        SectionHeader {
            text: "Недавняя история"
            actionText: "Слушать всё"
            onAction: Player.playFrom(Library.historyTracks, 0)
        }

        Repeater {
            model: Library.historyTracks
            TrackRow {
                required property int index
                required property var model
                Layout.fillWidth: true
                number: index + 1
                trackId: model.trackId
                title: model.title
                version: model.version
                artists: model.artists
                artistRefs: model.artistRefs
                albumId: model.albumId
                album: model.album
                cover: model.cover
                durationMs: model.durationMs
                explicit: model.explicit
                available: model.available
                current: Player.trackId === model.trackId
                liked: Library.likesRevision >= 0 && Library.isLiked(model.trackId)
                track: Library.historyTracks.get(index)
                onActivated: Player.playFrom(Library.historyTracks, index)
                onLikeClicked: Library.toggleLike(Library.historyTracks.get(index))
            }
        }
    }
}
