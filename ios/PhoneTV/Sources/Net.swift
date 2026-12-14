import Foundation

/// Plain web requests, with the same manners as the Android edition: a clear name, sensible
/// timeouts, and errors in words a viewer can act on.
enum Net {
    static let version = Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "0"
    static let userAgent = "PhoneTV/\(version) (iOS; +https://zgenmedia.com)"
    /// Some hosts only answer a browser.
    static let browserAgent = "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Mobile/15E148 Safari/604.1"

    static let session: URLSession = {
        let c = URLSessionConfiguration.default
        c.timeoutIntervalForRequest = 20
        c.timeoutIntervalForResource = 40
        c.requestCachePolicy = .reloadIgnoringLocalCacheData
        return URLSession(configuration: c)
    }()

    enum Failure: LocalizedError {
        case status(Int, String)
        case notJSON(String)
        var errorDescription: String? {
            switch self {
            case let .status(code, host): return "\(host) answered \(code)"
            case let .notJSON(host): return "\(host) sent something that isn't a list"
            }
        }
    }

    static func data(_ address: String, headers: [String: String] = [:]) async throws -> Data {
        guard let url = URL(string: address) else { throw URLError(.badURL) }
        var r = URLRequest(url: url)
        r.setValue(userAgent, forHTTPHeaderField: "User-Agent")
        for (k, v) in headers { r.setValue(v, forHTTPHeaderField: k) }
        let (data, response) = try await session.data(for: r)
        if let http = response as? HTTPURLResponse, !(200..<300).contains(http.statusCode) {
            throw Failure.status(http.statusCode, url.host ?? address)
        }
        return data
    }

    static func json(_ address: String, headers: [String: String] = [:]) async throws -> [String: Any] {
        let d = try await data(address, headers: headers)
        guard let o = try JSONSerialization.jsonObject(with: d) as? [String: Any] else {
            throw Failure.notJSON(URL(string: address)?.host ?? address)
        }
        return o
    }

    /// Escapes one part of a path, the way add-ons expect ids ("tt123:1:2") to arrive.
    static func part(_ s: String) -> String {
        var allowed = CharacterSet.urlPathAllowed
        allowed.remove(charactersIn: "/?#")
        return s.addingPercentEncoding(withAllowedCharacters: allowed) ?? s
    }

    static func query(_ s: String) -> String {
        s.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed.subtracting(CharacterSet(charactersIn: "&=+"))) ?? s
    }
}

extension Dictionary where Key == String, Value == Any {
    func str(_ k: String, _ fallback: String = "") -> String {
        if let s = self[k] as? String { return s }
        if let n = self[k] as? NSNumber { return n.stringValue }
        return fallback
    }
    func int(_ k: String) -> Int? { (self[k] as? NSNumber)?.intValue ?? Int(str(k)) }
    func list(_ k: String) -> [[String: Any]] { self[k] as? [[String: Any]] ?? [] }
    func strings(_ k: String) -> [String] { (self[k] as? [Any] ?? []).compactMap { $0 as? String }.filter { !$0.isEmpty } }
    func obj(_ k: String) -> [String: Any]? { self[k] as? [String: Any] }
}
