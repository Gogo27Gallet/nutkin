import NutkinCore
import SwiftUI
import UIKit

@main
struct NutkinApp: App {
    @State private var store = Store()
    @State private var pro = Pro()
    @State private var backup = Backup()
    @Environment(\.scenePhase) private var phase

    var body: some Scene {
        WindowGroup {
            RootView()
                .environment(store)
                .environment(pro)
                .environment(backup)
                .tint(Theme.accent)
                .task { backup.attach(store); await backup.sync() }
                .task { await pro.start() }
        }
        // au retour dans l'app : ce que la feuille de partage a déposé se range
        .onChange(of: phase) { _, now in
            if now == .active {
                Analytics.shared.foreground()
                Task { await store.drainInbox(pro: pro.isPro); await backup.sync(); await WeekendIdeas.schedule(store.library); await StreakReminder.schedule(store.library.game); await store.repairPreviews() }
            }
            else if now == .background { store.flush(); Analytics.shared.background() }
        }
    }
}

struct RootView: View {
    @Environment(Store.self) private var store
    @Environment(Pro.self) private var pro
    @AppStorage("theme") private var theme = "light"

    var body: some View {
        Group {
            if store.onboarded { MainTabs() } else { OnboardingView() }
        }
        // changer de langue redessine tout
        .id(store.language ?? "auto")
        .preferredColorScheme(theme == "light" ? .light : theme == "dark" ? .dark : nil)
        .task {
            Analytics.shared.foreground()
            await store.drainInbox(pro: UserDefaults.standard.bool(forKey: "pro"))
            if Shot.name == nil { await store.repairPreviews() }
        }
        .onChange(of: pro.isPro) { _, on in store.setPro(on) }
        // le partage quand la feuille n'a pas de dossier commun avec l'app : elle nous ouvre avec le lien
        .onOpenURL { url in
            guard let share = PendingShare(appURL: url) else { return }
            // « save » : la playlist a été touchée dans la feuille, rien à redemander
            if url.host == "save" { store.notice = store.receive(share, pro: pro.isPro) }
            else { store.incoming = IncomingShare(share: share) }
        }
        .overlay(alignment: .top) {
            if let notice = store.notice {
                Text(notice).font(.subheadline.weight(.semibold))
                    .padding(.horizontal, 18).padding(.vertical, 12)
                    .glassEffect(.regular, in: .capsule)
                    .transition(.move(edge: .top).combined(with: .opacity))
                    .task(id: notice) { try? await Task.sleep(for: .seconds(3)); store.notice = nil }
            }
        }
        .animation(.smooth, value: store.notice)
        .sheet(item: Binding(get: { store.incoming }, set: { store.incoming = $0 })) { incoming in
            ShareSheet(model: ShareModel(url: incoming.share.url, text: incoming.share.text, preferred: incoming.share.category,
                                         snapshot: store.snapshot) { share in store.receive(share, pro: pro.isPro) }) { _ in store.incoming = nil }
                .id(incoming.id)
        }
        .animation(.smooth, value: store.onboarded)
    }
}

@MainActor func hideKeyboard() {
    UIApplication.shared.sendAction(#selector(UIResponder.resignFirstResponder), to: nil, from: nil, for: nil)
}

/// Un écran dont le bas est pris par ses propres boutons : la barre d'onglets et « Garder un lien » s'effacent.
private struct OwnsBottom: ViewModifier {
    @Environment(Store.self) private var store
    let on: Bool
    @State private var id = UUID()

    func body(content: Content) -> some View {
        content
            .toolbarVisibility(on ? .hidden : .automatic, for: .tabBar)
            .onAppear { if on { store.bottomTaken.insert(id) } }
            .onDisappear { store.bottomTaken.remove(id) }
            .onChange(of: on) { _, now in
                if now { store.bottomTaken.insert(id) } else { store.bottomTaken.remove(id) }
            }
    }
}

extension View {
    func ownsBottom(_ on: Bool = true) -> some View { modifier(OwnsBottom(on: on)) }
}

enum AppTab: Hashable { case home, globe, me, search }

private extension View {
    @ViewBuilder
    func addLinkAccessory(shown: Bool, _ action: @escaping () -> Void) -> some View {
        let button = Button(action: action) {
            Label(tr("Garder un lien", "Save a link"), systemImage: "plus.circle.fill")
                .font(.headline)
                .frame(maxWidth: .infinity)
        }
        if #available(iOS 26.1, *) {
            tabViewBottomAccessory(isEnabled: shown) { button }
        } else {
            tabViewBottomAccessory { button }
        }
    }
}

/// La navigation d'Apple : barre d'onglets en verre qui se replie au défilement, et « Coller un lien »
/// posé dessus comme le lecteur d'Apple Music.
struct MainTabs: View {
    @Environment(Store.self) private var store
    @State private var tab: AppTab = Shot.name == "globe" || Shot.name == "zoom" ? .globe : (Shot.name == "me" || Shot.name == "demo" || Shot.name == "examples") ? .me : .home
    @State private var adding = false
    @State private var paywall = Shot.name == "paywall"

    var body: some View {
        TabView(selection: $tab) {
            Tab(tr("Réserve", "Stash"), systemImage: "square.stack.fill", value: AppTab.home) {
                HomeView(openMap: { tab = .globe })
            }
            Tab("Globe", systemImage: "globe.europe.africa.fill", value: AppTab.globe) {
                GlobeView().onAppear { UserDefaults.standard.set(true, forKey: "mapVisited") }
            }
            Tab(tr("Moi", "Me"), systemImage: "person.crop.circle.fill", value: AppTab.me) { MeView() }
            Tab(value: AppTab.search, role: .search) { SearchView() }
        }
        .tabBarMinimizeBehavior(.onScrollDown)
        // sur le globe, la place va aux cartes des lieux
        .addLinkAccessory(shown: tab != .globe && store.bottomTaken.isEmpty) { adding = true }
        .sheet(isPresented: $adding) {
            AddLinkView(onLimit: { adding = false; paywall = true })
                .presentationDetents([.medium])
        }
        .sheet(isPresented: $paywall) { PaywallView() }
        // capture : la feuille de partage telle qu'elle s'ouvre depuis une autre app
        .sheet(isPresented: .constant(Shot.name == "share")) {
            ShareSheet(model: ShareModel(url: Demo.prefix + "partage", text: tr("La nouvelle chanson en live 🎶 #musique #concert", "The new song live 🎶 #music #concert"), snapshot: store.snapshot) { _ in }) { _ in }
        }
        .modifier(Moments(calm: !adding && !paywall && store.bottomTaken.isEmpty, showOnMap: { id in store.mapFocus = id; tab = .globe }, paywall: { paywall = true }))
        // captures : le bilan et les adresses qui tombent
        .onAppear {
            if Shot.name == "recap" {
                store.moment = .recap(store.library.weekStory(Game.week(Date()), atlas: Atlas.bundled))
            }
            if Shot.name == "reveal", let video = store.library.saves.first(where: { $0.id == Shot.videoID }) {
                store.moment = .reveal(video.spots.compactMap(\.place).map { RevealPin(name: $0.name, lat: $0.lat, lon: $0.lon) }, emoji: "🍝", save: video.id)
            }
        }
        .onChange(of: store.wantsGlobe) { _, wants in
            if wants { tab = .globe; store.wantsGlobe = false }
        }
        .onChange(of: store.limitHit, initial: true) { _, hit in
            if hit { paywall = true; store.limitHit = false }
        }
    }
}
