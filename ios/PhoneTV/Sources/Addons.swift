import Foundation

/// The viewer's add-ons: added by link, kept on the device, asked for sources, subtitles and
/// extra catalogs. Phone TV installs none by itself; the viewer chooses each one and is
/// responsible for what it serves, exactly as in the Android edition.
@MainActor
final class AddonStore: ObservableObject {
    static let shared = AddonStore()

    @Published private(set) var installed: [Addon] = []
    private let file: URL

    private init() {
        file = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("addons.json")
        if let d = try? Data(contentsOf: file), let list = try? JSONDecoder().decode([Addon].self, from: d) { installed = list }
    }

    private func save() {
        try? FileManager.default.createDirectory(at: file.deletingLastPathComponent(), withIntermediateDirectories: true)
        if let d = try? JSONEncoder().encode(installed) { try? d.write(to: file, options: .atomic) }
    }

    /// The manifest address as typed: "stremio://" and a missing "/manifest.json" are fine.
    nonisolated static func manifestUrl(_ typed: String) -> String {
        var u = typed.trimmingCharacters(in: .whitespacesAndNewlines)
        if u.hasPrefix("stremio://") { u = "https://" + u.dropFirst("stremio://".count) }
        if !u.hasPrefix("http://") && !u.hasPrefix("https://") { u = "https://" + u }
        if !u.hasSuffix("/manifest.json") {
            while u.hasSuffix("/") { u.removeLast() }
            u += "/manifest.json"
        }
        // Configured add-ons carry settings in the address, with characters that must be escaped to travel.
        return u.replacingOccurrences(of: "|", with: "%7C").replacingOccurrences(of: " ", with: "%20")
    }

    /// Fetches a manifest and adds (or refreshes) the add-on.
    @discardableResult
    func install(_ typed: String) async throws -> Addon {
        let url = Self.manifestUrl(typed)
        var a = Self.parseManifest(try await Net.json(url), base: String(url.dropLast("/manifest.json".count)))
        if let i = installed.firstIndex(where: { $0.base == a.base }) {
            a.enabled = installed[i].enabled
            installed[i] = a
        } else {
            installed.append(a)
        }
        save()
        return a
    }

    func remove(_ a: Addon) { installed.removeAll { $0.base == a.base }; save() }

    func setEnabled(_ a: Addon, _ on: Bool) {
        guard let i = installed.firstIndex(where: { $0.base == a.base }) else { return }
        installed[i].enabled = on
        save()
    }

    func move(from: IndexSet, to: Int) { installed.move(fromOffsets: from, toOffset: to); save() }

    nonisolated static func parseManifest(_ m: [String: Any], base: String) -> Addon {
        var a = Addon(base: base, addonId: m.str("id", base), name: m.str("name", m.str("id", base)))
        a.version = m.str("version")
        a.description = m.str("description")
        a.logo = m.str("logo")
        a.types = m.strings("types")
        a.idPrefixes = m.strings("idPrefixes")
        for r in m["resources"] as? [Any] ?? [] {
            if let s = r as? String { a.resources.append(s) }
            else if let o = r as? [String: Any] {
                a.resources.append(o.str("name"))
                // A resource can narrow types and prefixes for itself; the widest set is kept.
                for t in o.strings("types") where !a.types.contains(t) { a.types.append(t) }
                for p in o.strings("idPrefixes") where !a.idPrefixes.contains(p) { a.idPrefixes.append(p) }
            }
        }
        for c in m.list("catalogs") {
            let type = c.str("type"), id = c.str("id")
            guard !type.isEmpty, !id.isEmpty else { continue }
            let needs = c.list("extra").contains { ($0["isRequired"] as? Bool) == true } || !c.strings("extraRequired").isEmpty
            a.catalogs.append(Catalog(type: type, id: id, name: c.str("name", id), needsInput: needs))
        }
        return a
    }

    // ------------------------------------------------------------------ asking

    /// Asks every add-on that serves this title for its sources, all at once, and hands over
    /// each answer the moment it lands; a slow add-on holds nothing up.
    nonisolated func streams(type: String, id: String, addons: [Addon]) -> AsyncStream<(found: [Stream], waiting: [String])> {
        let asked = addons.filter { $0.serves("stream", type: type, id: id) }
        return AsyncStream { out in
            let task = Task {
                guard !asked.isEmpty else { out.yield(([], [])); out.finish(); return }
                var answers: [String: [Stream]] = [:]
                await withTaskGroup(of: (String, [Stream]).self) { group in
                    for a in asked {
                        group.addTask {
                            let path = "\(a.base)/stream/\(type)/\(Net.part(id)).json"
                            let list = (try? await Net.json(path))?.list("streams") ?? []
                            return (a.base, list.map { Self.stream($0, addon: a.name) })
                        }
                    }
                    for await (base, found) in group {
                        answers[base] = found
                        // Kept in the viewer's order of add-ons, whatever order they answer in.
                        let soFar = asked.flatMap { answers[$0.base] ?? [] }
                        let still = asked.filter { answers[$0.base] == nil }.map(\.name)
                        out.yield((soFar, still))
                    }
                }
                out.finish()
            }
            out.onTermination = { _ in task.cancel() }
        }
    }

    nonisolated static func stream(_ o: [String: Any], addon: String) -> Stream {
        var s = Stream(addon: addon, name: o.str("name", addon).trimmingCharacters(in: .whitespacesAndNewlines),
                       title: o.str("title", o.str("description")).trimmingCharacters(in: .whitespacesAndNewlines))
        s.url = o["url"] as? String
        s.infoHash = o["infoHash"] as? String
        s.externalUrl = o["externalUrl"] as? String
        s.sources = o.strings("sources")
        if let hints = o.obj("behaviorHints") {
            s.bingeGroup = hints["bingeGroup"] as? String
            s.filename = hints["filename"] as? String
            s.size = (hints["videoSize"] as? NSNumber)?.int64Value ?? 0
            if let request = hints.obj("proxyHeaders")?.obj("request") {
                for (k, v) in request { if let v = v as? String { s.headers[k] = v } }
            }
        }
        return s
    }

    /// Every add-on's subtitles for a title, waiting at most a few seconds: a slow subtitle
    /// add-on never holds up the start.
    nonisolated func subtitles(type: String, id: String, addons: [Addon], wait: Double = 5) async -> [Subtitle] {
        let asked = addons.filter { $0.serves("subtitles", type: type, id: id) }
        guard !asked.isEmpty else { return [] }
        return await withTaskGroup(of: [Subtitle].self) { group in
            for a in asked {
                group.addTask {
                    let list = (try? await Net.json("\(a.base)/subtitles/\(type)/\(Net.part(id)).json"))?.list("subtitles") ?? []
                    return list.compactMap { s in
                        let url = s.str("url")
                        return url.isEmpty ? nil : Subtitle(id: s.str("id", url), url: url, lang: s.str("lang"), addon: a.name)
                    }
                }
            }
            group.addTask { try? await Task.sleep(nanoseconds: UInt64(wait * 1_000_000_000)); return [] }
            var all: [Subtitle] = []
            var left = asked.count
            for await found in group {
                all += found
                left -= 1
                if left <= 0 { break }
            }
            group.cancelAll()
            return all
        }
    }

    /// One page of an add-on's own catalog.
    nonisolated static func catalog(_ a: Addon, _ c: Catalog, skip: Int = 0) async throws -> [MediaItem] {
        let extra = skip > 0 ? "/skip=\(skip)" : ""
        return Catalogs.parse(try await Net.json("\(a.base)/catalog/\(c.type)/\(Net.part(c.id))\(extra).json"))
    }

    nonisolated static func sizeLabel(_ bytes: Int64) -> String {
        guard bytes > 0 else { return "" }
        let gb = Double(bytes) / 1_073_741_824
        return gb >= 1 ? String(format: "%.1f GB", gb) : String(format: "%.0f MB", Double(bytes) / 1_048_576)
    }
}
