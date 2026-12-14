import SwiftUI

/// The Live TV tab: favorites, watched lately, then the groups; each channel shows what's on.
struct LiveView: View {
    @EnvironmentObject var prefs: Prefs
    @EnvironmentObject var live: LiveTV
    @State private var typed = ""
    @State private var tuned: LiveTV.Channel?
    @State private var unlocked = false
    @State private var askingPin: String?

    var body: some View {
        List {
            if live.sources.isEmpty {
                Section {
                    Text("Add a playlist (an M3U link or an Xtream login) from your TV provider.").foregroundStyle(Theme.textDim)
                    NavigationLink("Add a playlist") { PlaylistsView() }
                }
            }
            ForEach(live.sources) { s in
                if let what = live.loading[s.id] { Label("\(s.name): \(what)", systemImage: "arrow.down.circle").foregroundStyle(Theme.muted) }
                if let problem = live.problems[s.id] { Label("\(s.name): \(problem)", systemImage: "exclamationmark.triangle").foregroundStyle(.red) }
            }
            if !typed.isEmpty {
                Section("Channels") { ForEach(live.search(typed)) { c in channelRow(c) } }
            } else {
                if !live.favoriteChannels.isEmpty {
                    Section("Favorites") { ForEach(live.favoriteChannels) { c in channelRow(c) } }
                }
                if !live.recentChannels.isEmpty {
                    Section("Watched lately") { ForEach(live.recentChannels.prefix(8)) { c in channelRow(c) } }
                }
                if !live.groups.isEmpty {
                    Section("Groups") {
                        ForEach(live.groups, id: \.self) { g in
                            if LiveTV.isAdult(g) && !unlocked {
                                Button { askingPin = g } label: { Label(g.isEmpty ? "Other" : g, systemImage: "lock.fill") }
                            } else {
                                NavigationLink {
                                    GroupView(group: g, tune: { tuned = $0 })
                                } label: {
                                    HStack { Text(g.isEmpty ? "Other" : g); Spacer(); Text("\(live.channels(in: g).count)").foregroundStyle(Theme.muted) }
                                }
                            }
                        }
                    }
                }
            }
        }
        .scrollContentBackground(.hidden)
        .background(prefs.background.ignoresSafeArea())
        .navigationTitle("Live TV")
        .searchable(text: $typed, prompt: "Channels")
        .refreshable { await live.refreshAll() }
        .toolbar { NavigationLink { PlaylistsView() } label: { Image(systemName: "list.bullet.rectangle") } }
        .fullScreenCover(item: $tuned) { LivePlayer(start: $0) }
        .sheet(item: Binding(get: { askingPin.map { PinAsk(group: $0) } }, set: { askingPin = $0?.group })) { ask in
            PinSheet(creating: live.pin.isEmpty) { entered in
                if live.pin.isEmpty { live.setPin(entered); unlocked = true; return true }
                if entered == live.pin { unlocked = true; return true }
                return false
            }
        }
    }

    struct PinAsk: Identifiable { let group: String; var id: String { group } }

    @ViewBuilder private func channelRow(_ c: LiveTV.Channel) -> some View {
        ChannelRow(channel: c).contentShape(Rectangle()).onTapGesture { tuned = c }
    }
}

struct GroupView: View {
    let group: String
    let tune: (LiveTV.Channel) -> Void
    @EnvironmentObject var prefs: Prefs
    @EnvironmentObject var live: LiveTV

    var body: some View {
        List(live.channels(in: group)) { c in
            ChannelRow(channel: c).contentShape(Rectangle()).onTapGesture { tune(c) }
        }
        .scrollContentBackground(.hidden)
        .background(prefs.background.ignoresSafeArea())
        .navigationTitle(group.isEmpty ? "Other" : group)
        .toolbar {
            Button("Hide group") { live.hiddenGroups.insert(group) }
        }
    }
}

struct ChannelRow: View {
    let channel: LiveTV.Channel
    @EnvironmentObject var live: LiveTV
    @EnvironmentObject var prefs: Prefs

    var body: some View {
        HStack(spacing: 12) {
            AsyncImage(url: URL(string: channel.logo)) { i in i.resizable().aspectRatio(contentMode: .fit) } placeholder: {
                RoundedRectangle(cornerRadius: 6).fill(prefs.surface)
            }
            .frame(width: 56, height: 34)
            VStack(alignment: .leading, spacing: 2) {
                Text(channel.name).font(.subheadline.bold()).lineLimit(1)
                if let p = live.now(channel) {
                    Text(p.title).font(.caption).foregroundStyle(Theme.textDim).lineLimit(1)
                    ProgressView(value: Date().timeIntervalSince(p.start), total: p.stop.timeIntervalSince(p.start)).tint(prefs.accent)
                }
            }
            Spacer()
            Button { live.toggleFavorite(channel) } label: {
                Image(systemName: live.favorites.contains(channel.key) ? "star.fill" : "star").foregroundStyle(prefs.accent)
            }
            .buttonStyle(.plain)
        }
    }
}

struct PinSheet: View {
    let creating: Bool
    let check: (String) -> Bool
    @Environment(\.dismiss) private var dismiss
    @State private var typed = ""
    @State private var wrong = false

    var body: some View {
        NavigationStack {
            Form {
                SecureField(creating ? "Choose a PIN for adult groups" : "PIN", text: $typed).keyboardType(.numberPad)
                if wrong { Text("That isn't the PIN").foregroundStyle(.red) }
            }
            .navigationTitle(creating ? "New PIN" : "Locked group")
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("OK") { if check(typed) { dismiss() } else { wrong = true; typed = "" } }.disabled(typed.count < 4)
                }
            }
        }
        .presentationDetents([.medium])
    }
}

/// Settings for Live TV: add, refresh and remove playlists; guide time shift.
struct PlaylistsView: View {
    @EnvironmentObject var prefs: Prefs
    @EnvironmentObject var live: LiveTV
    @State private var kind = LiveTV.Source.Kind.m3u
    @State private var name = ""
    @State private var link = ""
    @State private var server = ""
    @State private var user = ""
    @State private var pass = ""

    var body: some View {
        Form {
            Section("Add a playlist") {
                Picker("Kind", selection: $kind) { Text("M3U link").tag(LiveTV.Source.Kind.m3u); Text("Xtream login").tag(LiveTV.Source.Kind.xtream) }
                    .pickerStyle(.segmented)
                TextField("Name (optional)", text: $name)
                if kind == .m3u {
                    TextField("Playlist link", text: $link).textInputAutocapitalization(.never).autocorrectionDisabled().keyboardType(.URL)
                } else {
                    TextField("Server (example.com:8080)", text: $server).textInputAutocapitalization(.never).autocorrectionDisabled().keyboardType(.URL)
                    TextField("Username", text: $user).textInputAutocapitalization(.never).autocorrectionDisabled()
                    SecureField("Password", text: $pass)
                }
                Button("Add") { Task { await add() } }.disabled(kind == .m3u ? link.isEmpty : (server.isEmpty || user.isEmpty || pass.isEmpty))
            }
            Section("Playlists") {
                ForEach(live.sources) { s in
                    VStack(alignment: .leading, spacing: 4) {
                        Text(s.name).bold()
                        Text("\(live.channels.filter { $0.source == s.id }.count) channels").font(.caption).foregroundStyle(Theme.muted)
                        HStack {
                            Button("Refresh") { Task { await live.refresh(s) } }.buttonStyle(.bordered)
                            Button("Remove", role: .destructive) { live.remove(s) }.buttonStyle(.bordered)
                        }
                    }
                }
            }
            if !live.hiddenGroups.isEmpty {
                Section("Hidden groups") {
                    ForEach(Array(live.hiddenGroups).sorted(), id: \.self) { g in
                        Button("Show \(g.isEmpty ? "Other" : g)") { live.hiddenGroups.remove(g) }
                    }
                }
            }
            Section {
                Button("Forget the PIN", role: .destructive) { live.setPin("") }.disabled(live.pin.isEmpty)
            } footer: { Text("Adult groups stay locked behind the PIN.") }
        }
        .scrollContentBackground(.hidden)
        .background(prefs.background.ignoresSafeArea())
        .navigationTitle("Playlists")
    }

    private func add() async {
        let s = kind == .m3u ? LiveTV.source(fromLink: link, name: name)
            : LiveTV.Source(kind: .xtream, name: name, url: LiveTV.server(server), user: user, pass: pass)
        name = ""; link = ""; server = ""; user = ""; pass = ""
        await live.add(s)
    }
}
