import QtQuick
import Md3

// Фоновое видео Canvas: динамически подгружает QtMultimedia MediaPlayer + VideoOutput,
// чтобы сборка без QtMultimedia не падала, а при наличии пакета видео крутилось плавно и без звука.
Item {
    id: root

    property string source: ""
    property bool active: false

    property var _mediaPlayer: null
    property var _videoOutput: null
    property bool _ready: false

    function _syncPlayback() {
        if (!_mediaPlayer)
            return
        if (root.source === "" || !root.active) {
            _mediaPlayer.pause()
            if (root.source === "")
                _mediaPlayer.source = ""
            return
        }
        if (String(_mediaPlayer.source) !== root.source)
            _mediaPlayer.source = root.source
        _mediaPlayer.play()
    }

    onSourceChanged: _syncPlayback()
    onActiveChanged: _syncPlayback()

    Component.onCompleted: {
        try {
            const vo = Qt.createQmlObject(
                'import QtQuick\n' +
                'import QtMultimedia\n' +
                'VideoOutput {\n' +
                '    anchors.fill: parent\n' +
                '    fillMode: VideoOutput.PreserveAspectCrop\n' +
                '}',
                videoHost,
                "CanvasVideoOutput"
            )
            const mp = Qt.createQmlObject(
                'import QtQuick\n' +
                'import QtMultimedia\n' +
                'MediaPlayer {\n' +
                '    loops: MediaPlayer.Infinite\n' +
                '}',
                root,
                "CanvasMediaPlayer"
            )
            mp.videoOutput = vo
            _videoOutput = vo
            _mediaPlayer = mp
            _ready = true
            _syncPlayback()
        } catch (e) {
            console.warn("CanvasVideo QtMultimedia unavailable:", e)
        }
    }

    Component.onDestruction: {
        if (_mediaPlayer) {
            _mediaPlayer.stop()
            _mediaPlayer.destroy()
            _mediaPlayer = null
        }
        if (_videoOutput) {
            _videoOutput.destroy()
            _videoOutput = null
        }
    }

    Item {
        id: videoHost
        anchors.fill: parent
    }

    // Плавная вуаль сверху и снизу в цвет поверхности темы без резких границ
    Rectangle {
        anchors.fill: parent
        gradient: Gradient {
            GradientStop { position: 0.0; color: Qt.alpha(Theme.surface, 0.72) }
            GradientStop { position: 0.22; color: Qt.alpha(Theme.surface, 0.16) }
            GradientStop { position: 0.72; color: Qt.alpha(Theme.surface, 0.22) }
            GradientStop { position: 1.0; color: Qt.alpha(Theme.surface, 0.88) }
        }
    }
}
