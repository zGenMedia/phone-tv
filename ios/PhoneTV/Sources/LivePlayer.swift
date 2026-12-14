import SwiftUI
import AVKit

/// A channel full screen, like a TV box: tap for the banner (now and next), swipe up or down for
/// the next channel, the list button for the channels in this group, and the guide button for
/// what's on everywhere. HLS plays in the system player; anything else in the second engine.
struct LivePlayer: View {
    let start: LiveTV.Channel
    @Environment(\.dismiss) private var dismiss
    @EnvironmentObject var live: LiveTV
    @EnvironmentObject var prefs: Prefs
    @StateObject private var model = LiveModel()
    @State private var banner = true
    @State private var showList = false
    @State private var showGuide = false
    @State private var hide: Task<Void, Never>?

    var body: some View {
        ZStack {
            Color.black.ignoresSafeArea()
            if let engine = model.second {
                SecondSurface(engine: engine).ignoresSafeArea()
            } else {
                VideoLayer(player: model.player).ignoresSafeArea()
            }
            if model.waiting { ProgressView().tint(.white).scaleEffect(1.4) }
            if let problem = model.problem {
                Text(problem).font(.footnote).padding(12).background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 10))
            }
            if banner, let c = model.channel { bannerView(c).transition(.move(edge: .bottom).combined(with: .opacity)) }
            if showList, let c = model.channel { listView(c).transition(.move(edge: .leading)) }
        }
        .animation(.easeOut(duration: 0.18), value: banner)
        .animation(.easeOut(duration: 0.18), value: showList)
        .contentShape(Rectangle())
        .onTapGesture { if showList { showList = false } else { banner.toggle(); keepBanner() } }
        #if os(tvOS)
        // The remote: up and down change channel, as on a TV box.
        .onMoveCommand { d in
            if showList { return }
            if d == .up { zap(-1) } else if d == .down { zap(1) } else { banner = true; keepBanner() }
        }
        #else
        .gesture(DragGesture(minimumDistance: 40).onEnded { g in
            if abs(g.translation.height) > abs(g.translation.width) { zap(g.translation.height < 0 ? 1 : -1) }
        })
        #endif
        .overlay(alignment: .topLeading) {
            HStack {
                Button { dismiss() } label: { Image(systemName: "xmark").font(.headline).padding(12).background(.ultraThinMaterial, in: Circle()) }
                Spacer()
                Button { showGuide = true } label: { Image(systemName: "calendar").font(.headline).padding(12).background(.ultraThinMaterial, in: Circle()) }
                Button { showList.toggle() } label: { Image(systemName: "list.bullet").font(.headline).padding(12).background(.ultraThinMaterial, in: Circle()) }
            }
            .padding(.horizontal, 16).padding(.top, 8)
            .opacity(banner || showList ? 1 : 0)
        }
        .sheet(isPresented: $showGuide) {
            NavigationStack { GuideView(tune: { c in showGuide = false; tune(c) }) }
        }
        .onAppear { tune(start) }
        .onDisappear { model.stop() }
    }

    private func tune(_ c: LiveTV.Channel) {
        live.watched(c)
        model.play(c)
        banner = true
        keepBanner()
    }

    private func zap(_ by: Int) {
        guard let c = model.channel else { return }
        let list = live.channels(in: c.group)
        guard let i = list.firstIndex(of: c), !list.isEmpty else { return }
        tune(list[(i + by + list.count) % list.count])
    }

    private func keepBanner() {
        hide?.cancel()
        hide = Task {
            try? await Task.sleep(nanoseconds: 5_000_000_000)
            if !Task.isCancelled { banner = false }
        }
    }

    @ViewBuilder private func bannerView(_ c: LiveTV.Channel) -> some View {
        VStack {
            Spacer()
            HStack(alignment: .top, spacing: 14) {
                AsyncImage(url: URL(string: c.logo)) { i in i.resizable().aspectRatio(contentMode: .fit) } placeholder: { Color.clear }
                    .frame(width: 72, height: 44)
                VStack(alignment: .leading, spacing: 4) {
                    Text((c.number > 0 ? "\(c.number)  " : "") + c.name).font(.headline)
                    if let now = live.now(c) {
                        Text(now.title).font(.subheadline.bold()).foregroundStyle(prefs.accent)
                        ProgressView(value: Date().timeIntervalSince(now.start), total: now.stop.timeIntervalSince(now.start)).tint(prefs.accent)
                        Text("\(Self.time.string(from: now.start)) – \(Self.time.string(from: now.stop)) · \(Int(now.stop.timeIntervalSinceNow / 60)) min left")
                            .font(.caption).foregroundStyle(Theme.textDim)
                        if !now.about.isEmpty { Text(now.about).font(.caption).foregroundStyle(Theme.textDim).lineLimit(2) }
                    } else {
                        Text("No guide for this channel").font(.caption).foregroundStyle(Theme.muted)
                    }
                    if let next = live.next(c) {
                        Text("Next: \(Self.time.string(from: next.start)) \(next.title)").font(.caption).foregroundStyle(Theme.muted)
                    }
                }
                Spacer()
            }
            .padding(16)
            .background(LinearGradient(colors: [.clear, .black.opacity(0.85)], startPoint: .top, endPoint: .bottom).ignoresSafeArea())
        }
    }

    @ViewBuilder private func listView(_ c: LiveTV.Channel) -> some View {
        HStack {
            ScrollViewReader { proxy in
                List(live.channels(in: c.group)) { ch in
                    ChannelRow(channel: ch).contentShape(Rectangle())
                        .onTapGesture { showList = false; tune(ch) }
                        .listRowBackground(ch == c ? prefs.accent.opacity(0.25) : Color.clear)
                        .id(ch.key)
                }
                .scrollContentBackground(.hidden)
                .onAppear { proxy.scrollTo(c.key, anchor: .center) }
            }
            .frame(maxWidth: 360)
            .background(.ultraThinMaterial)
            Spacer()
        }
    }

    static let time: DateFormatter = { let f = DateFormatter(); f.timeStyle = .short; return f }()
}

/// What's on, channel by channel, from now on.
struct GuideView: View {
    let tune: (LiveTV.Channel) -> Void
    @EnvironmentObject var live: LiveTV
    @EnvironmentObject var prefs: Prefs
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        List(live.channels.filter { live.guide[$0.key] != nil }.prefix(400)) { c in
            VStack(alignment: .leading, spacing: 6) {
                Text(c.name).font(.subheadline.bold())
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        ForEach((live.guide[c.key] ?? []).filter { $0.stop > Date() }.prefix(8), id: \.self) { p in
                            VStack(alignment: .leading, spacing: 2) {
                                Text(LivePlayer.time.string(from: p.start)).font(.caption2).foregroundStyle(Theme.muted)
                                Text(p.title).font(.caption).lineLimit(2)
                            }
                            .frame(width: 140, alignment: .leading)
                            .padding(8)
                            .background(p.on(at: Date()) ? prefs.accent.opacity(0.25) : prefs.surface, in: RoundedRectangle(cornerRadius: 8))
                        }
                    }
                }
            }
            .contentShape(Rectangle())
            .onTapGesture { tune(c) }
        }
        .scrollContentBackground(.hidden)
        .background(prefs.background.ignoresSafeArea())
        .navigationTitle("TV guide")
        .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Close") { dismiss() } } }
        .overlay { if live.guide.isEmpty { Text("Your playlists haven't sent a guide.").foregroundStyle(Theme.textDim) } }
    }
}

/// The video alone, without the system controls (a live channel has nothing to seek).
struct VideoLayer: UIViewControllerRepresentable {
    let player: AVPlayer
    func makeUIViewController(context: Context) -> AVPlayerViewController {
        let c = AVPlayerViewController()
        c.player = player
        c.showsPlaybackControls = false
        c.videoGravity = .resizeAspect
        return c
    }
    func updateUIViewController(_ c: AVPlayerViewController, context: Context) { c.player = player }
}

@MainActor
final class LiveModel: ObservableObject {
    let player = AVPlayer()
    @Published var channel: LiveTV.Channel?
    @Published var second: SecondEngine?
    @Published var waiting = true
    @Published var problem: String?
    private var watch: NSKeyValueObservation?
    private var stall: Task<Void, Never>?

    func play(_ c: LiveTV.Channel) {
        channel = c
        problem = nil
        waiting = true
        second?.stop(); second = nil
        let stream = Stream(addon: "", name: c.name, title: "", url: c.url, headers: c.headers)
        if !c.url.lowercased().contains(".m3u8") && !c.url.lowercased().contains("m3u8") {
            return toSecond(stream)
        }
        var headers = c.headers
        if headers["User-Agent"] == nil { headers["User-Agent"] = Net.userAgent }
        guard let url = URL(string: c.url) else { problem = "This channel has no address"; return }
        let item = AVPlayerItem(asset: AVURLAsset(url: url, options: ["AVURLAssetHTTPHeaderFieldsKey": headers]))
        watch = item.observe(\.status) { [weak self] item, _ in
            Task { @MainActor in
                guard let self, self.channel == c else { return }
                if item.status == .readyToPlay { self.waiting = false; self.player.play() }
                if item.status == .failed { self.toSecond(stream) }
            }
        }
        player.replaceCurrentItem(with: item)
        player.play()
    }

    private func toSecond(_ s: Stream) {
        player.replaceCurrentItem(with: nil)
        let engine = SecondEngine()
        engine.onStart = { [weak self] ok in
            self?.waiting = false
            if !ok { self?.problem = "This channel isn't playing right now" }
        }
        second = engine
        engine.play(s, from: 0, subtitles: [])
    }

    func stop() {
        second?.stop()
        player.replaceCurrentItem(with: nil)
        watch = nil
    }
}
