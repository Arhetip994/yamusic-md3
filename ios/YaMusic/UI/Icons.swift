import UIKit

enum YMIcons {
    static func play(size: CGFloat = 28, color: UIColor = .white) -> UIImage {
        render(size: size) { ctx in
            color.setFill()
            let p = UIBezierPath()
            p.move(to: CGPoint(x: size * 0.25, y: size * 0.15))
            p.addLine(to: CGPoint(x: size * 0.85, y: size * 0.5))
            p.addLine(to: CGPoint(x: size * 0.25, y: size * 0.85))
            p.close()
            p.fill()
        }
    }

    static func pause(size: CGFloat = 28, color: UIColor = .white) -> UIImage {
        render(size: size) { _ in
            color.setFill()
            let w = size * 0.22
            let h = size * 0.66
            let y = size * 0.17
            UIBezierPath(roundedRect: CGRect(x: size * 0.22, y: y, width: w, height: h), cornerRadius: 2).fill()
            UIBezierPath(roundedRect: CGRect(x: size * 0.56, y: y, width: w, height: h), cornerRadius: 2).fill()
        }
    }

    static func next(size: CGFloat = 24, color: UIColor = .white) -> UIImage {
        render(size: size) { _ in
            color.setFill()
            let p = UIBezierPath()
            p.move(to: CGPoint(x: size * 0.18, y: size * 0.20))
            p.addLine(to: CGPoint(x: size * 0.66, y: size * 0.50))
            p.addLine(to: CGPoint(x: size * 0.18, y: size * 0.80))
            p.close()
            p.fill()
            UIBezierPath(roundedRect: CGRect(x: size * 0.72, y: size * 0.20, width: size * 0.12, height: size * 0.60), cornerRadius: 1.5).fill()
        }
    }

    static func prev(size: CGFloat = 24, color: UIColor = .white) -> UIImage {
        render(size: size) { _ in
            color.setFill()
            UIBezierPath(roundedRect: CGRect(x: size * 0.16, y: size * 0.20, width: size * 0.12, height: size * 0.60), cornerRadius: 1.5).fill()
            let p = UIBezierPath()
            p.move(to: CGPoint(x: size * 0.82, y: size * 0.20))
            p.addLine(to: CGPoint(x: size * 0.34, y: size * 0.50))
            p.addLine(to: CGPoint(x: size * 0.82, y: size * 0.80))
            p.close()
            p.fill()
        }
    }

    static func heart(filled: Bool, size: CGFloat = 22, color: UIColor = .white) -> UIImage {
        render(size: size) { _ in
            let p = UIBezierPath()
            let w = size, h = size
            p.move(to: CGPoint(x: w * 0.5, y: h * 0.85))
            p.addCurve(to: CGPoint(x: w * 0.1, y: h * 0.38),
                       controlPoint1: CGPoint(x: w * 0.2, y: h * 0.65),
                       controlPoint2: CGPoint(x: w * 0.1, y: h * 0.5))
            p.addArc(withCenter: CGPoint(x: w * 0.3, y: h * 0.32), radius: w * 0.2, startAngle: .pi, endAngle: 0, clockwise: true)
            p.addArc(withCenter: CGPoint(x: w * 0.7, y: h * 0.32), radius: w * 0.2, startAngle: .pi, endAngle: 0, clockwise: true)
            p.addCurve(to: CGPoint(x: w * 0.5, y: h * 0.85),
                       controlPoint1: CGPoint(x: w * 0.9, y: h * 0.5),
                       controlPoint2: CGPoint(x: w * 0.8, y: h * 0.65))
            p.close()
            if filled {
                color.setFill()
                p.fill()
            } else {
                color.setStroke()
                p.lineWidth = 2.0
                p.stroke()
            }
        }
    }

    static func chevronDown(size: CGFloat = 24, color: UIColor = .white) -> UIImage {
        render(size: size) { _ in
            color.setStroke()
            let p = UIBezierPath()
            p.move(to: CGPoint(x: size * 0.22, y: size * 0.36))
            p.addLine(to: CGPoint(x: size * 0.50, y: size * 0.64))
            p.addLine(to: CGPoint(x: size * 0.78, y: size * 0.36))
            p.lineWidth = 2.4
            p.lineCapStyle = .round
            p.lineJoinStyle = .round
            p.stroke()
        }
    }

    static func share(size: CGFloat = 20, color: UIColor = .white) -> UIImage {
        render(size: size) { _ in
            color.setStroke()
            let p = UIBezierPath()
            p.move(to: CGPoint(x: size * 0.5, y: size * 0.62))
            p.addLine(to: CGPoint(x: size * 0.5, y: size * 0.16))
            p.move(to: CGPoint(x: size * 0.32, y: size * 0.32))
            p.addLine(to: CGPoint(x: size * 0.5, y: size * 0.16))
            p.addLine(to: CGPoint(x: size * 0.68, y: size * 0.32))
            p.move(to: CGPoint(x: size * 0.22, y: size * 0.48))
            p.addLine(to: CGPoint(x: size * 0.22, y: size * 0.82))
            p.addLine(to: CGPoint(x: size * 0.78, y: size * 0.82))
            p.addLine(to: CGPoint(x: size * 0.78, y: size * 0.48))
            p.lineWidth = 2.0
            p.lineCapStyle = .round
            p.lineJoinStyle = .round
            p.stroke()
        }
    }

    static func wave(size: CGFloat = 22, color: UIColor = .white) -> UIImage {
        render(size: size) { _ in
            color.setStroke()
            let bars: [(CGFloat, CGFloat, CGFloat)] = [
                (0.20, 0.35, 0.65),
                (0.40, 0.20, 0.80),
                (0.60, 0.30, 0.70),
                (0.80, 0.40, 0.60)
            ]
            for (x, y1, y2) in bars {
                let p = UIBezierPath()
                p.move(to: CGPoint(x: size * x, y: size * y1))
                p.addLine(to: CGPoint(x: size * x, y: size * y2))
                p.lineWidth = 2.4
                p.lineCapStyle = .round
                p.stroke()
            }
        }
    }

    static func search(size: CGFloat = 22, color: UIColor = .white) -> UIImage {
        render(size: size) { _ in
            color.setStroke()
            let circle = UIBezierPath(ovalIn: CGRect(x: size * 0.16, y: size * 0.16, width: size * 0.50, height: size * 0.50))
            circle.lineWidth = 2.2
            circle.stroke()
            let line = UIBezierPath()
            line.move(to: CGPoint(x: size * 0.59, y: size * 0.59))
            line.addLine(to: CGPoint(x: size * 0.84, y: size * 0.84))
            line.lineWidth = 2.4
            line.lineCapStyle = .round
            line.stroke()
        }
    }

    static func person(size: CGFloat = 22, color: UIColor = .white) -> UIImage {
        render(size: size) { _ in
            color.setStroke()
            let head = UIBezierPath(ovalIn: CGRect(x: size * 0.34, y: size * 0.16, width: size * 0.32, height: size * 0.32))
            head.lineWidth = 2.2
            head.stroke()
            let body = UIBezierPath(arcCenter: CGPoint(x: size * 0.5, y: size * 0.85), radius: size * 0.30, startAngle: .pi, endAngle: 0, clockwise: true)
            body.lineWidth = 2.2
            body.lineCapStyle = .round
            body.stroke()
        }
    }

    private static func render(size: CGFloat, draw: (CGContext) -> Void) -> UIImage {
        let renderer = UIGraphicsImageRenderer(size: CGSize(width: size, height: size))
        return renderer.image { ctx in
            draw(ctx.cgContext)
        }.withRenderingMode(.alwaysTemplate)
    }
}
