import UIKit

final class MainTabBarController: UITabBarController {
    var onSignOut: (() -> Void)?

    private let miniPlayer = UIView()
    private let miniCover = UIImageView()
    private let miniTitle = UILabel()
    private let miniArtist = UILabel()
    private let miniPlayBtn = UIButton(type: .system)
    private let miniNextBtn = UIButton(type: .system)
    private var lastMiniTrackId = ""

    override func viewDidLoad() {
        super.viewDidLoad()
        setupTabs()
        setupMiniPlayer()
        applyTheme()
        updateMiniPlayer()

        NotificationCenter.default.addObserver(self, selector: #selector(applyTheme), name: .themeDidChange, object: nil)
        NotificationCenter.default.addObserver(self, selector: #selector(updateMiniPlayer), name: .playerStateChanged, object: nil)
    }

    private func setupTabs() {
        let waveVC = WaveViewController()
        waveVC.tabBarItem = UITabBarItem(title: "Волна", image: YMIcons.wave(size: 22), tag: 0)

        let collVC = UINavigationController(rootViewController: CollectionViewController())
        collVC.tabBarItem = UITabBarItem(title: "Коллекция", image: YMIcons.heart(filled: true, size: 22), tag: 1)

        let searchVC = SearchViewController()
        searchVC.tabBarItem = UITabBarItem(title: "Поиск", image: YMIcons.search(size: 22), tag: 2)

        let accVC = AccountViewController()
        accVC.onSignOut = { [weak self] in self?.onSignOut?() }
        accVC.tabBarItem = UITabBarItem(title: "Аккаунт", image: YMIcons.person(size: 22), tag: 3)

        viewControllers = [waveVC, collVC, searchVC, accVC]
    }

    private func setupMiniPlayer() {
        miniPlayer.layer.cornerRadius = 18
        miniPlayer.clipsToBounds = true
        miniPlayer.isHidden = true
        miniPlayer.translatesAutoresizingMaskIntoConstraints = false

        miniCover.layer.cornerRadius = 10
        miniCover.clipsToBounds = true
        miniCover.contentMode = .scaleAspectFill
        miniCover.translatesAutoresizingMaskIntoConstraints = false

        miniTitle.font = .systemFont(ofSize: 15, weight: .semibold)
        miniArtist.font = .systemFont(ofSize: 12)

        let textStack = UIStackView(arrangedSubviews: [miniTitle, miniArtist])
        textStack.axis = .vertical
        textStack.spacing = 2
        textStack.translatesAutoresizingMaskIntoConstraints = false

        miniPlayBtn.addTarget(self, action: #selector(miniPlayTapped), for: .touchUpInside)
        miniPlayBtn.translatesAutoresizingMaskIntoConstraints = false

        miniNextBtn.addTarget(self, action: #selector(miniNextTapped), for: .touchUpInside)
        miniNextBtn.translatesAutoresizingMaskIntoConstraints = false

        let tap = UITapGestureRecognizer(target: self, action: #selector(openNowPlaying))
        miniPlayer.addGestureRecognizer(tap)

        miniPlayer.addSubview(miniCover)
        miniPlayer.addSubview(textStack)
        miniPlayer.addSubview(miniPlayBtn)
        miniPlayer.addSubview(miniNextBtn)
        view.addSubview(miniPlayer)

        NSLayoutConstraint.activate([
            miniPlayer.leadingAnchor.constraint(equalTo: view.leadingAnchor, constant: 12),
            miniPlayer.trailingAnchor.constraint(equalTo: view.trailingAnchor, constant: -12),
            miniPlayer.bottomAnchor.constraint(equalTo: tabBar.topAnchor, constant: -8),
            miniPlayer.heightAnchor.constraint(equalToConstant: 62),

            miniCover.leadingAnchor.constraint(equalTo: miniPlayer.leadingAnchor, constant: 8),
            miniCover.centerYAnchor.constraint(equalTo: miniPlayer.centerYAnchor),
            miniCover.widthAnchor.constraint(equalToConstant: 46),
            miniCover.heightAnchor.constraint(equalToConstant: 46),

            textStack.leadingAnchor.constraint(equalTo: miniCover.trailingAnchor, constant: 10),
            textStack.centerYAnchor.constraint(equalTo: miniPlayer.centerYAnchor),
            textStack.trailingAnchor.constraint(lessThanOrEqualTo: miniPlayBtn.leadingAnchor, constant: -8),

            miniPlayBtn.trailingAnchor.constraint(equalTo: miniNextBtn.leadingAnchor, constant: -8),
            miniPlayBtn.centerYAnchor.constraint(equalTo: miniPlayer.centerYAnchor),
            miniPlayBtn.widthAnchor.constraint(equalToConstant: 36),
            miniPlayBtn.heightAnchor.constraint(equalToConstant: 36),

            miniNextBtn.trailingAnchor.constraint(equalTo: miniPlayer.trailingAnchor, constant: -10),
            miniNextBtn.centerYAnchor.constraint(equalTo: miniPlayer.centerYAnchor),
            miniNextBtn.widthAnchor.constraint(equalToConstant: 36),
            miniNextBtn.heightAnchor.constraint(equalToConstant: 36)
        ])
    }

    @objc private func applyTheme() {
        let p = ThemeManager.shared.palette
        tabBar.barTintColor = p.surface
        tabBar.tintColor = p.primary
        tabBar.unselectedItemTintColor = p.onSurfaceVariant
        miniPlayer.backgroundColor = p.surfaceContainerHigh
        miniTitle.textColor = p.onSurface
        miniArtist.textColor = p.onSurfaceVariant
        miniPlayBtn.tintColor = p.onSurface
        miniNextBtn.tintColor = p.onSurface
    }

    @objc private func updateMiniPlayer() {
        let ap = AudioPlayer.shared
        let p = ThemeManager.shared.palette
        guard let track = ap.currentTrack else {
            miniPlayer.isHidden = true
            return
        }
        miniPlayer.isHidden = false
        miniTitle.text = track.title
        miniArtist.text = track.artists
        miniPlayBtn.setImage(ap.isPlaying ? YMIcons.pause(size: 22, color: p.onSurface) : YMIcons.play(size: 22, color: p.onSurface), for: .normal)
        miniNextBtn.setImage(YMIcons.next(size: 20, color: p.onSurface), for: .normal)

        if lastMiniTrackId != track.id {
            lastMiniTrackId = track.id
            ImageLoader.shared.load(track.coverUrl(size: 200)) { [weak self] img in
                self?.miniCover.image = img
            }
        }
    }

    @objc private func miniPlayTapped() { AudioPlayer.shared.togglePlayPause() }
    @objc private func miniNextTapped() { AudioPlayer.shared.next() }
    @objc private func openNowPlaying() {
        let vc = NowPlayingViewController()
        vc.modalPresentationStyle = .fullScreen
        present(vc, animated: true)
    }
}
