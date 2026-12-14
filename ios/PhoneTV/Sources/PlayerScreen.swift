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
        c.canStartPictureInPictureAutomaticallyFromInline = true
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

    private var request: PlayRequest?
    private var statusWatch: NSKeyValueObservation?
    private var timeWatch: Any?
    private var endWatch: NSObjectProtocol?
    private var started = false

    func start(_ r: PlayRequest) {
        request = r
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
            Task { @MainActor in self?.save(ended: true) }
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
        engine.onEnd = { [weak self] in self?.save(ended: true) }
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

    func stop() {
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
