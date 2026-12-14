import Foundation

/// Live TV from the viewer's own playlists (M3U links and Xtream logins), as in the Android
/// edition: several playlists at once, groups, favorites, hidden groups, a PIN for adult
/// groups, watched lately, and each playlist's TV guide.
@MainActor
final class LiveTV: ObservableObject {
    static let shared = LiveTV()

    struct Source: Codable, Hashable, Identifiable {
        enum Kind: String, Codable { case m3u, xtream }
        var id = UUID().uuidString
        var kind: Kind
        var name: String
        var url: String          // the M3U link, or the Xtream server
        var user = ""
        var pass = ""
        var guide = ""           // XMLTV address, when the playlist names one or the server has one
        var shiftMinutes = 0

        var server: String { url }
        /// The guide to read: the one the playlist names, else the Xtream server's own.
        var guideUrl: String {
            if !guide.isEmpty { return guide }
            if kind == .xtream { return "\(url)/xmltv.php?username=\(LiveTV.enc(user))&password=\(LiveTV.enc(pass))" }
            return ""
        }
    }

    struct Channel: Codable, Hashable, Identifiable {
        var key: String
        var source: String
        var name: String
        var group: String
        var logo: String
        var tvgId: String
        var number: Int
        var url: String
        var headers: [String: String] = [:]
        var id: String { key }
    }

    struct Programme: Codable, Hashable {
        var start: Date
        var stop: Date
        var title: String
        var about: String
        func on(at d: Date) -> Bool { start <= d && d < stop }
    }

    @Published private(set) var sources: [Source] = []
    @Published private(set) var channels: [Channel] = []
    @Published private(set) var loading: [String: String] = [:]   // source id → what's happening
    @Published private(set) var problems: [String: String] = [:]
    @Published var favorites: Set<String> = [] { didSet { store(Array(favorites), "live-favorites.json") } }
    @Published var hiddenGroups: Set<String> = [] { didSet { store(Array(hiddenGroups), "live-hidden.json") } }
    @Published private(set) var recent: [String] = []
    @Published private(set) var guide: [String: [Programme]] = [:]  // channel key → programmes

    private let dir = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0].appendingPathComponent("live")

    private init() {
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        sources = load("sources.json") ?? []
        favorites = Set(load("live-favorites.json") ?? [String]())
        hiddenGroups = Set(load("live-hidden.json") ?? [String]())
        recent = load("live-recent.json") ?? []
        for s in sources { channels += load("\(s.id).channels.json") ?? [] }
        for s in sources { if let g: [String: [Programme]] = load("\(s.id).guide.json") { guide.merge(g) { a, _ in a } } }
    }

    private func load<T: Decodable>(_ name: String) -> T? {
        guard let d = try? Data(contentsOf: dir.appendingPathComponent(name)) else { return nil }
        let dec = JSONDecoder()
        dec.dateDecodingStrategy = .secondsSince1970
        return try? dec.decode(T.self, from: d)
    }

    private func store<T: Encodable>(_ v: T, _ name: String) {
        let enc = JSONEncoder()
        enc.dateEncodingStrategy = .secondsSince1970
        if let d = try? enc.encode(v) { try? d.write(to: dir.appendingPathComponent(name), options: .atomic) }
    }

    // ------------------------------------------------------------------ the viewer's view

    var groups: [String] {
        var seen = Set<String>(), out: [String] = []
        for c in channels where !seen.contains(c.group) { seen.insert(c.group); out.append(c.group) }
        return out.filter { !hiddenGroups.contains($0) }
    }

    func channels(in group: String) -> [Channel] { channels.filter { $0.group == group } }
    var favoriteChannels: [Channel] { channels.filter { favorites.contains($0.key) } }
    var recentChannels: [Channel] { recent.compactMap { k in channels.first { $0.key == k } } }

    nonisolated static func isAdult(_ group: String) -> Bool {
        group.range(of: "\\b(xxx|adult|adults|18\\+|for adults|porn|erotic)\\b", options: [.regularExpression, .caseInsensitive]) != nil
    }

    func watched(_ c: Channel) {
        recent.removeAll { $0 == c.key }
        recent.insert(c.key, at: 0)
        if recent.count > 30 { recent.removeLast(recent.count - 30) }
        store(recent, "live-recent.json")
    }

    func toggleFavorite(_ c: Channel) {
        if favorites.contains(c.key) { favorites.remove(c.key) } else { favorites.insert(c.key) }
    }

    func now(_ c: Channel, at d: Date = Date()) -> Programme? { guide[c.key]?.first { $0.on(at: d) } }
    func next(_ c: Channel, at d: Date = Date()) -> Programme? { guide[c.key]?.first { $0.start > d } }

    /// Typo-tolerant search over channel names.
    func search(_ typed: String) -> [Channel] {
        let q = LiveTV.fold(typed)
        guard !q.isEmpty else { return [] }
        return channels.compactMap { c -> (Channel, Int)? in
            let n = LiveTV.fold(c.name)
            if n.contains(q) { return (c, n.hasPrefix(q) ? 0 : 1) }
            let close = n.split(separator: " ").contains { LiveTV.distance(String($0), q) <= (q.count > 5 ? 2 : 1) }
            return close ? (c, 2) : nil
        }
        .sorted { $0.1 < $1.1 }.prefix(200).map(\.0)
    }

    nonisolated static func fold(_ s: String) -> String {
        s.folding(options: [.diacriticInsensitive, .caseInsensitive], locale: nil)
            .components(separatedBy: CharacterSet.alphanumerics.inverted).filter { !$0.isEmpty }.joined(separator: " ")
    }

    nonisolated static func distance(_ a: String, _ b: String) -> Int {
        let a = Array(a), b = Array(b)
        if a.isEmpty { return b.count }
        if b.isEmpty { return a.count }
        var row = Array(0...b.count)
        for i in 1...a.count {
            var prev = row[0]; row[0] = i
            for j in 1...b.count {
                let keep = row[j]
                row[j] = min(row[j] + 1, row[j - 1] + 1, prev + (a[i - 1] == b[j - 1] ? 0 : 1))
                prev = keep
            }
        }
        return row[b.count]
    }

    // ------------------------------------------------------------------ PIN

    var pin: String { Keychain.get("live.pin") ?? "" }
    func setPin(_ p: String) { if p.isEmpty { Keychain.remove("live.pin") } else { Keychain.set("live.pin", p) } }

    // ------------------------------------------------------------------ playlists

    /// An M3U link that is really an Xtream login (".../get.php?username=…&password=…") is
    /// read as the login it is: the channels then come with their groups.
    nonisolated static func source(fromLink link: String, name: String) -> Source {
        let l = link.trimmingCharacters(in: .whitespacesAndNewlines)
        if let c = URLComponents(string: l), c.path.lowercased().hasSuffix("/get.php"),
           let user = c.queryItems?.first(where: { $0.name == "username" })?.value,
           let pass = c.queryItems?.first(where: { $0.name == "password" })?.value, let host = c.host {
            let port = c.port.map { ":\($0)" } ?? ""
            return Source(kind: .xtream, name: name, url: "\(c.scheme ?? "http")://\(host)\(port)", user: user, pass: pass)
        }
        return Source(kind: .m3u, name: name, url: l)
    }

    /// Cleans what was typed for an Xtream server: "example.com:8080/" becomes "http://example.com:8080".
    nonisolated static func server(_ typed: String) -> String {
        var a = typed.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !a.isEmpty else { return "" }
        if !a.lowercased().hasPrefix("http://") && !a.lowercased().hasPrefix("https://") { a = "http://" + a }
        if let r = a.range(of: "/(player_api\\.php|get\\.php).*$", options: [.regularExpression, .caseInsensitive]) { a.removeSubrange(r) }
        while a.hasSuffix("/") { a.removeLast() }
        return a
    }

    func add(_ s: Source) async {
        var s = s
        if s.name.isEmpty { s.name = URL(string: s.url)?.host ?? "Playlist" }
        sources.append(s)
        store(sources, "sources.json")
        await refresh(s)
    }

    func remove(_ s: Source) {
        sources.removeAll { $0.id == s.id }
        channels.removeAll { $0.source == s.id }
        store(sources, "sources.json")
        try? FileManager.default.removeItem(at: dir.appendingPathComponent("\(s.id).channels.json"))
        try? FileManager.default.removeItem(at: dir.appendingPathComponent("\(s.id).guide.json"))
    }

    func refreshAll() async { for s in sources { await refresh(s) } }

    func refresh(_ s: Source) async {
        loading[s.id] = "Loading channels…"
        problems[s.id] = nil
        do {
            var src = s
            let list = s.kind == .xtream ? try await loadXtream(s) : try await loadM3u(&src)
            if src.guide != s.guide, let i = sources.firstIndex(where: { $0.id == s.id }) {
                sources[i].guide = src.guide
                store(sources, "sources.json")
            }
            channels.removeAll { $0.source == s.id }
            channels += list
            store(list, "\(s.id).channels.json")
            loading[s.id] = "\(list.count) channels · loading the guide…"
            await readGuide(src, channels: list)
        } catch {
            problems[s.id] = error.localizedDescription
        }
        loading[s.id] = nil
    }

    private func loadM3u(_ s: inout Source) async throws -> [Channel] {
        let data = try await Net.data(s.url)
        guard let text = String(data: data, encoding: .utf8) ?? String(data: data, encoding: .isoLatin1),
              text.trimmingCharacters(in: .whitespacesAndNewlines).replacingOccurrences(of: "\u{FEFF}", with: "").hasPrefix("#EXTM3U") else {
            throw Net.Failure.notJSON("\(URL(string: s.url)?.host ?? "That link") — it isn't a playlist")
        }
        var out: [Channel] = []
        var seen = Set<String>()
        var current: Channel?
        var headers: [String: String] = [:]
        let attr = try! NSRegularExpression(pattern: "([a-zA-Z0-9_-]+)=\"([^\"]*)\"")
        func attrs(_ line: String) -> [String: String] {
            var o: [String: String] = [:]
            for m in attr.matches(in: line, range: NSRange(line.startIndex..., in: line)) {
                if let k = Range(m.range(at: 1), in: line), let v = Range(m.range(at: 2), in: line) {
                    o[line[k].lowercased()] = line[v].trimmingCharacters(in: .whitespaces)
                }
            }
            return o
        }
        for raw in text.components(separatedBy: .newlines) {
            let line = raw.trimmingCharacters(in: .whitespaces)
            if line.isEmpty { continue }
            if line.hasPrefix("#EXTM3U") {
                let a = attrs(line)
                if s.guide.isEmpty, let g = a["url-tvg"] ?? a["x-tvg-url"] { s.guide = g.components(separatedBy: ",")[0] }
            } else if line.hasPrefix("#EXTINF") {
                let a = attrs(line)
                headers = [:]
                // The name follows the comma after the attributes (a group can have commas in its quotes).
                var quoted = false, comma: String.Index?
                for i in line.indices {
                    if line[i] == "\"" { quoted.toggle() } else if line[i] == "," && !quoted { comma = i; break }
                }
                let name = comma.map { String(line[line.index(after: $0)...]).trimmingCharacters(in: .whitespaces) } ?? ""
                current = Channel(key: "", source: s.id, name: name, group: a["group-title"] ?? "", logo: a["tvg-logo"] ?? "",
                                  tvgId: a["tvg-id"] ?? "", number: Int(a["tvg-chno"] ?? "") ?? 0, url: "")
            } else if line.hasPrefix("#EXTGRP:"), current != nil, current!.group.isEmpty {
                current!.group = String(line.dropFirst(8)).trimmingCharacters(in: .whitespaces)
            } else if line.hasPrefix("#EXTVLCOPT:") {
                let opt = line.dropFirst(11)
                if opt.hasPrefix("http-user-agent=") { headers["User-Agent"] = String(opt.dropFirst(16)) }
                if opt.hasPrefix("http-referrer=") { headers["Referer"] = String(opt.dropFirst(14)) }
            } else if !line.hasPrefix("#"), var c = current {
                c.url = line
                c.headers = headers
                if c.name.isEmpty { c.name = c.tvgId.isEmpty ? line : c.tvgId }
                current = nil
                // Films and episodes in a playlist are kept out of Live TV.
                if LiveTV.onDemand(line) { continue }
                c.key = "\(s.id)|" + String(UInt64(bitPattern: Int64(stableHash(line + c.name))), radix: 16)
                if seen.insert(c.key).inserted { out.append(c) }
            }
        }
        return out
    }

    private func stableHash(_ s: String) -> Int {
        var h: UInt64 = 1469598103934665603
        for b in s.utf8 { h = (h ^ UInt64(b)) &* 1099511628211 }
        return Int(truncatingIfNeeded: h)
    }

    nonisolated static func onDemand(_ url: String) -> Bool {
        let u = url.lowercased().components(separatedBy: "?")[0]
        return u.contains("/movie/") || u.contains("/series/") || u.hasSuffix(".mp4") || u.hasSuffix(".mkv") || u.hasSuffix(".avi")
    }

    private func loadXtream(_ s: Source) async throws -> [Channel] {
        let api = "\(s.url)/player_api.php?username=\(LiveTV.enc(s.user))&password=\(LiveTV.enc(s.pass))"
        let who = try await Net.json(api)
        guard let user = who.obj("user_info"), (user.int("auth") ?? 0) != 0 else {
            throw Net.Failure.notJSON("\(URL(string: s.url)?.host ?? "The server") — the login was refused")
        }
        let status = user.str("status", "Active")
        if status.lowercased() != "active" { throw Net.Failure.notJSON("\(URL(string: s.url)?.host ?? "The server") — the account is \(status)") }
        var names: [String: String] = [:]
        if let d = try? await Net.data(api + "&action=get_live_categories"),
           let cats = (try? JSONSerialization.jsonObject(with: d)) as? [[String: Any]] {
            for g in cats { names[g.str("category_id")] = g.str("category_name") }
        }
        let d = try await Net.data(api + "&action=get_live_streams")
        guard let list = (try? JSONSerialization.jsonObject(with: d)) as? [[String: Any]] else {
            throw Net.Failure.notJSON(URL(string: s.url)?.host ?? "The server")
        }
        // HLS is what iPhones play best; the second engine reads the rest.
        return list.compactMap { o in
            let id = o.str("stream_id")
            guard !id.isEmpty else { return nil }
            return Channel(key: "\(s.id)|\(id)", source: s.id, name: o.str("name"), group: names[o.str("category_id")] ?? "",
                           logo: o.str("stream_icon"), tvgId: o.str("epg_channel_id"), number: o.int("num") ?? 0,
                           url: "\(s.url)/live/\(LiveTV.enc(s.user))/\(LiveTV.enc(s.pass))/\(id).m3u8")
        }
    }

    nonisolated static func enc(_ s: String) -> String {
        s.addingPercentEncoding(withAllowedCharacters: CharacterSet.alphanumerics.union(CharacterSet(charactersIn: "-._~"))) ?? s
    }

    // ------------------------------------------------------------------ the guide

    private func readGuide(_ s: Source, channels list: [Channel]) async {
        let address = s.guideUrl
        guard !address.isEmpty, let data = try? await Net.data(address) else { return }
        let shift = TimeInterval(s.shiftMinutes * 60)
        let parsed = await Task.detached { XMLTV.read(data, from: Date().addingTimeInterval(-3 * 3600), to: Date().addingTimeInterval(14 * 3600)) }.value
        // Matched by the guide's id first, then by the name without a country prefix.
        var byName: [String: String] = [:]
        for (id, name) in parsed.names { byName[LiveTV.plain(name)] = id }
        var mine: [String: [Programme]] = [:]
        for c in list {
            let id = !c.tvgId.isEmpty && parsed.programmes[c.tvgId] != nil ? c.tvgId : byName[LiveTV.plain(c.name)]
            guard let id, let p = parsed.programmes[id] else { continue }
            mine[c.key] = shift == 0 ? p : p.map { Programme(start: $0.start + shift, stop: $0.stop + shift, title: $0.title, about: $0.about) }
        }
        for (k, v) in mine { guide[k] = v }
        store(mine, "\(s.id).guide.json")
    }

    nonisolated static func plain(_ name: String) -> String {
        var n = fold(name)
        if let r = n.range(of: "^[a-z]{2,3} ", options: .regularExpression) { n.removeSubrange(r) }
        return n.replacingOccurrences(of: " hd", with: "").replacingOccurrences(of: " fhd", with: "")
    }
}

/// Reads an XMLTV guide, keeping only the hours around now.
final class XMLTV: NSObject, XMLParserDelegate {
    var names: [String: String] = [:]
    var programmes: [String: [LiveTV.Programme]] = [:]
    private let from: Date, to: Date
    private var text = ""
    private var channelId = "", programmeChannel = "", start: Date?, stop: Date?, title = "", about = ""
    private var inChannel = false, inProgramme = false

    private static let format: DateFormatter = {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.dateFormat = "yyyyMMddHHmmss Z"
        return f
    }()

    private init(from: Date, to: Date) { self.from = from; self.to = to }

    static func read(_ data: Data, from: Date, to: Date) -> XMLTV {
        let x = XMLTV(from: from, to: to)
        let p = XMLParser(data: data)
        p.delegate = x
        p.parse()
        for k in x.programmes.keys { x.programmes[k]?.sort { $0.start < $1.start } }
        return x
    }

    private static func date(_ s: String?) -> Date? {
        guard let s else { return nil }
        let t = s.trimmingCharacters(in: .whitespaces)
        return format.date(from: t) ?? format.date(from: String(t.prefix(14)) + " +0000")
    }

    func parser(_ parser: XMLParser, didStartElement name: String, namespaceURI: String?, qualifiedName: String?, attributes a: [String: String] = [:]) {
        text = ""
        switch name {
        case "channel": inChannel = true; channelId = a["id"] ?? ""
        case "programme":
            inProgramme = true
            programmeChannel = a["channel"] ?? ""
            start = XMLTV.date(a["start"]); stop = XMLTV.date(a["stop"])
            title = ""; about = ""
        default: break
        }
    }

    func parser(_ parser: XMLParser, foundCharacters string: String) { text += string }

    func parser(_ parser: XMLParser, didEndElement name: String, namespaceURI: String?, qualifiedName: String?) {
        let t = text.trimmingCharacters(in: .whitespacesAndNewlines)
        switch name {
        case "display-name" where inChannel: if names[channelId] == nil { names[channelId] = t }
        case "channel": inChannel = false
        case "title" where inProgramme: if title.isEmpty { title = t }
        case "desc" where inProgramme: if about.isEmpty { about = t }
        case "programme":
            inProgramme = false
            if let start, let stop, stop > from, start < to {
                programmes[programmeChannel, default: []].append(LiveTV.Programme(start: start, stop: stop, title: title, about: about))
            }
        default: break
        }
        text = ""
    }
}
