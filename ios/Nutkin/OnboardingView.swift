import NutkinCore
import SwiftUI

/// Trois pages, pas plus : ce que fait Nutkin, ce que tu gardes (toutes les niches), le geste.
struct OnboardingView: View {
    @Environment(Store.self) private var store
    @State private var page = 0
    @State private var chosen: [String] = []
    @State private var paywall = false

    var body: some View {
        VStack(spacing: 0) {
            TabView(selection: $page) {
                welcome.tag(0)
                niches.tag(1)
                gesture.tag(2)
            }
            .tabViewStyle(.page(indexDisplayMode: .always))
            .indexViewStyle(.page(backgroundDisplayMode: .interactive))

            Button {
                if page < 2 {
                    withAnimation(.smooth) { page += 1 }
                } else {
                    store.setCategories(chosen.isEmpty ? ["cuisine", "escapades", "tables"] : chosen)
                    paywall = true
                }
            } label: {
                Text(page < 2 ? tr("Continuer", "Continue") : tr("C'est parti", "Let's go"))
                    .font(.headline).frame(maxWidth: .infinity).padding(.vertical, 6)
            }
            .buttonStyle(.glassProminent)
            .padding(.horizontal, 24)
            .padding(.bottom, 12)
        }
        .nutkinBackground()
        .sheet(isPresented: $paywall, onDismiss: { store.onboarded = true }) { PaywallView() }
        .sensoryFeedback(.selection, trigger: chosen)
    }

    private var welcome: some View {
        VStack(spacing: 18) {
            Spacer()
            FanOfPhotos()
            Text(tr("Garde tout.\nFais-en quelque chose.", "Save it all.\nThen actually do it."))
                .font(.system(.largeTitle, design: .serif).bold())
                .multilineTextAlignment(.center)
            Text(tr("Recettes, voyages, séances, films, envies : partage à Nutkin, il range tout seul.",
                    "Recipes, trips, workouts, movies, wishlists: share to Nutkin and it sorts itself."))
                .multilineTextAlignment(.center)
                .foregroundStyle(.secondary)
            Spacer()
        }
        .padding(.horizontal, 28)
    }

    private var niches: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                Text(tr("Tu gardes quoi ?", "What do you save?")).font(.system(.largeTitle, design: .serif).bold())
                Text(tr("Chaque choix devient une playlist. Tu pourras en ajouter.", "Each pick becomes a playlist. You can add more."))
                    .foregroundStyle(.secondary)
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 150), spacing: 10)], spacing: 10) {
                    ForEach(Categories.all.filter { Categories.featured.contains($0.id) }) { c in
                        let on = chosen.contains(c.id)
                        Button {
                            if on { chosen.removeAll { $0 == c.id } } else { chosen.append(c.id) }
                        } label: {
                            HStack {
                                Text(c.emoji).font(.title2)
                                Text(c.name).font(.subheadline.weight(.semibold)).multilineTextAlignment(.leading)
                                Spacer(minLength: 0)
                                if on { Image(systemName: "checkmark.circle.fill").foregroundStyle(Theme.accent) }
                            }
                            .padding(14)
                            .frame(maxWidth: .infinity, minHeight: 62)
                            .background(on ? Theme.accent.opacity(0.14) : Theme.card, in: .rect(cornerRadius: 18))
                            .overlay(RoundedRectangle(cornerRadius: 18).stroke(on ? Theme.accent : .clear, lineWidth: 2))
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
            .padding(24)
        }
    }

    private var gesture: some View {
        VStack(spacing: 22) {
            Spacer()
            Image(systemName: "square.and.arrow.up.circle.fill")
                .font(.system(size: 88))
                .foregroundStyle(Theme.accent)
                .symbolEffect(.bounce, value: page == 2)
            Text(tr("Partager → Nutkin", "Share → Nutkin")).font(.system(.largeTitle, design: .serif).bold())
            Text(tr("Depuis TikTok, Insta, YouTube ou le web. L'app le range toute seule dans la bonne playlist.",
                    "From TikTok, Insta, YouTube or the web. It lands in the right playlist by itself."))
                .multilineTextAlignment(.center)
                .foregroundStyle(.secondary)
            Spacer()
        }
        .padding(.horizontal, 28)
    }
}

struct FanOfPhotos: View {
    var body: some View {
        ZStack {
            ForEach(Array([(102, -16.0, -96.0), (49, -6.0, -40.0), (103, 6.0, 40.0), (21, 16.0, 96.0)].enumerated()), id: \.offset) { _, item in
                if let img = DemoImages.image(item.0) {
                    Image(uiImage: img)
                        .resizable().scaledToFill()
                        .frame(width: 112, height: 148)
                        .clipShape(.rect(cornerRadius: 18))
                        .overlay(RoundedRectangle(cornerRadius: 18).stroke(.white, lineWidth: 4))
                        .shadow(color: .black.opacity(0.18), radius: 12, y: 6)
                        .rotationEffect(.degrees(item.1))
                        .offset(x: item.2, y: abs(item.1))
                }
            }
        }
        .frame(height: 200)
        .accessibilityHidden(true)
    }
}
