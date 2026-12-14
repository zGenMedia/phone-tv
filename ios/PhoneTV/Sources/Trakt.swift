import Foundation

/// Trakt, read only, as in the Android edition: sign in with a code, then the watchlist and
/// what's paused part-way in any app that reports to Trakt show as rows on For you.
enum Trakt {
    /// Phone TV's own Trakt app (zGenMedia). Public by design: a device sign-in needs no secret.
    static let appId = "xMP2zUN8jBPGYd-GAjuUrfycdFD6W34bFEYW_3HpDUk"
    static let api = "https://api.trakt.tv"

    struct Code { var device = "", user = "", page = "https://trakt.tv/activate"; var every: Double = 5; var until = Date() }

    static var signedIn: Bool { !(Keychain.get("trakt.access") ?? "").isEmpty }
    static var account: String { UserDefaults.standard.string(forKey: "traktAccount") ?? "" }

    private static func send(_ path: String, body: [String: Any]? = nil, bearer: String? = nil) async throws -> (Int, Data) {
        var r = URLRequest(url: URL(string: api + path)!)
        r.httpMethod = body == nil ? "GET" : "POST"
        r.setValue("application/json", forHTTPHeaderField: "Content-Type")
        r.setValue("2", forHTTPHeaderField: "trakt-api-version")
        r.setValue(appId, forHTTPHeaderField: "trakt-api-key")
        r.setValue(Net.userAgent, forHTTPHeaderField: "User-Agent")
        if let bearer { r.setValue("Bearer " + bearer, forHTTPHeaderField: "Authorization") }
        if let body { r.httpBody = try JSONSerialization.data(withJSONObject: body) }
        let (d, resp) = try await Net.session.data(for: r)
        return ((resp as? HTTPURLResponse)?.statusCode ?? 0, d)
    }

    static func begin() async throws -> Code {
        let (status, d) = try await send("/oauth/device/code", body: ["client_id": appId])
        guard status == 200, let o = (try? JSONSerialization.jsonObject(with: d)) as? [String: Any] else { throw Net.Failure.status(status, "Trakt") }
        return Code(device: o.str("device_code"), user: o.str("user_code"), page: o.str("verification_url", "https://trakt.tv/activate"),
                    every: Double(max(1, o.int("interval") ?? 5)), until: Date().addingTimeInterval(Double(o.int("expires_in") ?? 600)))
    }

    /// True once approved; false while Trakt still waits.
    static func finish(_ c: Code) async throws -> Bool {
        let (status, d) = try await send("/oauth/device/token", body: ["code": c.device, "client_id": appId])
        if status == 400 || status == 429 { return false }
        guard status == 200, let o = (try? JSONSerialization.jsonObject(with: d)) as? [String: Any] else { throw Net.Failure.status(status, "Trakt") }
        keep(o)
        if let me = try? await send("/users/settings", bearer: Keychain.get("trakt.access")), me.0 == 200,
           let who = ((try? JSONSerialization.jsonObject(with: me.1)) as? [String: Any])?.obj("user") {
            UserDefaults.standard.set(who.str("username"), forKey: "traktAccount")
        }
        return true
    }

    private static func keep(_ o: [String: Any]) {
        Keychain.set("trakt.access", o.str("access_token"))
        Keychain.set("trakt.refresh", o.str("refresh_token"))
        let created = Double(o.int("created_at") ?? Int(Date().timeIntervalSince1970))
        UserDefaults.standard.set(created + Double(o.int("expires_in") ?? 86_400), forKey: "traktExpires")
    }

    static func signOut() {
        Keychain.remove("trakt.access"); Keychain.remove("trakt.refresh")
        UserDefaults.standard.removeObject(forKey: "traktAccount")
    }

    private static func authorized(_ path: String) async throws -> Data {
        if Date().timeIntervalSince1970 > UserDefaults.standard.double(forKey: "traktExpires") - 60 { try await renew() }
        var (status, d) = try await send(path, bearer: Keychain.get("trakt.access"))
        if status == 401 || status == 403 {
            try await renew()
            (status, d) = try await send(path, bearer: Keychain.get("trakt.access"))
        }
        guard status == 200 else { throw Net.Failure.status(status, "Trakt") }
        return d
    }

    private static func renew() async throws {
        let (status, d) = try await send("/oauth/token", body: ["refresh_token": Keychain.get("trakt.refresh") ?? "", "client_id": appId,
                                                                 "grant_type": "refresh_token", "redirect_uri": "urn:ietf:wg:oauth:2.0:oob"])
        if status == 400 || status == 401 { signOut() }
        guard status == 200, let o = (try? JSONSerialization.jsonObject(with: d)) as? [String: Any] else { throw Net.Failure.status(status, "Trakt") }
        keep(o)
    }

    static func watchlist() async throws -> [MediaItem] {
        items(try await authorized("/sync/watchlist?extended=full&sort_by=added&sort_how=desc&limit=100"))
    }

    /// Paused part-way in any app that reports to Trakt.
    static func paused() async throws -> [MediaItem] {
        items(try await authorized("/sync/playback?extended=full&limit=30"))
    }

    private static func items(_ d: Data) -> [MediaItem] {
        let arr = (try? JSONSerialization.jsonObject(with: d)) as? [[String: Any]] ?? []
        var seen = Set<String>()
        return arr.compactMap { e in
            let kind = e.str("type") == "episode" ? "show" : e.str("type")
            guard let o = e.obj(kind), kind == "movie" || kind == "show" else { return nil }
            let imdb = o.obj("ids")?.str("imdb") ?? ""
            guard imdb.hasPrefix("tt"), seen.insert(imdb).inserted else { return nil }
            return MediaItem(id: imdb, type: kind == "show" ? "series" : "movie", title: o.str("title"), year: o.str("year"),
                             poster: "https://images.metahub.space/poster/small/\(imdb)/img",
                             background: "https://images.metahub.space/background/medium/\(imdb)/img",
                             logo: "https://images.metahub.space/logo/medium/\(imdb)/img", summary: o.str("overview"))
        }
    }
}
