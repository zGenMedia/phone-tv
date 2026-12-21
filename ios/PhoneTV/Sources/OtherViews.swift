import SwiftUI

/// Search: films and shows whose name or cast match, as the viewer types.
struct SearchView: View {
    @EnvironmentObject var prefs: Prefs
    @State private var typed = ""
    @State private var results: [MediaItem] = []
    @State private var searching = false

    private let columns = [GridItem(.adaptive(minimum: 110), spacing: 12)]

    var body: some View {
        ScrollView {
            if searching { ProgressView().padding(40) }
            LazyVGrid(columns: columns, spacing: 16) {
                ForEach(results) { item in
                    NavigationLink(value: item) { PosterCard(item: item, width: 110) }.buttonStyle(.plain)
                }
            }
            .padding(16)
            if !searching && results.isEmpty && !typed.isEmpty {
                Text("Nothing found for “\(typed)”").foregroundStyle(Theme.textDim).padding(40)
            }
        }
        .background(prefs.background.ignoresSafeArea())
        .navigationTitle("Search")
        .searchable(text: $typed, prompt: "Movies, shows, actors")
        .navigationDestination(for: MediaItem.self) { DetailsView(item: $0) }
        .task(id: typed) {
            // Waits for a pause in typing before asking.
            try? await Task.sleep(nanoseconds: 400_000_000)
            guard !Task.isCancelled else { return }
            searching = true
            results = await Catalogs.search(typed)
            searching = false
        }
    }
}

/// Library: My list and Continue watching.
struct LibraryView: View {
    @EnvironmentObject var prefs: Prefs
    @EnvironmentObject var library: Library
    private let columns = [GridItem(.adaptive(minimum: 110), spacing: 12)]

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 20) {
                if !library.continueWatching.isEmpty { ContinueRow(entries: library.continueWatching) }
                if !library.scenes.isEmpty { ScenesRow() }
                Text("My list").font(.headline).padding(.horizontal, 16)
                if library.saved.isEmpty {
                    Text("Add films and shows with + on their page.").foregroundStyle(Theme.textDim).padding(.horizontal, 16)
                }
                LazyVGrid(columns: columns, spacing: 16) {
                    ForEach(library.saved) { item in
                        NavigationLink(value: item) { PosterCard(item: item, width: 110) }.buttonStyle(.plain)
                    }
                }
                .padding(.horizontal, 16)
            }
            .padding(.vertical, 16)
        }
        .background(prefs.background.ignoresSafeArea())
        .navigationTitle("Library")
        .navigationDestination(for: MediaItem.self) { DetailsView(item: $0) }
    }
}

struct SettingsView: View {
    @EnvironmentObject var prefs: Prefs
    @EnvironmentObject var addons: AddonStore

    var body: some View {
        Form {
            Section("Look") {
                Picker("Accent colour", selection: $prefs.accentIndex) {
                    ForEach(Theme.palettes.indices, id: \.self) { i in
                        HStack {
                            Circle().fill(Color(hex: Theme.palettes[i].accent)).frame(width: 14, height: 14)
                            Text(Theme.palettes[i].name)
                        }
                        .tag(i)
                    }
                }
                Toggle("True black background", isOn: $prefs.trueBlack)
            }
            Section("Playing") {
                Toggle("Play the first source", isOn: $prefs.autoPlayFirst)
                TextField("Subtitle language (e.g. en)", text: $prefs.preferredSubtitles)
                    .textInputAutocapitalization(.never).autocorrectionDisabled()
            }
            Section {
                NavigationLink("Add-ons (\(addons.installed.count))") { AddonsView() }
                NavigationLink("Download services") { ServicesView() }
                NavigationLink("Live TV playlists") { PlaylistsView() }
                NavigationLink("Trakt") { TraktView() }
                NavigationLink("Plex") { PlexView() }
                NavigationLink("Profiles") { ProfilesView() }
                NavigationLink("Lights") { LightsView() }
                NavigationLink("For you rows") { HomeRowsView() }
                NavigationLink("Apps & services") { MyServicesView() }
            } footer: {
                Text("Add-ons find sources, subtitles and extra catalogs. Phone TV comes with none; you choose each one and are responsible for what it serves.")
            }
            Section("About") {
                LabeledContent("Version", value: Net.version)
                Link("zgenmedia.github.io/phone-tv", destination: URL(string: "https://zgenmedia.github.io/phone-tv/")!)
                Link("Source code (GPL-3.0)", destination: URL(string: "https://github.com/zGenMedia/phone-tv")!)
            }
        }
        .plainBackground()
        .background(prefs.background.ignoresSafeArea())
        .navigationTitle("Settings")
    }
}

struct AddonsView: View {
    @EnvironmentObject var prefs: Prefs
    @EnvironmentObject var addons: AddonStore
    @State private var typed = ""
    @State private var adding = false
    @State private var problem: String?

    var body: some View {
        List {
            Section {
                TextField("Add-on link (manifest.json)", text: $typed)
                    .textInputAutocapitalization(.never).autocorrectionDisabled().keyboardType(.URL)
                Button(adding ? "Adding…" : "Add") { Task { await add() } }
                    .disabled(typed.trimmingCharacters(in: .whitespaces).isEmpty || adding)
                if let problem { Text(problem).font(.footnote).foregroundStyle(.red) }
            } footer: {
                Text("Paste the link an add-on's page gives you. Links starting with stremio:// work too.")
            }
            Section("Installed") {
                ForEach(addons.installed) { a in AddonRow(addon: a) }
                    .editable(remove: { idx in idx.map { addons.installed[$0] }.forEach(addons.remove) },
                              move: { addons.move(from: $0, to: $1) })
            }
        }
        .plainBackground()
        .background(prefs.background.ignoresSafeArea())
        .navigationTitle("Add-ons")
        #if os(iOS)
        .toolbar { EditButton() }
        #endif
    }

    private func add() async {
        adding = true
        problem = nil
        do {
            try await addons.install(typed)
            typed = ""
        } catch {
            problem = "Couldn't add it: \(error.localizedDescription)"
        }
        adding = false
    }
}

/// Settings › For you rows: each row on or off.
struct HomeRowsView: View {
    @EnvironmentObject var prefs: Prefs

    var body: some View {
        List {
            row("continue", "Continue watching")
            ForEach(HomeView.known, id: \.0) { r in row(r.0, r.1) }
        }
        .plainBackground()
        .background(prefs.background.ignoresSafeArea())
        .navigationTitle("For you rows")
    }

    private func row(_ id: String, _ name: String) -> some View {
        Toggle(name, isOn: Binding(get: { !prefs.hiddenRows.contains(id) },
                                   set: { on in if on { prefs.hiddenRows.remove(id) } else { prefs.hiddenRows.insert(id) } }))
    }
}

/// Settings › Trakt: sign in with a code, or out.
struct TraktView: View {
    @EnvironmentObject var prefs: Prefs
    @State private var code: Trakt.Code?
    @State private var problem: String?
    @State private var refresh = 0
    @State private var waiting: Task<Void, Never>?

    var body: some View {
        Form {
            if Trakt.signedIn {
                LabeledContent("Signed in", value: Trakt.account)
                Button("Sign out", role: .destructive) { Trakt.signOut(); refresh += 1 }
            } else if let code {
                Text("On any phone or computer, open \(code.page) and enter").foregroundStyle(Theme.textDim)
                Text(code.user).font(.system(size: 34, weight: .bold, design: .monospaced)).copyable()
                ProgressView("Waiting for Trakt…")
            } else {
                Button("Sign in with a code") { start() }
                if let problem { Text(problem).foregroundStyle(.red) }
            }
        }
        .id(refresh)
        .plainBackground()
        .background(prefs.background.ignoresSafeArea())
        .navigationTitle("Trakt")
        .onDisappear { waiting?.cancel() }
    }

    private func start() {
        waiting = Task {
            do {
                let c = try await Trakt.begin()
                code = c
                while !Task.isCancelled && Date() < c.until {
                    try await Task.sleep(nanoseconds: UInt64(c.every * 1_000_000_000))
                    if try await Trakt.finish(c) { code = nil; refresh += 1; return }
                }
                code = nil
            } catch {
                code = nil
                problem = error.localizedDescription
            }
        }
    }
}

/// Saved scenes: a tap opens the title, set to start from that moment.
struct ScenesRow: View {
    @EnvironmentObject var library: Library

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text("Scenes").font(.headline).padding(.horizontal, 16)
            ScrollView(.horizontal, showsIndicators: false) {
                LazyHStack(spacing: 12) {
                    ForEach(library.scenes) { sc in
                        NavigationLink(value: sc.item) {
                            VStack(alignment: .leading, spacing: 4) {
                                Art(url: sc.item.background.isEmpty ? sc.item.poster : sc.item.background)
                                    .frame(width: 200, height: 112).clipShape(RoundedRectangle(cornerRadius: 10))
                                Text(sc.label).font(.caption.bold()).lineLimit(1)
                                Text(sc.item.title + (sc.episodeLabel.isEmpty ? "" : " · " + sc.episodeLabel)).font(.caption2)
                                    .foregroundStyle(Theme.textDim).lineLimit(1)
                            }
                            .frame(width: 200, alignment: .leading)
                        }
                        .buttonStyle(.plain)
                        .simultaneousGesture(TapGesture().onEnded { library.jumpTo(sc) })
                        .contextMenu { Button("Remove scene", role: .destructive) { library.removeScene(sc) } }
                    }
                }
                .padding(.horizontal, 16)
            }
        }
    }
}

private struct AddonRow: View {
    let addon: Addon
    @EnvironmentObject var addons: AddonStore

    var body: some View {
        Toggle(isOn: Binding(get: { addon.enabled }, set: { addons.setEnabled(addon, $0) })) {
            VStack(alignment: .leading) {
                Text(addon.name).font(.body.bold())
                Text(details).font(.caption).foregroundStyle(Theme.muted)
            }
        }
        .contextMenu { Button("Remove", role: .destructive) { addons.remove(addon) } }
    }

    private var details: String {
        [addon.version, addon.resources.joined(separator: ", ")].filter { !$0.isEmpty }.joined(separator: " · ")
    }
}
