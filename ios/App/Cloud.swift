import AuthenticationServices
import CryptoKit
import Foundation
import Security

/// Addresses. A debug build under test can point them at a stand-in server.
enum Place {
    static let apiKey = "AIzaDemoKeyReplaceWithYourOwnFirebase00"
    static let client = "000000000000-replacewithyourownoauthclientid0.apps.googleusercontent.com"
    static let scheme = "com.googleusercontent.apps.000000000000-replacewithyourownoauthclientid0"
    static let redirect = scheme + ":/oauth2redirect"
    #if DEBUG
    static let fake = ProcessInfo.processInfo.environment["RINGWISE_FAKE"]
    #else
    static let fake: String? = nil
    #endif
    static var google: String { fake.map { $0 + "/google-token" } ?? "https://oauth2.googleapis.com/token" }
    static var idp: String { (fake.map { $0 + "/idp" } ?? "https://identitytoolkit.googleapis.com/v1/accounts:signInWithIdp") + "?key=" + apiKey }
    static var refresh: String { (fake.map { $0 + "/refresh" } ?? "https://securetoken.googleapis.com/v1/token") + "?key=" + apiKey }
    static var store: String { (fake ?? "https://firestore.googleapis.com") + "/v1/" }
    static let root = "projects/example-firebase-project/databases/(default)/documents"
    static func alarms(_ uid: String) -> String { store + root + "/users/\(uid)/alarms" }
    static func changes(_ uid: String) -> String { store + root + "/users/\(uid)/ringChanges" }
}

enum CloudError: Error, Equatable {
    case cancelled, offline, noAnswer, signInAgain, noRingwiseAccount, changedElsewhere, notKnown, timePassed
    case said(String)
    var words: String {
        switch self {
        case .cancelled: "Sign-in was closed."
        case .offline: "No connection."
        case .noAnswer: "No answer."
        case .changedElsewhere: "This alarm was changed on another phone meanwhile. Nothing was saved; the new one is shown."
        case .timePassed: "It was not saved, and its time has passed since. Choose another date or time."
        case .notKnown: "No answer, so it is not known whether this was saved. Look at the list before trying again."
        case .signInAgain: "Your sign-in has ended. Sign in again."
        case .noRingwiseAccount: "That Google account has no Ringwise. Use the one on your Pixel."
        case .said(let s): s
        }
    }
}

/// The sign-in key, only in the Keychain, only on this device. No file fallback.
enum Key {
    private static let base: [String: Any] = [kSecClass as String: kSecClassGenericPassword, kSecAttrService as String: "com.rohitvarma.ringwise.ios", kSecAttrAccount as String: "session"]
    static func save(_ value: String) -> OSStatus {
        SecItemDelete(base as CFDictionary)
        var q = base
        q[kSecValueData as String] = Data(value.utf8)
        q[kSecAttrAccessible as String] = kSecAttrAccessibleWhenUnlockedThisDeviceOnly
        return SecItemAdd(q as CFDictionary, nil)
    }
    static func load() -> String? {
        var q = base
        q[kSecReturnData as String] = true
        var out: CFTypeRef?
        guard SecItemCopyMatching(q as CFDictionary, &out) == errSecSuccess, let d = out as? Data else { return nil }
        return String(data: d, encoding: .utf8)
    }
    @discardableResult static func clear() -> Bool {
        let s = SecItemDelete(base as CFDictionary)
        return s == errSecSuccess || s == errSecItemNotFound
    }
}

struct Session: Codable, Equatable { var uid: String; var email: String; var refreshToken: String }

@MainActor
final class Auth: NSObject, ASWebAuthenticationPresentationContextProviding {
    private(set) var session: Session?
    private var idToken: (value: String, until: Date)?
    /// Set when iOS would not keep the key: signed in only until the app closes.
    private(set) var keptOnlyInMemory = false
    private var web: ASWebAuthenticationSession?
    /// Changes at every sign-in and sign-out; an answer from before is not used.
    private(set) var era = 0

    override init() {
        super.init()
        if let text = Key.load(), let s = try? JSONDecoder().decode(Session.self, from: Data(text.utf8)) { session = s }
    }

    func presentationAnchor(for session: ASWebAuthenticationSession) -> ASPresentationAnchor {
        let scenes = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }
        let scene = scenes.first { $0.activationState == .foregroundActive } ?? scenes.first
        return scene?.keyWindow ?? scene?.windows.first ?? ASPresentationAnchor()
    }

    func signIn() async throws {
        let mine = era
        let verifier = Auth.random(48), state = Auth.random(24)
        let challenge = Auth.url64(Data(SHA256.hash(data: Data(verifier.utf8))))
        var url = URLComponents(string: "https://accounts.google.com/o/oauth2/v2/auth")!
        url.queryItems = [("client_id", Place.client), ("redirect_uri", Place.redirect), ("response_type", "code"), ("scope", "openid email"),
                          ("state", state), ("code_challenge", challenge), ("code_challenge_method", "S256"), ("prompt", "select_account")].map { URLQueryItem(name: $0.0, value: $0.1) }
        let back: URL
        if Place.fake != nil { back = URL(string: Place.redirect + "?code=fake&state=" + (ProcessInfo.processInfo.environment["RINGWISE_FAKE_STATE"] ?? state))! }
        else { back = try await browse(url.url!) }
        let code = try Auth.code(from: back, state: state)
        let google = try await Http.form(Place.google, ["client_id": Place.client, "code": code, "code_verifier": verifier, "grant_type": "authorization_code", "redirect_uri": Place.redirect])
        guard let idt = google["id_token"] as? String else { throw CloudError.said("Google's answer had no sign-in.") }
        let body: [String: Any] = ["postBody": "id_token=\(idt)&providerId=google.com", "requestUri": "http://localhost", "returnSecureToken": true, "returnIdpCredential": false, "autoCreate": false]
        let user: [String: Any]
        do { user = try await Http.json(Place.idp, body) }
        catch CloudError.said(let e) where e.contains("USER_NOT_FOUND") || e.contains("EMAIL_NOT_FOUND") { throw CloudError.noRingwiseAccount }
        guard let uid = user["localId"] as? String, !uid.isEmpty, !uid.contains("/"), let refresh = user["refreshToken"] as? String, let token = user["idToken"] as? String else { throw CloudError.noRingwiseAccount }
        guard mine == era else { throw CloudError.cancelled }
        era += 1
        let s = Session(uid: uid, email: user["email"] as? String ?? "", refreshToken: refresh)
        session = s
        idToken = (token, Date().addingTimeInterval(Auth.seconds(user["expiresIn"]) - 60))
        keep(s)
    }

    private func keep(_ s: Session) {
        guard let d = try? JSONEncoder().encode(s), let text = String(data: d, encoding: .utf8) else { return }
        keptOnlyInMemory = Key.save(text) != errSecSuccess || Key.load() != text
    }

    private func browse(_ url: URL) async throws -> URL {
        try await withCheckedThrowingContinuation { c in
            var done = false
            func finish(_ r: Result<URL, Error>) { if !done { done = true; c.resume(with: r) } }
            let s = ASWebAuthenticationSession(url: url, callbackURLScheme: Place.scheme) { back, error in
                Task { @MainActor in
                    self.web = nil
                    if let back { finish(.success(back)) }
                    else if (error as? ASWebAuthenticationSessionError)?.code == .canceledLogin { finish(.failure(CloudError.cancelled)) }
                    else { let e = error as NSError?; finish(.failure(CloudError.said("iOS could not open Google's page (\(e?.domain ?? "?") \(e?.code ?? 0))."))) }
                }
            }
            s.presentationContextProvider = self
            web = s
            if !s.start() { web = nil; finish(.failure(CloudError.said("iOS could not open Google's page."))) }
        }
    }

    static func code(from url: URL, state: String) throws -> String {
        let items = URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems ?? []
        func one(_ n: String) -> String? { let a = items.filter { $0.name == n }; return a.count == 1 ? a[0].value : nil }
        guard one("state") == state else { throw CloudError.said("The sign-in answer did not match. Try again.") }
        if let e = one("error") { throw e == "access_denied" ? CloudError.cancelled : CloudError.said("Google said: \(e)") }
        guard let code = one("code"), !code.isEmpty else { throw CloudError.said("Google's answer had no sign-in.") }
        return code
    }

    func token(fresh: Bool = false) async throws -> String {
        if !fresh, let t = idToken, t.until > Date() { return t.value }
        guard let s = session else { throw CloudError.signInAgain }
        let mine = era
        let r: [String: Any]
        do { r = try await Http.form(Place.refresh, ["grant_type": "refresh_token", "refresh_token": s.refreshToken]) }
        catch CloudError.said(let e) where ["TOKEN_EXPIRED", "USER_DISABLED", "USER_NOT_FOUND", "INVALID_REFRESH_TOKEN", "INVALID_GRANT_TYPE", "MISSING_REFRESH_TOKEN"].contains(where: { e.contains($0) }) { throw CloudError.signInAgain }
        guard mine == era else { throw CloudError.cancelled }
        guard let t = r["id_token"] as? String, r["user_id"] as? String == s.uid else { throw CloudError.signInAgain }
        idToken = (t, Date().addingTimeInterval(Auth.seconds(r["expires_in"]) - 60))
        if let newer = r["refresh_token"] as? String, newer != s.refreshToken { var n = s; n.refreshToken = newer; session = n; keep(n) }
        return t
    }

    /// False: iOS would not remove the key.
    func signOut() -> Bool {
        era += 1
        session = nil; idToken = nil; keptOnlyInMemory = false
        web?.cancel(); web = nil
        return Key.clear()
    }

    static func seconds(_ any: Any?) -> TimeInterval { (any as? String).flatMap(TimeInterval.init) ?? (any as? NSNumber)?.doubleValue ?? 300 }
    static func random(_ n: Int) -> String { var b = [UInt8](repeating: 0, count: n); precondition(SecRandomCopyBytes(kSecRandomDefault, n, &b) == errSecSuccess); return url64(Data(b)) }
    static func url64(_ d: Data) -> String { d.base64EncodedString().replacingOccurrences(of: "+", with: "-").replacingOccurrences(of: "/", with: "_").replacingOccurrences(of: "=", with: "") }
}

enum Http {
    private static let net: URLSession = {
        let c = URLSessionConfiguration.ephemeral
        c.timeoutIntervalForRequest = 20
        return URLSession(configuration: c)
    }()
    static func form(_ url: String, _ fields: [String: String]) async throws -> [String: Any] {
        var ok = CharacterSet.alphanumerics; ok.insert(charactersIn: "-._~")
        let body = fields.map { "\($0)=\($1.addingPercentEncoding(withAllowedCharacters: ok)!)" }.joined(separator: "&")
        return try await post(url, Data(body.utf8), "application/x-www-form-urlencoded")
    }
    static func json(_ url: String, _ body: [String: Any]) async throws -> [String: Any] {
        try await post(url, JSONSerialization.data(withJSONObject: body), "application/json")
    }
    private static func post(_ url: String, _ body: Data, _ type: String) async throws -> [String: Any] {
        var r = URLRequest(url: URL(string: url)!)
        r.httpMethod = "POST"; r.httpBody = body
        r.setValue(type, forHTTPHeaderField: "Content-Type")
        r.setValue("com.rohitvarma.ringwise.ios", forHTTPHeaderField: "X-Ios-Bundle-Identifier")
        return try await send(r).body
    }
    static func get(_ url: URL, token: String, tolerate: Set<Int> = [401]) async throws -> (status: Int, body: [String: Any]) {
        var r = URLRequest(url: url)
        r.setValue("Bearer " + token, forHTTPHeaderField: "Authorization")
        return try await send(r, tolerate: tolerate)
    }
    static func commit(_ body: [String: Any], token: String) async throws -> (status: Int, body: [String: Any]) {
        var r = URLRequest(url: URL(string: Place.store + Place.root + ":commit")!)
        r.httpMethod = "POST"; r.httpBody = try JSONSerialization.data(withJSONObject: body)
        r.setValue("application/json", forHTTPHeaderField: "Content-Type")
        r.setValue("Bearer " + token, forHTTPHeaderField: "Authorization")
        return try await send(r, tolerate: [400, 401, 403, 409])
    }
    private static func send(_ r: URLRequest, tolerate: Set<Int> = []) async throws -> (status: Int, body: [String: Any]) {
        let data: Data, response: URLResponse
        do { (data, response) = try await net.data(for: r) }
        catch let e as URLError {
            switch e.code {
            case .cancelled: throw CloudError.cancelled
            case .notConnectedToInternet, .cannotFindHost, .cannotConnectToHost, .dnsLookupFailed, .dataNotAllowed, .internationalRoamingOff: throw CloudError.offline
            default: throw CloudError.noAnswer
            }
        }
        catch is CancellationError { throw CloudError.cancelled }
        let status = (response as? HTTPURLResponse)?.statusCode ?? 0
        let body = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any]
        if status == 200, let body { return (status, body) }
        if tolerate.contains(status) { return (status, body ?? [:]) }
        let inner = body?["error"] as? [String: Any]
        let text = inner?["message"] as? String ?? body?["error"] as? String ?? "error \(status)"
        throw CloudError.said(String(text.prefix(160)))
    }
}

/// One alarm record as read: its text and the version a change is based on.
struct Rec: Codable, Sendable, Equatable { var id: String; var text: String; var revision: Int; var updateTime: String }

/// Every alarm record of the account, or an error: never part of the list.
enum Reader {
    struct List: Codable, Sendable { var readAt: Date; var uid: String; var records: [Rec]; var unreadable: [String] }

    @MainActor static func read(_ auth: Auth) async throws -> List {
        guard let s = auth.session else { throw CloudError.signInAgain }
        let era = auth.era
        var records: [Rec] = [], unreadable: [String] = [], page: String?, seen = Set<String>(), pages = 0
        repeat {
            var u = URLComponents(string: Place.alarms(s.uid))!
            u.queryItems = [URLQueryItem(name: "pageSize", value: "100")] + (page.map { [URLQueryItem(name: "pageToken", value: $0)] } ?? [])
            u.percentEncodedQuery = u.percentEncodedQuery?.replacingOccurrences(of: "+", with: "%2B")
            let body = try await Store.get(u.url!, auth)
            guard auth.era == era else { throw CloudError.cancelled }
            for d in body["documents"] as? [[String: Any]] ?? [] {
                switch CloudRecord.read(d) {
                case .alarm(let a, let text):
                    if let t = d["updateTime"] as? String { records.append(Rec(id: a.id, text: text, revision: a.revision, updateTime: t)) } else { unreadable.append(a.id) }
                case .deleted: break
                case .unreadable: unreadable.append((d["name"] as? String)?.split(separator: "/").last.map(String.init) ?? "?")
                }
            }
            page = body["nextPageToken"] as? String
            if page?.isEmpty == true { page = nil }
            pages += 1
            if let p = page, !seen.insert(p).inserted || pages > 200 { throw CloudError.said("The list did not end.") }
        } while page != nil
        return List(readAt: Date(), uid: s.uid, records: records, unreadable: unreadable)
    }
}

/// Firestore reads and writes, renewing the sign-in once when it has run out.
@MainActor
enum Store {
    /// nil: there is no such document.
    static func find(_ path: String, _ auth: Auth) async throws -> [String: Any]? {
        let url = URL(string: Place.store + Place.root + path)!
        var (status, body) = try await Http.get(url, token: auth.token(), tolerate: [401, 404])
        if status == 401 { (status, body) = try await Http.get(url, token: auth.token(fresh: true), tolerate: [401, 404]) }
        if status == 401 { throw CloudError.signInAgain }
        return status == 404 ? nil : body
    }
    static func get(_ url: URL, _ auth: Auth) async throws -> [String: Any] {
        var (status, body) = try await Http.get(url, token: auth.token())
        if status == 401 { (status, body) = try await Http.get(url, token: auth.token(fresh: true)) }
        if status == 401 { throw CloudError.signInAgain }
        return body
    }
    /// The new version's time; nil: refused because the document is not (or no longer) as expected.
    static func commit(_ body: [String: Any], _ auth: Auth) async throws -> String? {
        var (status, answer) = try await Http.commit(body, token: auth.token())
        if status == 401 { (status, answer) = try await Http.commit(body, token: auth.token(fresh: true)) }
        switch status {
        case 200: return ((answer["writeResults"] as? [[String: Any]])?.first?["updateTime"] ?? answer["commitTime"]) as? String ?? ""
        case 401: throw CloudError.signInAgain
        case 409, 403: return nil
        default:
            let e = answer["error"] as? [String: Any]
            if e?["status"] as? String == "FAILED_PRECONDITION" { return nil }
            throw CloudError.said(e?["message"] as? String ?? "error \(status)")
        }
    }

    /// Whether this very command is in the cloud: the time of that version, or nil.
    static func landed(_ auth: Auth, id: String, commandID: String) async throws -> String? {
        guard let uid = auth.session?.uid else { throw CloudError.signInAgain }
        let d = try await find("/users/\(uid)/alarms/\(id)", auth)
        let f = d?["fields"] as? [String: [String: Any]]
        return f?["commandId"]?["stringValue"] as? String == commandID ? d?["updateTime"] as? String ?? "" : nil
    }

    /// Writes one alarm (text nil: deletes it). One command id per tap: an answer that got lost is
    /// looked up instead of written twice.
    /// Gives the time of the version that is now in the cloud.
    static func write(_ auth: Auth, id: String, text: String?, revision: Int, base: Rec?, commandID: String, deviceID: String) async throws -> String {
        guard let uid = auth.session?.uid else { throw CloudError.signInAgain }
        let path = "/users/\(uid)/alarms/\(id)"
        let body = Writer.commit(document: Place.root + path, recordID: id, text: text, revision: revision, base: base.map { ($0.revision, $0.updateTime) },
                                 commandID: commandID, deviceID: deviceID, now: Date())
        func mine() async throws -> String? { try await landed(auth, id: id, commandID: commandID) }
        do {
            if let t = try await commit(body, auth) { return t }
            if let t = try await mine() { return t }
            throw CloudError.changedElsewhere
        } catch CloudError.noAnswer {
            do { if let t = try await mine() { return t } } catch CloudError.signInAgain { throw CloudError.signInAgain } catch { throw CloudError.notKnown }
            throw CloudError.said("No answer. Nothing was saved.")
        }
    }

    // ---------- skips and moves shared between the phones ----------
    /// Every ring change of the account (malformed ones left out), with each one's version time.
    static func changes(_ auth: Auth) async throws -> [(RingChange, String)] {
        guard let uid = auth.session?.uid else { throw CloudError.signInAgain }
        var out: [(RingChange, String)] = [], page: String?, pages = 0
        repeat {
            var u = URLComponents(string: Place.changes(uid))!
            u.queryItems = [URLQueryItem(name: "pageSize", value: "300")] + (page.map { [URLQueryItem(name: "pageToken", value: $0)] } ?? [])
            u.percentEncodedQuery = u.percentEncodedQuery?.replacingOccurrences(of: "+", with: "%2B")
            let body = try await get(u.url!, auth)
            for d in body["documents"] as? [[String: Any]] ?? [] { if let c = ChangeDoc.read(d) { out.append(c) } }
            page = (body["nextPageToken"] as? String).flatMap { $0.isEmpty ? nil : $0 }
            pages += 1
            if pages > 50 { throw CloudError.said("The list of skips did not end.") }
        } while page != nil
        return out
    }

    /// Writes `c` as the next version on top of the one this iPhone saw. The new version's time; nil:
    /// the cloud holds another version now.
    static func putChange(_ auth: Auth, _ c: RingChange, updateTime: String?) async throws -> String? {
        guard let uid = auth.session?.uid else { throw CloudError.signInAgain }
        var next = c; next.version = c.version + 1
        let pre: [String: Any] = c.version == 0 || updateTime == nil ? ["exists": false] : ["updateTime": updateTime!]
        let body: [String: Any] = ["writes": [["update": ["name": Place.root + "/users/\(uid)/ringChanges/\(c.key)", "fields": ChangeDoc.fields(next, base: c.version == 0 ? nil : c.version)],
                                              "updateTransforms": [["fieldPath": "serverUpdatedAt", "setToServerValue": "REQUEST_TIME"]], "currentDocument": pre]]]
        return try await commit(body, auth)
    }

    /// The cloud's copy now, nil if there is none.
    static func change(_ auth: Auth, key: String) async throws -> (RingChange, String)? {
        guard let uid = auth.session?.uid else { throw CloudError.signInAgain }
        return try await find("/users/\(uid)/ringChanges/\(key)", auth).flatMap(ChangeDoc.read)
    }

    static func deleteChange(_ auth: Auth, key: String, updateTime: String) async throws {
        guard let uid = auth.session?.uid else { throw CloudError.signInAgain }
        _ = try await commit(["writes": [["delete": Place.root + "/users/\(uid)/ringChanges/\(key)", "currentDocument": ["updateTime": updateTime]]]], auth)
    }

    /// The Pixel's ringing and snoozed rings, from the state it publishes for the website. nil: none published.
    static func pixelNow(_ auth: Auth) async throws -> (device: String, rings: [PixelRing])? {
        guard let uid = auth.session?.uid else { throw CloudError.signInAgain }
        return try await find("/users/\(uid)/remote/state", auth).flatMap(PixelNow.read)
    }

    // ---------- this iPhone among the phones ----------
    struct Phone: Sendable { var id: String; var name: String; var rings: Bool; var createdAt: String; var updateTime: String }

    static func phones(_ auth: Auth) async throws -> [Phone] {
        guard let uid = auth.session?.uid else { throw CloudError.signInAgain }
        let body = try await get(URL(string: Place.store + Place.root + "/users/\(uid)/devices?pageSize=100")!, auth)
        return (body["documents"] as? [[String: Any]] ?? []).compactMap { d in
            guard let f = d["fields"] as? [String: [String: Any]], let id = f["deviceId"]?["stringValue"] as? String, let name = f["name"]?["stringValue"] as? String,
                  let rings = f["ringEnabled"]?["booleanValue"] as? Bool, let active = f["active"]?["booleanValue"] as? Bool,
                  let created = f["createdAt"]?["timestampValue"] as? String, let t = d["updateTime"] as? String else { return nil }
            return Phone(id: id, name: name, rings: rings && active, createdAt: created, updateTime: t)
        }
    }

    static func setRings(_ auth: Auth, deviceID: String, name: String, on: Bool) async throws {
        guard let uid = auth.session?.uid else { throw CloudError.signInAgain }
        let path = "/users/\(uid)/devices/\(deviceID)"
        func put(created: String?, on: Bool, precondition: [String: Any]) -> [String: Any] {
            var f: [String: Any] = ["deviceId": ["stringValue": deviceID], "name": ["stringValue": name], "ringEnabled": ["booleanValue": on], "active": ["booleanValue": true], "protocolVersion": ["integerValue": "1"]]
            var server: [[String: Any]] = [["fieldPath": "lastSeenAt", "setToServerValue": "REQUEST_TIME"]]
            if let created { f["createdAt"] = ["timestampValue": created] } else { server.append(["fieldPath": "createdAt", "setToServerValue": "REQUEST_TIME"]) }
            return ["writes": [["update": ["name": Place.root + path, "fields": f], "updateTransforms": server, "currentDocument": precondition]]]
        }
        var doc = try await find(path, auth)
        if doc == nil {
            if !on { return } // never listed, so nothing to switch off
            _ = try await commit(put(created: nil, on: false, precondition: ["exists": false]), auth)
            doc = try await find(path, auth)
        }
        guard let f = doc?["fields"] as? [String: [String: Any]], let created = f["createdAt"]?["timestampValue"] as? String, let t = doc?["updateTime"] as? String else { throw CloudError.said("The cloud did not list this iPhone.") }
        if f["ringEnabled"]?["booleanValue"] as? Bool == on { return }
        guard try await commit(put(created: created, on: on, precondition: ["updateTime": t]), auth) != nil else { throw CloudError.said("The cloud did not take the ringing choice.") }
    }
}
