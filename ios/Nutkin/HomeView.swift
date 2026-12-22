import NutkinCore
import SwiftUI

/// La réserve : ce qui te fait revenir d'abord (série, pioche du jour, tri éclair), puis les playlists.
struct HomeView: View {
    @Environment(Store.self) private var store
    @State private var swiping = Shot.name == "swipe"
    @State private var path = NavigationPath(Shot.name == "collection" ? ["escapades"] : [])
    @State private var importing = false
    @Namespace private var zoom

    private var shownCategories: [String] {
        let used = Set(store.library.active.map(\.category))
        var ids = store.library.categories
        for c in Categories.all where used.contains(c.id) && !ids.contains(c.id) { ids.append(c.id) }
        if used.contains(Categories.inbox.id) { ids.append(Categories.inbox.id) }
        return ids
    }

    var body: some View {
        NavigationStack(path: $path) {
            ScrollView {
                VStack(alignment: .leading, spacing: 22) {
                    GameHeader(game: store.library.game)
                    if store.library.active.isEmpty {
                        empty
                    } else {
                        DailyPickCard(namespace: zoom)
                        triage
                    }
                    Text(tr("Tes playlists", "Your playlists")).serifTitle()
                    LazyVGrid(columns: [GridItem(.flexible(), spacing: 12), GridItem(.flexible())], spacing: 12) {
                        ForEach(shownCategories, id: \.self) { id in
                            NavigationLink(value: id) { PlaylistTile(category: Categories.by(id), saves: store.library.saves(in: id)) }
                                .buttonStyle(.plain)
                                .matchedTransitionSource(id: id, in: zoom)
                        }
                    }
                }
                .padding(20)
            }
            .nutkinBackground()
            .navigationTitle(tr("Ta réserve", "Your stash"))
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button { importing = true } label: { Label(tr("Importer", "Import"), systemImage: "square.and.arrow.down") }
                }
            }
            .navigationDestination(for: String.self) { id in
                CollectionView(category: Categories.by(id))
                    .navigationTransition(.zoom(sourceID: id, in: zoom))
            }
            .navigationDestination(for: UUID.self) { id in
                DetailView(id: id).navigationTransition(.zoom(sourceID: id, in: zoom))
            }
        }
        .fullScreenCover(isPresented: $swiping) { SwipeView() }
        .sheet(isPresented: $importing) { ImportView() }
    }

    private var triage: some View {
        let n = Rediscover.deck(store.library.saves).count
        return Button { swiping = true } label: {
            HStack(spacing: 14) {
                Image(systemName: "rectangle.stack.fill").font(.title2).foregroundStyle(Theme.accent)
                VStack(alignment: .leading) {
                    Text(tr("Tri éclair", "Quick sort")).font(.headline)
                    Text(tr("\(n) trouvailles, 30 secondes : je le fais, plus tard, ou hop.", "\(n) finds, 30 seconds: do it, later, or gone."))
                        .font(.footnote).foregroundStyle(.secondary).multilineTextAlignment(.leading)
                }
                Spacer()
                Image(systemName: "chevron.right").foregroundStyle(.tertiary)
            }
            .padding(16).card()
        }
        .buttonStyle(.plain)
        .disabled(n == 0)
    }

    private var empty: some View {
        VStack(spacing: 14) {
            FanOfPhotos()
            Text(tr("Ta réserve t'attend", "Your stash is waiting")).serifTitle()
            Text(tr("Partage une vidéo à Nutkin, ou essaie avec des exemples.", "Share a video to Nutkin, or try it with examples."))
                .multilineTextAlignment(.center).foregroundStyle(.secondary)
            Button(tr("Voir avec des exemples", "Try with examples")) { withAnimation(.smooth) { store.addExamples() } }
                .buttonStyle(.glass)
        }
        .frame(maxWidth: .infinity)
    }
}

/// Niveau de l'écureuil et série de jours.
struct GameHeader: View {
    let game: Game

    var body: some View {
        GlassEffectContainer(spacing: 10) {
            HStack(spacing: 10) {
                HStack(spacing: 10) {
                    Text(game.level.emoji).font(.title)
                    VStack(alignment: .leading, spacing: 4) {
                        Text("\(game.level.name) · \(game.acorns) 🌰").font(.subheadline.weight(.semibold))
                        ProgressView(value: game.progress).tint(Theme.accent)
                    }
                }
                .padding(.horizontal, 16).padding(.vertical, 12)
                .glassEffect(.regular, in: .rect(cornerRadius: 22))
                VStack(spacing: 0) {
                    Text("🔥 \(game.currentStreak())").font(.title3.bold())
                    Text(tr("jours", "days")).font(.caption2).foregroundStyle(.secondary)
                }
                .padding(.horizontal, 14).padding(.vertical, 12)
                .glassEffect(.regular, in: .rect(cornerRadius: 22))
            }
        }
        .accessibilityElement(children: .combine)
    }
}

/// La pioche du jour : une trouvaille oubliée remise sous les yeux, avec une action simple.
struct DailyPickCard: View {
    @Environment(Store.self) private var store
    let namespace: Namespace.ID

    var body: some View {
        if let pick = Rediscover.daily(store.library.saves) {
            let cat = Categories.by(pick.category)
            ZStack(alignment: .bottomTrailing) {
            NavigationLink(value: pick.id) {
                Thumb(save: pick)
                    .frame(height: 230)
                    .frame(maxWidth: .infinity)
                    .overlay(alignment: .bottom) {
                        LinearGradient(colors: [.clear, .black.opacity(0.65)], startPoint: .top, endPoint: .bottom).frame(height: 120)
                    }
                    .overlay(alignment: .topLeading) {
                        Text(tr("Pioche du jour", "Today's pick"))
                            .font(.caption.weight(.bold))
                            .padding(.horizontal, 12).padding(.vertical, 7)
                            .glassEffect(.regular, in: .capsule)
                            .padding(12)
                    }
                    .overlay(alignment: .bottomLeading) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("\(cat.emoji) \(cat.name)").font(.caption.weight(.semibold))
                            Text(pick.displayTitle).font(.system(.title3, design: .serif).bold()).lineLimit(2)
                        }
                        .foregroundStyle(.white)
                        .padding(16)
                        .padding(.trailing, 64)
                    }
                    .clipShape(.rect(cornerRadius: 26))
            }
            .buttonStyle(.plain)
                Button { withAnimation(.bouncy) { store.toggleDone(pick.id) } } label: {
                    Image(systemName: "checkmark").font(.headline).padding(6)
                }
                .buttonStyle(.glassProminent)
                .buttonBorderShape(.circle)
                .padding(14)
                .accessibilityLabel(cat.doneLabel)
            }
            .matchedTransitionSource(id: pick.id, in: namespace)
            .onAppear { store.markShown(pick.id) }
        }
    }
}

/// Une playlist : mosaïque et anneau de complétion (« 3 sur 12 cuisinées »).
struct PlaylistTile: View {
    let category: NutkinCore.Niche
    let saves: [Save]

    var body: some View {
        let done = saves.filter { $0.doneAt != nil }.count
        VStack(alignment: .leading, spacing: 10) {
            ZStack {
                if let first = saves.first { Thumb(save: first) } else {
                    Theme.color(category.hex).opacity(0.14)
                    Text(category.emoji).font(.system(size: 40))
                }
            }
            .frame(height: 104)
            .frame(maxWidth: .infinity)
            .clipShape(.rect(cornerRadius: 16))
            HStack {
                VStack(alignment: .leading, spacing: 2) {
                    Text("\(category.emoji) \(category.name)").font(.subheadline.weight(.semibold)).lineLimit(1)
                    Text("\(saves.count)").font(.caption).foregroundStyle(.secondary)
                }
                Spacer()
                if !saves.isEmpty {
                    Gauge(value: Double(done), in: 0...Double(saves.count)) { EmptyView() }
                        .gaugeStyle(.accessoryCircularCapacity)
                        .tint(Theme.color(category.hex))
                        .scaleEffect(0.55)
                        .frame(width: 32, height: 32)
                        .accessibilityLabel("\(done) / \(saves.count) \(category.doneLabel)")
                }
            }
        }
        .padding(10)
        .card()
    }
}
