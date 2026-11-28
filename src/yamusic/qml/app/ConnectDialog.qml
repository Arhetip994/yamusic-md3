import QtQuick
import QtQuick.Layouts
import Md3
import YaMusic.Core

// Диалог YaMusic Connect: QR-код для спаривания с телефоном, статус подключения, инфо о локальной сети.
Item {
    id: root

    property bool opened: false

    function open() {
        Connect.refreshQr()
        opened = true
    }
    function close() { opened = false }

    anchors.fill: parent
    visible: opened || scrim.opacity > 0

    Rectangle {
        id: scrim
        anchors.fill: parent
        color: Qt.alpha(Theme.scrim, 0.42)
        opacity: root.opened ? 1 : 0
        Behavior on opacity { NumberAnimation { duration: Theme.motion.effectsFast } }
        MouseArea {
            anchors.fill: parent
            acceptedButtons: Qt.AllButtons
            onPressed: root.close()
            onWheel: wheel => {}
        }
    }

    Rectangle {
        id: card
        anchors.centerIn: parent
        width: Math.min(440, parent.width - 32)
        implicitHeight: content.implicitHeight + 48
        height: implicitHeight
        radius: Theme.shape.extraLarge
        color: Theme.surfaceContainerHigh
        scale: root.opened ? 1 : 0.92
        opacity: root.opened ? 1 : 0
        Behavior on scale { NumberAnimation { duration: Theme.motion.spatialFast; easing.type: Easing.OutBack } }
        Behavior on opacity { NumberAnimation { duration: Theme.motion.effectsFast } }
        Keys.onEscapePressed: root.close()

        Elevation { target: card; level: 3 }

        MouseArea { anchors.fill: parent; acceptedButtons: Qt.AllButtons }

        ColumnLayout {
            id: content
            anchors.fill: parent
            anchors.margins: 24
            spacing: 16

            // Заголовок
            RowLayout {
                Layout.fillWidth: true
                spacing: 12
                Rectangle {
                    width: 44
                    height: 44
                    radius: 22
                    color: Qt.alpha(Theme.primary, 0.14)
                    Icon {
                        anchors.centerIn: parent
                        name: "devices"
                        size: 24
                        color: Theme.primary
                    }
                }
                ColumnLayout {
                    Layout.fillWidth: true
                    spacing: 2
                    Label {
                        text: "YaMusic Connect"
                        type: "titleLarge"
                        weight: 600
                    }
                    Label {
                        text: "Синхронизация с телефоном"
                        type: "bodySmall"
                        color: Theme.fgSurfaceVariant
                    }
                }
                IconButton {
                    icon: "close"
                    size: "xs"
                    onClicked: root.close()
                }
            }

            // Статус: не подключено
            ColumnLayout {
                Layout.fillWidth: true
                spacing: 14
                visible: !Connect.connected

                // QR-код
                Rectangle {
                    Layout.alignment: Qt.AlignHCenter
                    width: 224
                    height: 224
                    radius: 16
                    color: "#FFFFFF"
                    clip: true

                    Image {
                        anchors.centerIn: parent
                        width: 200
                        height: 200
                        source: Connect.qrCodeSvg
                        fillMode: Image.PreserveAspectFit
                        smooth: false
                    }
                }

                ColumnLayout {
                    Layout.fillWidth: true
                    spacing: 4

                    Label {
                        Layout.fillWidth: true
                        text: "Отсканируйте камерой смартфона"
                        type: "titleSmall"
                        horizontalAlignment: Text.AlignHCenter
                        weight: 500
                    }
                    Label {
                        Layout.fillWidth: true
                        text: "Или найдите этот компьютер в приложении YaMusic на Android в одной Wi-Fi сети."
                        type: "bodySmall"
                        horizontalAlignment: Text.AlignHCenter
                        color: Theme.fgSurfaceVariant
                        wrapMode: Text.WordWrap
                    }
                }

                // Чип с локальным адресом
                Rectangle {
                    Layout.fillWidth: true
                    implicitHeight: 36
                    radius: 18
                    color: Theme.surfaceContainerHighest
                    RowLayout {
                        anchors.centerIn: parent
                        spacing: 6
                        Icon { name: "wifi"; size: 16; color: Theme.primary }
                        Label {
                            text: Connect.localIp + ":" + Connect.serverPort
                            type: "labelMedium"
                            weight: 500
                            color: Theme.fgSurface
                        }
                    }
                }
            }

            // Статус: подключено
            ColumnLayout {
                Layout.fillWidth: true
                spacing: 16
                visible: Connect.connected

                Rectangle {
                    Layout.fillWidth: true
                    implicitHeight: 90
                    radius: 20
                    color: Qt.alpha(Theme.primary, 0.12)

                    RowLayout {
                        anchors.fill: parent
                        anchors.margins: 16
                        spacing: 14

                        Rectangle {
                            width: 48
                            height: 48
                            radius: 24
                            color: Theme.primary
                            Icon {
                                anchors.centerIn: parent
                                name: "smartphone"
                                size: 26
                                color: Theme.fgPrimary
                            }
                        }

                        ColumnLayout {
                            Layout.fillWidth: true
                            spacing: 2
                            RowLayout {
                                spacing: 8
                                Label {
                                    text: Connect.connectedDevice !== "" ? Connect.connectedDevice : "Смартфон"
                                    type: "titleMedium"
                                    weight: 600
                                }
                                Rectangle {
                                    width: 8
                                    height: 8
                                    radius: 4
                                    color: "#4CAF50"
                                }
                            }
                            Label {
                                text: "Устройство подключено и синхронизировано"
                                type: "bodySmall"
                                color: Theme.fgSurfaceVariant
                            }
                        }
                    }
                }

                Label {
                    Layout.fillWidth: true
                    text: "Воспроизведение, очередь и громкость синхронизируются в реальном времени. Вы можете управлять музыкой с телефона или передать её в один тап."
                    type: "bodySmall"
                    color: Theme.fgSurfaceVariant
                    wrapMode: Text.WordWrap
                }

                Button {
                    Layout.alignment: Qt.AlignRight
                    text: "Отключить устройство"
                    style: "tonal"
                    onClicked: Connect.disconnect()
                }
            }

            // Нижняя панель кнопок
            RowLayout {
                Layout.fillWidth: true
                Layout.topMargin: 8
                spacing: 8

                Button {
                    text: "Обновить QR"
                    style: "text"
                    visible: !Connect.connected
                    onClicked: Connect.refreshQr()
                }

                Item { Layout.fillWidth: true }

                Button {
                    text: "Закрыть"
                    style: "text"
                    onClicked: root.close()
                }
            }
        }
    }
}
