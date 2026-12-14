import Foundation
import Security

/// Download services (Real-Debrid, TorBox, Premiumize): a torrent source an add-on offers is
/// turned into an ordinary link from the viewer's own account, as in the Android edition.
/// Keys are kept in the iPhone's keychain, never in the app's files.
enum Debrid {
    enum Service: String, CaseIterable, Identifiable {
        case realDebrid = "realdebrid", torBox = "torbox", premiumize = "premiumize"
        var id: String { rawValue }
        var name: String {
            switch self {
            case .realDebrid: return "Real-Debrid"
            case .torBox: return "TorBox"
            case .premiumize: return "Premiumize"
            }
        }
        /// Where the viewer finds a key to paste, when not signing in with a code.
        var keyPage: String {
            switch self {
            case .realDebrid: return "real-debrid.com/apitoken"
            case .torBox: return "torbox.app/settings"
            case .premiumize: return "premiumize.me/account"
            }
        }
        var hasCodeSignIn: Bool { self != .premiumize }
    }

    static let rd = "https://api.real-debrid.com/rest/1.0/", rdAuth = "https://api.real-debrid.com/oauth/v2/"
    /// Real-Debrid's open client id for apps that sign in with a code.
    private static let rdOpenClient = "X245A4XAIBGVM"
    static let tb = "https://api.torbox.app/v1/api/"
    static let pm = "https://www.premiumize.me/api/"

    enum Problem: LocalizedError {
        case notHeld(String), refused(String), other(String)
        var errorDescription: String? {
            switch self { case let .notHeld(s), let .refused(s), let .other(s): return s }
        }
    }

    // ------------------------------------------------------------------ keys

    static func key(_ s: Service) -> String { Keychain.get("debrid." + s.rawValue) ?? "" }
    static func setKey(_ s: Service, _ value: String) {
        if value.isEmpty { Keychain.remove("debrid." + s.rawValue) } else { Keychain.set("debrid." + s.rawValue, value) }
    }

    /// The services signed in to, the preferred one first.
    static var signedIn: [Service] {
        let first = Service(rawValue: UserDefaults.standard.string(forKey: "debridFirst") ?? "")
        var out: [Service] = []
        if let first, !key(first).isEmpty { out.append(first) }
        for s in Service.allCases where !out.contains(s) && !key(s).isEmpty { out.append(s) }
        return out
    }

    static func setPreferred(_ s: Service) { UserDefaults.standard.set(s.rawValue, forKey: "debridFirst") }

    static func signOut(_ s: Service) {
        setKey(s, "")
        if s == .realDebrid { Keychain.remove("debrid.renewal") }
    }

    // ------------------------------------------------------------------ talking to them

    private struct Answer {
        let code: Int
        let data: Data
        var ok: Bool { (200..<300).contains(code) }
        var json: [String: Any] { (try? JSONSerialization.jsonObject(with: data)) as? [String: Any] ?? [:] }
    }

    private static func send(_ method: String, _ url: String, bearer: String? = nil, form: [(String, String)]? = nil,
                             json: [String: Any]? = nil, multipart: [(String, String)]? = nil) async throws -> Answer {
        guard let u = URL(string: url) else { throw URLError(.badURL) }
        var r = URLRequest(url: u)
        r.httpMethod = method
        r.timeoutInterval = 20
        r.setValue(Net.userAgent, forHTTPHeaderField: "User-Agent")
        if let bearer { r.setValue("Bearer " + bearer, forHTTPHeaderField: "Authorization") }
        if let form {
            r.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
            r.httpBody = form.map { "\(enc($0.0))=\(enc($0.1))" }.joined(separator: "&").data(using: .utf8)
        } else if let json {
            r.setValue("application/json", forHTTPHeaderField: "Content-Type")
            r.httpBody = try JSONSerialization.data(withJSONObject: json)
        } else if let multipart {
            let boundary = "phonetv" + UUID().uuidString
            r.setValue("multipart/form-data; boundary=\(boundary)", forHTTPHeaderField: "Content-Type")
            var body = ""
            for (k, v) in multipart { body += "--\(boundary)\r\nContent-Disposition: form-data; name=\"\(k)\"\r\n\r\n\(v)\r\n" }
            body += "--\(boundary)--\r\n"
            r.httpBody = body.data(using: .utf8)
        }
        let (data, response) = try await Net.session.data(for: r)
        return Answer(code: (response as? HTTPURLResponse)?.statusCode ?? 0, data: data)
    }

    private static func enc(_ s: String) -> String {
        s.addingPercentEncoding(withAllowedCharacters: CharacterSet.alphanumerics.union(CharacterSet(charactersIn: "-._~"))) ?? s
    }

    private static func mustBeLetIn(_ a: Answer) throws {
        if a.code == 401 || a.code == 403 { throw Problem.refused("the service refused the key") }
    }

    // ------------------------------------------------------------------ signing in

    /// Checks a key; gives the account's name to show in Settings.
    static func account(_ s: Service, key: String) async throws -> String {
        switch s {
        case .realDebrid:
            let a = try await send("GET", rd + "user", bearer: key)
            try mustBeLetIn(a)
            guard a.ok else { throw Problem.other("Real-Debrid answered \(a.code)") }
            return a.json.str("username", s.name)
        case .torBox:
            let a = try await send("GET", tb + "user/me", bearer: key)
            try mustBeLetIn(a)
            guard a.ok else { throw Problem.other("TorBox answered \(a.code)") }
            return a.json.obj("data")?.str("email", s.name) ?? s.name
        case .premiumize:
            let a = try await send("GET", pm + "account/info", bearer: key)
            try mustBeLetIn(a)
            let o = a.json
            guard a.ok, o.str("status") == "success" else { throw Problem.refused(o.str("message", "the service refused the key")) }
            return o.str("customer_id", s.name)
        }
    }

    /// A short code the viewer types on the service's site, from any phone or computer.
    struct Code {
        var device = "", user = "", page = ""
        var every: Double = 5
        var until = Date().addingTimeInterval(600)
    }

    static func begin(_ s: Service) async throws -> Code {
        var c = Code()
        if s == .realDebrid {
            let a = try await send("GET", rdAuth + "device/code?client_id=\(rdOpenClient)&new_credentials=yes")
            guard a.ok else { throw Problem.other("Real-Debrid answered \(a.code)") }
            let o = a.json
            c.device = o.str("device_code"); c.user = o.str("user_code")
            c.page = o.str("verification_url", "https://real-debrid.com/device")
            c.every = Double(max(5, o.int("interval") ?? 5))
            c.until = Date().addingTimeInterval(Double(o.int("expires_in") ?? 600))
            return c
        }
        let a = try await send("GET", tb + "user/auth/device/start?app=" + enc("Phone TV"))
        guard a.ok, let d = a.json.obj("data") else { throw Problem.other("TorBox answered \(a.code)") }
        c.device = d.str("device_code"); c.user = d.str("code")
        c.page = d.str("friendly_verification_url", d.str("verification_url", "https://torbox.app/device"))
        c.every = Double(max(5, d.int("interval") ?? 5))
        return c
    }

    /// True once the code has been entered and the key saved; false while still waiting.
    static func finish(_ s: Service, _ c: Code) async throws -> Bool {
        if s == .realDebrid {
            let waiting = try await send("GET", rdAuth + "device/credentials?client_id=\(rdOpenClient)&code=" + enc(c.device))
            guard waiting.ok else { return false }
            let client = waiting.json.str("client_id"), secret = waiting.json.str("client_secret")
            guard !client.isEmpty, !secret.isEmpty else { return false }
            let token = try await send("POST", rdAuth + "token", form: [("client_id", client), ("client_secret", secret),
                                                                          ("code", c.device), ("grant_type", "http://oauth.net/grant_type/device/1.0")])
            guard token.ok else { throw Problem.other("Real-Debrid answered \(token.code)") }
            let t = token.json
            saveRenewal(client: client, secret: secret, refresh: t.str("refresh_token"), until: Date().addingTimeInterval(Double(t.int("expires_in") ?? 3600)))
            setKey(.realDebrid, t.str("access_token"))
            return true
        }
        let a = try await send("POST", tb + "user/auth/device/token", json: ["device_code": c.device])
        let key = a.ok ? (a.json.obj("data")?.str("access_token") ?? "") : ""
        guard !key.isEmpty else { return false }
        setKey(.torBox, key)
        return true
    }

    private static func saveRenewal(client: String, secret: String, refresh: String, until: Date) {
        Keychain.set("debrid.renewal", [client, secret, refresh, String(until.timeIntervalSince1970)].joined(separator: "\n"))
    }

    /// Real-Debrid's code sign-in gives a key that lasts an hour, and a way to get the next one.
    /// A key the service has just turned away is replaced even if it should have time left:
    /// two devices sharing one sign-in end each other's keys, so a refusal means "fetch your own".
    private static func realDebridKey(refused: String? = nil) async throws -> String {
        let current = key(.realDebrid)
        let parts = (Keychain.get("debrid.renewal") ?? "").components(separatedBy: "\n")
        guard parts.count == 4, !parts[2].isEmpty else { return current }
        let goodUntil = Date(timeIntervalSince1970: Double(parts[3]) ?? 0)
        if refused != current && Date() < goodUntil.addingTimeInterval(-60) { return current }
        let token = try await send("POST", rdAuth + "token", form: [("client_id", parts[0]), ("client_secret", parts[1]),
                                                                      ("code", parts[2]), ("grant_type", "http://oauth.net/grant_type/device/1.0")])
        try mustBeLetIn(token)
        guard token.ok else { throw Problem.other("Real-Debrid answered \(token.code)") }
        let t = token.json
        saveRenewal(client: parts[0], secret: parts[1], refresh: t.str("refresh_token", parts[2]),
                    until: Date().addingTimeInterval(Double(t.int("expires_in") ?? 3600)))
        setKey(.realDebrid, t.str("access_token"))
        return key(.realDebrid)
    }

    // ------------------------------------------------------------------ a torrent, as a link

    struct Wanted {
        var hash: String
        var filename: String
        var trackers: [String]
        var season: Int
        var episode: Int

        var magnet: String {
            "magnet:?xt=urn:btih:\(hash.lowercased())" + trackers.map { "&tr=" + enc($0) }.joined()
        }
    }

    private static var found: [String: (url: String, at: Date)] = [:]

    /// Tries each signed-in service in turn; the first that holds the torrent gives the link.
    static func link(for w: Wanted) async throws -> String {
        let memo = "\(w.hash)|\(w.season)|\(w.episode)|\(w.filename)"
        if let f = found[memo], Date().timeIntervalSince(f.at) < 1800 { return f.url }
        let services = signedIn
        guard !services.isEmpty else { throw Problem.notHeld("Sign in to a download service in Settings to play torrent sources.") }
        var last: Error = Problem.notHeld("not held")
        for s in services {
            do {
                let url: String
                switch s {
                case .realDebrid: url = try await viaRealDebrid(w)
                case .torBox: url = try await viaTorBox(key(.torBox), w)
                case .premiumize: url = try await viaPremiumize(key(.premiumize), w)
                }
                found[memo] = (url, Date())
                return url
            } catch { last = error }
        }
        throw last
    }

    private static func viaRealDebrid(_ w: Wanted) async throws -> String {
        var k = try await realDebridKey()
        var added = try await send("POST", rd + "torrents/addMagnet", bearer: k, form: [("magnet", w.magnet)])
        if added.code == 401 || added.code == 403 {
            let fresh = try await realDebridKey(refused: k)
            if fresh != k { k = fresh; added = try await send("POST", rd + "torrents/addMagnet", bearer: k, form: [("magnet", w.magnet)]) }
        }
        try mustBeLetIn(added)
        let id = added.ok ? added.json.str("id") : ""
        guard !id.isEmpty else { throw Problem.notHeld("Real-Debrid wouldn't take the torrent") }
        var kept = false
        defer {
            // A torrent that didn't lead anywhere isn't left in the viewer's account.
            if !kept { let key = k; Task { _ = try? await send("DELETE", rd + "torrents/delete/" + id, bearer: key) } }
        }
        let before = try await send("GET", rd + "torrents/info/" + id, bearer: k)
        let files = before.json.list("files")
        guard let pick = choose(files.map { $0.str("path") }, files.map { Int64($0.int("bytes") ?? 0) }, w) else {
            throw Problem.notHeld("no video in the torrent")
        }
        let chosen = try await send("POST", rd + "torrents/selectFiles/" + id, bearer: k, form: [("files", files[pick].str("id"))])
        guard chosen.ok else { throw Problem.notHeld("Real-Debrid couldn't pick the file") }
        let after = try await send("GET", rd + "torrents/info/" + id, bearer: k).json
        let links = after.strings("links")
        guard after.str("status").lowercased() == "downloaded", let first = links.first else {
            throw Problem.notHeld("Real-Debrid doesn't have it yet")
        }
        let open = try await send("POST", rd + "unrestrict/link", bearer: k, form: [("link", first)])
        let url = open.ok ? open.json.str("download") : ""
        guard !url.isEmpty else { throw Problem.notHeld("Real-Debrid gave no link") }
        kept = true
        return url
    }

    private static func viaTorBox(_ k: String, _ w: Wanted) async throws -> String {
        let made = try await send("POST", tb + "torrents/createtorrent", bearer: k,
                                  multipart: [("magnet", w.magnet), ("add_only_if_cached", "true"), ("allow_zip", "false")])
        try mustBeLetIn(made)
        let d = made.json.obj("data")
        let id = d?.int("torrent_id") ?? d?.int("id") ?? 0
        guard id != 0 else { throw Problem.notHeld("TorBox doesn't have it yet") }
        let listed = try await send("GET", tb + "torrents/mylist?id=\(id)&bypass_cache=true", bearer: k)
        let files = listed.json.obj("data")?.list("files") ?? []
        guard let pick = choose(files.map { $0.str("name", $0.str("short_name")) }, files.map { Int64($0.int("size") ?? 0) }, w) else {
            throw Problem.notHeld("no video in the torrent")
        }
        let link = try await send("GET", tb + "torrents/requestdl?token=\(enc(k))&torrent_id=\(id)&file_id=\(files[pick].str("id"))&zip_link=false&redirect=false", bearer: k)
        let url = link.ok ? link.json.str("data") : ""
        guard url.hasPrefix("http") else { throw Problem.notHeld("TorBox gave no link") }
        return url
    }

    private static func viaPremiumize(_ k: String, _ w: Wanted) async throws -> String {
        let a = try await send("POST", pm + "transfer/directdl", bearer: k, form: [("src", w.magnet)])
        try mustBeLetIn(a)
        let o = a.json
        let files = o.str("status") == "success" ? o.list("content") : []
        guard !files.isEmpty else { throw Problem.notHeld("Premiumize doesn't have it yet") }
        guard let pick = choose(files.map { $0.str("path") }, files.map { Int64($0.int("size") ?? 0) }, w) else {
            throw Problem.notHeld("no video in the torrent")
        }
        let url = files[pick].str("link")
        guard !url.isEmpty else { throw Problem.notHeld("no video in the torrent") }
        return url
    }

    private static let video = [".mkv", ".mp4", ".avi", ".m4v", ".mov", ".ts", ".m2ts", ".webm", ".wmv", ".mpg", ".mpeg", ".flv"]

    /// The file the add-on named; failing that the episode asked for (by "S02E05" or "2x05" in
    /// its name); failing that the biggest video.
    static func choose(_ paths: [String], _ sizes: [Int64], _ w: Wanted) -> Int? {
        var biggest: Int?, episode: Int?
        let named = w.filename.lowercased()
        let pattern = w.season > 0 && w.episode > 0
            ? try? NSRegularExpression(pattern: "(?i)(?:s0*\(w.season)[ ._-]*e0*\(w.episode)(?!\\d)|(?<!\\d)0*\(w.season)x0*\(w.episode)(?!\\d))")
            : nil
        for (i, p) in paths.enumerated() {
            let path = p.lowercased()
            guard video.contains(where: { path.hasSuffix($0) }), !path.contains("sample") else { continue }
            if !named.isEmpty && (path.hasSuffix("/" + named) || path == named) { return i }
            if let pattern, pattern.firstMatch(in: path, range: NSRange(path.startIndex..., in: path)) != nil,
               episode == nil || sizes[i] > sizes[episode!] { episode = i }
            if biggest == nil || sizes[i] > sizes[biggest!] { biggest = i }
        }
        return episode ?? biggest
    }
}

/// The keychain, for sign-ins.
enum Keychain {
    private static let service = "com.zgenmedia.phonetv"

    static func get(_ name: String) -> String? {
        let q: [String: Any] = [kSecClass as String: kSecClassGenericPassword, kSecAttrService as String: service,
                                kSecAttrAccount as String: name, kSecReturnData as String: true, kSecMatchLimit as String: kSecMatchLimitOne]
        var out: AnyObject?
        guard SecItemCopyMatching(q as CFDictionary, &out) == errSecSuccess, let d = out as? Data else { return nil }
        return String(data: d, encoding: .utf8)
    }

    static func set(_ name: String, _ value: String) {
        remove(name)
        let q: [String: Any] = [kSecClass as String: kSecClassGenericPassword, kSecAttrService as String: service,
                                kSecAttrAccount as String: name, kSecValueData as String: Data(value.utf8),
                                kSecAttrAccessible as String: kSecAttrAccessibleAfterFirstUnlock]
        SecItemAdd(q as CFDictionary, nil)
    }

    static func remove(_ name: String) {
        let q: [String: Any] = [kSecClass as String: kSecClassGenericPassword, kSecAttrService as String: service,
                                kSecAttrAccount as String: name]
        SecItemDelete(q as CFDictionary)
    }
}
