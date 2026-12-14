import Foundation

/// A film or show, as a catalog lists it.
struct MediaItem: Codable, Hashable, Identifiable {
    var id: String          // IMDb id ("tt…") or an add-on's own id
    var type: String        // "movie" or "series"
    var title: String
    var year: String = ""
    var poster: String = ""
    var background: String = ""
    var logo: String = ""
    var summary: String = ""
    var rating: String = ""
    var genres: [String] = []

    var isShow: Bool { type == "series" || type == "tv" }
}

/// One episode of a show.
struct Episode: Codable, Hashable, Identifiable {
    var id: String
    var season: Int
    var number: Int
    var title: String
    var overview: String = ""
    var thumbnail: String = ""
    var released: String = ""

    var label: String { "S\(season) · E\(number)" + (title.isEmpty ? "" : " · \(title)") }
}

/// What the details page shows beyond the catalog card.
struct Details {
    var summary = "", runtime = "", rating = "", country = "", trailerId = ""
    var background = "", logo = ""
    var genres: [String] = [], cast: [String] = [], directors: [String] = []
    var episodes: [Episode] = []

    /// Season numbers in viewing order; specials (season 0) go last.
    var seasons: [Int] {
        Array(Set(episodes.map(\.season))).sorted { a, b in (a == 0 ? Int.max : a) < (b == 0 ? Int.max : b) }
    }
    func season(_ n: Int) -> [Episode] { episodes.filter { $0.season == n } }
}

/// An add-on (the open protocol Stremio uses), as its manifest describes it.
struct Addon: Codable, Hashable, Identifiable {
    var base: String        // the manifest's address without "/manifest.json"
    var addonId: String
    var name: String
    var version: String = ""
    var description: String = ""
    var logo: String = ""
    var enabled = true
    var resources: [String] = []
    var types: [String] = []
    var idPrefixes: [String] = []
    var catalogs: [Catalog] = []

    var id: String { base }

    func serves(_ resource: String, type: String?, id: String?) -> Bool {
        guard enabled, resources.contains(resource) else { return false }
        if !types.isEmpty, let type, !types.contains(type) { return false }
        guard !idPrefixes.isEmpty, let id else { return true }
        return idPrefixes.contains { id.hasPrefix($0) }
    }
}

/// A catalog an add-on offers, shown as a row when it needs no search words.
struct Catalog: Codable, Hashable {
    var type: String
    var id: String
    var name: String
    var needsInput = false
}

/// One way to watch something, as an add-on offers it.
struct Stream: Hashable, Identifiable {
    let id = UUID()
    var addon: String
    var name: String
    var title: String
    var url: String?
    var infoHash: String?
    var externalUrl: String?
    var filename: String?
    var size: Int64 = 0
    var bingeGroup: String?
    var headers: [String: String] = [:]
    /// For a torrent: where else it can be found ("tracker:…").
    var sources: [String] = []

    var isTorrent: Bool { url == nil && infoHash != nil }

    /// A link to play, or a torrent a download service can turn into one.
    var playable: Bool {
        if let url { return url.hasPrefix("http://") || url.hasPrefix("https://") }
        return infoHash != nil && !Debrid.signedIn.isEmpty
    }
}

/// A subtitle file an add-on offers.
struct Subtitle: Hashable {
    var id: String
    var url: String
    var lang: String
    var addon: String
}

/// Where a film or episode was left, for Continue watching.
struct ProgressEntry: Codable, Hashable, Identifiable {
    var item: MediaItem
    var episodeId: String = ""
    var episodeLabel: String = ""
    var positionMs: Int64
    var durationMs: Int64
    var updatedAt: Date = Date()

    var id: String { item.id + "|" + episodeId }
    var fraction: Double { durationMs > 0 ? Double(positionMs) / Double(durationMs) : 0 }
}
