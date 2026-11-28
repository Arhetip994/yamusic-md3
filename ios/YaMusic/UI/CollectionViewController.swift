import UIKit

final class CollectionViewController: UIViewController, UITableViewDataSource, UITableViewDelegate {
    private let tableView = UITableView(frame: .zero, style: .plain)
    private var topExpanded = false
    private var topArtists: [ArtistListeningStat] = []

    override func viewDidLoad() {
        super.viewDidLoad()
        title = "Коллекция"
        setupTable()
        applyTheme()
        reloadData()

        NotificationCenter.default.addObserver(self, selector: #selector(applyTheme), name: .themeDidChange, object: nil)
        NotificationCenter.default.addObserver(self, selector: #selector(reloadData), name: .libraryDidChange, object: nil)
        NotificationCenter.default.addObserver(self, selector: #selector(reloadData), name: .statsDidChange, object: nil)
    }

    private func setupTable() {
        tableView.dataSource = self
        tableView.delegate = self
        tableView.separatorStyle = .none
        tableView.contentInset = UIEdgeInsets(top: 8, left: 0, bottom: 90, right: 0)
        tableView.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(tableView)
        NSLayoutConstraint.activate([
            tableView.topAnchor.constraint(equalTo: view.topAnchor),
            tableView.leadingAnchor.constraint(equalTo: view.leadingAnchor),
            tableView.trailingAnchor.constraint(equalTo: view.trailingAnchor),
            tableView.bottomAnchor.constraint(equalTo: view.bottomAnchor)
        ])
    }

    @objc private func applyTheme() {
        let p = ThemeManager.shared.palette
        view.backgroundColor = p.background
        tableView.backgroundColor = p.background
        navigationController?.navigationBar.barTintColor = p.background
        navigationController?.navigationBar.titleTextAttributes = [.foregroundColor: p.onSurface]
        navigationController?.navigationBar.tintColor = p.primary
        tableView.reloadData()
    }

    @objc private func reloadData() {
        topArtists = AudioPlayer.shared.stats.values
            .filter { $0.playedSeconds >= 10.0 }
            .sorted { $0.playedSeconds > $1.playedSeconds }
            .prefix(5)
            .map { $0 }
        tableView.reloadData()
    }

    // Sections: 0 = Liked, 1 = Top Artists (if non-empty), 2 = Playlists
    func numberOfSections(in tableView: UITableView) -> Int { 3 }

    func tableView(_ tableView: UITableView, numberOfRowsInSection section: Int) -> Int {
        switch section {
        case 0: return 1
        case 1:
            if topArtists.isEmpty { return 0 }
            return topExpanded ? 1 + topArtists.count : 1
        case 2: return AudioPlayer.shared.playlists.count
        default: return 0
        }
    }

    func tableView(_ tableView: UITableView, cellForRowAt indexPath: IndexPath) -> UITableViewCell {
        let p = ThemeManager.shared.palette
        let cell = UITableViewCell(style: .subtitle, reuseIdentifier: nil)
        cell.backgroundColor = .clear
        cell.selectionStyle = .none
        cell.textLabel?.textColor = p.onSurface
        cell.detailTextLabel?.textColor = p.onSurfaceVariant

        switch indexPath.section {
        case 0:
            let count = AudioPlayer.shared.likedTracks.count
            cell.textLabel?.text = "Мне нравится"
            cell.textLabel?.font = .systemFont(ofSize: 17, weight: .semibold)
            cell.detailTextLabel?.text = "\(count) треков"
            cell.imageView?.image = YMIcons.heart(filled: true, size: 28, color: p.primary)
            cell.imageView?.tintColor = p.primary
        case 1:
            if indexPath.row == 0 {
                let first = topArtists.first!
                cell.textLabel?.text = "Ваш топ месяца"
                cell.textLabel?.font = .systemFont(ofSize: 17, weight: .semibold)
                cell.detailTextLabel?.text = "\(first.name) · \(formatSeconds(first.playedSeconds))"
                cell.imageView?.image = YMIcons.wave(size: 26, color: p.primary)
                cell.imageView?.tintColor = p.primary
                let arrow = UILabel()
                arrow.text = topExpanded ? "▲" : "▼"
                arrow.textColor = p.onSurfaceVariant
                arrow.font = .systemFont(ofSize: 13)
                arrow.sizeToFit()
                cell.accessoryView = arrow
            } else {
                let stat = topArtists[indexPath.row - 1]
                cell.textLabel?.text = "#\(indexPath.row)  \(stat.name)"
                cell.textLabel?.font = .systemFont(ofSize: 15, weight: .medium)
                cell.detailTextLabel?.text = "\(stat.playCount) прослушиваний · \(formatSeconds(stat.playedSeconds))"
            }
        case 2:
            let pl = AudioPlayer.shared.playlists[indexPath.row]
            cell.textLabel?.text = pl.title
            cell.textLabel?.font = .systemFont(ofSize: 16, weight: .medium)
            cell.detailTextLabel?.text = "\(pl.trackCount) треков"
            cell.imageView?.image = YMIcons.wave(size: 24, color: p.onSurfaceVariant)
            cell.imageView?.tintColor = p.onSurfaceVariant
        default: break
        }
        return cell
    }

    func tableView(_ tableView: UITableView, didSelectRowAt indexPath: IndexPath) {
        switch indexPath.section {
        case 0:
            let vc = TrackListViewController(title: "Мне нравится", tracks: AudioPlayer.shared.likedTracks)
            navigationController?.pushViewController(vc, animated: true)
        case 1:
            if indexPath.row == 0 {
                topExpanded.toggle()
                tableView.reloadSections(IndexSet(integer: 1), with: .automatic)
            }
        case 2:
            let pl = AudioPlayer.shared.playlists[indexPath.row]
            let vc = TrackListViewController(title: pl.title, playlist: pl)
            navigationController?.pushViewController(vc, animated: true)
        default: break
        }
    }

    private func formatSeconds(_ sec: Double) -> String {
        let mins = Int(sec) / 60
        let hrs = mins / 60
        let rem = mins % 60
        if hrs > 0 { return "\(hrs) ч \(rem) мин" }
        if mins > 0 { return "\(mins) мин" }
        return "\(Int(sec)) с"
    }
}

final class TrackListViewController: UIViewController, UITableViewDataSource, UITableViewDelegate {
    private let tableView = UITableView()
    private var tracks: [Track]
    private var playlist: Playlist?
    private let spinner = UIActivityIndicatorView(style: .white)

    init(title: String, tracks: [Track]) {
        self.tracks = tracks
        super.init(nibName: nil, bundle: nil)
        self.title = title
    }

    init(title: String, playlist: Playlist) {
        self.tracks = []
        self.playlist = playlist
        super.init(nibName: nil, bundle: nil)
        self.title = title
    }

    required init?(coder: NSCoder) { fatalError() }

    override func viewDidLoad() {
        super.viewDidLoad()
        let p = ThemeManager.shared.palette
        view.backgroundColor = p.background
        tableView.backgroundColor = p.background
        tableView.separatorStyle = .none
        tableView.dataSource = self
        tableView.delegate = self
        tableView.contentInset = UIEdgeInsets(top: 0, left: 0, bottom: 90, right: 0)
        tableView.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(tableView)
        NSLayoutConstraint.activate([
            tableView.topAnchor.constraint(equalTo: view.topAnchor),
            tableView.leadingAnchor.constraint(equalTo: view.leadingAnchor),
            tableView.trailingAnchor.constraint(equalTo: view.trailingAnchor),
            tableView.bottomAnchor.constraint(equalTo: view.bottomAnchor)
        ])

        if let pl = playlist {
            spinner.translatesAutoresizingMaskIntoConstraints = false
            view.addSubview(spinner)
            NSLayoutConstraint.activate([
                spinner.centerXAnchor.constraint(equalTo: view.centerXAnchor),
                spinner.centerYAnchor.constraint(equalTo: view.centerYAnchor)
            ])
            spinner.startAnimating()
            YandexApi.shared.playlistTracks(uid: pl.uid, kind: pl.kind) { [weak self] res in
                self?.spinner.stopAnimating()
                if case .success(let list) = res {
                    self?.tracks = list
                    self?.tableView.reloadData()
                }
            }
        }
    }

    func tableView(_ tableView: UITableView, numberOfRowsInSection section: Int) -> Int { tracks.count }

    func tableView(_ tableView: UITableView, cellForRowAt indexPath: IndexPath) -> UITableViewCell {
        let p = ThemeManager.shared.palette
        let track = tracks[indexPath.row]
        let cell = tableView.dequeueReusableCell(withIdentifier: "track") ?? UITableViewCell(style: .subtitle, reuseIdentifier: "track")
        cell.backgroundColor = .clear
        cell.textLabel?.text = track.title
        cell.textLabel?.textColor = AudioPlayer.shared.currentTrack?.id == track.id ? p.primary : p.onSurface
        cell.textLabel?.font = .systemFont(ofSize: 16, weight: .medium)
        cell.detailTextLabel?.text = track.artists
        cell.detailTextLabel?.textColor = p.onSurfaceVariant
        return cell
    }

    func tableView(_ tableView: UITableView, didSelectRowAt indexPath: IndexPath) {
        tableView.deselectRow(at: indexPath, animated: true)
        AudioPlayer.shared.playQueue(tracks, startAt: indexPath.row)
    }
}
