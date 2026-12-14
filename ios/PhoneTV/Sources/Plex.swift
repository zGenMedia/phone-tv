import SwiftUI

/// The viewer's Plex Media Server: linked with a code at plex.tv/link, its Continue watching and
/// Recently added show as rows on For you and play in Phone TV's player, as on Android.
enum Plex {
    static let plexTv = "https://plex.tv/api/v2"
    static let linkPage = "https://plex.tv/link"

    struct Item: Identifiable, Hashable {
        var ratingKey: String
        var title: String
        var subtitle: String
        var art: String
        var thumb: String
        var offsetMs: Int64
        var durationMs: Int64
        var id: String { ratingKey }
    }

    static var clientId: String {
        if let id = UserDefaults.standard.string(forKey: "plexClient") { return id }
        let id = UUID().uuidString
        UserDefaults.standard.set(id, forKey: "plexClient")
        return id
    }

    static var linked: Bool { !(Keychain.get("plex.account") ?? "").isEmpty }
    static var serverName: String { UserDefaults.standard.string(forKey: "plexName") ?? "" }
    private static var base: String { UserDefaults.standard.string(forKey: "plexUri") ?? "" }
    private static var token: String { Keychain.get("plex.server") ?? "" }

    private static func headers(_ token: String?) -> [String: String] {
        var h = ["Accept": "application/json", "X-Plex-Client-Identifier": clientId, "X-Plex-Product": "Phone TV",
                 "X-Plex-Platform": "iOS", "X-Plex-Version": Net.version]
        if let token { h["X-Plex-Token"] = token }
        return h
    }

    private static func call(_ url: String, method: String = "GET", token: String? = nil, timeout: Double = 12) async throws -> Any {
        var r = URLRequest(url: URL(string: url)!)
        r.httpMethod = method
        r.timeoutInterval = timeout
        for (k, v) in headers(token) { r.setValue(v, forHTTPHeaderField: k) }
        let (d, resp) = try await Net.session.data(for: r)
        let status = (resp as? HTTPURLResponse)?.statusCode ?? 0
        guard (200..<300).contains(status) else { throw Net.Failure.status(status, "Plex") }
        return try JSONSerialization.jsonObject(with: d)
    }

    static func createPin() async throws -> (id: Int, code: String) {
        let o = try await call(plexTv + "/pins?strong=false", method: "POST") as? [String: Any] ?? [:]
        return (o.int("id") ?? 0, o.str("code"))
    }

    /// True once the code was entered and a server found.
    static func pollPin(_ id: Int) async throws -> Bool {
        let o = try await call(plexTv + "/pins/\(id)") as? [String: Any] ?? [:]
        let account = o.str("authToken")
        guard !account.isEmpty, account != "null" else { return false }
        Keychain.set("plex.account", account)
        try await discover()
        return true
    }

    /// The account's best server (owned before shared), by the first https address that answers:
    /// local first, then remote, relay last.
    static func discover() async throws {
        let account = Keychain.get("plex.account") ?? ""
        let list = try await call(plexTv + "/resources?includeHttps=1&includeRelay=1", token: account, timeout: 15) as? [[String: Any]] ?? []
        guard let best = list.filter({ $0.str("provides").contains("server") })
            .sorted(by: { ($0["owned"] as? Bool ?? false) && !($1["owned"] as? Bool ?? false) }).first else {
            throw Net.Failure.notJSON("Plex — no server on this account")
        }
        let serverToken = best.str("accessToken", account)
        let conns = best.list("connections")
        var fallback: String?
        for pass in 0..<3 {
            for c in conns {
                let local = c["local"] as? Bool ?? false, relay = c["relay"] as? Bool ?? false
                let wanted = pass == 0 ? local && !relay : pass == 1 ? !local && !relay : relay
                let uri = c.str("uri")
                guard wanted, uri.hasPrefix("https://") else { continue }
                if (try? await call(uri + "/identity", token: serverToken, timeout: 4)) != nil {
                    save(uri, serverToken, best.str("name", "Plex"))
                    return
                }
                if fallback == nil || pass == 1 { fallback = uri }
            }
        }
        if let fallback { save(fallback, serverToken, best.str("name", "Plex")) }
    }

    private static func save(_ uri: String, _ token: String, _ name: String) {
        UserDefaults.standard.set(uri, forKey: "plexUri")
        UserDefaults.standard.set(name, forKey: "plexName")
        Keychain.set("plex.server", token)
    }

    static func unlink() {
        Keychain.remove("plex.account"); Keychain.remove("plex.server")
        UserDefaults.standard.removeObject(forKey: "plexUri"); UserDefaults.standard.removeObject(forKey: "plexName")
    }

    static func continueWatching() async throws -> [Item] {
        if let list = try? await metadata("/hubs/continueWatching/items?X-Plex-Container-Size=20") { return list }
        return try await metadata("/library/onDeck?X-Plex-Container-Size=20")
    }

    static func recentlyAdded() async throws -> [Item] { try await metadata("/library/recentlyAdded?X-Plex-Container-Size=30") }

    private static func metadata(_ path: String) async throws -> [Item] {
        let o = try await call(base + path, token: token) as? [String: Any] ?? [:]
        let items = o.obj("MediaContainer")?.list("Metadata") ?? []
        return items.compactMap { m in
            let type = m.str("type")
            guard type == "movie" || type == "episode" else { return nil }
            let episode = type == "episode"
            let title = episode ? m.str("grandparentTitle") : m.str("title")
            let sub = episode ? "S\(m.int("parentIndex") ?? 0) · E\(m.int("index") ?? 0) · \(m.str("title"))" : m.str("year")
            let art = m.str(episode ? "grandparentArt" : "art", m.str("art"))
            let thumb = m.str(episode ? "grandparentThumb" : "thumb", m.str("thumb"))
            return Item(ratingKey: m.str("ratingKey"), title: title, subtitle: sub, art: picture(art), thumb: picture(thumb),
                        offsetMs: Int64(m.int("viewOffset") ?? 0), durationMs: Int64(m.int("duration") ?? 0))
        }
    }

    static func picture(_ path: String) -> String {
        path.isEmpty ? "" : base + "/photo/:/transcode?width=600&height=340&minSize=1&url=" + LiveTV.enc(path) + "&X-Plex-Token=" + LiveTV.enc(token)
    }

    /// The file itself, then the server's own HLS conversion for files the phone can't decode.
    static func streams(_ i: Item) async throws -> [Stream] {
        let o = try await call(base + "/library/metadata/\(i.ratingKey)", token: token) as? [String: Any] ?? [:]
        let key = o.obj("MediaContainer")?.list("Metadata").first?.list("Media").first?.list("Part").first?.str("key") ?? ""
        guard !key.isEmpty else { throw Net.Failure.notJSON("Plex — no playable file") }
        let direct = base + key + "?X-Plex-Token=" + LiveTV.enc(token)
        let hls = base + "/video/:/transcode/universal/start.m3u8?path=" + LiveTV.enc("/library/metadata/\(i.ratingKey)")
            + "&mediaIndex=0&partIndex=0&protocol=hls&fastSeek=1&directPlay=0&directStream=1&videoQuality=100&maxVideoBitrate=20000"
            + "&session=\(UUID().uuidString)&X-Plex-Platform=iOS&X-Plex-Product=Phone%20TV&X-Plex-Client-Identifier=\(clientId)&X-Plex-Token=" + LiveTV.enc(token)
        return [Stream(addon: "Plex", name: serverName, title: i.title, url: direct, filename: key.components(separatedBy: "/").last),
                Stream(addon: "Plex", name: serverName, title: i.title, url: hls)]
    }
}

/// Settings › Plex.
struct PlexView: View {
    @EnvironmentObject var prefs: Prefs
    @State private var code: String?
    @State private var problem: String?
    @State private var refresh = 0
    @State private var waiting: Task<Void, Never>?

    var body: some View {
        Form {
            if Plex.linked {
                LabeledContent("Server", value: Plex.serverName)
                Button("Look for the server again") { Task { try? await Plex.discover(); refresh += 1 } }
                Button("Unlink", role: .destructive) { Plex.unlink(); refresh += 1 }
            } else if let code {
                Text("On any phone or computer, open \(Plex.linkPage) and enter").foregroundStyle(Theme.textDim)
                Text(code).font(.system(size: 34, weight: .bold, design: .monospaced)).textSelection(.enabled)
                ProgressView("Waiting for Plex…")
            } else {
                Button("Link with a code") { start() }
                if let problem { Text(problem).foregroundStyle(.red) }
            }
        }
        .id(refresh)
        .scrollContentBackground(.hidden)
        .background(prefs.background.ignoresSafeArea())
        .navigationTitle("Plex")
        .onDisappear { waiting?.cancel() }
    }

    private func start() {
        waiting = Task {
            do {
                let pin = try await Plex.createPin()
                code = pin.code
                for _ in 0..<120 where !Task.isCancelled {
                    try await Task.sleep(nanoseconds: 3_000_000_000)
                    if try await Plex.pollPin(pin.id) { code = nil; refresh += 1; return }
                }
                code = nil
            } catch {
                code = nil
                problem = error.localizedDescription
            }
        }
    }
}

/// A Plex row on For you; a tap plays from where Plex left it.
struct PlexRow: View {
    let title: String
    let items: [Plex.Item]
    @State private var playing: PlayRequest?
    @State private var problem: String?

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(title).font(.headline).padding(.horizontal, 16)
            ScrollView(.horizontal, showsIndicators: false) {
                LazyHStack(spacing: 12) {
                    ForEach(items) { i in
                        Button { Task { await play(i) } } label: {
                            VStack(alignment: .leading, spacing: 4) {
                                Art(url: i.art.isEmpty ? i.thumb : i.art).frame(width: 220, height: 124).clipShape(RoundedRectangle(cornerRadius: 10))
                                Text(i.title).font(.caption.bold()).lineLimit(1)
                                Text(i.subtitle).font(.caption2).foregroundStyle(Theme.textDim).lineLimit(1)
                            }
                            .frame(width: 220, alignment: .leading)
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(.horizontal, 16)
            }
            if let problem { Text(problem).font(.caption).foregroundStyle(.red).padding(.horizontal, 16) }
        }
        .fullScreenCover(item: $playing) { PlayerScreen(request: $0) }
    }

    private func play(_ i: Plex.Item) async {
        do {
            var list = try await Plex.streams(i)
            let first = list.removeFirst()
            let item = MediaItem(id: "plex:" + i.ratingKey, type: "movie", title: i.title, background: i.art)
            if i.offsetMs > 0 {
                Library.shared.update(ProgressEntry(item: item, positionMs: i.offsetMs, durationMs: max(i.durationMs, i.offsetMs + 1)))
            }
            playing = PlayRequest(item: item, episode: nil, stream: first, type: "movie", streamId: item.id, others: list)
        } catch {
            problem = error.localizedDescription
        }
    }
}
