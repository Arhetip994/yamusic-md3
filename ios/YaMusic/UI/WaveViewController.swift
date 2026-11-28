import UIKit

final class WaveViewController: UIViewController {
    private let bgGradient = CAGradientLayer()
    private let titleLabel = UILabel()
    private let waveButton = UIButton(type: .system)
    private let pulseRing = UIView()
    private let coverImageView = UIImageView()
    private let trackTitleLabel = UILabel()
    private let trackArtistLabel = UILabel()

    override func viewDidLoad() {
        super.viewDidLoad()
        setupUI()
        applyTheme()
        updateState()

        NotificationCenter.default.addObserver(self, selector: #selector(applyTheme), name: .themeDidChange, object: nil)
        NotificationCenter.default.addObserver(self, selector: #selector(updateState), name: .playerStateChanged, object: nil)
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        bgGradient.frame = view.bounds
    }

    private func setupUI() {
        view.layer.insertSublayer(bgGradient, at: 0)

        titleLabel.text = "Моя волна"
        titleLabel.font = .systemFont(ofSize: 30, weight: .bold)

        pulseRing.layer.cornerRadius = 96
        pulseRing.alpha = 0.25

        waveButton.layer.cornerRadius = 80
        waveButton.titleLabel?.font = .systemFont(ofSize: 20, weight: .bold)
        waveButton.addTarget(self, action: #selector(waveTapped), for: .touchUpInside)

        coverImageView.layer.cornerRadius = 20
        coverImageView.clipsToBounds = true
        coverImageView.contentMode = .scaleAspectFill
        coverImageView.isHidden = true

        trackTitleLabel.font = .systemFont(ofSize: 18, weight: .semibold)
        trackTitleLabel.textAlignment = .center
        trackArtistLabel.font = .systemFont(ofSize: 14)
        trackArtistLabel.textAlignment = .center

        view.addSubview(titleLabel)
        view.addSubview(pulseRing)
        view.addSubview(waveButton)
        view.addSubview(coverImageView)
        view.addSubview(trackTitleLabel)
        view.addSubview(trackArtistLabel)

        [titleLabel, pulseRing, waveButton, coverImageView, trackTitleLabel, trackArtistLabel].forEach {
            $0.translatesAutoresizingMaskIntoConstraints = false
        }

        NSLayoutConstraint.activate([
            titleLabel.topAnchor.constraint(equalTo: view.safeAreaLayoutGuide.topAnchor, constant: 16),
            titleLabel.leadingAnchor.constraint(equalTo: view.leadingAnchor, constant: 20),

            pulseRing.centerXAnchor.constraint(equalTo: view.centerXAnchor),
            pulseRing.centerYAnchor.constraint(equalTo: view.centerYAnchor, constant: -36),
            pulseRing.widthAnchor.constraint(equalToConstant: 192),
            pulseRing.heightAnchor.constraint(equalToConstant: 192),

            waveButton.centerXAnchor.constraint(equalTo: pulseRing.centerXAnchor),
            waveButton.centerYAnchor.constraint(equalTo: pulseRing.centerYAnchor),
            waveButton.widthAnchor.constraint(equalToConstant: 160),
            waveButton.heightAnchor.constraint(equalToConstant: 160),

            coverImageView.topAnchor.constraint(equalTo: pulseRing.bottomAnchor, constant: 24),
            coverImageView.centerXAnchor.constraint(equalTo: view.centerXAnchor),
            coverImageView.widthAnchor.constraint(equalToConstant: 64),
            coverImageView.heightAnchor.constraint(equalToConstant: 64),

            trackTitleLabel.topAnchor.constraint(equalTo: coverImageView.bottomAnchor, constant: 12),
            trackTitleLabel.leadingAnchor.constraint(equalTo: view.leadingAnchor, constant: 28),
            trackTitleLabel.trailingAnchor.constraint(equalTo: view.trailingAnchor, constant: -28),

            trackArtistLabel.topAnchor.constraint(equalTo: trackTitleLabel.bottomAnchor, constant: 4),
            trackArtistLabel.leadingAnchor.constraint(equalTo: view.leadingAnchor, constant: 28),
            trackArtistLabel.trailingAnchor.constraint(equalTo: view.trailingAnchor, constant: -28)
        ])
    }

    @objc private func applyTheme() {
        let p = ThemeManager.shared.palette
        view.backgroundColor = p.background
        bgGradient.colors = [p.accentGradientTop.withAlphaComponent(0.55).cgColor, p.background.cgColor]
        bgGradient.locations = [0, 0.7]
        titleLabel.textColor = p.onSurface
        pulseRing.backgroundColor = p.primary
        waveButton.backgroundColor = p.primary
        waveButton.setTitleColor(p.onPrimary, for: .normal)
        waveButton.tintColor = p.onPrimary
        trackTitleLabel.textColor = p.onSurface
        trackArtistLabel.textColor = p.onSurfaceVariant
    }

    @objc private func updateState() {
        let ap = AudioPlayer.shared
        if ap.isWaveMode && ap.isPlaying {
            waveButton.setImage(YMIcons.pause(size: 36, color: ThemeManager.shared.palette.onPrimary), for: .normal)
            waveButton.setTitle(nil, for: .normal)
            startPulseAnimation()
        } else {
            waveButton.setImage(YMIcons.play(size: 36, color: ThemeManager.shared.palette.onPrimary), for: .normal)
            waveButton.setTitle("  Волна", for: .normal)
            stopPulseAnimation()
        }

        if let track = ap.currentTrack {
            coverImageView.isHidden = false
            trackTitleLabel.text = track.title
            trackArtistLabel.text = track.artists
            ImageLoader.shared.load(track.coverUrl(size: 200)) { [weak self] img in
                self?.coverImageView.image = img
            }
        } else {
            coverImageView.isHidden = true
            trackTitleLabel.text = "Нажмите, чтобы включить поток"
            trackArtistLabel.text = "Персональные рекомендации"
        }
    }

    private func startPulseAnimation() {
        guard pulseRing.layer.animation(forKey: "pulse") == nil else { return }
        let anim = CABasicAnimation(keyPath: "transform.scale")
        anim.fromValue = 0.94
        anim.toValue = 1.14
        anim.duration = 1.4
        anim.autoreverses = true
        anim.repeatCount = .infinity
        anim.timingFunction = CAMediaTimingFunction(name: .easeInEaseOut)
        pulseRing.layer.add(anim, forKey: "pulse")
    }

    private func stopPulseAnimation() {
        pulseRing.layer.removeAnimation(forKey: "pulse")
    }

    @objc private func waveTapped() {
        let ap = AudioPlayer.shared
        if ap.isWaveMode {
            ap.togglePlayPause()
        } else {
            ap.startWave()
        }
    }
}
