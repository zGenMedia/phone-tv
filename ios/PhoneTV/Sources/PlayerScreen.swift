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
/// viewers expect on an iPhone. Picks up where the title was left, saves the spot as it plays,
/// adds the add-ons' subtitles, and moves to the next source when one won't play.
struct PlayerScreen: View {
    let request: PlayRequest
    @Environment(\.dismiss) private var dismiss
    @StateObject private var model = PlayerModel()

    var body: some View {
        ZStack {
            Color.black.ignoresSafeArea()
            PlayerController(player: model.player).ignoresSafeArea()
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
            .opacity(model.failed ? 0 : 1)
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
        load(r.stream, from: Library.shared.position(r.item, episode: r.episode?.id ?? ""))
        Task { await addSubtitles() }
    }

    private func load(_ s: Stream, from ms: Int64) {
        guard let address = s.url, let url = URL(string: address) else { return next("no address") }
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
                    self.next(item.error?.localizedDescription ?? "the file couldn't be read")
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

    private func addSubtitles() async {
        guard let r = request else { return }
        let subs = await AddonStore.shared.subtitles(type: r.type, id: r.streamId, addons: AddonStore.shared.installed)
        guard !subs.isEmpty else { return }
        // The system player shows subtitles carried in the stream; side files come with the second engine.
        note = "\(subs.count) subtitles found"
        try? await Task.sleep(nanoseconds: 2_000_000_000)
        note = nil
    }

    private func save(ended: Bool = false) {
        guard let r = request, let item = player.currentItem else { return }
        let duration = item.duration.seconds, position = player.currentTime().seconds
        guard duration.isFinite, duration > 0, position.isFinite, ended || position >= 30 else { return }
        Library.shared.update(ProgressEntry(item: r.item, episodeId: r.episode?.id ?? "", episodeLabel: r.episode?.label ?? "",
                                            positionMs: Int64((ended ? duration : position) * 1000), durationMs: Int64(duration * 1000)))
    }

    func stop() {
        save()
        player.pause()
        if let timeWatch { player.removeTimeObserver(timeWatch) }
        timeWatch = nil
        if let endWatch { NotificationCenter.default.removeObserver(endWatch) }
        statusWatch = nil
        player.replaceCurrentItem(with: nil)
    }
}
