import SwiftUI

/// A title's page: picture, facts, Play (or Resume), My list, and for a show its seasons and episodes.
struct DetailsView: View {
    @State var item: MediaItem
    @EnvironmentObject var prefs: Prefs
    @EnvironmentObject var library: Library

    @State private var details: Details?
    @State private var failed: String?
    @State private var season = 1
    @State private var watching: Watch?

    /// What the Sources page is about to look for.
    struct Watch: Hashable, Identifiable {
        let item: MediaItem
        let episode: Episode?
        var id: String { item.id + (episode?.id ?? "") }
        var streamId: String { episode?.id ?? item.id }
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                ZStack(alignment: .bottomLeading) {
                    Art(url: (details?.background).flatMap { $0.isEmpty ? nil : $0 } ?? (item.background.isEmpty ? item.poster : item.background))
                        .frame(height: 240).clipped()
                    LinearGradient(colors: [.clear, prefs.background], startPoint: .center, endPoint: .bottom)
                }
                VStack(alignment: .leading, spacing: 10) {
                    Text(item.title).font(.largeTitle.bold())
                    Text(facts).font(.subheadline).foregroundStyle(Theme.textDim)
                    HStack(spacing: 10) {
                        Button { watching = Watch(item: item, episode: nextEpisode) } label: {
                            Label(playLabel, systemImage: "play.fill").frame(maxWidth: .infinity)
                        }
                        .buttonStyle(.borderedProminent)
                        .foregroundStyle(prefs.onAccent)
                        if let t = details?.trailerId, !t.isEmpty, let url = URL(string: "https://www.youtube.com/watch?v=\(t)") {
                            Link(destination: url) { Image(systemName: "film") }.buttonStyle(.bordered)
                        }
                        Button { library.toggleSaved(item) } label: {
                            Image(systemName: library.isSaved(item) ? "checkmark" : "plus")
                        }
                        .buttonStyle(.bordered)
                    }
                    Text(details?.summary.isEmpty == false ? details!.summary : item.summary)
                        .font(.body).foregroundStyle(Theme.textDim)
                    if let d = details, !d.cast.isEmpty {
                        Text("Cast: " + d.cast.prefix(8).joined(separator: ", ")).font(.footnote).foregroundStyle(Theme.muted)
                    }
                    if let d = details, !d.directors.isEmpty {
                        Text("Director: " + d.directors.joined(separator: ", ")).font(.footnote).foregroundStyle(Theme.muted)
                    }
                    if let failed { Text(failed).font(.footnote).foregroundStyle(.red) }
                }
                .padding(.horizontal, 16)
                if let d = details, item.isShow, !d.episodes.isEmpty { episodes(d) }
            }
            .padding(.bottom, 30)
        }
        .background(prefs.background.ignoresSafeArea())
        .navigationBarTitleDisplayMode(.inline)
        .navigationDestination(item: $watching) { SourcesView(watch: $0) }
        .task { await load() }
    }

    private var facts: String {
        var parts = [item.year]
        if let d = details {
            parts.append(d.runtime)
            if !d.rating.isEmpty { parts.append("★ \(d.rating)") }
            parts.append(d.genres.prefix(3).joined(separator: ", "))
        } else if !item.rating.isEmpty { parts.append("★ \(item.rating)") }
        return parts.filter { !$0.isEmpty }.joined(separator: " · ")
    }

    /// For a show: the episode after the last one watched, or the first.
    private var nextEpisode: Episode? {
        guard item.isShow, let d = details, !d.episodes.isEmpty else { return nil }
        let watched = library.progress.first { $0.item.id == item.id }
        guard let watched, let i = d.episodes.firstIndex(where: { $0.id == watched.episodeId }) else {
            return d.episodes.first { $0.season != 0 } ?? d.episodes.first
        }
        if watched.fraction < Library.done { return d.episodes[i] }
        return i + 1 < d.episodes.count ? d.episodes[i + 1] : d.episodes[i]
    }

    private var playLabel: String {
        if let e = nextEpisode { return (library.position(item, episode: e.id) > 0 ? "Resume " : "Play ") + "S\(e.season) E\(e.number)" }
        return library.position(item) > 0 ? "Resume" : "Play"
    }

    @ViewBuilder private func episodes(_ d: Details) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach(d.seasons, id: \.self) { s in
                        Button(s == 0 ? "Specials" : "Season \(s)") { season = s }
                            .buttonStyle(.bordered)
                            .tint(s == season ? prefs.accent : Theme.muted)
                    }
                }
                .padding(.horizontal, 16)
            }
            ForEach(d.season(season)) { e in
                Button { watching = Watch(item: item, episode: e) } label: {
                    HStack(alignment: .top, spacing: 12) {
                        Art(url: e.thumbnail).frame(width: 140, height: 79).clipShape(RoundedRectangle(cornerRadius: 8))
                        VStack(alignment: .leading, spacing: 4) {
                            Text("\(e.number). \(e.title)").font(.subheadline.bold()).foregroundStyle(Theme.text).lineLimit(2)
                            Text(e.overview).font(.caption).foregroundStyle(Theme.textDim).lineLimit(3)
                        }
                        Spacer(minLength: 0)
                    }
                    .padding(.horizontal, 16)
                }
                .buttonStyle(.plain)
            }
        }
    }

    private func load() async {
        do {
            var copy = item
            let d = try await Catalogs.details(&copy)
            item = copy
            details = d
            if let e = nextEpisode { season = e.season } else if let first = d.seasons.first { season = first }
        } catch {
            failed = error.localizedDescription
        }
    }
}
