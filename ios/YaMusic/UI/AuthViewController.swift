import UIKit

final class AuthViewController: UIViewController {
    var onAuthenticated: (() -> Void)?

    private let titleLabel = UILabel()
    private let subtitleLabel = UILabel()
    private let codeBox = UIView()
    private let codeLabel = UILabel()
    private let openBrowserButton = UIButton(type: .system)
    private let retryButton = UIButton(type: .system)
    private let spinner = UIActivityIndicatorView(style: .whiteLarge)

    private var deviceCode: DeviceCode?
    private var pollTimer: Timer?

    override func viewDidLoad() {
        super.viewDidLoad()
        setupUI()
        requestCode()
    }

    deinit {
        pollTimer?.invalidate()
    }

    private func setupUI() {
        let p = ThemeManager.shared.palette
        view.backgroundColor = p.background

        titleLabel.text = "YaMusic MD3"
        titleLabel.font = .systemFont(ofSize: 32, weight: .bold)
        titleLabel.textColor = p.onSurface
        titleLabel.textAlignment = .center

        subtitleLabel.text = "Войдите в аккаунт Яндекс, введя код на ya.ru/device"
        subtitleLabel.font = .systemFont(ofSize: 15)
        subtitleLabel.textColor = p.onSurfaceVariant
        subtitleLabel.textAlignment = .center
        subtitleLabel.numberOfLines = 0

        codeBox.backgroundColor = p.surfaceContainerHigh
        codeBox.layer.cornerRadius = 24

        codeLabel.text = "••••••••"
        codeLabel.font = .monospacedDigitSystemFont(ofSize: 34, weight: .bold)
        codeLabel.textColor = p.primary
        codeLabel.textAlignment = .center

        openBrowserButton.setTitle("Открыть ya.ru/device", for: .normal)
        openBrowserButton.backgroundColor = p.primary
        openBrowserButton.setTitleColor(p.onPrimary, for: .normal)
        openBrowserButton.titleLabel?.font = .systemFont(ofSize: 16, weight: .semibold)
        openBrowserButton.layer.cornerRadius = 24
        openBrowserButton.addTarget(self, action: #selector(openBrowser), for: .touchUpInside)

        retryButton.setTitle("Обновить код", for: .normal)
        retryButton.setTitleColor(p.primary, for: .normal)
        retryButton.titleLabel?.font = .systemFont(ofSize: 15, weight: .medium)
        retryButton.addTarget(self, action: #selector(requestCode), for: .touchUpInside)

        spinner.startAnimating()

        let stack = UIStackView(arrangedSubviews: [titleLabel, subtitleLabel, codeBox, openBrowserButton, retryButton])
        stack.axis = .vertical
        stack.spacing = 18
        stack.alignment = .fill
        stack.translatesAutoresizingMaskIntoConstraints = false

        view.addSubview(stack)
        codeBox.addSubview(codeLabel)
        codeBox.addSubview(spinner)
        codeLabel.translatesAutoresizingMaskIntoConstraints = false
        spinner.translatesAutoresizingMaskIntoConstraints = false

        NSLayoutConstraint.activate([
            stack.centerYAnchor.constraint(equalTo: view.centerYAnchor),
            stack.leadingAnchor.constraint(equalTo: view.leadingAnchor, constant: 28),
            stack.trailingAnchor.constraint(equalTo: view.trailingAnchor, constant: -28),
            codeBox.heightAnchor.constraint(equalToConstant: 92),
            codeLabel.centerXAnchor.constraint(equalTo: codeBox.centerXAnchor),
            codeLabel.centerYAnchor.constraint(equalTo: codeBox.centerYAnchor),
            spinner.centerXAnchor.constraint(equalTo: codeBox.centerXAnchor),
            spinner.centerYAnchor.constraint(equalTo: codeBox.centerYAnchor),
            openBrowserButton.heightAnchor.constraint(equalToConstant: 52)
        ])
    }

    @objc private func requestCode() {
        pollTimer?.invalidate()
        spinner.startAnimating()
        codeLabel.isHidden = true
        YandexApi.shared.requestDeviceCode { [weak self] res in
            guard let self = self else { return }
            self.spinner.stopAnimating()
            switch res {
            case .success(let dc):
                self.deviceCode = dc
                self.codeLabel.text = dc.user_code
                self.codeLabel.isHidden = false
                self.startPolling(dc)
            case .failure(let err):
                self.subtitleLabel.text = "Ошибка: \(err.localizedDescription)"
            }
        }
    }

    private func startPolling(_ dc: DeviceCode) {
        let interval = TimeInterval(max(2, dc.interval))
        pollTimer = Timer.scheduledTimer(withTimeInterval: interval, repeats: true) { [weak self] _ in
            guard let self = self else { return }
            YandexApi.shared.pollDeviceToken(deviceCode: dc.device_code) { res in
                if case .success(let maybeToken) = res, let token = maybeToken, !token.isEmpty {
                    self.pollTimer?.invalidate()
                    YandexApi.shared.token = token
                    AudioPlayer.shared.refreshLibrary()
                    self.onAuthenticated?()
                }
            }
        }
    }

    @objc private func openBrowser() {
        if let dc = deviceCode {
            UIPasteboard.general.string = dc.user_code
            if let url = URL(string: dc.verification_url) {
                UIApplication.shared.open(url)
            }
        }
    }
}
