import Foundation

/// The public film and show catalog (Cinemeta) the home screen is built from, the same one the
/// Android edition uses: popular and top-rated rows, search, and each title's details.
enum Catalogs {
    static let base = "https://v3-cinemeta.strem.io"

    static let rows: [(key: String, name: String)] = [
        ("movie/top", "Popular movies"),
        ("series/top", "Popular shows"),
        ("movie/imdbRating", "Top rated movies"),
        ("series/imdbRating", "Top rated shows"),
    ]

    static func list(_ key: String, skip: Int = 0, genre: String? = nil) async throws -> [MediaItem] {
        var extra: [String] = []
        if let genre, !genre.isEmpty { extra.append("genre=" + Net.query(genre)) }
        if skip > 0 { extra.append("skip=\(skip)") }
        let path = "\(base)/catalog/\(key)" + (extra.isEmpty ? "" : "/" + extra.joined(separator: "&")) + ".json"
        return parse(try await Net.json(path))
    }

    static func search(_ typed: String) async -> [MediaItem] {
        let words = typed.trimmingCharacters(in: .whitespaces)
        guard !words.isEmpty else { return [] }
        async let films = try? Net.json("\(base)/catalog/movie/top/search=\(Net.part(words)).json")
        async let shows = try? Net.json("\(base)/catalog/series/top/search=\(Net.part(words)).json")
        let f = parse(await films ?? [:]), s = parse(await shows ?? [:])
        // Films and shows interleaved, so neither kind is pushed off the screen.
        var out: [MediaItem] = []
        for i in 0..<max(f.count, s.count) {
            if i < f.count { out.append(f[i]) }
            if i < s.count { out.append(s[i]) }
        }
        return out
    }

    static func parse(_ o: [String: Any]) -> [MediaItem] {
        o.list("metas").compactMap { m in
            let id = m.str("id"), type = m.str("type", "movie")
            guard !id.isEmpty else { return nil }
            let year = m.str("releaseInfo", m.str("year"))
            return MediaItem(id: id, type: type, title: m.str("name", id), year: String(year.prefix(4)),
                             poster: m.str("poster"), background: m.str("background"), logo: m.str("logo"),
                             summary: m.str("description"), rating: m.str("imdbRating"),
                             genres: m.strings("genres").isEmpty ? m.strings("genre") : m.strings("genres"))
        }
    }

    private static var detailsCache: [String: Details] = [:]
    private static let lock = NSLock()

    /// Cast, runtime, trailer and (for shows) the episode list.
    static func details(_ item: inout MediaItem) async throws -> Details {
        lock.lock(); let cached = detailsCache[item.id]; lock.unlock()
        if let cached { return cached }
        var o = try? await meta(item.isShow ? "series" : "movie", item.id)
        // Some lists hand over a show labelled as a film; asked as a show, the catalog answers properly.
        if !item.isShow, item.id.hasPrefix("tt"), let asShow = try? await meta("series", item.id),
           !(asShow["videos"] as? [Any] ?? []).isEmpty {
            o = asShow; item.type = "series"
        }
        guard let o, !o.isEmpty else { throw Net.Failure.notJSON("the catalog") }
        var d = Details()
        d.summary = o.str("description")
        d.runtime = o.str("runtime")
        d.rating = o.str("imdbRating")
        d.country = o.str("country")
        d.background = o.str("background")
        d.logo = o.str("logo")
        d.genres = o.strings("genres").isEmpty ? o.strings("genre") : o.strings("genres")
        d.cast = o.strings("cast")
        d.directors = o.strings("director")
        d.trailerId = o.list("trailers").first?.str("source") ?? ""
        for (i, v) in o.list("videos").enumerated() {
            let id = v.str("id")
            guard !id.isEmpty else { continue }
            d.episodes.append(Episode(id: id, season: v.int("season") ?? 1, number: v.int("episode") ?? v.int("number") ?? i + 1,
                                      title: v.str("name", v.str("title")), overview: v.str("overview", v.str("description")),
                                      thumbnail: v.str("thumbnail"), released: v.str("released", v.str("firstAired"))))
        }
        d.episodes.sort { $0.season != $1.season ? $0.season < $1.season : $0.number < $1.number }
        lock.lock(); detailsCache[item.id] = d; lock.unlock()
        return d
    }

    private static func meta(_ type: String, _ id: String) async throws -> [String: Any] {
        try await Net.json("\(base)/meta/\(type)/\(Net.part(id)).json").obj("meta") ?? [:]
    }
}
