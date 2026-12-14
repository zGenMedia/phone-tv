import SwiftUI

/// Settings › Download services: sign in with a short code (Real-Debrid, TorBox) or a pasted
/// key (all three), pick the one asked first, sign out.
struct ServicesView: View {
    @EnvironmentObject var prefs: Prefs
    @State private var accounts: [Debrid.Service: String] = [:]
    @State private var signingIn: Debrid.Service?
    @State private var pasting: Debrid.Service?
    @State private var refresh = 0

    var body: some View {
        List {
            ForEach(Debrid.Service.allCases) { s in
                Section {
                    if Debrid.key(s).isEmpty {
                        if s.hasCodeSignIn { Button("Sign in with a code") { signingIn = s } }
                        Button("Paste a key") { pasting = s }
                    } else {
                        LabeledContent("Signed in", value: accounts[s] ?? "…")
                        if Debrid.signedIn.first != s && Debrid.signedIn.count > 1 {
                            Button("Ask this one first") { Debrid.setPreferred(s); refresh += 1 }
                        }
                        Button("Sign out", role: .destructive) { Debrid.signOut(s); accounts[s] = nil; refresh += 1 }
                    }
                } header: {
                    Text(s.name)
                } footer: {
                    if Debrid.key(s).isEmpty { Text("Torrent sources play through your own \(s.name) account. Key: \(s.keyPage)") }
                }
            }
        }
        .id(refresh)
        .scrollContentBackground(.hidden)
        .background(prefs.background.ignoresSafeArea())
        .navigationTitle("Download services")
        .sheet(item: $signingIn) { s in CodeSignIn(service: s) { refresh += 1; Task { await check() } } }
        .sheet(item: $pasting) { s in PasteKey(service: s) { refresh += 1; Task { await check() } } }
        .task { await check() }
    }

    private func check() async {
        for s in Debrid.signedIn where accounts[s] == nil {
            accounts[s] = (try? await Debrid.account(s, key: Debrid.key(s))) ?? "key not accepted"
        }
    }
}

private struct CodeSignIn: View {
    let service: Debrid.Service
    let done: () -> Void
    @Environment(\.dismiss) private var dismiss
    @EnvironmentObject var prefs: Prefs
    @State private var code: Debrid.Code?
    @State private var problem: String?

    var body: some View {
        NavigationStack {
            VStack(spacing: 18) {
                if let code {
                    Text("On any phone or computer, open").foregroundStyle(Theme.textDim)
                    if let url = URL(string: code.page) { Link(code.page, destination: url).font(.headline) }
                    Text("and enter").foregroundStyle(Theme.textDim)
                    Text(code.user).font(.system(size: 40, weight: .bold, design: .monospaced)).textSelection(.enabled)
                    ProgressView("Waiting for \(service.name)…")
                } else if let problem {
                    Text(problem).foregroundStyle(.red)
                } else {
                    ProgressView()
                }
            }
            .padding(24)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(prefs.background.ignoresSafeArea())
            .navigationTitle(service.name)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } } }
        }
        .task { await run() }
    }

    private func run() async {
        do {
            let c = try await Debrid.begin(service)
            code = c
            while !Task.isCancelled && Date() < c.until {
                try await Task.sleep(nanoseconds: UInt64(c.every * 1_000_000_000))
                if try await Debrid.finish(service, c) {
                    done()
                    dismiss()
                    return
                }
            }
            if !Task.isCancelled { problem = "The code ran out. Close this and try again." }
        } catch {
            if !Task.isCancelled { problem = error.localizedDescription }
        }
    }
}

private struct PasteKey: View {
    let service: Debrid.Service
    let done: () -> Void
    @Environment(\.dismiss) private var dismiss
    @EnvironmentObject var prefs: Prefs
    @State private var typed = ""
    @State private var problem: String?
    @State private var checking = false

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    SecureField("Key", text: $typed).textInputAutocapitalization(.never).autocorrectionDisabled()
                } footer: { Text("Find it at \(service.keyPage)") }
                if let problem { Text(problem).foregroundStyle(.red) }
            }
            .scrollContentBackground(.hidden)
            .background(prefs.background.ignoresSafeArea())
            .navigationTitle(service.name)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button(checking ? "Checking…" : "Save") { Task { await save() } }.disabled(typed.isEmpty || checking)
                }
            }
        }
    }

    private func save() async {
        checking = true
        let key = typed.trimmingCharacters(in: .whitespacesAndNewlines)
        do {
            _ = try await Debrid.account(service, key: key)
            Debrid.setKey(service, key)
            done()
            dismiss()
        } catch {
            problem = error.localizedDescription
        }
        checking = false
    }
}
