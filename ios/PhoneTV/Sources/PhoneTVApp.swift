import SwiftUI
import AVFoundation

@main
struct PhoneTVApp: App {
    @StateObject private var prefs = Prefs.shared
    @StateObject private var addons = AddonStore.shared
    @StateObject private var library = Library.shared

    init() {
        // Films keep playing with the ringer switch off, as a TV would.
        try? AVAudioSession.sharedInstance().setCategory(.playback, mode: .moviePlayback)
    }

    var body: some Scene {
        WindowGroup {
            RootView()
                .environmentObject(prefs)
                .environmentObject(addons)
                .environmentObject(library)
                .preferredColorScheme(.dark)
                .tint(prefs.accent)
        }
    }
}

struct RootView: View {
    @EnvironmentObject var prefs: Prefs

    var body: some View {
        TabView {
            NavigationStack { HomeView() }
                .tabItem { Label("For you", systemImage: "house.fill") }
            NavigationStack { SearchView() }
                .tabItem { Label("Search", systemImage: "magnifyingglass") }
            NavigationStack { LibraryView() }
                .tabItem { Label("Library", systemImage: "rectangle.stack.fill") }
            NavigationStack { SettingsView() }
                .tabItem { Label("Settings", systemImage: "gearshape.fill") }
        }
        .background(prefs.background.ignoresSafeArea())
    }
}
