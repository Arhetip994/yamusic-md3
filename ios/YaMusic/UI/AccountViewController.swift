import UIKit

final class AccountViewController: UIViewController {
    var onSignOut: (() -> Void)?

    private let avatarView = UIView()
    private let initialsLabel = UILabel()
    private let nameLabel = UILabel()
    private let statusLabel = UILabel()
    private let qualitySeg = UISegmentedControl(items: ["Обычное", "Высокое", "FLAC"])
    private let logoutButton = UIButton(type: .system)

    override func viewDidLoad() {
        super.viewDidLoad()
        title = "Аккаунт"
        setupUI()
        applyTheme()
        updateInfo()

        NotificationCenter.default.addObserver(self, selector: #selector(applyTheme), name: .themeDidChange, object: nil)
        NotificationCenter.default.addObserver(self, selector: #selector(updateInfo), name: .libraryDidChange, object: nil)
    }

    private func setupUI() {
        avatarView.layer.cornerRadius = 40
        initialsLabel.font = .systemFont(ofSize: 28, weight: .bold)
        initialsLabel.textAlignment = .center
        avatarView.addSubview(initialsLabel)
        initialsLabel.translatesAutoresizingMaskIntoConstraints = false

        nameLabel.font = .systemFont(ofSize: 22, weight: .bold)
        nameLabel.textAlignment = .center
        statusLabel.font = .systemFont(ofSize: 14)
        statusLabel.textAlignment = .center

        let q = AudioPlayer.shared.quality
        qualitySeg.selectedSegmentIndex = q == "normal" ? 0 : (q == "high" ? 1 : 2)
        qualitySeg.addTarget(self, action: #selector(qualityChanged), for: .valueChanged)

        logoutButton.setTitle("Выйти из аккаунта", for: .normal)
        logoutButton.setTitleColor(UIColor(red: 1.0, green: 0.42, blue: 0.42, alpha: 1), for: .normal)
        logoutButton.titleLabel?.font = .systemFont(ofSize: 16, weight: .semibold)
        logoutButton.layer.cornerRadius = 22
        logoutButton.addTarget(self, action: #selector(signOutTapped), for: .touchUpInside)

        let stack = UIStackView(arrangedSubviews: [avatarView, nameLabel, statusLabel, qualitySeg, logoutButton])
        stack.axis = .vertical
        stack.spacing = 16
        stack.alignment = .center
        stack.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(stack)

        NSLayoutConstraint.activate([
            stack.topAnchor.constraint(equalTo: view.safeAreaLayoutGuide.topAnchor, constant: 40),
            stack.leadingAnchor.constraint(equalTo: view.leadingAnchor, constant: 28),
            stack.trailingAnchor.constraint(equalTo: view.trailingAnchor, constant: -28),
            avatarView.widthAnchor.constraint(equalToConstant: 80),
            avatarView.heightAnchor.constraint(equalToConstant: 80),
            initialsLabel.centerXAnchor.constraint(equalTo: avatarView.centerXAnchor),
            initialsLabel.centerYAnchor.constraint(equalTo: avatarView.centerYAnchor),
            qualitySeg.widthAnchor.constraint(equalTo: stack.widthAnchor),
            logoutButton.widthAnchor.constraint(equalTo: stack.widthAnchor),
            logoutButton.heightAnchor.constraint(equalToConstant: 48)
        ])
    }

    @objc private func applyTheme() {
        let p = ThemeManager.shared.palette
        view.backgroundColor = p.background
        avatarView.backgroundColor = p.primaryContainer
        initialsLabel.textColor = p.onPrimaryContainer
        nameLabel.textColor = p.onSurface
        statusLabel.textColor = p.onSurfaceVariant
        qualitySeg.tintColor = p.primary
        logoutButton.backgroundColor = p.surfaceContainer
    }

    @objc private func updateInfo() {
        if let acc = AudioPlayer.shared.account {
            nameLabel.text = acc.displayName
            statusLabel.text = acc.plus ? "Яндекс Плюс активен" : "Без подписки Плюс"
            let chars = acc.displayName.split(separator: " ").prefix(2).compactMap { $0.first }
            initialsLabel.text = chars.isEmpty ? "Я" : String(chars).uppercased()
        } else {
            nameLabel.text = "Загрузка..."
            statusLabel.text = ""
            initialsLabel.text = "Я"
        }
    }

    @objc private func qualityChanged() {
        let map = ["normal", "high", "lossless"]
        AudioPlayer.shared.quality = map[qualitySeg.selectedSegmentIndex]
    }

    @objc private func signOutTapped() {
        AudioPlayer.shared.pause()
        YandexApi.shared.token = nil
        onSignOut?()
    }
}
