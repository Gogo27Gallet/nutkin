import NutkinCore
import SwiftUI

@main
struct NutkinApp: App {
    @State private var store = Store()
    @State private var pro = Pro()
    @Environment(\.scenePhase) private var phase

    var body: some Scene {
        WindowGroup {
            RootView()
                .environment(store)
                .environment(pro)
                .tint(Theme.accent)
                .task { await pro.start() }
        }
        // au retour dans l'app : ce que la feuille de partage a déposé se range
        .onChange(of: phase) { _, now in
            if now == .active { Task { await store.drainInbox(pro: pro.isPro) } }
            else if now == .background { store.flush() }
        }
    }
}

struct RootView: View {
    @Environment(Store.self) private var store
    @Environment(Pro.self) private var pro
    @AppStorage("theme") private var theme = "system"

    var body: some View {
        Group {
            if store.onboarded { MainTabs() } else { OnboardingView() }
        }
        // changer de langue redessine tout
        .id(store.language ?? "auto")
        .preferredColorScheme(theme == "light" ? .light : theme == "dark" ? .dark : nil)
        .task { await store.drainInbox(pro: UserDefaults.standard.bool(forKey: "pro")) }
        .onChange(of: pro.isPro) { _, on in store.setPro(on) }
        // le partage quand la feuille n'a pas de dossier commun avec l'app : elle nous ouvre avec le lien
        .onOpenURL { url in
            if let share = PendingShare(appURL: url) { store.incoming = IncomingShare(share: share) }
        }
        .sheet(item: Binding(get: { store.incoming }, set: { store.incoming = $0 })) { incoming in
            ShareSheet(model: ShareModel(url: incoming.share.url, text: incoming.share.text, preferred: incoming.share.category,
                                         snapshot: store.snapshot) { share in store.receive(share, pro: pro.isPro) }) { _ in store.incoming = nil }
                .id(incoming.id)
        }
        .animation(.smooth, value: store.onboarded)
    }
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
        .addLinkAccessory(shown: tab != .globe) { adding = true }
        .sheet(isPresented: $adding) {
            AddLinkView(onLimit: { adding = false; paywall = true })
                .presentationDetents([.medium])
        }
        .sheet(isPresented: $paywall) { PaywallView() }
        // capture : la feuille de partage telle qu'elle s'ouvre depuis une autre app
        .sheet(isPresented: .constant(Shot.name == "share")) {
            ShareSheet(model: ShareModel(url: Demo.prefix + "partage", text: tr("La nouvelle chanson en live 🎶 #musique #concert", "The new song live 🎶 #music #concert"), snapshot: store.snapshot) { _ in }) { _ in }
        }
        .onChange(of: store.wantsGlobe) { _, wants in
            if wants { tab = .globe; store.wantsGlobe = false }
        }
        .onChange(of: store.limitHit) { _, hit in
            if hit { paywall = true; store.limitHit = false }
        }
    }
}
