import UIKit

final class LyricsCardViewController: UIViewController {
    private let track: Track
    private let lines: [String]
    private var coverImage: UIImage?

    private let cardContainer = UIView()
    private let cardGradient = CAGradientLayer()
    private let coverView = UIImageView()
    private let titleLabel = UILabel()
    private let artistLabel = UILabel()
    private let lyricsStack = UIStackView()
    private let footerLabel = UILabel()

    private let stylesRow = UIStackView()
    private let saveButton = UIButton(type: .system)
    private let shareButton = UIButton(type: .system)
    private var selectedStyleIdx = 0

    private struct CardStyle {
        let top: UIColor
        let bottom: UIColor
        let text: UIColor
        let subtext: UIColor
    }

    private var styles: [CardStyle] {
        let p = ThemeManager.shared.palette
        return [
            CardStyle(top: p.accentGradientTop, bottom: p.accentGradientBottom, text: .white, subtext: UIColor.white.withAlphaComponent(0.78)),
            CardStyle(top: p.primary, bottom: p.primaryContainer, text: p.onPrimary, subtext: p.onPrimary.withAlphaComponent(0.75)),
            CardStyle(top: UIColor(red: 0.12, green: 0.12, blue: 0.15, alpha: 1), bottom: UIColor(red: 0.05, green: 0.05, blue: 0.07, alpha: 1), text: .white, subtext: UIColor.white.withAlphaComponent(0.65)),
            CardStyle(top: UIColor(red: 0.99, green: 0.98, blue: 0.96, alpha: 1), bottom: UIColor(red: 0.92, green: 0.90, blue: 0.86, alpha: 1), text: UIColor(red: 0.09, green: 0.09, blue: 0.11, alpha: 1), subtext: UIColor(red: 0.35, green: 0.35, blue: 0.40, alpha: 1)),
            CardStyle(top: p.primaryContainer, bottom: p.secondaryContainer, text: p.onPrimaryContainer, subtext: p.onPrimaryContainer.withAlphaComponent(0.75))
        ]
    }

    init(track: Track, lines: [String]) {
        self.track = track
        self.lines = lines
        super.init(nibName: nil, bundle: nil)
    }

    required init?(coder: NSCoder) { fatalError() }

    override func viewDidLoad() {
        super.viewDidLoad()
        setupUI()
        applyStyle(0)
        ImageLoader.shared.load(track.coverUrl(size: 600)) { [weak self] img in
            self?.coverImage = img
            self?.coverView.image = img
        }
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        cardGradient.frame = cardContainer.bounds
    }

    private func setupUI() {
        let p = ThemeManager.shared.palette
        view.backgroundColor = p.surface

        let closeBtn = UIButton(type: .system)
        closeBtn.setTitle("Закрыть", for: .normal)
        closeBtn.setTitleColor(p.primary, for: .normal)
        closeBtn.addTarget(self, action: #selector(dismissSelf), for: .touchUpInside)
        closeBtn.translatesAutoresizingMaskIntoConstraints = false

        let headerTitle = UILabel()
        headerTitle.text = "Карточка с текстом"
        headerTitle.font = .systemFont(ofSize: 17, weight: .semibold)
        headerTitle.textColor = p.onSurface
        headerTitle.translatesAutoresizingMaskIntoConstraints = false

        cardContainer.layer.cornerRadius = 26
        cardContainer.clipsToBounds = true
        cardGradient.startPoint = CGPoint(x: 0, y: 0)
        cardGradient.endPoint = CGPoint(x: 1, y: 1)
        cardContainer.layer.insertSublayer(cardGradient, at: 0)
        cardContainer.translatesAutoresizingMaskIntoConstraints = false

        coverView.layer.cornerRadius = 12
        coverView.clipsToBounds = true
        coverView.contentMode = .scaleAspectFill
        coverView.backgroundColor = UIColor.white.withAlphaComponent(0.1)
        coverView.translatesAutoresizingMaskIntoConstraints = false

        titleLabel.text = track.title
        titleLabel.font = .systemFont(ofSize: 16, weight: .bold)
        titleLabel.numberOfLines = 1

        artistLabel.text = track.artists
        artistLabel.font = .systemFont(ofSize: 13)
        artistLabel.numberOfLines = 1

        let metaStack = UIStackView(arrangedSubviews: [titleLabel, artistLabel])
        metaStack.axis = .vertical
        metaStack.spacing = 2

        let topRow = UIStackView(arrangedSubviews: [coverView, metaStack])
        topRow.axis = .horizontal
        topRow.spacing = 12
        topRow.alignment = .center

        lyricsStack.axis = .vertical
        lyricsStack.spacing = 8
        let fontSize: CGFloat = lines.count <= 2 ? 22 : (lines.count <= 4 ? 19 : 16)
        for line in lines {
            let lbl = UILabel()
            lbl.text = line
            lbl.font = .systemFont(ofSize: fontSize, weight: .bold)
            lbl.numberOfLines = 0
            lyricsStack.addArrangedSubview(lbl)
        }

        footerLabel.text = "♪ Яндекс Музыка"
        footerLabel.font = .systemFont(ofSize: 12, weight: .semibold)

        let cardInner = UIStackView(arrangedSubviews: [topRow, lyricsStack, footerLabel])
        cardInner.axis = .vertical
        cardInner.spacing = 20
        cardInner.translatesAutoresizingMaskIntoConstraints = false
        cardContainer.addSubview(cardInner)

        stylesRow.axis = .horizontal
        stylesRow.spacing = 14
        stylesRow.alignment = .center
        stylesRow.translatesAutoresizingMaskIntoConstraints = false
        for (idx, st) in styles.enumerated() {
            let dot = UIButton(type: .custom)
            dot.tag = idx
            dot.backgroundColor = st.top
            dot.layer.cornerRadius = 16
            dot.layer.borderWidth = 2
            dot.layer.borderColor = UIColor.white.withAlphaComponent(0.3).cgColor
            dot.translatesAutoresizingMaskIntoConstraints = false
            dot.widthAnchor.constraint(equalToConstant: 32).isActive = true
            dot.heightAnchor.constraint(equalToConstant: 32).isActive = true
            dot.addTarget(self, action: #selector(styleTapped(_:)), for: .touchUpInside)
            stylesRow.addArrangedSubview(dot)
        }

        saveButton.setTitle("Сохранить", for: .normal)
        saveButton.backgroundColor = p.surfaceContainerHigh
        saveButton.setTitleColor(p.onSurface, for: .normal)
        saveButton.titleLabel?.font = .systemFont(ofSize: 15, weight: .semibold)
        saveButton.layer.cornerRadius = 22
        saveButton.addTarget(self, action: #selector(saveTapped), for: .touchUpInside)

        shareButton.setTitle("Поделиться", for: .normal)
        shareButton.backgroundColor = p.primary
        shareButton.setTitleColor(p.onPrimary, for: .normal)
        shareButton.titleLabel?.font = .systemFont(ofSize: 15, weight: .semibold)
        shareButton.layer.cornerRadius = 22
        shareButton.addTarget(self, action: #selector(shareTapped), for: .touchUpInside)

        let buttonsRow = UIStackView(arrangedSubviews: [saveButton, shareButton])
        buttonsRow.axis = .horizontal
        buttonsRow.spacing = 12
        buttonsRow.distribution = .fillEqually
        buttonsRow.translatesAutoresizingMaskIntoConstraints = false

        view.addSubview(closeBtn)
        view.addSubview(headerTitle)
        view.addSubview(cardContainer)
        view.addSubview(stylesRow)
        view.addSubview(buttonsRow)

        NSLayoutConstraint.activate([
            closeBtn.topAnchor.constraint(equalTo: view.safeAreaLayoutGuide.topAnchor, constant: 12),
            closeBtn.leadingAnchor.constraint(equalTo: view.leadingAnchor, constant: 16),

            headerTitle.centerYAnchor.constraint(equalTo: closeBtn.centerYAnchor),
            headerTitle.centerXAnchor.constraint(equalTo: view.centerXAnchor),

            cardContainer.topAnchor.constraint(equalTo: headerTitle.bottomAnchor, constant: 24),
            cardContainer.leadingAnchor.constraint(equalTo: view.leadingAnchor, constant: 22),
            cardContainer.trailingAnchor.constraint(equalTo: view.trailingAnchor, constant: -22),

            cardInner.topAnchor.constraint(equalTo: cardContainer.topAnchor, constant: 22),
            cardInner.leadingAnchor.constraint(equalTo: cardContainer.leadingAnchor, constant: 22),
            cardInner.trailingAnchor.constraint(equalTo: cardContainer.trailingAnchor, constant: -22),
            cardInner.bottomAnchor.constraint(equalTo: cardContainer.bottomAnchor, constant: -22),

            coverView.widthAnchor.constraint(equalToConstant: 50),
            coverView.heightAnchor.constraint(equalToConstant: 50),

            stylesRow.topAnchor.constraint(equalTo: cardContainer.bottomAnchor, constant: 22),
            stylesRow.centerXAnchor.constraint(equalTo: view.centerXAnchor),

            buttonsRow.leadingAnchor.constraint(equalTo: view.leadingAnchor, constant: 22),
            buttonsRow.trailingAnchor.constraint(equalTo: view.trailingAnchor, constant: -22),
            buttonsRow.bottomAnchor.constraint(equalTo: view.safeAreaLayoutGuide.bottomAnchor, constant: -16),
            saveButton.heightAnchor.constraint(equalToConstant: 48),
            shareButton.heightAnchor.constraint(equalToConstant: 48)
        ])
    }

    @objc private func styleTapped(_ sender: UIButton) {
        applyStyle(sender.tag)
    }

    private func applyStyle(_ idx: Int) {
        selectedStyleIdx = idx
        let st = styles[idx]
        cardGradient.colors = [st.top.cgColor, st.bottom.cgColor]
        titleLabel.textColor = st.text
        artistLabel.textColor = st.subtext
        footerLabel.textColor = st.subtext
        for case let lbl as UILabel in lyricsStack.arrangedSubviews {
            lbl.textColor = st.text
        }
        for case let btn as UIButton in stylesRow.arrangedSubviews {
            btn.layer.borderColor = btn.tag == idx ? UIColor.white.cgColor : UIColor.white.withAlphaComponent(0.25).cgColor
            btn.layer.borderWidth = btn.tag == idx ? 3 : 1.5
        }
    }

    private func renderCardImage() -> UIImage {
        let renderer = UIGraphicsImageRenderer(bounds: cardContainer.bounds)
        return renderer.image { ctx in
            cardContainer.layer.render(in: ctx.cgContext)
        }
    }

    @objc private func saveTapped() {
        let img = renderCardImage()
        UIImageWriteToSavedPhotosAlbum(img, nil, nil, nil)
        let alert = UIAlertController(title: "Сохранено", message: "Карточка добавлена в Фото", preferredStyle: .alert)
        alert.addAction(UIAlertAction(title: "ОК", style: .default))
        present(alert, animated: true)
    }

    @objc private func shareTapped() {
        let img = renderCardImage()
        let vc = UIActivityViewController(activityItems: [img, "\(track.title) — \(track.artists)"], applicationActivities: nil)
        if let pop = vc.popoverPresentationController {
            pop.sourceView = shareButton
            pop.sourceRect = shareButton.bounds
        }
        present(vc, animated: true)
    }

    @objc private func dismissSelf() {
        dismiss(animated: true)
    }
}
