import SwiftUI

/// Apps & services: the streaming services the viewer has, as on the Android edition. For you
/// gets a row of what's on each, from the add-ons' catalogs about that service.
enum MyServices {
    static let known: [[String]] = [
        ["Netflix"], ["Prime Video", "Amazon Prime Video", "Amazon Prime", "Prime"], ["Disney+", "Disney Plus", "Disney"],
        ["Max", "HBO Max", "HBO"], ["Apple TV", "Apple TV+", "Apple TV Plus"], ["Hulu"], ["Paramount+", "Paramount Plus", "Paramount"],
        ["Peacock"], ["Crunchyroll"], ["AMC+", "AMC Plus"], ["BritBox"], ["Crave"], ["CBC Gem"], ["Fubo", "fuboTV"],
        ["ICI Tou.tv", "Tou.tv"], ["iQIYI"], ["aha"], ["Sony LIV", "SonyLIV"], ["Sun NXT"], ["Viki", "Rakuten Viki"], ["Zee5"],
        ["Starz"], ["MGM+", "MGM Plus"], ["Showtime"], ["MUBI"], ["Shudder"], ["Tubi"], ["Pluto TV"],
    ]

    static var chosen: Set<String> {
        get { Set(UserDefaults.standard.stringArray(forKey: "myServices") ?? []) }
        set { UserDefaults.standard.set(Array(newValue), forKey: "myServices") }
    }

    private static func plain(_ s: String) -> String {
        s.lowercased().replacingOccurrences(of: "+", with: " plus")
            .components(separatedBy: CharacterSet.alphanumerics.inverted).filter { !$0.isEmpty }.joined(separator: " ")
    }

    /// Whether a catalog's name is about this service ("Netflix Movies", "Popular on Disney+").
    static func mentions(_ text: String, _ service: String) -> Bool {
        let t = " " + plain(text) + " "
        let names = known.first { $0[0] == service } ?? [service]
        return names.contains { n in let p = plain(n); return p.count >= 3 && t.contains(" " + p + " ") }
    }
}

struct MyServicesView: View {
    @EnvironmentObject var prefs: Prefs
    @State private var chosen = MyServices.chosen

    var body: some View {
        List {
            Section {
                ForEach(MyServices.known, id: \.self) { names in
                    Toggle(isOn: Binding(get: { chosen.contains(names[0]) }, set: { on in
                        if on { chosen.insert(names[0]) } else { chosen.remove(names[0]) }
                        MyServices.chosen = chosen
                    })) {
                        VStack(alignment: .leading) {
                            Text(names[0])
                            Text("Subscription account required").font(.caption).foregroundStyle(Theme.muted)
                        }
                    }
                }
            } footer: {
                Text("Turn on the services you have. For you gets a row of what's on each, from your add-ons' catalogs about that service.")
            }
        }
        .plainBackground()
        .background(prefs.background.ignoresSafeArea())
        .navigationTitle("Apps & services")
    }
}
