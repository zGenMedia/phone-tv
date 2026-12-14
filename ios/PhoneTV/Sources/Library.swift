import Foundation

/// Continue watching and My list, kept on the device.
@MainActor
final class Library: ObservableObject {
    static let shared = Library()
    /// Watched this far, a film counts as seen and leaves Continue watching.
    static let done = 0.92

    @Published private(set) var progress: [ProgressEntry] = []
    @Published private(set) var saved: [MediaItem] = []
    @Published private(set) var scenes: [SavedScene] = []
    private let dir = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]

    private init() { reload() }

    /// Reads the current profile's files.
    func reload() {
        progress = load("progress.json") ?? []
        saved = load("mylist.json") ?? []
        scenes = load("scenes.json") ?? []
    }

    /// Makes a scene the place the title resumes from, so Play on its page starts there.
    func jumpTo(_ s: SavedScene) {
        let old = progress.first { $0.item.id == s.item.id }
        update(ProgressEntry(item: s.item, episodeId: s.episodeId, episodeLabel: s.episodeLabel, positionMs: s.atMs,
                             durationMs: max(old?.durationMs ?? 0, s.atMs + 60_000)))
    }

    func addScene(_ s: SavedScene) {
        scenes.insert(s, at: 0)
        store(scenes, "scenes.json")
    }

    func removeScene(_ s: SavedScene) {
        scenes.removeAll { $0.id == s.id }
        store(scenes, "scenes.json")
    }

    func renameScene(_ s: SavedScene, _ name: String) {
        guard let i = scenes.firstIndex(where: { $0.id == s.id }) else { return }
        scenes[i].name = name
        store(scenes, "scenes.json")
    }

    private func load<T: Decodable>(_ name: String) -> T? {
        guard let d = try? Data(contentsOf: dir.appendingPathComponent(Profiles.shared.prefix + name)) else { return nil }
        return try? JSONDecoder().decode(T.self, from: d)
    }

    private func store<T: Encodable>(_ value: T, _ name: String) {
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        if let d = try? JSONEncoder().encode(value) { try? d.write(to: dir.appendingPathComponent(Profiles.shared.prefix + name), options: .atomic) }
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
