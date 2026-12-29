import SwiftUI

/// For you: a big picture of one title, Continue watching, then rows of films and shows from the
/// catalog and from every add-on catalog that needs no search words.
struct HomeView: View {
    @EnvironmentObject var prefs: Prefs
    @EnvironmentObject var addons: AddonStore
    @EnvironmentObject var library: Library

    @State private var rows: [Row] = []
    @State private var plexContinue: [Plex.Item] = []
    @State private var plexRecent: [Plex.Item] = []
    @State private var failed: String?
    @State private var loading = true

    /// The rows last shown, for Settings › Home rows.
    static var known: [(String, String)] = []

    struct Row: Identifiable {
        let id: String
        let name: String
        let items: [MediaItem]
    }

    var body: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 26) {
                if let hero = rows.first?.items.first { HeroView(item: hero) }
                if !library.continueWatching.isEmpty && !prefs.hiddenRows.contains("continue") {
                    ContinueRow(entries: library.continueWatching)
                }
                if !plexContinue.isEmpty && !prefs.hiddenRows.contains("plex-continue") {
                    PlexRow(title: "Continue on \(Plex.serverName)", items: plexContinue)
                }
                if !plexRecent.isEmpty && !prefs.hiddenRows.contains("plex-recent") {
                    PlexRow(title: "Recently added on \(Plex.serverName)", items: plexRecent)
                }
                ForEach(rows.filter { !prefs.hiddenRows.contains($0.id) }) { row in PosterRow(title: row.name, items: row.items) }
                if loading && rows.isEmpty { ProgressView().frame(maxWidth: .infinity).padding(60) }
                if let failed, rows.isEmpty {
                    VStack(spacing: 12) {
                        Text("Couldn't load the catalog").font(.headline)
                        Text(failed).font(.subheadline).foregroundStyle(Theme.textDim)
                        Button("Try again") { Task { await load() } }.buttonStyle(.borderedProminent)
                    }
                    .frame(maxWidth: .infinity).padding(40)
                }
            }
            .padding(.bottom, 30)
        }
        .background(prefs.background.ignoresSafeArea())
        .navigationTitle("Phone TV")
        .inlineTitle()
        .navigationDestination(for: MediaItem.self) { DetailsView(item: $0) }
        .task { if rows.isEmpty { await load() } }
        .refreshable { await load() }
    }

    private func load() async {
        loading = true
        defer { loading = false }
        var found: [Row] = []
        var lastError: String?
        if Trakt.signedIn {
            if let paused = try? await Trakt.paused(), !paused.isEmpty { found.append(Row(id: "trakt-paused", name: "Paused on Trakt", items: paused)) }
            if let list = try? await Trakt.watchlist(), !list.isEmpty { found.append(Row(id: "trakt-watchlist", name: "Trakt watchlist", items: list)) }
        }
        let traktRows = found
        if Plex.linked {
            plexContinue = (try? await Plex.continueWatching()) ?? []
            plexRecent = (try? await Plex.recentlyAdded()) ?? []
        }
        await withTaskGroup(of: (Int, Row?, String?).self) { group in
            for (i, r) in Catalogs.rows.enumerated() {
                group.addTask {
                    do { return (i, Row(id: r.key, name: r.name, items: try await Catalogs.list(r.key)), nil) }
                    catch { return (i, nil, error.localizedDescription) }
                }
            }
            var ordered: [Int: Row] = [:]
            for await (i, row, err) in group {
                if let row, !row.items.isEmpty { ordered[i] = row }
                if let err { lastError = err }
            }
            found = traktRows + ordered.keys.sorted().compactMap { ordered[$0] }
        }
        // The add-ons' own catalogs, after the main rows, in the viewer's order of add-ons.
        for a in addons.installed where a.enabled {
            for c in a.catalogs where !c.needsInput {
                if let items = try? await AddonStore.catalog(a, c), !items.isEmpty {
                    found.append(Row(id: a.base + c.type + c.id, name: "\(c.name) · \(a.name)", items: items))
                }
            }
        }
        // On your services: the add-on catalogs about each service the viewer has, as one row each.
        var services: [Row] = []
        for name in MyServices.known.map({ $0[0] }) where MyServices.chosen.contains(name) {
            let lists = found.filter { $0.id.hasPrefix("http") && MyServices.mentions($0.name, name) }.map(\.items)
            var seen = Set<String>(), items: [MediaItem] = []
            for i in 0..<(lists.map(\.count).max() ?? 0) {
                for l in lists where i < l.count && seen.insert(l[i].id).inserted { items.append(l[i]) }
            }
            if !items.isEmpty { services.append(Row(id: "svc:" + name, name: "On " + name, items: items)) }
        }
        let leading = found.prefix { $0.id.hasPrefix("trakt") }
        found = Array(leading) + services + Array(found.dropFirst(leading.count))
        rows = found
        HomeView.known = (Plex.linked ? [("plex-continue", "Plex: Continue watching"), ("plex-recent", "Plex: Recently added")] : [])
            + found.map { ($0.id, $0.name) }
        failed = found.isEmpty ? (lastError ?? "No connection") : nil
    }
}

struct HeroView: View {
    let item: MediaItem
    @EnvironmentObject var prefs: Prefs

    var body: some View {
        NavigationLink(value: item) {
            ZStack(alignment: .bottomLeading) {
                Art(url: item.background.isEmpty ? item.poster : item.background)
                    .frame(height: 260).clipped()
                LinearGradient(colors: [.clear, prefs.background], startPoint: .center, endPoint: .bottom)
                VStack(alignment: .leading, spacing: 6) {
                    Text(item.title).font(.title.bold()).foregroundStyle(Theme.text)
                    Text([item.year, item.rating.isEmpty ? "" : "★ \(item.rating)"].filter { !$0.isEmpty }.joined(separator: " · "))
                        .font(.subheadline).foregroundStyle(Theme.textDim)
                    Text(item.summary).font(.footnote).foregroundStyle(Theme.textDim).lineLimit(2)
                }
                .padding(16)
            }
        }
        .buttonStyle(.plain)
    }
}

struct PosterRow: View {
    let title: String
    let items: [MediaItem]

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(title).font(.headline).foregroundStyle(Theme.text).padding(.horizontal, 16)
            ScrollView(.horizontal, showsIndicators: false) {
                LazyHStack(spacing: 12) {
                    ForEach(items) { item in
                        NavigationLink(value: item) { PosterCard(item: item) }.buttonStyle(.plain)
                    }
                }
                .padding(.horizontal, 16)
            }
        }
    }
}

struct PosterCard: View {
    let item: MediaItem
    var width: CGFloat = 116

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            Art(url: item.poster, title: item.title)
                .frame(width: width, height: width * 1.5)
                .clipShape(RoundedRectangle(cornerRadius: 10))
            Text(item.title).font(.caption).foregroundStyle(Theme.textDim).lineLimit(1).frame(width: width, alignment: .leading)
        }
    }
}

struct ContinueRow: View {
    let entries: [ProgressEntry]
    @EnvironmentObject var prefs: Prefs
    @EnvironmentObject var library: Library

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text("Continue watching").font(.headline).padding(.horizontal, 16)
            ScrollView(.horizontal, showsIndicators: false) {
                LazyHStack(spacing: 12) {
                    ForEach(entries) { e in
                        NavigationLink(value: e.item) {
                            VStack(alignment: .leading, spacing: 6) {
                                ZStack(alignment: .bottom) {
                                    Art(url: e.item.background.isEmpty ? e.item.poster : e.item.background)
                                        .frame(width: 220, height: 124).clipped()
                                    GeometryReader { g in
                                        Rectangle().fill(prefs.accent).frame(width: g.size.width * e.fraction, height: 4)
                                            .frame(maxHeight: .infinity, alignment: .bottom)
                                    }
                                }
                                .frame(width: 220, height: 124)
                                .clipShape(RoundedRectangle(cornerRadius: 10))
                                Text(e.item.title).font(.caption.bold()).lineLimit(1)
                                if !e.episodeLabel.isEmpty {
                                    Text(e.episodeLabel).font(.caption2).foregroundStyle(Theme.textDim).lineLimit(1)
                                }
                            }
                            .frame(width: 220, alignment: .leading)
                        }
                        .buttonStyle(.plain)
                        .contextMenu { Button("Remove from Continue watching", role: .destructive) { library.forget(e) } }
                    }
                }
                .padding(.horizontal, 16)
            }
        }
    }
}

/// A picture from the web, with a quiet placeholder while it loads.
struct Art: View {
    let url: String
    /// Written over a plain color when there is no such picture. Left empty, the space stays blank.
    var title: String = ""
    @EnvironmentObject var prefs: Prefs

    var body: some View {
        AsyncImage(url: URL(string: url), transaction: Transaction(animation: .easeOut(duration: 0.2))) { phase in
            switch phase {
            case let .success(image): image.resizable().aspectRatio(contentMode: .fill)
            case .failure where !title.isEmpty: named
            case .empty where url.isEmpty && !title.isEmpty: named
            default: Rectangle().fill(prefs.surface)
            }
        }
    }

    private var named: some View {
        ZStack(alignment: .bottomLeading) {
            LinearGradient(colors: [Color(red: 0.19, green: 0.29, blue: 0.55), Color(red: 0.06, green: 0.09, blue: 0.16)], startPoint: .top, endPoint: .bottom)
            Text(title).font(.subheadline.bold()).foregroundStyle(.white).lineLimit(5).padding(10)
        }
    }
}
