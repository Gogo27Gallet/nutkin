import NutkinCore
import SwiftUI
import UIKit

/// Les réglages d'Android : profil, chiffres, apparence, langue, bien démarrer, exemples, abonnement, données.
/// Les badges et le récap du mois restent en plus.
struct MeView: View {
    @Environment(Store.self) private var store
    @Environment(Pro.self) private var pro
    @Environment(Account.self) private var account
    @AppStorage("dailyReminder") private var reminder = false
    @AppStorage("weekendIdeas") private var weekend = false
    @State private var enteringCode = false
    @State private var draftCode = ""
    @AppStorage("devMode") private var devMode = false
    @AppStorage("theme") private var theme = "system"
    @AppStorage("checklistDismissed") private var checklistDismissed = false
    @AppStorage("importHidden") private var importHidden = false
    @AppStorage("rediscovered") private var rediscovered = ""
    @State private var taps = 0
    @State private var paywall = false
    @State private var demo = Shot.name == "demo"
    @State private var importing = false
    @State private var howTo = false
    @State private var renaming = false
    @State private var draftName = ""
    @State private var wiping = false
    @State private var message = ""
    @State private var exported: URL?
    @State private var draftKey = ""
    @State private var working = false

    var body: some View { screenBody.tracked("settings") }

    @ViewBuilder private var screenBody: some View {
        NavigationStack {
            ScrollViewReader { proxy in
            List {
                summary
                AccountSection()
                looks
                sharing
                intelligence
                starting
                demoSection
                streak
                privacy
                accountAndData
                footer
            }
            .task {
                guard Shot.name == "examples" else { return }
                try? await Task.sleep(for: .seconds(1))
                proxy.scrollTo("examples", anchor: .top)
            }
            }
            .scrollContentBackground(.hidden)
            .nutkinBackground()
            .navigationTitle(tr("Moi", "Me"))
            .safeAreaInset(edge: .bottom) {
                if !message.isEmpty {
                    Text(message).font(.subheadline.weight(.semibold))
                        .padding(.horizontal, 18).padding(.vertical, 12)
                        .glassEffect(.regular, in: .capsule)
                        .padding(.bottom, 8)
                        .transition(.move(edge: .bottom).combined(with: .opacity))
                        .task(id: message) { try? await Task.sleep(for: .seconds(2.5)); withAnimation { message = "" } }
                }
            }
            .animation(.smooth, value: message)
            .sheet(isPresented: $paywall) { PaywallView(from: "settings") }
            .sheet(isPresented: $importing) { ImportView() }
            .sheet(isPresented: $howTo) { HowToView() }
            .fullScreenCover(isPresented: $demo) { DemoView() }
            .alert(tr("Ton prénom", "Your first name"), isPresented: $renaming) {
                TextField(tr("Prénom", "First name"), text: $draftName)
                Button(tr("Enregistrer", "Save")) { store.firstName = String(draftName.trimmingCharacters(in: .whitespaces).prefix(24)) }
                Button(tr("Annuler", "Cancel"), role: .cancel) {}
            }
            .confirmationDialog(tr("Tout supprimer ?", "Delete everything?"), isPresented: $wiping, titleVisibility: .visible) {
                Button(tr("Tout supprimer", "Delete everything"), role: .destructive) {
                    checklistDismissed = false; importHidden = false; rediscovered = ""
                    weekend = false
                    Analytics.shared.reset()
                    account.signOut()
                    store.wipe()
                    Task { _ = await WeekendIdeas.set(false, library: store.library) }
                }
            } message: {
                Text(tr("Trouvailles, playlists et lieux seront effacés de ce téléphone, et tu seras déconnecté. Ton compte et tes autres appareils ne bougent pas.", "Finds, playlists and places will be erased from this phone, and you'll be signed out. Your account and other devices are not touched."))
            }
        }
    }

    @ViewBuilder private var summary: some View {
        let lib = store.library
        let real = lib.saves.filter { !$0.isExample }
        Section {
            profile.listRowBackground(Color.clear).listRowInsets(EdgeInsets())
        }
        Section {
            HStack {
                stat(counted.count, tr("trouvailles", "finds"))
                Divider()
                stat(Set(counted.compactMap { $0.place?.name }).count, tr("lieux", "places"))
                Divider()
                stat(lib.playlists.filter { !$0.isInbox }.count, "playlists")
            }
        }
        if !pro.isPro { Section { proCard(real.count).listRowInsets(EdgeInsets()).listRowBackground(Color.clear) } }
    }

    @ViewBuilder private var looks: some View {
        Section(tr("Apparence", "Appearance")) {
            Picker(tr("Apparence", "Appearance"), selection: $theme) {
                Text(tr("Système", "System")).tag("system")
                Text(tr("Clair", "Light")).tag("light")
                Text(tr("Sombre", "Dark")).tag("dark")
            }
            .pickerStyle(.segmented)
        }
        Section(tr("Langue", "Language")) {
            Picker(tr("Langue", "Language"), selection: Binding(get: { store.language ?? "" }, set: { store.language = $0.isEmpty ? nil : $0 })) {
                Text("Auto").tag("")
                Text("Français").tag("fr")
                Text("English").tag("en")
            }
            .pickerStyle(.segmented)
        }
    }

    @ViewBuilder private var sharing: some View {
        Section {
            row("📲", tr("Mettre Nutkin devant", "Put Nutkin first"), tr("Dans la feuille de partage d'iPhone", "In the iPhone share sheet")) { howTo = true }
        } header: {
            Text(tr("Partage", "Sharing"))
        } footer: {
            Text(store.lastShare.map { tr("Dernier partage reçu : \($0.formatted(date: .abbreviated, time: .shortened))", "Last share received: \($0.formatted(date: .abbreviated, time: .shortened))") }
                 ?? tr("Aucun partage reçu pour l'instant.", "No share received yet."))
        }
    }

    @ViewBuilder private var intelligence: some View {
        if Build.testing || !store.aiKey.isEmpty {
        Section {
            if store.aiKey.isEmpty {
                SecureField(tr("Colle ta clé OpenRouter", "Paste your OpenRouter key"), text: $draftKey)
                    .textInputAutocapitalization(.never).autocorrectionDisabled()
                    .onSubmit(saveKey)
                HStack {
                    PasteButton(payloadType: String.self) { strings in
                        draftKey = strings.first ?? ""
                        saveKey()
                    }
                    Spacer()
                    Button(tr("Activer", "Turn on"), action: saveKey).disabled(draftKey.trimmingCharacters(in: .whitespaces).isEmpty)
                        .buttonStyle(.borderedProminent)
                }
            } else {
                row("✨", tr("Tester l'IA", "Test the AI"), tr("Une requête d'essai", "A test request")) { test() }
                row("📥", tr("Ranger « En vrac » avec l'IA", "Sort “Unsorted” with AI"), tr("Elle relit ce qui n'a pas trouvé sa place", "It rereads what hasn't found its place")) { sortInbox() }
                if Build.testing && store.aiKey != Shared.builtInKey {
                    row("🔑", tr("Retirer la clé", "Remove the key"), tr("Retour au tri par mots, sur le téléphone", "Back to on-phone keyword sorting")) { store.aiKey = "" }
                }
            }
            if working { ProgressView() }
        } header: {
            Text(tr("Tri par l'IA", "AI sorting"))
        } footer: {
            Text(!store.aiProblem.isEmpty ? store.aiProblem
                 : store.aiKey.isEmpty ? tr("Sans clé, Nutkin trie avec ses mots-clés, sur le téléphone. La clé reste sur ton iPhone.", "Without a key, Nutkin sorts with keywords, on the phone. The key stays on your iPhone.")
                 : tr("IA activée. Le texte de chaque vidéo est envoyé à OpenRouter pour choisir la playlist.", "AI on. Each video's text is sent to OpenRouter to pick the playlist."))
        }
        }
    }

    private func saveKey() {
        let key = draftKey.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !key.isEmpty else { return }
        store.aiKey = key
        draftKey = ""
        test()
    }

    private func test() {
        working = true
        Task { message = await store.testAI(); working = false }
    }

    private func sortInbox() {
        working = true
        Task {
            let n = await store.sortInboxWithAI()
            message = store.aiProblem.isEmpty ? tr("\(n) trouvaille(s) rangée(s).", "\(n) find(s) sorted.") : store.aiProblem
            working = false
        }
    }

    @ViewBuilder private var starting: some View {
        Section(tr("Bien démarrer", "Getting started")) {
            row("📦", tr("Importer mes enregistrés", "Import my saved posts"), tr("TikTok, Instagram, YouTube, Pinterest : tout rangé d'un coup", "TikTok, Instagram, YouTube, Pinterest: all sorted in one go")) { importing = true }
            row("👆", tr("Comment ranger", "How to save"), tr("Revoir le geste Partager, Nutkin, et le mettre en premier", "See Share, Nutkin again, and put it first")) { howTo = true }
            row("💡", tr("Revoir les astuces", "Show tips again"), tr("La carte des premiers pas et les conseils dans l'app", "The getting-started card and the tips in the app")) {
                checklistDismissed = false; importHidden = false; rediscovered = ""
                message = tr("Les astuces reviendront au bon endroit.", "Tips will come back in the right places.")
            }
            ShareLink(item: tr("Je range les vidéos que je garde (TikTok, Insta, YouTube) avec Nutkin : une playlist en un geste, et une carte de tous les lieux. Sans pub. https://nutkin-login.netlify.app",
                               "I save the videos I want to keep (TikTok, Insta, YouTube) with Nutkin: a playlist in one move, and a map of every place. No ads. https://nutkin-login.netlify.app")) {
                rowLabel("💌", tr("Invite un ami", "Invite a friend"), tr("Partage Nutkin à quelqu'un qui garde tout en favoris", "Share Nutkin with someone who bookmarks everything"))
            }
            .tint(.primary)
        }
    }

    @ViewBuilder private var demoSection: some View {
        if devMode && Build.testing {
            Section(tr("Mode démo", "Demo mode")) {
                row("➕", tr("Ajouter des exemples", "Add examples"), tr("412 trouvailles rangées dans tes playlists, avec photos et lieux", "412 finds sorted into your playlists, with photos and places")) {
                    store.addDemoLibrary(); message = tr("412 exemples ajoutés.", "412 examples added.")
                }
                .id("examples")
                row("➖", tr("Retirer les exemples", "Remove examples"), tr("Tes vraies trouvailles ne bougent pas", "Your real finds stay untouched")) {
                    store.removeExamples(); message = tr("Exemples retirés.", "Examples removed.")
                }
                row("🎬", tr("Démo : tout ranger d'un coup", "Demo: sort everything at once"), tr("Pour filmer : Connecter, Démarrer, c'est rangé", "For filming: Connect, Start, done")) { demo = true }
                row(store.limitOff ? "🔓" : "🔒",
                    store.limitOff ? tr("Limite des 30 vidéos : désactivée", "30-video limit: off") : tr("Limite des 30 vidéos : activée", "30-video limit: on"),
                    store.limitOff ? tr("Touche pour la réactiver", "Tap to turn it back on") : tr("Touche pour la désactiver", "Tap to turn it off")) { store.limitOff.toggle() }
                row("🙈", tr("Quitter le mode démo", "Leave demo mode"), tr("Cache cette section (5 touches sur la version pour la revoir)", "Hides this section (tap the version 5 times to get it back)")) { devMode = false }
            }
        }
    }

    @ViewBuilder private var streak: some View {
        let lib = store.library
        Section(tr("Ta série", "Your streak")) {
            GameHeader(game: lib.game)
            LazyVGrid(columns: [GridItem(.adaptive(minimum: 76), spacing: 8, alignment: .top)], spacing: 14) {
                ForEach(badges, id: \.title) { b in badge(b) }
            }
            .padding(.vertical, 6)
            Toggle(tr("Pioche du jour à 18 h 30", "Daily pick at 6:30 pm"), isOn: Binding(
                get: { reminder },
                set: { on in Task { reminder = await store.setDailyReminder(on) } }
            ))
            Toggle(isOn: Binding(
                get: { weekend },
                set: { on in Task { weekend = await WeekendIdeas.set(on, library: store.library); if weekend { Analytics.shared.feature("weekend_ideas") } } }
            )) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(tr("Idées du week-end", "Weekend ideas"))
                    Text(tr("Vendredi des adresses à tester, samedi de quoi regarder", "Places to try on Friday, something to watch on Saturday")).font(.caption).foregroundStyle(.secondary)
                }
            }
        }
        Section(tr("Ton mois", "Your month")) {
            RecapCard(recap: recap).listRowInsets(EdgeInsets()).listRowBackground(Color.clear)
            ShareLink(item: recapImage, preview: SharePreview(tr("Mon mois sur Nutkin", "My month on Nutkin"), image: recapImage)) {
                Label(tr("Partager mon récap", "Share my recap"), systemImage: "square.and.arrow.up")
            }
        }
    }

    @ViewBuilder private var privacy: some View {
        let stats = Analytics.shared
        Section {
            Toggle(tr("Statistiques d'usage", "Usage statistics"), isOn: Binding(get: { stats.consent == true }, set: { stats.setConsent($0) }))
            row("🎟️", stats.ref.isEmpty ? tr("J'ai un code", "I have a code") : tr("Mon code : \(stats.ref)", "My code: \(stats.ref)"),
                tr("Celui de la personne qui t'a fait découvrir Nutkin", "From whoever introduced you to Nutkin")) { draftCode = stats.ref; enteringCode = true }
            row("🔢", tr("Mon numéro anonyme", "My anonymous number"), tr("Copie-le pour demander l'effacement de tes statistiques", "Copy it to ask us to erase your statistics")) {
                UIPasteboard.general.string = stats.id
                message = tr("Numéro copié.", "Number copied.")
            }
            Link(tr("Conditions d'utilisation", "Terms of use"), destination: Legal.terms)
            Link(tr("Politique de confidentialité", "Privacy policy"), destination: Legal.privacy)
        } header: {
            Text(tr("Confidentialité", "Privacy"))
        } footer: {
            Text(tr("Usage seulement : jamais tes liens, titres ou lieux.", "Usage only: never your links, titles or places."))
        }
        .alert(tr("Ton code", "Your code"), isPresented: $enteringCode) {
            TextField("Code", text: $draftCode).textInputAutocapitalization(.characters)
            Button(tr("Enregistrer", "Save")) { if let c = Telemetry.refCode(draftCode) { stats.ref = c } }
            Button(tr("Annuler", "Cancel"), role: .cancel) {}
        }
    }

    @ViewBuilder private var accountAndData: some View {
        let lib = store.library
        Section(tr("Abonnement", "Subscription")) {
            row("🧾", tr("Restaurer mes achats", "Restore purchases"), tr("Retrouve ton abonnement App Store", "Get your App Store subscription back")) { Task { await pro.restore() } }
        }

        Section(tr("Tes données", "Your data")) {
            ShareLink(item: playlistText(nil, lib.active.sorted { $0.createdAt > $1.createdAt })) {
                rowLabel("📤", tr("Partager ma bibliothèque", "Share my library"), tr("Envoyer la liste de tes trouvailles", "Send the list of your finds"))
            }
            .tint(.primary)
            row("💾", tr("Exporter en JSON", "Export as JSON"), tr("Tous tes liens, notes, lieux et playlists", "All your links, notes, places and playlists")) { exported = store.exportFile() }
            if let exported { ShareLink(item: exported) { Label("nutkin-export.json", systemImage: "square.and.arrow.up") } }
            row("🗑️", tr("Supprimer mes données", "Delete my data"), tr("Efface tout ce que Nutkin garde sur ce téléphone", "Erases everything Nutkin keeps on this phone"), danger: true) { wiping = true }
        }
    }

    @ViewBuilder private var footer: some View {
        Section {
            Text(tr("Sans pub. Sans compte, tout reste sur ton téléphone ; avec un compte, tes trouvailles sont copiées sur le serveur pour tes autres appareils. L'aperçu des liens et le texte pour l'IA passent par Internet.", "No ads. Without an account everything stays on your phone; with one, your finds are copied to the server for your other devices. Link previews and text for the AI go through the internet."))
            Text("Nutkin \(Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "") · \(tr("Lieux", "Places")) © OpenStreetMap")
                .onTapGesture {
                    guard Build.testing else { return }
                    taps += 1
                    if taps >= 5 { taps = 0; devMode.toggle(); message = devMode ? tr("Mode démo activé.", "Demo mode on.") : tr("Mode démo masqué.", "Demo mode hidden.") }
                }
        }
        .font(.footnote).foregroundStyle(.secondary).listRowBackground(Color.clear)
    }

    private var profile: some View {
        Button { draftName = store.firstName; renaming = true } label: {
            HStack(spacing: 16) {
                Text(store.firstName.isEmpty ? "N" : String(store.firstName.prefix(1)).uppercased())
                    .font(.system(size: 34, weight: .heavy, design: .serif)).foregroundStyle(.white)
                    .frame(width: 76, height: 76)
                    .background(LinearGradient(colors: [Theme.accent, Theme.color(0xB8430A)], startPoint: .topLeading, endPoint: .bottomTrailing), in: .circle)
                VStack(alignment: .leading, spacing: 6) {
                    Text(store.firstName.isEmpty ? tr("Toi", "You") : store.firstName).font(.title.bold())
                    Text(pro.isPro ? "✦ Nutkin Pro" : tr("Offre gratuite", "Free plan"))
                        .font(.caption.weight(.semibold))
                        .padding(.horizontal, 10).padding(.vertical, 4)
                        .background(pro.isPro ? Theme.accent : Theme.soft, in: .capsule)
                        .foregroundStyle(pro.isPro ? .white : .primary)
                }
                Spacer()
            }
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
        .accessibilityHint(tr("Changer mon prénom", "Change my first name"))
    }

    private func stat(_ n: Int, _ label: String) -> some View {
        VStack(spacing: 2) {
            Text("\(n)").font(.title.bold()).monospacedDigit().contentTransition(.numericText())
            Text(label).font(.caption).foregroundStyle(.secondary)
        }
        .frame(maxWidth: .infinity)
    }

    private func proCard(_ count: Int) -> some View {
        Button { paywall = true } label: {
            VStack(alignment: .leading, spacing: 12) {
                Text(tr("Garde tout, sans limite", "Keep everything, no limits")).font(.title2.bold())
                if store.limitOff {
                    Text(tr("Limite désactivée pour la démo", "Limit turned off for the demo"))
                } else {
                    Text(tr("\(count) sur \(Library.freeLimit) trouvailles gratuites", "\(count) of \(Library.freeLimit) free finds"))
                    ProgressView(value: Double(min(count, Library.freeLimit)), total: Double(Library.freeLimit)).tint(.white)
                }
                Label(tr("Découvrir Pro", "Discover Pro"), systemImage: "arrow.right").font(.subheadline.weight(.bold))
                    .foregroundStyle(Theme.color(0xB8430A))
                    .padding(.horizontal, 16).padding(.vertical, 10).background(.white, in: .capsule)
            }
            .foregroundStyle(.white)
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(20)
            .background(LinearGradient(colors: [Theme.accent, Theme.color(0xB8430A)], startPoint: .topLeading, endPoint: .bottomTrailing), in: .rect(cornerRadius: 26))
        }
        .buttonStyle(PressStyle())
    }

    private func rowLabel(_ emoji: String, _ title: String, _ subtitle: String, danger: Bool = false) -> some View {
        HStack(spacing: 14) {
            EmojiTile(emoji: emoji, size: 40)
            VStack(alignment: .leading, spacing: 2) {
                Text(title).font(.body.weight(.semibold)).foregroundStyle(danger ? .red : .primary)
                Text(subtitle).font(.footnote).foregroundStyle(.secondary)
            }
            Spacer(minLength: 0)
        }
        .contentShape(.rect)
    }

    private func row(_ emoji: String, _ title: String, _ subtitle: String, danger: Bool = false, _ action: @escaping () -> Void) -> some View {
        Button(action: action) { rowLabel(emoji, title, subtitle, danger: danger) }.buttonStyle(.plain)
    }

    /// Tant qu'il n'y a que des exemples, on les compte : l'écran ne reste pas à zéro.
    private var counted: [Save] {
        let real = store.library.saves.filter { !$0.isExample }
        return real.isEmpty ? store.library.saves : real
    }

    // MARK: badges

    private struct Badge { let emoji: String; let title: String; let have: Int; let goal: Int }

    private var badges: [Badge] {
        let s = counted
        let done = s.filter { $0.doneAt != nil }
        return [
            Badge(emoji: "🌰", title: tr("Première noisette", "First acorn"), have: s.count, goal: 1),
            Badge(emoji: "👩‍🍳", title: tr("Chef", "Chef"), have: done.filter { store.playlist($0.category).slug == "cuisine" }.count, goal: 5),
            Badge(emoji: "🌍", title: tr("Explorateur", "Explorer"), have: Set(s.compactMap { $0.place?.name }).count, goal: 10),
            Badge(emoji: "✅", title: tr("Pas qu'un collectionneur", "Not just a hoarder"), have: done.count, goal: 10),
            Badge(emoji: "🔥", title: tr("Une semaine d'affilée", "A week in a row"), have: store.library.game.bestStreak, goal: 7),
            Badge(emoji: "🎨", title: tr("Touche-à-tout", "All-rounder"), have: Set(s.map(\.category)).count, goal: 6),
        ]
    }

    private func badge(_ b: Badge) -> some View {
        let won = b.have >= b.goal
        return VStack(spacing: 6) {
            Gauge(value: Double(min(b.have, b.goal)), in: 0...Double(b.goal)) { Text(b.emoji) } currentValueLabel: { Text(b.emoji) }
                .gaugeStyle(.accessoryCircularCapacity)
                .tint(Theme.accent)
                .grayscale(won ? 0 : 1)
            Text(b.title).font(.caption2).multilineTextAlignment(.center).lineLimit(2).minimumScaleFactor(0.8)
        }
        .accessibilityElement(children: .combine)
        .accessibilityValue("\(min(b.have, b.goal)) / \(b.goal)")
    }

    // MARK: récap

    private var recap: Recap {
        let since = Date().addingTimeInterval(-30 * 86_400)
        let month = counted.filter { $0.createdAt >= since }
        let top = Dictionary(grouping: month, by: \.category).max { $0.value.count < $1.value.count }?.key
        return Recap(saved: month.count, done: counted.filter { ($0.doneAt ?? .distantPast) >= since }.count,
                     places: Set(month.compactMap { $0.place?.name }).count, top: top.map { store.playlist($0) })
    }

    private var recapImage: Image {
        let renderer = ImageRenderer(content: RecapCard(recap: recap).frame(width: 360))
        renderer.scale = 3
        return renderer.uiImage.map(Image.init(uiImage:)) ?? Image(systemName: "square.stack")
    }
}

struct Recap { let saved: Int; let done: Int; let places: Int; let top: Playlist? }

/// Le récap du mois, pensé pour être partagé en story.
struct RecapCard: View {
    let recap: Recap

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(tr("Mon mois sur Nutkin", "My month on Nutkin")).font(.system(.headline, design: .serif))
            HStack {
                stat(recap.saved, tr("gardées", "saved"))
                stat(recap.done, tr("faites", "done"))
                stat(recap.places, tr("lieux", "places"))
            }
            if let top = recap.top { Text(tr("Ta playlist du mois : \(top.emoji) \(top.name)", "Your top playlist: \(top.emoji) \(top.name)")).font(.subheadline) }
        }
        .padding(20)
        .frame(maxWidth: .infinity, alignment: .leading)
        .foregroundStyle(.white)
        .background(LinearGradient(colors: [Theme.color(0xFF8A3D), Theme.color(0xC2410C)], startPoint: .topLeading, endPoint: .bottomTrailing), in: .rect(cornerRadius: 24))
    }

    private func stat(_ n: Int, _ label: String) -> some View {
        VStack(alignment: .leading) {
            Text("\(n)").font(.system(size: 34, weight: .heavy, design: .rounded))
            Text(label).font(.caption)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

/// Niveau de l'écureuil et série de jours.
struct GameHeader: View {
    let game: Game

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 12) {
                Text(game.level.emoji).font(.largeTitle)
                VStack(alignment: .leading, spacing: 2) {
                    Text(game.level.name).font(.headline)
                    Text("\(game.acorns) 🌰").font(.subheadline).foregroundStyle(.secondary)
                }
                Spacer(minLength: 8)
                VStack(spacing: 0) {
                    Text("🔥 \(game.currentStreak())").font(.title3.bold())
                    Text(tr("jours", "days")).font(.caption2).foregroundStyle(.secondary)
                }
                .fixedSize()
            }
            ProgressView(value: game.progress).tint(Theme.accent)
        }
        .padding(.vertical, 4)
        .accessibilityElement(children: .combine)
    }
}
