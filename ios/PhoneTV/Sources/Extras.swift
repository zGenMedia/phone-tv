import SwiftUI

// ====================================================================== scenes

/// A moment the viewer saved in a film or episode, to watch again from there.
struct SavedScene: Codable, Hashable, Identifiable {
    var id = UUID().uuidString
    var item: MediaItem
    var episodeId = ""
    var episodeLabel = ""
    var name = ""
    var atMs: Int64
    var made = Date()

    var label: String { name.isEmpty ? "Scene at " + SavedScene.clock(atMs) : name }

    static func clock(_ ms: Int64) -> String {
        let t = max(0, ms / 1000)
        return t >= 3600 ? String(format: "%d:%02d:%02d", t / 3600, t / 60 % 60, t % 60) : String(format: "%d:%02d", t / 60, t % 60)
    }
}

// ====================================================================== profiles

/// Profiles: each one has its own Continue watching, My list and scenes, as on Android.
@MainActor
final class Profiles: ObservableObject {
    static let shared = Profiles()

    struct Profile: Codable, Hashable, Identifiable {
        var id = UUID().uuidString
        var name: String
        var colour: Int
    }

    @Published private(set) var all: [Profile]
    @Published private(set) var current: String

    private init() {
        let d = UserDefaults.standard
        if let data = d.data(forKey: "profiles"), let list = try? JSONDecoder().decode([Profile].self, from: data), !list.isEmpty {
            all = list
        } else {
            all = [Profile(id: "main", name: "Me", colour: 0)]
        }
        current = d.string(forKey: "profile") ?? "main"
    }

    var me: Profile { all.first { $0.id == current } ?? all[0] }

    /// The folder name for this profile's files; the first profile keeps the plain names.
    var prefix: String { current == "main" ? "" : current + "-" }

    func add(_ name: String) {
        all.append(Profile(name: name, colour: all.count % Theme.palettes.count))
        save()
    }

    func remove(_ p: Profile) {
        guard p.id != "main" else { return }
        all.removeAll { $0.id == p.id }
        if current == p.id { use(all[0]) }
        save()
    }

    func use(_ p: Profile) {
        current = p.id
        UserDefaults.standard.set(p.id, forKey: "profile")
        Library.shared.reload()
    }

    private func save() { UserDefaults.standard.set(try? JSONEncoder().encode(all), forKey: "profiles") }
}

struct ProfilesView: View {
    @EnvironmentObject var prefs: Prefs
    @ObservedObject var profiles = Profiles.shared
    @State private var typed = ""

    var body: some View {
        List {
            Section {
                ForEach(profiles.all) { p in
                    Button { profiles.use(p) } label: {
                        HStack {
                            Circle().fill(Color(hex: Theme.palettes[p.colour % Theme.palettes.count].accent)).frame(width: 26, height: 26)
                                .overlay(Text(String(p.name.prefix(1))).font(.caption.bold()).foregroundStyle(.black))
                            Text(p.name)
                            Spacer()
                            if p.id == profiles.current { Image(systemName: "checkmark").foregroundStyle(prefs.accent) }
                        }
                    }
                    .foregroundStyle(Theme.text)
                    .contextMenu { if p.id != "main" { Button("Remove", role: .destructive) { profiles.remove(p) } } }
                }
                .removable { idx in idx.map { profiles.all[$0] }.forEach(profiles.remove) }
            } footer: { Text("Each profile has its own Continue watching, My list and scenes.") }
            Section("New profile") {
                TextField("Name", text: $typed)
                Button("Add") { profiles.add(typed.trimmingCharacters(in: .whitespaces)); typed = "" }
                    .disabled(typed.trimmingCharacters(in: .whitespaces).isEmpty)
            }
        }
        .scrollContentBackground(.hidden)
        .background(prefs.background.ignoresSafeArea())
        .navigationTitle("Profiles")
    }
}

// ====================================================================== lights

/// Dims the room while something plays and brings the lights back on pause or at the end:
/// Philips Hue (paired on the home network) or Home Assistant (address and token).
enum Lights {
    enum Kind: String { case none, hue, homeAssistant }

    static var kind: Kind { Kind(rawValue: UserDefaults.standard.string(forKey: "lightsKind") ?? "") ?? .none }
    static var dimTo: Int { UserDefaults.standard.object(forKey: "lightsDim") as? Int ?? 10 }

    // Hue
    static var hueBridge: String { UserDefaults.standard.string(forKey: "hueBridge") ?? "" }
    static var hueGroup: String { UserDefaults.standard.string(forKey: "hueGroup") ?? "0" }

    /// Finds the bridge on the home network (Philips' own lookup).
    static func findBridge() async -> String? {
        guard let d = try? await Net.data("https://discovery.meethue.com/"),
              let list = (try? JSONSerialization.jsonObject(with: d)) as? [[String: Any]] else { return nil }
        return list.first?.str("internalipaddress")
    }

    /// Pairs after the bridge's round button has been pressed.
    static func pairHue(_ bridge: String) async throws {
        var r = URLRequest(url: URL(string: "http://\(bridge)/api")!)
        r.httpMethod = "POST"
        r.httpBody = try JSONSerialization.data(withJSONObject: ["devicetype": "phonetv#iphone"])
        let (d, _) = try await Net.session.data(for: r)
        let answer = (try? JSONSerialization.jsonObject(with: d)) as? [[String: Any]] ?? []
        guard let user = answer.first?.obj("success")?.str("username"), !user.isEmpty else {
            throw Net.Failure.notJSON("the bridge — press its round button, then try again within 30 seconds")
        }
        Keychain.set("hue.user", user)
        UserDefaults.standard.set(bridge, forKey: "hueBridge")
        UserDefaults.standard.set(Kind.hue.rawValue, forKey: "lightsKind")
    }

    /// Rooms on the bridge, for choosing which to dim.
    static func hueRooms() async -> [(String, String)] {
        guard let user = Keychain.get("hue.user"),
              let d = try? await Net.data("http://\(hueBridge)/api/\(user)/groups"),
              let o = (try? JSONSerialization.jsonObject(with: d)) as? [String: Any] else { return [] }
        return [("0", "Every light")] + o.compactMap { k, v in ((v as? [String: Any])?.str("name")).map { (k, $0) } }.sorted { $0.1 < $1.1 }
    }

    // Home Assistant
    static var haUrl: String { UserDefaults.standard.string(forKey: "haUrl") ?? "" }
    static var haArea: String { UserDefaults.standard.string(forKey: "haEntity") ?? "" }

    static func setHomeAssistant(url: String, token: String, entity: String) {
        var u = url.trimmingCharacters(in: .whitespaces)
        while u.hasSuffix("/") { u.removeLast() }
        UserDefaults.standard.set(u, forKey: "haUrl")
        UserDefaults.standard.set(entity, forKey: "haEntity")
        Keychain.set("ha.token", token)
        UserDefaults.standard.set(Kind.homeAssistant.rawValue, forKey: "lightsKind")
    }

    static func off() { UserDefaults.standard.set(Kind.none.rawValue, forKey: "lightsKind") }

    /// Playing: dim. Paused or stopped: back up.
    static func playing(_ on: Bool) {
        Task {
            switch kind {
            case .none: return
            case .hue:
                guard let user = Keychain.get("hue.user"), let url = URL(string: "http://\(hueBridge)/api/\(user)/groups/\(hueGroup)/action") else { return }
                var r = URLRequest(url: url)
                r.httpMethod = "PUT"
                let bri = on ? max(1, dimTo * 254 / 100) : 254
                r.httpBody = try? JSONSerialization.data(withJSONObject: ["on": true, "bri": bri, "transitiontime": 15])
                _ = try? await Net.session.data(for: r)
            case .homeAssistant:
                guard let token = Keychain.get("ha.token"), !haArea.isEmpty, let url = URL(string: "\(haUrl)/api/services/light/turn_on") else { return }
                var r = URLRequest(url: url)
                r.httpMethod = "POST"
                r.setValue("Bearer " + token, forHTTPHeaderField: "Authorization")
                r.setValue("application/json", forHTTPHeaderField: "Content-Type")
                r.httpBody = try? JSONSerialization.data(withJSONObject: ["entity_id": haArea, "brightness_pct": on ? dimTo : 100, "transition": 1.5])
                _ = try? await Net.session.data(for: r)
            }
        }
    }
}

struct LightsView: View {
    @EnvironmentObject var prefs: Prefs
    @State private var bridge = Lights.hueBridge
    @State private var rooms: [(String, String)] = []
    @State private var problem: String?
    @State private var haUrl = Lights.haUrl
    @State private var haToken = ""
    @State private var haEntity = Lights.haArea
    @State private var dim = Double(Lights.dimTo)
    @State private var refresh = 0

    var body: some View {
        Form {
            Section {
                Text(Lights.kind == .none ? "Off" : Lights.kind == .hue ? "Philips Hue" : "Home Assistant")
                if Lights.kind != .none { Button("Turn off", role: .destructive) { Lights.off(); refresh += 1 } }
                VStack(alignment: .leading) {
                    Text("Dim to \(Int(dim)) % while playing")
                    Picker("Dim to", selection: Binding(get: { Int(dim) }, set: { dim = Double($0); UserDefaults.standard.set($0, forKey: "lightsDim") })) {
                        ForEach(Array(stride(from: 0, through: 60, by: 5)), id: \.self) { Text("\($0) %").tag($0) }
                    }
                }
            } header: { Text("Lights") }
            Section("Philips Hue") {
                TextField("Bridge address", text: $bridge).keyboardType(.numbersAndPunctuation)
                Button("Find the bridge") { Task { bridge = await Lights.findBridge() ?? bridge } }
                Button("Pair (press the bridge's button first)") {
                    Task {
                        do { try await Lights.pairHue(bridge); rooms = await Lights.hueRooms(); problem = nil; refresh += 1 }
                        catch { problem = error.localizedDescription }
                    }
                }
                if !rooms.isEmpty {
                    Picker("Room", selection: Binding(get: { Lights.hueGroup }, set: { UserDefaults.standard.set($0, forKey: "hueGroup"); refresh += 1 })) {
                        ForEach(rooms, id: \.0) { Text($0.1).tag($0.0) }
                    }
                }
            }
            Section("Home Assistant") {
                TextField("Address (http://homeassistant.local:8123)", text: $haUrl).textInputAutocapitalization(.never).keyboardType(.URL)
                SecureField("Long-lived access token", text: $haToken)
                TextField("Lights to dim (light.living_room)", text: $haEntity).textInputAutocapitalization(.never)
                Button("Save") { Lights.setHomeAssistant(url: haUrl, token: haToken, entity: haEntity); refresh += 1 }
                    .disabled(haUrl.isEmpty || haToken.isEmpty || haEntity.isEmpty)
            }
            if let problem { Text(problem).foregroundStyle(.red) }
        }
        .id(refresh)
        .scrollContentBackground(.hidden)
        .background(prefs.background.ignoresSafeArea())
        .navigationTitle("Lights")
        .task { if Lights.kind == .hue { rooms = await Lights.hueRooms() } }
    }
}
