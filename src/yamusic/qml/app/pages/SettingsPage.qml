import QtQuick
import QtQuick.Layouts
import Md3
import YaMusic.Core
import ".."

Page {
    id: page
    title: "Настройки"

    readonly property var backdropModes: [
        { mode: "gauss", text: "Мягкое", hint: "Ровное размытие без пятен и полос: обложка плавно растворяется в цвете" },
        { mode: "glass", text: "Матовое стекло", hint: "Обложка угадывается, как за матовым стеклом; поверх — мелкое зерно" },
        { mode: "palette", text: "Градиент", hint: "Без обложки: плавный градиент из цветов темы" },
        { mode: "blobs", text: "Пятна", hint: "Крупные цветовые пятна — как было раньше" }
    ]

    readonly property var transitions: [
        { mode: "wipe", text: "Шторка", hint: "Новые цвета и фон въезжают сбоку: слева направо — следующий трек, справа налево — предыдущий" },
        { mode: "ripple", text: "Волна от обложки", hint: "Новые цвета и фон расходятся от обложки фигурой с волнистым краем" },
        { mode: "dissolve", text: "Растворение", hint: "Старые цвета и фон спокойно тают, проявляя новые" },
        { mode: "liquid", text: "Перетекание", hint: "Старая картинка растекается и тает неровной волной в сторону перехода" }
    ]

    readonly property var variantNames: ({
        content: "По обложке", tonalSpot: "Спокойная", vibrant: "Яркая", expressive: "Выразительная",
        fidelity: "Точная", neutral: "Нейтральная", monochrome: "Монохром"
    })

    readonly property var allLyricsProviders: [
        { id: "BetterLyrics", name: "BetterLyrics", desc: "Apple Music (пословная синхронизация TTML)", badge: "TTML" },
        { id: "lrc.red", name: "lrc.red", desc: "Apple Music (послоговая синхронизация по ISRC / названию)", badge: "TTML / LRC" },
        { id: "BiniLyrics", name: "BiniLyrics", desc: "Apple Music по точному ISRC записи", badge: "TTML / LRC" },
        { id: "LyricsPlus", name: "LyricsPlus", desc: "Зеркала сообщества (послоговая синхронизация)", badge: "Слова" },
        { id: "BetterLyrics Portato", name: "BetterLyrics Portato", desc: "QQ Music караоке через BetterLyrics (пословная)", badge: "QRC" },
        { id: "Unison", name: "Unison", desc: "Пользовательская база синхронизированных текстов", badge: "TTML / LRC" },
        { id: "LRCLIB", name: "LRCLIB", desc: "Открытая база LRCLIB (построчная синхронизация)", badge: "LRC" },
        { id: "Musixmatch", name: "Musixmatch", desc: "Крупнейшая мировая база текстов (построчно/пословно)", badge: "Слова / LRC" },
        { id: "KuGou", name: "KuGou", desc: "KuGou Music (богатый азиатский и мировой каталог)", badge: "LRC" },
        { id: "NetEase", name: "NetEase", desc: "NetEase Cloud Music (LRC построчно и YRC по словам)", badge: "Слова / LRC" },
        { id: "QQ Music", name: "QQ Music", desc: "Tencent QQ Music (LRC построчно)", badge: "LRC" },
        { id: "Deezer", name: "Deezer", desc: "Deezer Music (LRC построчно)", badge: "LRC" },
        { id: "Яндекс", name: "Яндекс", desc: "Яндекс Музыка (встроенная база)", badge: "LRC" }
    ]

    function getOrderedLyricsProviders(orderStr, enabledStr) {
        let orderList = (orderStr || "").split(",").map(s => s.trim()).filter(s => s.length > 0);
        let enabledList = (enabledStr || "").split(",").map(s => s.trim()).filter(s => s.length > 0);
        let map = {};
        for (let i = 0; i < allLyricsProviders.length; i++) {
            map[allLyricsProviders[i].id] = allLyricsProviders[i];
        }
        let res = [];
        for (let i = 0; i < orderList.length; i++) {
            let id = orderList[i];
            let matchedKey = Object.keys(map).find(k => k.toLowerCase() === id.toLowerCase());
            if (matchedKey) {
                res.push({
                    id: matchedKey,
                    name: map[matchedKey].name,
                    desc: map[matchedKey].desc,
                    badge: map[matchedKey].badge,
                    enabled: enabledList.some(e => e.toLowerCase() === matchedKey.toLowerCase())
                });
                delete map[matchedKey];
            }
        }
        for (let i = 0; i < allLyricsProviders.length; i++) {
            let p = allLyricsProviders[i];
            if (map[p.id]) {
                res.push({
                    id: p.id,
                    name: p.name,
                    desc: p.desc,
                    badge: p.badge,
                    enabled: enabledList.some(e => e.toLowerCase() === p.id.toLowerCase())
                });
            }
        }
        return res;
    }

    function moveLyricsProvider(index, direction) {
        let list = getOrderedLyricsProviders(Settings.lyricsProvidersOrder, Settings.enabledLyricsProviders);
        let target = index + direction;
        if (target < 0 || target >= list.length) return;
        let item = list.splice(index, 1)[0];
        list.splice(target, 0, item);
        Settings.lyricsProvidersOrder = list.map(p => p.id).join(",");
    }

    function toggleLyricsProvider(id, enabled) {
        let enabledList = (Settings.enabledLyricsProviders || "").split(",").map(s => s.trim()).filter(s => s.length > 0);
        let idx = enabledList.findIndex(e => e.toLowerCase() === id.toLowerCase());
        if (enabled && idx === -1) {
            enabledList.push(id);
        } else if (!enabled && idx !== -1) {
            enabledList.splice(idx, 1);
        }
        Settings.enabledLyricsProviders = enabledList.join(",");
    }

    function resetLyricsProviders() {
        const def = "BetterLyrics,lrc.red,BiniLyrics,LyricsPlus,BetterLyrics Portato,Unison,LRCLIB,Musixmatch,KuGou,NetEase,QQ Music,Deezer,Яндекс";
        Settings.lyricsProvidersOrder = def;
        Settings.enabledLyricsProviders = def;
    }

    SettingsCard {
        title: "Внешний вид"
        icon: "palette"

        SettingRow {
            title: "Тема"
            ButtonGroup {
                model: [{ text: "Системная", icon: "contrast" }, { text: "Светлая", icon: "light_mode" }, { text: "Тёмная", icon: "dark_mode" }]
                autoSelect: false
                currentIndex: ["system", "light", "dark"].indexOf(Settings.themeMode)
                onActivated: i => Settings.themeMode = ["system", "light", "dark"][i]
            }
        }

        SettingRow {
            title: "Цвет из обложки"
            description: "Приложение перекрашивается под обложку играющего трека"
            Switch { checked: Settings.accentFromCover; onToggled: c => Settings.accentFromCover = c }
        }

        SettingRow {
            title: "Акцентный цвет"
            description: Settings.accentFromCover ? "Когда ничего не играет" : "Основной цвет приложения"
            Row {
                spacing: 8
                Repeater {
                    model: ["#FFCC00", "#FF6D00", "#E8175D", "#9C4DFF", "#6750A4", "#00A3FF", "#00BFA5", "#1DB954"]
                    MorphShape {
                        required property string modelData
                        readonly property bool current: Settings.customSeed.toUpperCase() === modelData
                        width: 32
                        height: 32
                        shape: current ? "cookie6" : "circle"
                        color: modelData
                        MorphShape {
                            anchors.centerIn: parent
                            width: 12; height: 12
                            visible: parent.current
                            shape: "circle"
                            color: "white"
                        }
                        MouseArea { anchors.fill: parent; cursorShape: Qt.PointingHandCursor; onClicked: Settings.customSeed = parent.modelData }
                    }
                }
            }
        }

        ColumnLayout {
            Layout.fillWidth: true
            spacing: 12
            Label { text: "Цветовая схема"; type: "bodyLarge" }
            Flow {
                Layout.fillWidth: true
                spacing: 8
                Repeater {
                    model: ThemeEngine.variants
                    Chip {
                        required property string modelData
                        text: page.variantNames[modelData] ?? modelData
                        selected: Settings.schemeVariant === modelData
                        onClicked: Settings.schemeVariant = modelData
                    }
                }
            }
        }
        ColumnLayout {
            Layout.fillWidth: true
            spacing: 12
            Label { text: "Смена цветов и фона"; type: "bodyLarge" }
            Flow {
                Layout.fillWidth: true
                spacing: 8
                Repeater {
                    model: page.transitions
                    Chip {
                        required property var modelData
                        text: modelData.text
                        selected: Settings.trackTransition === modelData.mode
                        onClicked: Settings.trackTransition = modelData.mode
                    }
                }
            }
            Label {
                Layout.fillWidth: true
                wrapMode: Text.Wrap
                text: (page.transitions.find(m => m.mode === Settings.trackTransition) ?? page.transitions[0]).hint
                type: "bodyMedium"
                color: Theme.fgSurfaceVariant
            }
        }
        ColumnLayout {
            Layout.fillWidth: true
            spacing: 12
            Label { text: "Фон из обложки"; type: "bodyLarge" }
            Flow {
                Layout.fillWidth: true
                spacing: 8
                Repeater {
                    model: page.backdropModes
                    Chip {
                        required property var modelData
                        text: modelData.text
                        selected: Settings.backdropMode === modelData.mode
                        onClicked: Settings.backdropMode = modelData.mode
                    }
                }
            }
            Label {
                Layout.fillWidth: true
                wrapMode: Text.Wrap
                text: (page.backdropModes.find(m => m.mode === Settings.backdropMode) ?? page.backdropModes[0]).hint
                type: "bodyMedium"
                color: Theme.fgSurfaceVariant
            }
        }
        SettingRow {
            title: "Размытие фона плеера"
            enabled: Settings.backdropMode !== "palette"
            opacity: enabled ? 1 : 0.5
            description: Settings.backdropMode === "palette" ? "Градиент от обложки не зависит"
                : Math.round(Settings.nowPlayingBlur * 100) + " % · 0 — чёткая обложка, 100 — только цвет"
            Slider {
                width: 220
                from: 0
                to: 1
                stepSize: 0.05
                value: Settings.nowPlayingBlur
                valueText: v => Math.round(v * 100) + " %"
                onMoved: v => Settings.nowPlayingBlur = Math.round(v * 20) / 20
            }
        }
        SettingRow {
            title: "Плавание размытия"
            description: Settings.nowPlayingDrift > 0
                ? "Цвета фона медленно переливаются, пока играет музыка"
                : "Выключено — размытие неподвижно"
            Slider {
                width: 220
                from: 0
                to: 1
                stepSize: 0.05
                value: Settings.nowPlayingDrift
                valueText: v => v > 0 ? Math.round(v * 100) + " %" : "выкл"
                onMoved: v => Settings.nowPlayingDrift = Math.round(v * 20) / 20
            }
        }
        SettingRow {
            title: "Экономия в фоне"
            description: "Пока окно не в фокусе, декоративные анимации (волна прогресса, фигуры, перелив фона) стоят — меньше нагрузка на процессор. Текст песни продолжает идти"
            Switch { checked: Settings.calmWhenInactive; onToggled: c => Settings.calmWhenInactive = c }
        }
        SettingRow {
            title: "Рамка обложки вращается"
            description: "Пока играет музыка, фигурная рамка обложки медленно крутится; сама картинка стоит"
            Switch { checked: Settings.coverSpin; onToggled: c => Settings.coverSpin = c }
        }
        SettingRow {
            title: "Обложка дышит в такт"
            description: "В полноэкранном плеере обложка слегка пульсирует по громкости музыки"
            Switch { checked: Settings.coverPulse; onToggled: c => Settings.coverPulse = c }
        }
        SettingRow {
            title: "Атмосферный фон"
            description: "Размытая обложка играющего трека за всем окном — слабым цветным свечением"
            Switch { checked: Settings.ambientBackground; onToggled: c => Settings.ambientBackground = c }
        }
    }

    SettingsCard {
        title: "Воспроизведение"
        icon: "graphic_eq"

        SettingRow {
            title: "Качество звука"
            description: Settings.quality === "lossless" ? "FLAC, если трек есть без потерь; иначе — AAC 256"
                       : Settings.quality === "high" ? "AAC 256 кбит/с" : "AAC 192 кбит/с — экономит трафик"
            ButtonGroup {
                model: ["Обычное", "Высокое", "Без потерь"]
                autoSelect: false
                currentIndex: ["low", "high", "lossless"].indexOf(Settings.quality)
                onActivated: i => Settings.quality = ["low", "high", "lossless"][i]
            }
        }
        SettingRow {
            title: "Восстановление недоступных треков"
            description: "Использовать открытые версии F_ckCensor; если ссылка недоступна, приложение загрузит трек из Яндекс Музыки"
            Switch { checked: Settings.censorEnabled; onToggled: c => Settings.censorEnabled = c }
        }
        SettingRow {
            title: "Плавный переход между треками"
            description: Settings.crossfade > 0
                ? "Следующий трек начинается за " + Settings.crossfade + " с до конца текущего и плавно сменяет его"
                : "Выключен — треки идут друг за другом без пауз (gapless)"
            Slider {
                width: 220
                from: 0
                to: 12
                stepSize: 1
                value: Settings.crossfade
                valueText: v => v > 0 ? Math.round(v) + " с" : "выкл"
                onMoved: v => Settings.crossfade = Math.round(v)
            }
        }
    }

    SettingsCard {
        title: "Тексты песен"
        icon: "format_quote"

        SettingRow {
            title: "Источники синхронизированных текстов"
            description: "Поиск текста трека выполняется сверху вниз по включённым базам данных. Вы можете менять приоритет стрелками и отключать ненужные источники."
            RowLayout {
                spacing: 8
                Button {
                    text: "Сбросить порядок"
                    style: "tonal"
                    size: "xs"
                    icon: "refresh"
                    onClicked: page.resetLyricsProviders()
                }
                Button {
                    text: "Очистить кэш"
                    style: "outlined"
                    size: "xs"
                    icon: "delete_outline"
                    onClicked: Lyrics.clearCache()
                }
            }
        }

        ColumnLayout {
            Layout.fillWidth: true
            spacing: 8

            Repeater {
                id: providersRepeater
                model: page.getOrderedLyricsProviders(Settings.lyricsProvidersOrder, Settings.enabledLyricsProviders)

                Rectangle {
                    required property var modelData
                    required property int index

                    Layout.fillWidth: true
                    implicitHeight: itemRow.implicitHeight + 16
                    radius: Theme.shape.medium
                    color: modelData.enabled ? Theme.surfaceContainerHighest : Theme.surfaceContainerLow
                    opacity: modelData.enabled ? 1.0 : 0.6
                    border.width: 1
                    border.color: Qt.alpha(Theme.outlineVariant, 0.4)

                    Behavior on color { ColorAnimation { duration: Theme.motion.effectsFast } }
                    Behavior on opacity { NumberAnimation { duration: Theme.motion.effectsFast } }

                    RowLayout {
                        id: itemRow
                        anchors.fill: parent
                        anchors.leftMargin: 12
                        anchors.rightMargin: 12
                        anchors.topMargin: 8
                        anchors.bottomMargin: 8
                        spacing: 12

                        Switch {
                            checked: modelData.enabled
                            onToggled: c => page.toggleLyricsProvider(modelData.id, c)
                        }

                        ColumnLayout {
                            Layout.fillWidth: true
                            spacing: 2

                            RowLayout {
                                spacing: 8
                                Label {
                                    text: (index + 1) + ". " + modelData.name
                                    type: "titleSmall"
                                    color: modelData.enabled ? Theme.fgSurface : Theme.fgSurfaceVariant
                                }
                                Rectangle {
                                    implicitWidth: badgeLabel.implicitWidth + 8
                                    implicitHeight: badgeLabel.implicitHeight + 4
                                    radius: Theme.shape.extraSmall
                                    color: modelData.badge === "TTML" ? Qt.alpha(Theme.primary, 0.2)
                                         : modelData.badge === "QRC" ? Qt.alpha(Theme.tertiary, 0.2)
                                         : Qt.alpha(Theme.secondary, 0.15)
                                    Label {
                                        id: badgeLabel
                                        anchors.centerIn: parent
                                        text: modelData.badge
                                        type: "labelSmall"
                                        color: modelData.badge === "TTML" ? Theme.primary
                                             : modelData.badge === "QRC" ? Theme.tertiary
                                             : Theme.secondary
                                    }
                                }
                            }

                            Label {
                                Layout.fillWidth: true
                                text: modelData.desc
                                type: "bodySmall"
                                color: Theme.fgSurfaceVariant
                                elide: Text.ElideNone
                                wrapMode: Text.WordWrap
                            }
                        }

                        RowLayout {
                            spacing: 4

                            IconButton {
                                icon: "arrow_upward"
                                size: "xs"
                                style: "standard"
                                enabled: index > 0
                                opacity: enabled ? 1.0 : 0.3
                                onClicked: page.moveLyricsProvider(index, -1)
                            }

                            IconButton {
                                icon: "arrow_downward"
                                size: "xs"
                                style: "standard"
                                enabled: index < providersRepeater.count - 1
                                opacity: enabled ? 1.0 : 0.3
                                onClicked: page.moveLyricsProvider(index, 1)
                            }
                        }
                    }
                }
            }
        }
    }

    SettingsCard {
        id: canvasCard
        title: "Spotify Canvas"
        icon: "movie"

        property bool showSpDc: false

        SettingRow {
            title: "Видеошоты (Canvas) через Spotify"
            description: Settings.spotifySpDc.trim() !== ""
                ? "Cookie sp_dc сохранён — для зарубежных треков ищутся видеошоты в Spotify"
                : "Вставьте cookie sp_dc с open.spotify.com, чтобы загружать Canvas для зарубежных треков"
        }

        RowLayout {
            Layout.fillWidth: true
            spacing: 10

            SearchField {
                id: spDcField
                Layout.fillWidth: true
                leadingIcon: "key"
                placeholder: "Вставьте значение sp_dc"
                echoMode: canvasCard.showSpDc ? TextInput.Normal : TextInput.Password
                Component.onCompleted: text = Settings.spotifySpDc
                Connections {
                    target: Settings
                    function onSpotifySpDcChanged() {
                        if (spDcField.text !== Settings.spotifySpDc)
                            spDcField.text = Settings.spotifySpDc
                    }
                }
                onAccepted: t => Settings.spotifySpDc = t.trim().replace(/^sp_dc=/, "")
            }

            IconButton {
                icon: canvasCard.showSpDc ? "visibility_off" : "visibility"
                style: "standard"
                onClicked: canvasCard.showSpDc = !canvasCard.showSpDc
            }

            Button {
                text: "Сохранить"
                style: "tonal"
                size: "s"
                onClicked: Settings.spotifySpDc = spDcField.text.trim().replace(/^sp_dc=/, "")
            }

            Button {
                visible: Settings.spotifySpDc.trim() !== "" || spDcField.text.trim() !== ""
                text: "Очистить"
                style: "outlined"
                size: "s"
                icon: "delete_outline"
                onClicked: {
                    spDcField.text = ""
                    Settings.spotifySpDc = ""
                    Canvas.clearCache()
                }
            }
        }

        RowLayout {
            Layout.fillWidth: true
            Button {
                text: "Сбросить кэш Canvas"
                style: "text"
                size: "xs"
                icon: "cleaning_services"
                onClicked: Canvas.clearCache()
            }
        }
    }

    SettingsCard {
        title: "Окно"
        icon: "web_asset"

        SettingRow {
            title: "Компактная боковая панель"
            description: "Только иконки. На узком окне включается сама"
            Switch { checked: Settings.sidebarCollapsed; onToggled: c => Settings.sidebarCollapsed = c }
        }
        SettingRow {
            title: "Скрывать в трей при закрытии"
            description: "Закрытое окно прячется в значок в трее, музыка играет дальше. Выход — из меню значка или Ctrl+Q"
            Switch { checked: Settings.closeToTray; onToggled: c => Settings.closeToTray = c }
        }
        SettingRow {
            title: "Кнопки окна"
            description: "Свернуть, развернуть и закрыть — для окружений без тайлинга"
            Switch { checked: Settings.windowButtons; onToggled: c => Settings.windowButtons = c }
        }
        SettingRow {
            title: "Шаг прокрутки колесом"
            description: Settings.wheelStep + " px за щелчок; при быстрой прокрутке шаг растёт до ×2"
            Slider {
                width: 220
                from: 60
                to: 480
                stepSize: 20
                value: Settings.wheelStep
                valueText: v => Math.round(v) + " px"
                onMoved: v => Settings.wheelStep = Math.round(v)
            }
        }
    }

    SettingsCard {
        title: "О программе"
        icon: "info"

        SettingRow {
            title: "YaMusic 0.1"
            description: "Неофициальный клиент Яндекс Музыки в стиле Material 3 Expressive. Шрифты: Google Sans (OFL), Material Symbols (Apache 2.0)"
        }
    }
}
