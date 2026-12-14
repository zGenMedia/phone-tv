import SwiftUI

/// Every add-on's sources for a film or episode, listed as they arrive. Picking one plays it;
/// with Play the first source on, the first playable one starts by itself.
struct SourcesView: View {
    let watch: DetailsView.Watch
    @EnvironmentObject var prefs: Prefs
    @EnvironmentObject var addons: AddonStore

    @State private var found: [Stream] = []
    @State private var waiting: [String] = []
    @State private var finished = false
    @State private var playing: PlayRequest?
    @State private var autoStarted = false

    var body: some View {
        List {
            if addons.installed.filter({ $0.enabled }).isEmpty {
                Section {
                    Text("Add an add-on in Settings › Add-ons to find sources for films and shows.")
                        .foregroundStyle(Theme.textDim)
                }
            }
            if !waiting.isEmpty {
                Section { Label("Waiting for " + waiting.joined(separator: ", "), systemImage: "hourglass").foregroundStyle(Theme.muted) }
            }
            ForEach(groups, id: \.0) { group in
                Section(group.0) {
                    ForEach(group.1) { s in
                        Button { play(s) } label: { row(s) }
                            .disabled(!s.playable && s.externalUrl == nil)
                    }
                }
            }
            if finished && found.isEmpty && !addons.installed.isEmpty {
                Section { Text("None of your add-ons has a source for this.").foregroundStyle(Theme.textDim) }
            }
        }
        .scrollContentBackground(.hidden)
        .background(prefs.background.ignoresSafeArea())
        .navigationTitle(watch.episode?.label ?? watch.item.title)
        .navigationBarTitleDisplayMode(.inline)
        .fullScreenCover(item: $playing) { PlayerScreen(request: $0) }
        .task { await look() }
    }

    private var groups: [(String, [Stream])] {
        var order: [String] = []
        var by: [String: [Stream]] = [:]
        for s in found {
            if by[s.addon] == nil { order.append(s.addon) }
            by[s.addon, default: []].append(s)
        }
        return order.map { ($0, by[$0] ?? []) }
    }

    @ViewBuilder private func row(_ s: Stream) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(s.name).font(.subheadline.bold()).foregroundStyle(Theme.text)
            if !s.title.isEmpty { Text(s.title).font(.caption).foregroundStyle(Theme.textDim).lineLimit(4) }
            let size = AddonStore.sizeLabel(s.size)
            if !size.isEmpty { Text(size).font(.caption2).foregroundStyle(Theme.muted) }
            if s.isTorrent {
                Text(s.playable ? "Through " + (Debrid.signedIn.first?.name ?? "") : "A torrent: sign in to a download service in Settings to play it")
                    .font(.caption2).foregroundStyle(Theme.muted)
            }
        }
        .padding(.vertical, 4)
    }

    private func look() async {
        guard found.isEmpty else { return }
        let type = watch.item.isShow ? "series" : "movie"
        for await (soFar, still) in addons.streams(type: type, id: watch.streamId, addons: addons.installed) {
            found = soFar
            waiting = still
            if prefs.autoPlayFirst, !autoStarted, let first = soFar.first(where: \.playable) {
                autoStarted = true
                play(first)
            }
        }
        finished = true
        waiting = []
    }

    private func play(_ s: Stream) {
        if !s.playable, let page = s.externalUrl, let url = URL(string: page) {
            UIApplication.shared.open(url)
            return
        }
        let type = watch.item.isShow ? "series" : "movie"
        playing = PlayRequest(item: watch.item, episode: watch.episode, stream: s, type: type, streamId: watch.streamId,
                              others: found.filter { $0.playable && $0.id != s.id })
    }
}
