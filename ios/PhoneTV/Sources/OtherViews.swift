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
            } footer: {
                Text("Add-ons find sources, subtitles and extra catalogs. Phone TV comes with none; you choose each one and are responsible for what it serves.")
            }
            Section("About") {
                LabeledContent("Version", value: Net.version)
                Link("zgenmedia.com", destination: URL(string: "https://zgenmedia.com")!)
                Link("Source code (GPL-3.0)", destination: URL(string: "https://github.com/zGenMedia/phone-tv")!)
            }
        }
        .scrollContentBackground(.hidden)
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
                ForEach(addons.installed) { a in
                    VStack(alignment: .leading, spacing: 4) {
                        Toggle(isOn: Binding(get: { a.enabled }, set: { addons.setEnabled(a, $0) })) {
                            VStack(alignment: .leading) {
                                Text(a.name).font(.body.bold())
                                Text([a.version, a.resources.joined(separator: ", ")].filter { !$0.isEmpty }.joined(separator: " · "))
                                    .font(.caption).foregroundStyle(Theme.muted)
                            }
                        }
                    }
                }
                .onDelete { idx in idx.map { addons.installed[$0] }.forEach(addons.remove) }
                .onMove { addons.move(from: $0, to: $1) }
            }
        }
        .scrollContentBackground(.hidden)
        .background(prefs.background.ignoresSafeArea())
        .navigationTitle("Add-ons")
        .toolbar { EditButton() }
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
