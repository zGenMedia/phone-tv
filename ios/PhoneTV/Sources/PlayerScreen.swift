import SwiftUI
import AVKit

/// What to play, and the sources to fall back on if it won't.
struct PlayRequest: Identifiable {
    let id = UUID()
    let item: MediaItem
    let episode: Episode?
    var stream: Stream
    let type: String
    let streamId: String
    var others: [Stream]
}

/// The player: the system's own (AVKit), so it has the controls, picture in picture and AirPlay
/// viewers expect on an iPhone, and the second engine (VLC) for files it can't read. Picks up
/// where the title was left, saves the spot as it plays, and moves to the next source when
/// neither can play one.
struct PlayerScreen: View {
    let request: PlayRequest
    @Environment(\.dismiss) private var dismiss
    @StateObject private var model = PlayerModel()

    var body: some View {
        ZStack {
            Color.black.ignoresSafeArea()
            if let engine = model.second {
                SecondEngineView(engine: engine) { dismiss() }
            } else {
                PlayerController(player: model.player).ignoresSafeArea()
            }
            if let note = model.note {
                VStack {
                    Text(note).font(.footnote).padding(10).background(.ultraThinMaterial, in: Capsule()).padding(.top, 40)
                    Spacer()
                }
            }
            if let e = model.nextUp {
                VStack {
                    Spacer()
                    HStack {
                        Spacer()
                        VStack(alignment: .leading, spacing: 8) {
                            Text("Next episode" + (model.countdown > 0 ? " in \(model.countdown)" : "")).font(.caption).foregroundStyle(Theme.textDim)
                            Text(e.label).font(.headline).lineLimit(2)
                            HStack {
                                Button("Play now") { model.playNext() }.buttonStyle(.borderedProminent)
                                Button("Stop") { model.cancelNext(); dismiss() }.buttonStyle(.bordered)
                            }
                        }
                        .padding(16)
                        .background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 14))
                        .padding(24)
                    }
                }
            }
            if model.failed {
                VStack(spacing: 14) {
                    Text("This couldn't be played").font(.headline)
                    Text(model.why).font(.footnote).foregroundStyle(Theme.textDim).multilineTextAlignment(.center)
                    Button("Close") { dismiss() }.buttonStyle(.borderedProminent)
                }
                .padding(24)
            }
        }
        .overlay(alignment: .topLeading) {
            Button { dismiss() } label: {
                Image(systemName: "xmark").font(.headline).padding(12).background(.ultraThinMaterial, in: Circle())
            }
            .padding(.leading, 16).padding(.top, 8)
            .opacity(model.failed || model.second != nil ? 0 : 1)
        }
        .overlay(alignment: .topTrailing) {
            Menu {
                Section(model.sleepLabel) {
                    Button("15 minutes") { model.sleep(minutes: 15) }
                    Button("30 minutes") { model.sleep(minutes: 30) }
                    Button("1 hour") { model.sleep(minutes: 60) }
                    Button("1 hour 30") { model.sleep(minutes: 90) }
                    if model.request?.episode != nil { Button("End of this episode") { model.sleepAfterThis = true; model.sleepLabel = "After this episode" } }
                    Button("Off") { model.sleep(minutes: 0) }
                }
            } label: {
                Image(systemName: model.sleepLabel == "Sleep timer" ? "moon" : "moon.fill").font(.headline).padding(12).background(.ultraThinMaterial, in: Circle())
            }
            .padding(.trailing, 16).padding(.top, 8)
            .opacity(model.failed ? 0 : 1)
        }
        .overlay(alignment: .topTrailing) {
            Button { model.saveScene() } label: {
                Image(systemName: "bookmark").font(.headline).padding(12).background(.ultraThinMaterial, in: Circle())
            }
            .padding(.trailing, 70).padding(.top, 8)
            .opacity(model.failed ? 0 : 1)
        }
        .onChange(of: model.asleep) { asleep in if asleep { dismiss() } }
        .task { model.start(request) }
        .onDisappear { model.stop() }
    }
}

struct PlayerController: UIViewControllerRepresentable {
    let player: AVPlayer
    func makeUIViewController(context: Context) -> AVPlayerViewController {
        let c = AVPlayerViewController()
        c.player = player
        c.allowsPictureInPicturePlayback = true
        #if os(iOS)
        c.canStartPictureInPictureAutomaticallyFromInline = true
        #endif
        return c
    }
    func updateUIViewController(_ c: AVPlayerViewController, context: Context) { c.player = player }
}

@MainActor
final class PlayerModel: ObservableObject {
    let player = AVPlayer()
    @Published var note: String?
    @Published var failed = false
    @Published var why = ""
    /// The second engine, while it has the film.
    @Published var second: SecondEngine?
    private var subtitles: [Subtitle] = []
    private var subtitlesAsked: Task<[Subtitle], Never>?

    private(set) var request: PlayRequest?
    @Published var nextUp: Episode?
    @Published var countdown = 0
    @Published var sleepLabel = "Sleep timer"
    @Published var asleep = false
    var sleepAfterThis = false
    private var sleepTask: Task<Void, Never>?
    private var nextTask: Task<Void, Never>?
    private var statusWatch: NSKeyValueObservation?
    private var timeWatch: Any?
    private var endWatch: NSObjectProtocol?
    private var started = false

    private var rateWatch: NSKeyValueObservation?

    func start(_ r: PlayRequest) {
        request = r
        // The room dims while the film plays and comes back up on pause.
        rateWatch = player.observe(\.timeControlStatus) { p, _ in
            let playing = p.timeControlStatus == .playing
            Task { @MainActor in Lights.playing(playing) }
        }
        timeWatch = player.addPeriodicTimeObserver(forInterval: CMTime(seconds: 15, preferredTimescale: 1), queue: .main) { [weak self] _ in
            Task { @MainActor in self?.save() }
        }
        subtitlesAsked = Task { await AddonStore.shared.subtitles(type: r.type, id: r.streamId, addons: AddonStore.shared.installed) }
        load(r.stream, from: Library.shared.position(r.item, episode: r.episode?.id ?? ""))
    }

    private func load(_ s: Stream, from ms: Int64) {
        if s.isTorrent, let hash = s.infoHash {
            // A torrent is asked of the viewer's download service first, then played as a link.
            note = "Asking " + (Debrid.signedIn.first?.name ?? "the download service") + "…"
            let w = Debrid.Wanted(hash: hash, filename: s.filename ?? "", trackers: s.sources.filter { $0.hasPrefix("tracker:") }.map { String($0.dropFirst(8)) },
                                  season: request?.episode?.season ?? 0, episode: request?.episode?.number ?? 0)
            Task {
                do {
                    var linked = s
                    linked.url = try await Debrid.link(for: w)
                    linked.infoHash = nil
                    note = nil
                    load(linked, from: ms)
                } catch {
                    note = nil
                    next(error.localizedDescription)
                }
            }
            return
        }
        guard let address = s.url, let url = URL(string: address) else { return next("no address") }
        // A kind of file the system player can't open goes straight to the second engine.
        if SecondEngine.wanted(for: s) { return toSecond(s, from: ms) }
        started = false
        var headers = s.headers
        if headers["User-Agent"] == nil && headers["user-agent"] == nil { headers["User-Agent"] = Net.userAgent }
        let asset = AVURLAsset(url: url, options: ["AVURLAssetHTTPHeaderFieldsKey": headers])
        let item = AVPlayerItem(asset: asset)
        statusWatch = item.observe(\.status, options: [.new]) { [weak self] item, _ in
            Task { @MainActor in
                guard let self else { return }
                switch item.status {
                case .readyToPlay:
                    if !self.started {
                        self.started = true
                        if ms > 0 { await self.player.seek(to: CMTime(value: ms, timescale: 1000)) }
                        self.player.play()
                    }
                case .failed:
                    // The second engine reads what the system player can't, before another source is tried.
                    self.toSecond(s, from: self.started ? Int64(self.player.currentTime().seconds * 1000) : ms,
                                  why: item.error?.localizedDescription ?? "the file couldn't be read")
                default: break
                }
            }
        }
        if let endWatch { NotificationCenter.default.removeObserver(endWatch) }
        endWatch = NotificationCenter.default.addObserver(forName: .AVPlayerItemDidPlayToEndTime, object: item, queue: .main) { [weak self] _ in
            Task { @MainActor in self?.save(ended: true); self?.ended() }
        }
        player.replaceCurrentItem(with: item)
    }

    private func toSecond(_ s: Stream, from ms: Int64, why: String = "the file couldn't be read") {
        player.replaceCurrentItem(with: nil)
        let engine = SecondEngine()
        engine.onStart = { [weak self, weak engine] ok in
            guard let self, !ok else { return }
            engine?.stop()
            self.second = nil
            self.next(why)
        }
        engine.onEnd = { [weak self] in self?.save(ended: true); self?.ended() }
        second = engine
        Task {
            let subs = await subtitlesAsked?.value ?? []
            subtitles = subs
            engine.play(s, from: ms, subtitles: subs)
        }
    }

    /// One source won't play: the next one the add-ons offered, from the same moment.
    private func next(_ reason: String) {
        guard var r = request else { return }
        if !r.others.isEmpty {
            let s = r.others.removeFirst()
            r.stream = s
            request = r
            note = "Trying the next source…"
            Task { try? await Task.sleep(nanoseconds: 2_500_000_000); note = nil }
            load(s, from: Library.shared.position(r.item, episode: r.episode?.id ?? ""))
            return
        }
        why = reason
        failed = true
    }

    private func save(ended: Bool = false) {
        guard let r = request else { return }
        let duration: Double, position: Double
        if let engine = second {
            duration = Double(engine.durationMs) / 1000
            position = Double(engine.positionMs) / 1000
        } else if let item = player.currentItem {
            duration = item.duration.seconds
            position = player.currentTime().seconds
        } else { return }
        guard duration.isFinite, duration > 0, position.isFinite, ended || position >= 30 else { return }
        Library.shared.update(ProgressEntry(item: r.item, episodeId: r.episode?.id ?? "", episodeLabel: r.episode?.label ?? "",
                                            positionMs: Int64((ended ? duration : position) * 1000), durationMs: Int64(duration * 1000)))
    }

    // ------------------------------------------------------------------ after the end

    /// A show goes on to the next episode after a short count, as on the TV; a film just closes.
    private func ended() {
        guard nextUp == nil, let r = request, r.episode != nil else { if request?.episode == nil { asleep = true }; return }
        if sleepAfterThis { asleep = true; return }
        nextTask = Task {
            var item = r.item
            guard let d = try? await Catalogs.details(&item), let e = r.episode,
                  let i = d.episodes.firstIndex(where: { $0.id == e.id }), i + 1 < d.episodes.count else { asleep = true; return }
            nextUp = d.episodes[i + 1]
            for left in stride(from: 10, through: 1, by: -1) {
                countdown = left
                try? await Task.sleep(nanoseconds: 1_000_000_000)
                if Task.isCancelled { return }
            }
            countdown = 0
            playNext()
        }
    }

    func cancelNext() { nextTask?.cancel(); nextUp = nil }

    /// Finds the next episode's sources and plays the first, keeping to the same release when the add-on marks one.
    func playNext() {
        nextTask?.cancel()
        guard let r = request, let e = nextUp else { return }
        note = "Finding " + e.label + "…"
        Task {
            var found: [Stream] = []
            for await (soFar, _) in AddonStore.shared.streams(type: r.type, id: e.id, addons: AddonStore.shared.installed) {
                found = soFar
                if let g = r.stream.bingeGroup, soFar.contains(where: { $0.bingeGroup == g && $0.playable }) { break }
            }
            let playable = found.filter(\.playable)
            let first = playable.first { $0.bingeGroup != nil && $0.bingeGroup == r.stream.bingeGroup } ?? playable.first
            guard let first else { note = nil; why = "No source for \(e.label)"; failed = true; return }
            note = nil
            nextUp = nil
            second?.stop(); second = nil
            if let timeWatch { player.removeTimeObserver(timeWatch) }
            timeWatch = nil
            start(PlayRequest(item: r.item, episode: e, stream: first, type: r.type, streamId: e.id, others: playable.filter { $0.id != first.id }))
        }
    }

    /// Saves this moment as a scene, to watch again from here.
    func saveScene() {
        guard let r = request else { return }
        let at = second.map { $0.positionMs } ?? Int64(max(0, player.currentTime().seconds) * 1000)
        Library.shared.addScene(SavedScene(item: r.item, episodeId: r.episode?.id ?? "", episodeLabel: r.episode?.label ?? "", atMs: at))
        note = "Scene saved at " + SavedScene.clock(at)
        Task { try? await Task.sleep(nanoseconds: 2_000_000_000); note = nil }
    }

    func sleep(minutes: Int) {
        sleepTask?.cancel()
        sleepAfterThis = false
        guard minutes > 0 else { sleepLabel = "Sleep timer"; return }
        sleepLabel = "Sleeping in \(minutes) min"
        sleepTask = Task {
            try? await Task.sleep(nanoseconds: UInt64(minutes) * 60_000_000_000)
            if !Task.isCancelled { player.pause(); second?.player.pause(); asleep = true }
        }
    }

    func stop() {
        Lights.playing(false)
        rateWatch = nil
        nextTask?.cancel()
        sleepTask?.cancel()
        save()
        second?.stop()
        player.pause()
        if let timeWatch { player.removeTimeObserver(timeWatch) }
        timeWatch = nil
        if let endWatch { NotificationCenter.default.removeObserver(endWatch) }
        statusWatch = nil
        player.replaceCurrentItem(with: nil)
    }
}
