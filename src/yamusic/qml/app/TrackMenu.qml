import QtQuick
import Md3
import YaMusic.Core

// Меню трека (ПКМ или «⋯»): волна, повтор, очередь, плейлисты, ссылки, переходы.
// Один экземпляр на окно: show(track, point); действия разбирает владелец через triggered(id, track, item).
// В мини-плеере сверху — то, чего в нём нет (перемешивание, повтор, поверх окон, развернуть);
// эти пункты меню выполняет само.
Item {
    id: root

    property var track: ({})
    readonly property bool opened: menu.opened

    signal triggered(string id, var track, var item)

    readonly property bool _isCurrent: Player.hasTrack && (track.trackId ?? "") !== "" && Player.trackId === track.trackId
    readonly property var _refs: (track.artistRefs ?? []).filter(r => r && r.id)
    readonly property var _win: root.Window.window
    readonly property bool _mini: !!_win && _win.layoutMode === "mini"

    function show(t, point) {
        track = t ?? ({})
        if ((track.trackId ?? "") === "" && !_mini)
            return
        menu.open(_items(), point)
    }
    function close() { menu.close() }

    function _playlistItems() {
        const out = [{ id: "playlist:new", text: "Новый плейлист…", icon: "add" }]
        const model = Library.playlists
        const uid = Auth.account ? Auth.account.uid : undefined
        const id = track.trackId ?? ""
        const own = []
        for (let i = 0; model && i < model.count; i++) {
            const p = model.get(i)
            if (uid !== undefined && uid !== null && String(p.uid) !== String(uid))
                continue
            const inPlaylist = id !== "" && Library.playlistMembershipRevision >= 0 && Library.isInPlaylist(id, p.kind)
            own.push({
                id: "playlist:" + p.kind,
                text: p.title,
                icon: "queue_music",
                checked: inPlaylist
            })
        }
        if (own.length > 0)
            out.push({ separator: true })
        return out.concat(own)
    }

    function _shareItems() {
        const out = [{ id: "share:track", text: "Скопировать ссылку на трек", icon: "content_copy" }]
        if (_refs.length === 1)
            out.push({ id: "share:artist:" + _refs[0].id, text: "Скопировать ссылку на исполнителя", icon: "person" })
        else
            for (const r of _refs)
                out.push({ id: "share:artist:" + r.id, text: "Ссылка на " + r.name, icon: "person" })
        return out
    }

    function _miniItems() {
        const onTop = _win && "pinnedOnTop" in _win && _win.canPin !== false
        const items = [
            { id: "mini:shuffle", text: "Перемешивать", icon: "shuffle", checked: Player.shuffle,
              enabled: Player.hasTrack && Player.source !== "wave" },
            { id: "mini:repeat", text: "Повтор", icon: Player.repeat === "one" ? "repeat_one" : "repeat",
              checked: Player.repeat !== "off", enabled: Player.hasTrack }
        ]
        if (onTop)
            items.push({ id: "mini:ontop", text: "Поверх всех окон", icon: "push_pin", checked: !!_win.pinnedOnTop })
        if (_win && typeof _win.expandFromMini === "function")
            items.push({ id: "mini:expand", text: "Развернуть", icon: "open_in_full" })
        return items
    }

    function _miniAction(id) {
        if (id === "mini:shuffle")
            Player.shuffle = !Player.shuffle
        else if (id === "mini:repeat")
            Player.cycleRepeat()
        else if (id === "mini:ontop" && _win && "pinnedOnTop" in _win)
            _win.pinnedOnTop = !_win.pinnedOnTop
        else if (id === "mini:expand" && _win && typeof _win.expandFromMini === "function")
            _win.expandFromMini()
    }

    function _items() {
        const mini = _mini ? _miniItems() : []
        if ((track.trackId ?? "") === "")
            return mini
        if (mini.length > 0)
            mini.push({ separator: true })
        const id = track.trackId
        const hasAlbum = (track.albumId ?? "") !== ""
        const pinned = Library.isWavePinned("track:" + id)
        const items = mini.concat([
            { id: "pin", text: pinned ? "Открепить Мою волну" : "Закрепить Мою волну", icon: "push_pin" },
            { id: "wave", text: "Моя волна по треку", icon: "radio" },
            { separator: true }
        ])
        // в мини-режиме повтор уже в верхней группе
        if (_isCurrent && !_mini)
            items.push({ id: "repeat", text: "Повторять", icon: Player.repeat === "one" ? "repeat_one" : "repeat",
                         checked: Player.repeat !== "off" })
        items.push(
            { id: "queue", text: "Открыть очередь", icon: "queue_music" },
            { id: "sound", text: "Настройки звука", icon: "tune" },
            { separator: true },
            { id: "playlist", text: "Добавить в плейлист", icon: "playlist_add", submenu: _playlistItems() }
        )
        const plKind = Number(track._playlistKind ?? 0)
        if (plKind > 0) {
            const plIndex = track._playlistIndex !== undefined ? Number(track._playlistIndex) : -1
            items.push({ id: "playlist:remove:" + plKind + ":" + plIndex, text: "Удалить из плейлиста", icon: "delete_outline" })
        }
        items.push(
            { id: "share", text: "Поделиться", icon: "share", submenu: _shareItems() },
            { id: "goto:track", text: "Перейти к треку", icon: "music_note", enabled: hasAlbum },
            { id: "goto:album", text: "Перейти к альбому", icon: "album", enabled: hasAlbum },
            { id: "goto:artist", text: "Перейти к исполнителю", icon: "person", enabled: _refs.length > 0 }
        )
        return items
    }

    anchors.fill: parent

    Menu {
        id: menu
        anchors.fill: parent
        onTriggered: (id, item) => {
            if (id.startsWith("mini:"))
                root._miniAction(id)
            else
                root.triggered(id, root.track, item)
        }
    }
}
