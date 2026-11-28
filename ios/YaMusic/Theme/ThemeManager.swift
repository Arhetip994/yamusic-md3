import UIKit

extension Notification.Name {
    static let themeDidChange = Notification.Name("ymThemeDidChange")
}

struct MD3Palette {
    let background: UIColor
    let surface: UIColor
    let surfaceContainer: UIColor
    let surfaceContainerHigh: UIColor
    let primary: UIColor
    let onPrimary: UIColor
    let primaryContainer: UIColor
    let onPrimaryContainer: UIColor
    let secondaryContainer: UIColor
    let onSurface: UIColor
    let onSurfaceVariant: UIColor
    let accentGradientTop: UIColor
    let accentGradientBottom: UIColor

    static let defaultDark = MD3Palette(
        background: UIColor(red: 0.08, green: 0.08, blue: 0.10, alpha: 1),
        surface: UIColor(red: 0.11, green: 0.11, blue: 0.14, alpha: 1),
        surfaceContainer: UIColor(red: 0.14, green: 0.14, blue: 0.18, alpha: 1),
        surfaceContainerHigh: UIColor(red: 0.19, green: 0.19, blue: 0.24, alpha: 1),
        primary: UIColor(red: 1.0, green: 0.80, blue: 0.20, alpha: 1),
        onPrimary: UIColor(red: 0.12, green: 0.10, blue: 0.02, alpha: 1),
        primaryContainer: UIColor(red: 0.34, green: 0.27, blue: 0.07, alpha: 1),
        onPrimaryContainer: UIColor(red: 1.0, green: 0.90, blue: 0.60, alpha: 1),
        secondaryContainer: UIColor(red: 0.22, green: 0.21, blue: 0.27, alpha: 1),
        onSurface: UIColor(red: 0.95, green: 0.95, blue: 0.97, alpha: 1),
        onSurfaceVariant: UIColor(red: 0.72, green: 0.72, blue: 0.78, alpha: 1),
        accentGradientTop: UIColor(red: 0.30, green: 0.24, blue: 0.10, alpha: 1),
        accentGradientBottom: UIColor(red: 0.12, green: 0.10, blue: 0.14, alpha: 1)
    )
}

final class ThemeManager {
    static let shared = ThemeManager()
    private(set) var palette: MD3Palette = .defaultDark

    private init() {}

    func updateFromCover(_ image: UIImage?) {
        guard let image = image else { return }
        DispatchQueue.global(qos: .userInitiated).async {
            let dominant = self.extractAccentColor(from: image)
            var h: CGFloat = 0, s: CGFloat = 0, b: CGFloat = 0, a: CGFloat = 0
            dominant.getHue(&h, saturation: &s, brightness: &b, alpha: &a)

            let primarySat = max(0.45, min(0.85, s))
            let primary = UIColor(hue: h, saturation: primarySat, brightness: 0.92, alpha: 1)
            let primaryContainer = UIColor(hue: h, saturation: max(0.35, primarySat * 0.8), brightness: 0.32, alpha: 1)
            let onPrimaryContainer = UIColor(hue: h, saturation: 0.25, brightness: 0.96, alpha: 1)
            let bg = UIColor(hue: h, saturation: 0.18, brightness: 0.08, alpha: 1)
            let surface = UIColor(hue: h, saturation: 0.18, brightness: 0.12, alpha: 1)
            let surfaceContainer = UIColor(hue: h, saturation: 0.18, brightness: 0.16, alpha: 1)
            let surfaceContainerHigh = UIColor(hue: h, saturation: 0.18, brightness: 0.22, alpha: 1)
            let gradTop = UIColor(hue: h, saturation: max(0.4, s * 0.8), brightness: 0.42, alpha: 1)
            let gradBottom = UIColor(hue: (h + 0.08).truncatingRemainder(dividingBy: 1.0), saturation: 0.35, brightness: 0.18, alpha: 1)

            let newPalette = MD3Palette(
                background: bg,
                surface: surface,
                surfaceContainer: surfaceContainer,
                surfaceContainerHigh: surfaceContainerHigh,
                primary: primary,
                onPrimary: UIColor(red: 0.08, green: 0.08, blue: 0.10, alpha: 1),
                primaryContainer: primaryContainer,
                onPrimaryContainer: onPrimaryContainer,
                secondaryContainer: UIColor(hue: h, saturation: 0.22, brightness: 0.25, alpha: 1),
                onSurface: UIColor(red: 0.95, green: 0.95, blue: 0.97, alpha: 1),
                onSurfaceVariant: UIColor(red: 0.74, green: 0.74, blue: 0.80, alpha: 1),
                accentGradientTop: gradTop,
                accentGradientBottom: gradBottom
            )
            DispatchQueue.main.async {
                self.palette = newPalette
                NotificationCenter.default.post(name: .themeDidChange, object: nil)
            }
        }
    }

    private func extractAccentColor(from image: UIImage) -> UIColor {
        let size = CGSize(width: 24, height: 24)
        UIGraphicsBeginImageContextWithOptions(size, true, 1)
        image.draw(in: CGRect(origin: .zero, size: size))
        let resized = UIGraphicsGetImageFromCurrentImageContext()
        UIGraphicsEndImageContext()

        guard let cg = resized?.cgImage,
              let data = cg.dataProvider?.data,
              let ptr = CFDataGetBytePtr(data) else {
            return MD3Palette.defaultDark.primary
        }

        let length = CFDataGetLength(data)
        var bestColor = MD3Palette.defaultDark.primary
        var bestScore: CGFloat = -1

        var i = 0
        while i + 3 < length {
            let r = CGFloat(ptr[i]) / 255.0
            let g = CGFloat(ptr[i + 1]) / 255.0
            let b = CGFloat(ptr[i + 2]) / 255.0
            let color = UIColor(red: r, green: g, blue: b, alpha: 1)
            var h: CGFloat = 0, s: CGFloat = 0, br: CGFloat = 0, a: CGFloat = 0
            color.getHue(&h, saturation: &s, brightness: &br, alpha: &a)
            let score = s * (1.0 - abs(br - 0.55))
            if score > bestScore && br > 0.15 && br < 0.92 {
                bestScore = score
                bestColor = color
            }
            i += 4
        }
        return bestColor
    }
}
