import SwiftUI
#if os(tvOS)
import TVVLCKit
#else
import MobileVLCKit
#endif

/// The second engine on iPhone and iPad (VLC), built in. The system player reads MP4, MOV and
/// HLS; films often come as MKV, AVI or WebM, with sound the system player won't decode, so
/// those go straight to this one, and anything the system player gives up on is tried here
/// before the next source. It also loads the add-ons' subtitle files.
struct SecondEngineView: View {
    @ObservedObject var engine: SecondEngine
    let close: () -> Void
    @State private var barShown = true
    @State private var hideTask: Task<Void, Never>?
    @State private var dragging: Double?

    var body: some View {
        ZStack {
            Color.black.ignoresSafeArea()
            SecondSurface(engine: engine).ignoresSafeArea()
                .onTapGesture { barShown.toggle(); keepBar() }
            if engine.buffering { ProgressView().tint(.white).scaleEffect(1.4) }
            if barShown { controls.transition(.opacity) }
        }
        .animation(.easeOut(duration: 0.2), value: barShown)
        .onAppear { keepBar() }
    }

    private var controls: some View {
        VStack {
            HStack {
                Button(action: close) { Image(systemName: "xmark").font(.headline).padding(12).background(.ultraThinMaterial, in: Circle()) }
                Spacer()
                Menu {
                    Section("Sound") {
                        ForEach(engine.audioTracks, id: \.0) { t in Button(t.1) { engine.setAudio(t.0) } }
                    }
                    Section("Subtitles") {
                        ForEach(engine.subtitleTracks, id: \.0) { t in Button(t.1) { engine.setSubtitle(t.0) } }
                    }
                } label: { Image(systemName: "captions.bubble").font(.headline).padding(12).background(.ultraThinMaterial, in: Circle()) }
            }
            .padding(.horizontal, 16)
            Spacer()
            HStack(spacing: 40) {
                Button { engine.jump(-10) ; keepBar() } label: { Image(systemName: "gobackward.10").font(.title) }
                Button { engine.toggle(); keepBar() } label: { Image(systemName: engine.playing ? "pause.fill" : "play.fill").font(.largeTitle) }
                Button { engine.jump(30); keepBar() } label: { Image(systemName: "goforward.30").font(.title) }
            }
            .foregroundStyle(.white)
            Spacer()
            VStack(spacing: 4) {
                #if os(tvOS)
                ProgressView(value: engine.fraction).tint(.white)
                #else
                Slider(value: Binding(get: { dragging ?? engine.fraction }, set: { dragging = $0; keepBar() }),
                       onEditingChanged: { editing in
                           if !editing, let d = dragging { engine.seek(fraction: d); dragging = nil }
                       })
                #endif
                HStack {
                    Text(clock(engine.positionMs))
                    Spacer()
                    Text(clock(engine.durationMs))
                }
                .font(.caption.monospacedDigit()).foregroundStyle(Theme.textDim)
            }
            .padding(.horizontal, 20).padding(.bottom, 16)
        }
        .background(LinearGradient(colors: [.black.opacity(0.6), .clear, .black.opacity(0.7)], startPoint: .top, endPoint: .bottom).ignoresSafeArea())
    }

    private func keepBar() {
        hideTask?.cancel()
        hideTask = Task {
            try? await Task.sleep(nanoseconds: 4_000_000_000)
            if !Task.isCancelled && engine.playing { barShown = false }
        }
    }

    private func clock(_ ms: Int64) -> String {
        let t = max(0, ms / 1000)
        return t >= 3600 ? String(format: "%d:%02d:%02d", t / 3600, t / 60 % 60, t % 60) : String(format: "%d:%02d", t / 60, t % 60)
    }
}

struct SecondSurface: UIViewRepresentable {
    let engine: SecondEngine
    func makeUIView(context: Context) -> UIView {
        let v = UIView()
        v.backgroundColor = .black
        engine.player.drawable = v
        return v
    }
    func updateUIView(_ v: UIView, context: Context) { }
}

@MainActor
final class SecondEngine: NSObject, ObservableObject, VLCMediaPlayerDelegate {
    let player = VLCMediaPlayer()
    @Published var playing = false
    @Published var buffering = true
    @Published var positionMs: Int64 = 0
    @Published var durationMs: Int64 = 0
    @Published var audioTracks: [(Int32, String)] = []
    @Published var subtitleTracks: [(Int32, String)] = []

    /// Told once: true when the film is playing, false when this engine can't play it either.
    var onStart: ((Bool) -> Void)?
    var onEnd: (() -> Void)?
    private var told = false

    var fraction: Double { durationMs > 0 ? Double(positionMs) / Double(durationMs) : 0 }

    override init() {
        super.init()
        player.delegate = self
    }

    /// File kinds the system player can't open at all.
    static let extensions: Set<String> = ["mkv", "avi", "webm", "wmv", "flv", "ts", "m2ts", "mpg", "mpeg", "ogv", "3gp", "divx", "xvid"]

    /// Whether the system player can't read this file's kind at all, by its name.
    static func wanted(for s: Stream) -> Bool {
        let name = (s.filename ?? URL(string: s.url ?? "")?.lastPathComponent ?? "").lowercased()
        guard let dot = name.lastIndex(of: ".") else { return false }
        return extensions.contains(String(name[name.index(after: dot)...]))
    }

    func play(_ s: Stream, from ms: Int64, subtitles: [Subtitle]) {
        told = false
        guard let address = s.url, let url = URL(string: address) else { finishStart(false); return }
        let media = VLCMedia(url: url)
        // Only a browser-style name and a referrer travel with the request; that's what hosts check.
        let agent = s.headers.first { $0.key.lowercased() == "user-agent" }?.value ?? Net.browserAgent
        media.addOption(":http-user-agent=\(agent)")
        if let referrer = s.headers.first(where: { $0.key.lowercased() == "referer" || $0.key.lowercased() == "referrer" })?.value {
            media.addOption(":http-referrer=\(referrer)")
        }
        media.addOption(":network-caching=3000")
        if ms > 0 { media.addOption(":start-time=\(Double(ms) / 1000)") }
        player.media = media
        for sub in subtitles.prefix(30) {
            if let u = URL(string: sub.url) { player.addPlaybackSlave(u, type: .subtitle, enforce: false) }
        }
        player.play()
    }

    func toggle() { if player.isPlaying { player.pause() } else { player.play() } }
    func jump(_ seconds: Int32) { if seconds < 0 { player.jumpBackward(-seconds) } else { player.jumpForward(seconds) } }
    func seek(fraction: Double) { player.position = Float(max(0, min(1, fraction))) }
    func setAudio(_ index: Int32) { player.currentAudioTrackIndex = index }
    func setSubtitle(_ index: Int32) { player.currentVideoSubTitleIndex = index }
    func stop() { player.stop(); player.delegate = nil }

    private func finishStart(_ ok: Bool) {
        guard !told else { return }
        told = true
        onStart?(ok)
    }

    private func readTracks() {
        let audioNames = player.audioTrackNames as? [String] ?? []
        let audioIds = player.audioTrackIndexes as? [NSNumber] ?? []
        audioTracks = zip(audioIds, audioNames).map { ($0.int32Value, $1) }
        let subNames = player.videoSubTitlesNames as? [String] ?? []
        let subIds = player.videoSubTitlesIndexes as? [NSNumber] ?? []
        subtitleTracks = zip(subIds, subNames).map { ($0.int32Value, $1) }
    }

    nonisolated func mediaPlayerStateChanged(_ aNotification: Notification) {
        Task { @MainActor in
            switch player.state {
            case .playing:
                Lights.playing(true)
                playing = true; buffering = false; readTracks(); finishStart(true)
            case .paused:
                Lights.playing(false)
                playing = false
            case .buffering, .opening:
                buffering = !player.isPlaying
            case .error:
                playing = false; buffering = false
                if told { onEnd?() } else { finishStart(false) }
            case .ended:
                playing = false
                if !told { finishStart(positionMs > 0) }
                onEnd?()
            default: break
            }
        }
    }

    nonisolated func mediaPlayerTimeChanged(_ aNotification: Notification) {
        Task { @MainActor in
            positionMs = Int64(player.time.intValue)
            durationMs = Int64(player.media?.length.intValue ?? 0)
            if positionMs > 0 { buffering = false; finishStart(true) }
        }
    }
}
