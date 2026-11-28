import UIKit

final class NowPlayingViewController: UIViewController, UITableViewDataSource, UITableViewDelegate {
    private let bgGradient = CAGradientLayer()
    private let dragHandle = UIView()
    private let tabControl = UISegmentedControl(items: ["Обложка", "Текст", "Очередь"])
    private let closeButton = UIButton(type: .system)

    // Cover pane
    private let coverContainer = UIView()
    private let coverImageView = UIImageView()
    private let titleLabel = UILabel()
    private let artistLabel = UILabel()
    private let likeButton = UIButton(type: .system)

    // Lyrics & Queue
    private let lyricsTable = UITableView()
    private let queueTable = UITableView()
    private let quoteButton = UIButton(type: .system)
    private let selectionBar = UIView()
    private let selectionLabel = UILabel()
    private let cancelSelectBtn = UIButton(type: .system)
    private let createCardBtn = UIButton(type: .system)

    // Controls
    private let slider = UISlider()
    private let posLabel = UILabel()
    private let durLabel = UILabel()
    private let prevButton = UIButton(type: .system)
    private let playButton = UIButton(type: .system)
    private let nextButton = UIButton(type: .system)

    private var lyrics: [LyricLine] = []
    private var loadedTrackId: String = ""
    private var isLoadingLyrics = false
    private var activeLyricIdx: Int = -1
    private var selectionMode = false
    private var selectedIndices: Set<Int> = []
    private var isDraggingSlider = false

    override func viewDidLoad() {
        super.viewDidLoad()
        setupUI()
        setupSwipeDown()
        applyTheme()
        updateUI()

        NotificationCenter.default.addObserver(self, selector: #selector(applyTheme), name: .themeDidChange, object: nil)
        NotificationCenter.default.addObserver(self, selector: #selector(updateUI), name: .playerStateChanged, object: nil)
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        bgGradient.frame = view.bounds
    }

    private func setupSwipeDown() {
        let pan = UIPanGestureRecognizer(target: self, action: #selector(handlePan(_:)))
        view.addGestureRecognizer(pan)
    }

    @objc private func handlePan(_ gr: UIPanGestureRecognizer) {
        let translation = gr.translation(in: view)
        let velocity = gr.velocity(in: view)
        switch gr.state {
        case .changed:
            if translation.y > 0 {
                view.transform = CGAffineTransform(translationX: 0, y: translation.y)
            }
        case .ended, .cancelled:
            if translation.y > 140 || velocity.y > 800 {
                dismiss(animated: true)
            } else {
                UIView.animate(withDuration: 0.3, delay: 0, usingSpringWithDamping: 0.85, initialSpringVelocity: 0.5, options: .curveEaseOut) {
                    self.view.transform = .identity
                }
            }
        default: break
        }
    }

    private func setupUI() {
        view.layer.insertSublayer(bgGradient, at: 0)

        dragHandle.layer.cornerRadius = 2.5
        dragHandle.backgroundColor = UIColor.white.withAlphaComponent(0.35)
        dragHandle.translatesAutoresizingMaskIntoConstraints = false

        closeButton.setImage(YMIcons.chevronDown(size: 24, color: .white), for: .normal)
        closeButton.addTarget(self, action: #selector(closeTapped), for: .touchUpInside)
        closeButton.translatesAutoresizingMaskIntoConstraints = false

        tabControl.selectedSegmentIndex = 0
        tabControl.addTarget(self, action: #selector(tabChanged), for: .valueChanged)
        tabControl.translatesAutoresizingMaskIntoConstraints = false

        // Cover Pane
        coverContainer.translatesAutoresizingMaskIntoConstraints = false
        coverImageView.layer.cornerRadius = 24
        coverImageView.clipsToBounds = true
        coverImageView.contentMode = .scaleAspectFill
        coverImageView.translatesAutoresizingMaskIntoConstraints = false

        titleLabel.font = .systemFont(ofSize: 22, weight: .bold)
        artistLabel.font = .systemFont(ofSize: 16)
        likeButton.addTarget(self, action: #selector(likeTapped), for: .touchUpInside)
        likeButton.translatesAutoresizingMaskIntoConstraints = false

        let metaStack = UIStackView(arrangedSubviews: [titleLabel, artistLabel])
        metaStack.axis = .vertical
        metaStack.spacing = 4

        let metaRow = UIStackView(arrangedSubviews: [metaStack, likeButton])
        metaRow.axis = .horizontal
        metaRow.alignment = .center
        metaRow.spacing = 12
        metaRow.translatesAutoresizingMaskIntoConstraints = false

        coverContainer.addSubview(coverImageView)
        coverContainer.addSubview(metaRow)

        // Lyrics & Queue
        lyricsTable.dataSource = self
        lyricsTable.delegate = self
        lyricsTable.separatorStyle = .none
        lyricsTable.backgroundColor = .clear
        lyricsTable.isHidden = true
        lyricsTable.translatesAutoresizingMaskIntoConstraints = false
        lyricsTable.contentInset = UIEdgeInsets(top: 24, left: 0, bottom: 80, right: 0)

        let longPress = UILongPressGestureRecognizer(target: self, action: #selector(handleLyricsLongPress(_:)))
        lyricsTable.addGestureRecognizer(longPress)

        queueTable.dataSource = self
        queueTable.delegate = self
        queueTable.separatorStyle = .none
        queueTable.backgroundColor = .clear
        queueTable.isHidden = true
        queueTable.translatesAutoresizingMaskIntoConstraints = false

        quoteButton.setTitle("  Цитата", for: .normal)
        quoteButton.setImage(YMIcons.share(size: 16, color: .white), for: .normal)
        quoteButton.titleLabel?.font = .systemFont(ofSize: 14, weight: .semibold)
        quoteButton.layer.cornerRadius = 18
        quoteButton.contentEdgeInsets = UIEdgeInsets(top: 8, left: 14, bottom: 8, right: 14)
        quoteButton.addTarget(self, action: #selector(quoteTapped), for: .touchUpInside)
        quoteButton.isHidden = true
        quoteButton.translatesAutoresizingMaskIntoConstraints = false

        selectionBar.layer.cornerRadius = 22
        selectionBar.isHidden = true
        selectionBar.translatesAutoresizingMaskIntoConstraints = false

        cancelSelectBtn.setTitle("Отмена", for: .normal)
        cancelSelectBtn.addTarget(self, action: #selector(cancelSelection), for: .touchUpInside)

        selectionLabel.font = .systemFont(ofSize: 14, weight: .medium)
        selectionLabel.textAlignment = .center

        createCardBtn.setTitle("Карточка", for: .normal)
        createCardBtn.titleLabel?.font = .systemFont(ofSize: 14, weight: .bold)
        createCardBtn.layer.cornerRadius = 16
        createCardBtn.contentEdgeInsets = UIEdgeInsets(top: 6, left: 12, bottom: 6, right: 12)
        createCardBtn.addTarget(self, action: #selector(openCardTapped), for: .touchUpInside)

        let selStack = UIStackView(arrangedSubviews: [cancelSelectBtn, selectionLabel, createCardBtn])
        selStack.axis = .horizontal
        selStack.alignment = .center
        selStack.distribution = .equalSpacing
        selStack.translatesAutoresizingMaskIntoConstraints = false
        selectionBar.addSubview(selStack)

        // Controls
        slider.addTarget(self, action: #selector(sliderDown), for: .touchDown)
        slider.addTarget(self, action: #selector(sliderUp), for: [.touchUpInside, .touchUpOutside])
        slider.translatesAutoresizingMaskIntoConstraints = false

        posLabel.font = .monospacedDigitSystemFont(ofSize: 12, weight: .medium)
        durLabel.font = .monospacedDigitSystemFont(ofSize: 12, weight: .medium)
        durLabel.textAlignment = .right

        let timeRow = UIStackView(arrangedSubviews: [posLabel, durLabel])
        timeRow.axis = .horizontal
        timeRow.distribution = .fillEqually
        timeRow.translatesAutoresizingMaskIntoConstraints = false

        prevButton.addTarget(self, action: #selector(prevTapped), for: .touchUpInside)
        playButton.layer.cornerRadius = 34
        playButton.addTarget(self, action: #selector(playTapped), for: .touchUpInside)
        nextButton.addTarget(self, action: #selector(nextTapped), for: .touchUpInside)

        [prevButton, playButton, nextButton].forEach { $0.translatesAutoresizingMaskIntoConstraints = false }
        let controlsRow = UIStackView(arrangedSubviews: [prevButton, playButton, nextButton])
        controlsRow.axis = .horizontal
        controlsRow.alignment = .center
        controlsRow.spacing = 28
        controlsRow.translatesAutoresizingMaskIntoConstraints = false

        view.addSubview(dragHandle)
        view.addSubview(closeButton)
        view.addSubview(tabControl)
        view.addSubview(coverContainer)
        view.addSubview(lyricsTable)
        view.addSubview(queueTable)
        view.addSubview(quoteButton)
        view.addSubview(selectionBar)
        view.addSubview(slider)
        view.addSubview(timeRow)
        view.addSubview(controlsRow)

        NSLayoutConstraint.activate([
            dragHandle.topAnchor.constraint(equalTo: view.safeAreaLayoutGuide.topAnchor, constant: 8),
            dragHandle.centerXAnchor.constraint(equalTo: view.centerXAnchor),
            dragHandle.widthAnchor.constraint(equalToConstant: 40),
            dragHandle.heightAnchor.constraint(equalToConstant: 5),

            closeButton.topAnchor.constraint(equalTo: dragHandle.bottomAnchor, constant: 8),
            closeButton.leadingAnchor.constraint(equalTo: view.leadingAnchor, constant: 16),
            closeButton.widthAnchor.constraint(equalToConstant: 36),
            closeButton.heightAnchor.constraint(equalToConstant: 36),

            tabControl.centerYAnchor.constraint(equalTo: closeButton.centerYAnchor),
            tabControl.centerXAnchor.constraint(equalTo: view.centerXAnchor),
            tabControl.widthAnchor.constraint(equalToConstant: 230),

            coverContainer.topAnchor.constraint(equalTo: tabControl.bottomAnchor, constant: 16),
            coverContainer.leadingAnchor.constraint(equalTo: view.leadingAnchor, constant: 24),
            coverContainer.trailingAnchor.constraint(equalTo: view.trailingAnchor, constant: -24),
            coverContainer.bottomAnchor.constraint(equalTo: slider.topAnchor, constant: -16),

            coverImageView.topAnchor.constraint(equalTo: coverContainer.topAnchor, constant: 8),
            coverImageView.centerXAnchor.constraint(equalTo: coverContainer.centerXAnchor),
            coverImageView.widthAnchor.constraint(lessThanOrEqualTo: coverContainer.widthAnchor),
            coverImageView.heightAnchor.constraint(equalTo: coverImageView.widthAnchor),
            coverImageView.bottomAnchor.constraint(lessThanOrEqualTo: metaRow.topAnchor, constant: -16),

            metaRow.leadingAnchor.constraint(equalTo: coverContainer.leadingAnchor),
            metaRow.trailingAnchor.constraint(equalTo: coverContainer.trailingAnchor),
            metaRow.bottomAnchor.constraint(equalTo: coverContainer.bottomAnchor),
            likeButton.widthAnchor.constraint(equalToConstant: 36),
            likeButton.heightAnchor.constraint(equalToConstant: 36),

            lyricsTable.topAnchor.constraint(equalTo: tabControl.bottomAnchor, constant: 12),
            lyricsTable.leadingAnchor.constraint(equalTo: view.leadingAnchor, constant: 16),
            lyricsTable.trailingAnchor.constraint(equalTo: view.trailingAnchor, constant: -16),
            lyricsTable.bottomAnchor.constraint(equalTo: slider.topAnchor, constant: -12),

            queueTable.topAnchor.constraint(equalTo: lyricsTable.topAnchor),
            queueTable.leadingAnchor.constraint(equalTo: lyricsTable.leadingAnchor),
            queueTable.trailingAnchor.constraint(equalTo: lyricsTable.trailingAnchor),
            queueTable.bottomAnchor.constraint(equalTo: lyricsTable.bottomAnchor),

            quoteButton.trailingAnchor.constraint(equalTo: lyricsTable.trailingAnchor, constant: -4),
            quoteButton.bottomAnchor.constraint(equalTo: lyricsTable.bottomAnchor, constant: -8),

            selectionBar.leadingAnchor.constraint(equalTo: lyricsTable.leadingAnchor),
            selectionBar.trailingAnchor.constraint(equalTo: lyricsTable.trailingAnchor),
            selectionBar.bottomAnchor.constraint(equalTo: lyricsTable.bottomAnchor, constant: -8),
            selectionBar.heightAnchor.constraint(equalToConstant: 48),
            selStack.leadingAnchor.constraint(equalTo: selectionBar.leadingAnchor, constant: 12),
            selStack.trailingAnchor.constraint(equalTo: selectionBar.trailingAnchor, constant: -12),
            selStack.centerYAnchor.constraint(equalTo: selectionBar.centerYAnchor),

            slider.leadingAnchor.constraint(equalTo: view.leadingAnchor, constant: 24),
            slider.trailingAnchor.constraint(equalTo: view.trailingAnchor, constant: -24),
            slider.bottomAnchor.constraint(equalTo: timeRow.topAnchor, constant: -2),

            timeRow.leadingAnchor.constraint(equalTo: slider.leadingAnchor),
            timeRow.trailingAnchor.constraint(equalTo: slider.trailingAnchor),
            timeRow.bottomAnchor.constraint(equalTo: controlsRow.topAnchor, constant: -14),

            controlsRow.centerXAnchor.constraint(equalTo: view.centerXAnchor),
            controlsRow.bottomAnchor.constraint(equalTo: view.safeAreaLayoutGuide.bottomAnchor, constant: -20),
            playButton.widthAnchor.constraint(equalToConstant: 68),
            playButton.heightAnchor.constraint(equalToConstant: 68),
            prevButton.widthAnchor.constraint(equalToConstant: 44),
            prevButton.heightAnchor.constraint(equalToConstant: 44),
            nextButton.widthAnchor.constraint(equalToConstant: 44),
            nextButton.heightAnchor.constraint(equalToConstant: 44)
        ])
    }

    @objc private func applyTheme() {
        let p = ThemeManager.shared.palette
        view.backgroundColor = p.background
        bgGradient.colors = [p.accentGradientTop.cgColor, p.background.cgColor]
        bgGradient.locations = [0, 0.8]
        tabControl.tintColor = p.primary
        titleLabel.textColor = p.onSurface
        artistLabel.textColor = p.onSurfaceVariant
        slider.tintColor = p.primary
        posLabel.textColor = p.onSurfaceVariant
        durLabel.textColor = p.onSurfaceVariant
        playButton.backgroundColor = p.primary
        playButton.tintColor = p.onPrimary
        prevButton.tintColor = p.onSurface
        nextButton.tintColor = p.onSurface
        closeButton.tintColor = p.onSurface
        quoteButton.backgroundColor = p.surfaceContainerHigh
        quoteButton.setTitleColor(p.onSurface, for: .normal)
        quoteButton.tintColor = p.primary
        selectionBar.backgroundColor = p.surfaceContainerHigh
        selectionLabel.textColor = p.onSurfaceVariant
        cancelSelectBtn.setTitleColor(p.onSurfaceVariant, for: .normal)
        createCardBtn.backgroundColor = p.primary
        createCardBtn.setTitleColor(p.onPrimary, for: .normal)
        lyricsTable.reloadData()
        queueTable.reloadData()
    }

    @objc private func updateUI() {
        let ap = AudioPlayer.shared
        let p = ThemeManager.shared.palette
        guard let track = ap.currentTrack else { return }

        titleLabel.text = track.title
        if let err = ap.lastError, !err.isEmpty {
            artistLabel.text = "Ошибка: \(err)"
            artistLabel.textColor = UIColor(red: 1.0, green: 0.45, blue: 0.45, alpha: 1)
        } else {
            artistLabel.text = track.artists
            artistLabel.textColor = p.onSurfaceVariant
        }
        let liked = ap.likedIds.contains(track.id)
        likeButton.setImage(YMIcons.heart(filled: liked, size: 24, color: p.primary), for: .normal)
        likeButton.tintColor = liked ? p.primary : p.onSurfaceVariant

        playButton.setImage(ap.isPlaying ? YMIcons.pause(size: 30, color: p.onPrimary) : YMIcons.play(size: 30, color: p.onPrimary), for: .normal)
        prevButton.setImage(YMIcons.prev(size: 26, color: p.onSurface), for: .normal)
        nextButton.setImage(YMIcons.next(size: 26, color: p.onSurface), for: .normal)

        if !isDraggingSlider {
            let dur = max(1, ap.currentDuration)
            slider.value = Float(ap.currentPosition / dur)
        }
        posLabel.text = formatTime(ap.currentPosition)
        durLabel.text = formatTime(ap.currentDuration)

        if loadedTrackId != track.id {
            loadedTrackId = track.id
            lyrics = []
            isLoadingLyrics = true
            selectionMode = false
            selectedIndices = []
            lyricsTable.reloadData()
            queueTable.reloadData()
            updateLyricsButtonsVisibility()
            ImageLoader.shared.load(track.coverUrl(size: 600)) { [weak self] img in
                self?.coverImageView.image = img
            }
            YandexApi.shared.fetchLyrics(track: track) { [weak self] lines in
                guard let self = self, self.loadedTrackId == track.id else { return }
                self.isLoadingLyrics = false
                self.lyrics = lines
                self.lyricsTable.reloadData()
                self.updateLyricsButtonsVisibility()
            }
        } else if !lyrics.isEmpty && !selectionMode {
            let newIdx = lyrics.lastIndex { $0.start <= ap.currentPosition + 0.2 } ?? 0
            if newIdx != activeLyricIdx {
                activeLyricIdx = newIdx
                lyricsTable.reloadData()
                if tabControl.selectedSegmentIndex == 1 && newIdx >= 0 && newIdx < lyrics.count {
                    lyricsTable.scrollToRow(at: IndexPath(row: newIdx, section: 0), at: .middle, animated: true)
                }
            }
        }
    }

    @objc private func tabChanged() {
        let idx = tabControl.selectedSegmentIndex
        coverContainer.isHidden = idx != 0
        lyricsTable.isHidden = idx != 1
        queueTable.isHidden = idx != 2
        updateLyricsButtonsVisibility()
    }

    private func updateLyricsButtonsVisibility() {
        let isLyrics = tabControl.selectedSegmentIndex == 1 && !lyrics.isEmpty
        quoteButton.isHidden = !isLyrics || selectionMode
        selectionBar.isHidden = !isLyrics || !selectionMode
        selectionLabel.text = "Выбрано: \(selectedIndices.count)/6"
        createCardBtn.isEnabled = !selectedIndices.isEmpty
        createCardBtn.alpha = selectedIndices.isEmpty ? 0.5 : 1.0
    }

    @objc private func handleLyricsLongPress(_ gr: UILongPressGestureRecognizer) {
        guard gr.state == .began else { return }
        let pt = gr.location(in: lyricsTable)
        if let ip = lyricsTable.indexPathForRow(at: pt), !lyrics[ip.row].isGap {
            selectionMode = true
            selectedIndices = [ip.row]
            updateLyricsButtonsVisibility()
            lyricsTable.reloadData()
        }
    }

    @objc private func quoteTapped() {
        selectionMode = true
        if activeLyricIdx >= 0 && activeLyricIdx < lyrics.count && !lyrics[activeLyricIdx].isGap {
            selectedIndices = [activeLyricIdx]
        } else {
            selectedIndices = []
        }
        updateLyricsButtonsVisibility()
        lyricsTable.reloadData()
    }

    @objc private func cancelSelection() {
        selectionMode = false
        selectedIndices = []
        updateLyricsButtonsVisibility()
        lyricsTable.reloadData()
    }

    @objc private func openCardTapped() {
        guard let track = AudioPlayer.shared.currentTrack, !selectedIndices.isEmpty else { return }
        let texts = selectedIndices.sorted().compactMap { idx -> String? in
            let t = lyrics[idx].text.trimmingCharacters(in: .whitespaces)
            return t.isEmpty ? nil : t
        }
        guard !texts.isEmpty else { return }
        let cardVC = LyricsCardViewController(track: track, lines: texts)
        present(cardVC, animated: true)
    }

    // MARK: - TableView (Lyrics & Queue)

    func tableView(_ tableView: UITableView, numberOfRowsInSection section: Int) -> Int {
        if tableView == lyricsTable {
            return lyrics.isEmpty ? 1 : lyrics.count
        }
        return AudioPlayer.shared.queue.count
    }

    func tableView(_ tableView: UITableView, cellForRowAt indexPath: IndexPath) -> UITableViewCell {
        let p = ThemeManager.shared.palette
        if tableView == lyricsTable {
            let cell = UITableViewCell(style: .default, reuseIdentifier: nil)
            cell.backgroundColor = .clear
            cell.selectionStyle = .none
            if lyrics.isEmpty {
                cell.textLabel?.text = isLoadingLyrics ? "Загрузка текста..." : "Текст песни не найден"
                cell.textLabel?.textColor = p.onSurfaceVariant
                cell.textLabel?.textAlignment = .center
                return cell
            }
            let line = lyrics[indexPath.row]
            cell.textLabel?.numberOfLines = 0
            cell.textLabel?.text = line.isGap ? "•••" : line.text
            if selectionMode {
                let isSel = selectedIndices.contains(indexPath.row)
                cell.textLabel?.font = .systemFont(ofSize: 20, weight: .bold)
                cell.textLabel?.textColor = isSel ? p.onPrimaryContainer : p.onSurface.withAlphaComponent(0.45)
                cell.backgroundColor = isSel ? p.primaryContainer.withAlphaComponent(0.7) : .clear
                cell.layer.cornerRadius = 12
            } else {
                let isActive = indexPath.row == activeLyricIdx
                cell.textLabel?.font = .systemFont(ofSize: isActive ? 22 : 19, weight: .bold)
                cell.textLabel?.textColor = isActive ? p.onSurface : p.onSurface.withAlphaComponent(0.35)
            }
            return cell
        } else {
            let t = AudioPlayer.shared.queue[indexPath.row]
            let cell = tableView.dequeueReusableCell(withIdentifier: "q") ?? UITableViewCell(style: .subtitle, reuseIdentifier: "q")
            cell.backgroundColor = .clear
            cell.textLabel?.text = t.title
            cell.textLabel?.textColor = indexPath.row == AudioPlayer.shared.currentIndex ? p.primary : p.onSurface
            cell.detailTextLabel?.text = t.artists
            cell.detailTextLabel?.textColor = p.onSurfaceVariant
            return cell
        }
    }

    func tableView(_ tableView: UITableView, didSelectRowAt indexPath: IndexPath) {
        tableView.deselectRow(at: indexPath, animated: true)
        if tableView == lyricsTable {
            guard !lyrics.isEmpty else { return }
            let line = lyrics[indexPath.row]
            if selectionMode {
                guard !line.isGap else { return }
                if selectedIndices.contains(indexPath.row) {
                    selectedIndices.remove(indexPath.row)
                } else if selectedIndices.count < 6 {
                    selectedIndices.insert(indexPath.row)
                }
                updateLyricsButtonsVisibility()
                lyricsTable.reloadData()
            } else if line.start > 0 {
                AudioPlayer.shared.seek(to: line.start)
            }
        } else {
            AudioPlayer.shared.playQueue(AudioPlayer.shared.queue, startAt: indexPath.row, wave: AudioPlayer.shared.isWaveMode)
        }
    }

    // MARK: - Actions

    @objc private func closeTapped() { dismiss(animated: true) }
    @objc private func likeTapped() { if let t = AudioPlayer.shared.currentTrack { AudioPlayer.shared.toggleLike(t) } }
    @objc private func playTapped() { AudioPlayer.shared.togglePlayPause() }
    @objc private func prevTapped() { AudioPlayer.shared.previous() }
    @objc private func nextTapped() { AudioPlayer.shared.next() }
    @objc private func sliderDown() { isDraggingSlider = true }
    @objc private func sliderUp() {
        isDraggingSlider = false
        let target = Double(slider.value) * AudioPlayer.shared.currentDuration
        AudioPlayer.shared.seek(to: target)
    }

    private func formatTime(_ sec: Double) -> String {
        let s = max(0, Int(sec))
        return String(format: "%d:%02d", s / 60, s % 60)
    }
}
