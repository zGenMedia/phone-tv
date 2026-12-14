import SwiftUI

/// The same colours as the Android edition: a dark room, and one accent the viewer picks.
struct Palette: Identifiable {
    let name: String
    let accent: UInt32
    let onAccent: UInt32
    let soft: UInt32
    var id: String { name }
}

enum Theme {
    static let palettes: [Palette] = [
        Palette(name: "Classic", accent: 0xF1F3F4, onAccent: 0x101114, soft: 0xFFFFFF),
        Palette(name: "Ember", accent: 0xFFB547, onAccent: 0x1A1205, soft: 0xFFD08A),
        Palette(name: "Crimson", accent: 0xE5484D, onAccent: 0xFFFFFF, soft: 0xFF9396),
        Palette(name: "Ocean", accent: 0x3E8BFF, onAccent: 0xFFFFFF, soft: 0x9CC2FF),
        Palette(name: "Violet", accent: 0x8E6BFF, onAccent: 0xFFFFFF, soft: 0xC2B0FF),
        Palette(name: "Emerald", accent: 0x2FBF71, onAccent: 0x04210F, soft: 0x8BE3B1),
        Palette(name: "Rose", accent: 0xF2619C, onAccent: 0xFFFFFF, soft: 0xFFA6C8),
    ]

    static let text = Color(hex: 0xFFFFFF)
    static let textDim = Color(hex: 0xC4C7CE)
    static let muted = Color(hex: 0xB4B8C2)

    static func background(black: Bool) -> Color { Color(hex: black ? 0x000000 : 0x0E0F13) }
    static func surface(black: Bool) -> Color { Color(hex: black ? 0x15161A : 0x1E2027) }
    static func panel(black: Bool) -> Color { Color(hex: black ? 0x0B0B0D : 0x16171C) }
}

extension Color {
    init(hex: UInt32) {
        self.init(red: Double((hex >> 16) & 0xFF) / 255, green: Double((hex >> 8) & 0xFF) / 255, blue: Double(hex & 0xFF) / 255)
    }
}

/// The viewer's choices, kept on the device.
final class Prefs: ObservableObject {
    static let shared = Prefs()
    private let d = UserDefaults.standard

    @Published var accentIndex: Int { didSet { d.set(accentIndex, forKey: "accent") } }
    @Published var trueBlack: Bool { didSet { d.set(trueBlack, forKey: "trueBlack") } }
    @Published var autoPlayFirst: Bool { didSet { d.set(autoPlayFirst, forKey: "autoPlayFirst") } }
    @Published var preferredSubtitles: String { didSet { d.set(preferredSubtitles, forKey: "subtitleLang") } }
    @Published var tmdbKey: String { didSet { d.set(tmdbKey, forKey: "tmdbKey") } }
    /// Rows the viewer turned off on For you.
    @Published var hiddenRows: Set<String> { didSet { d.set(Array(hiddenRows), forKey: "hiddenRows") } }

    private init() {
        accentIndex = d.integer(forKey: "accent")
        trueBlack = d.bool(forKey: "trueBlack")
        autoPlayFirst = d.bool(forKey: "autoPlayFirst")
        preferredSubtitles = d.string(forKey: "subtitleLang") ?? (Locale.current.language.languageCode?.identifier ?? "en")
        tmdbKey = d.string(forKey: "tmdbKey") ?? ""
        hiddenRows = Set(d.stringArray(forKey: "hiddenRows") ?? [])
    }

    var palette: Palette { Theme.palettes[max(0, min(Theme.palettes.count - 1, accentIndex))] }
    var accent: Color { Color(hex: palette.accent) }
    var onAccent: Color { Color(hex: palette.onAccent) }
    var background: Color { Theme.background(black: trueBlack) }
    var surface: Color { Theme.surface(black: trueBlack) }
    var panel: Color { Theme.panel(black: trueBlack) }
}
