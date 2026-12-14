import Foundation

/// Continue watching and My list, kept on the device.
@MainActor
final class Library: ObservableObject {
    static let shared = Library()
    /// Watched this far, a film counts as seen and leaves Continue watching.
    static let done = 0.92

    @Published private(set) var progress: [ProgressEntry] = []
    @Published private(set) var saved: [MediaItem] = []
    private let dir = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]

    private init() {
        progress = load("progress.json") ?? []
        saved = load("mylist.json") ?? []
    }

    private func load<T: Decodable>(_ name: String) -> T? {
        guard let d = try? Data(contentsOf: dir.appendingPathComponent(name)) else { return nil }
        return try? JSONDecoder().decode(T.self, from: d)
    }

    private func store<T: Encodable>(_ value: T, _ name: String) {
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        if let d = try? JSONEncoder().encode(value) { try? d.write(to: dir.appendingPathComponent(name), options: .atomic) }
    }

    var continueWatching: [ProgressEntry] {
        progress.filter { $0.fraction < Self.done }.sorted { $0.updatedAt > $1.updatedAt }
    }

    func position(_ item: MediaItem, episode: String = "") -> Int64 {
        progress.first { $0.item.id == item.id && $0.episodeId == episode && $0.fraction < Self.done }?.positionMs ?? 0
    }

    func update(_ e: ProgressEntry) {
        // One card per title: the episode last watched replaces the one before it.
        progress.removeAll { $0.item.id == e.item.id }
        progress.insert(e, at: 0)
        if progress.count > 200 { progress.removeLast(progress.count - 200) }
        store(progress, "progress.json")
    }

    func forget(_ e: ProgressEntry) {
        progress.removeAll { $0.id == e.id }
        store(progress, "progress.json")
    }

    func isSaved(_ item: MediaItem) -> Bool { saved.contains { $0.id == item.id } }

    func toggleSaved(_ item: MediaItem) {
        if isSaved(item) { saved.removeAll { $0.id == item.id } } else { saved.insert(item, at: 0) }
        store(saved, "mylist.json")
    }
}
