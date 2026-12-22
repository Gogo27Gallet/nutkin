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
        }
    }
}

struct RootView: View {
    @Environment(Store.self) private var store

    var body: some View {
        Group {
            if store.onboarded { MainTabs() } else { OnboardingView() }
        }
        .task { await store.drainInbox(pro: UserDefaults.standard.bool(forKey: "pro")) }
        .animation(.smooth, value: store.onboarded)
    }
}

enum AppTab: Hashable { case home, globe, me, search }

/// La navigation d'Apple : barre d'onglets en verre qui se replie au défilement, et « Coller un lien »
/// posé dessus comme le lecteur d'Apple Music.
struct MainTabs: View {
    @Environment(Store.self) private var store
    @State private var tab: AppTab = Shot.name == "globe" ? .globe : (Shot.name == "me" || Shot.name == "demo") ? .me : .home
    @State private var adding = false
    @State private var paywall = Shot.name == "paywall"

    var body: some View {
        TabView(selection: $tab) {
            Tab(tr("Réserve", "Stash"), systemImage: "square.stack.fill", value: AppTab.home) { HomeView() }
            Tab("Globe", systemImage: "globe.europe.africa.fill", value: AppTab.globe) { GlobeView() }
            Tab(tr("Moi", "Me"), systemImage: "person.crop.circle.fill", value: AppTab.me) { MeView() }
            Tab(value: AppTab.search, role: .search) { SearchView() }
        }
        .tabBarMinimizeBehavior(.onScrollDown)
        .tabViewBottomAccessory {
            Button { adding = true } label: {
                Label(tr("Garder un lien", "Save a link"), systemImage: "plus.circle.fill")
                    .font(.headline)
                    .frame(maxWidth: .infinity)
            }
        }
        .sheet(isPresented: $adding) {
            AddLinkView(onLimit: { adding = false; paywall = true })
                .presentationDetents([.medium])
        }
        .sheet(isPresented: $paywall) { PaywallView() }
        .onChange(of: store.limitHit) { _, hit in
            if hit { paywall = true; store.limitHit = false }
        }
    }
}
