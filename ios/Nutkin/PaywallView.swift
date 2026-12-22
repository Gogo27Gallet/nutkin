import NutkinCore
import StoreKit
import SwiftUI

/// Abonnement avec StoreKit 2. Les prix viennent de l'App Store ; tant que les produits n'existent pas,
/// les prix prévus sont affichés et l'achat est désactivé.
@MainActor
@Observable
final class Pro {
    static let yearly = "nutkin_pro_yearly"
    static let monthly = "nutkin_pro_monthly"

    private(set) var products: [Product] = []
    private(set) var isPro = UserDefaults.standard.bool(forKey: "pro")

    func start() async {
        products = (try? await Product.products(for: [Self.yearly, Self.monthly])) ?? []
        await refresh()
        for await update in StoreKit.Transaction.updates {
            if case .verified(let t) = update { await t.finish() }
            await refresh()
        }
    }

    func refresh() async {
        var active = false
        for await e in StoreKit.Transaction.currentEntitlements {
            if case .verified(let t) = e, t.revocationDate == nil, [Self.yearly, Self.monthly].contains(t.productID) { active = true }
        }
        isPro = active
        UserDefaults.standard.set(active, forKey: "pro")
    }

    func buy(_ product: Product) async {
        guard case .success(let r)? = try? await product.purchase(), case .verified(let t) = r else { return }
        await t.finish()
        await refresh()
    }

    func restore() async {
        try? await AppStore.sync()
        await refresh()
    }
}

struct PaywallView: View {
    @Environment(Pro.self) private var pro
    @Environment(\.dismiss) private var dismiss
    @State private var yearly = true

    private var product: Product? { pro.products.first { $0.id == (yearly ? Pro.yearly : Pro.monthly) } }
    private func price(_ id: String, _ fallback: String) -> String { pro.products.first { $0.id == id }?.displayPrice ?? fallback }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 18) {
                    FanOfPhotos().scaleEffect(0.8).frame(height: 160)
                    Text(tr("Garde tout, sans limite", "Keep it all, no limits")).font(.system(.largeTitle, design: .serif).bold()).multilineTextAlignment(.center)
                    VStack(alignment: .leading, spacing: 14) {
                        benefit("infinity", tr("Trouvailles sans limite (30 gratuites)", "Unlimited finds (30 free)"))
                        benefit("square.and.arrow.down", tr("Import complet de tes enregistrés", "Import everything you ever saved"))
                        benefit("globe.europe.africa.fill", tr("Tous tes lieux sur le globe", "All your places on the globe"))
                        benefit("flame.fill", tr("Pioche du jour, tri éclair, récap du mois", "Daily pick, quick sort, monthly recap"))
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(18).card()
                    HStack(spacing: 10) {
                        plan(true, tr("Annuel", "Yearly"), price(Pro.yearly, "39,99 €"), tr("3 jours gratuits", "3 days free"))
                        plan(false, tr("Mensuel", "Monthly"), price(Pro.monthly, "4,99 €"), tr("Sans engagement", "No commitment"))
                    }
                    Text(tr("Sans Pro, tout reste à toi : tes trouvailles, la carte et le tri automatique.",
                            "Without Pro it's all still yours: your finds, the map and auto-sorting."))
                        .font(.footnote).foregroundStyle(.secondary).multilineTextAlignment(.center)
                }
                .padding(20)
            }
            .nutkinBackground()
            .safeAreaInset(edge: .bottom) {
                VStack(spacing: 8) {
                    Button { if let p = product { Task { await pro.buy(p) } } } label: {
                        Text(yearly ? tr("Essayer 3 jours gratuits", "Try 3 days free") : tr("Passer à Pro", "Go Pro"))
                            .font(.headline).frame(maxWidth: .infinity).padding(.vertical, 6)
                    }
                    .buttonStyle(.glassProminent)
                    .disabled(product == nil)
                    if product == nil {
                        Text(tr("Achats pas encore activés dans cette version.", "Purchases aren't enabled in this version yet.")).font(.caption2).foregroundStyle(.secondary)
                    }
                    Button(tr("Restaurer mes achats", "Restore purchases")) { Task { await pro.restore() } }.font(.footnote)
                }
                .padding(.horizontal, 20).padding(.vertical, 8)
                .frame(maxWidth: .infinity)
                .background(Theme.canvas)
            }
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button(role: .close) { dismiss() } } }
            .onChange(of: pro.isPro) { _, on in if on { dismiss() } }
        }
    }

    private func benefit(_ symbol: String, _ text: String) -> some View {
        Label { Text(text).font(.subheadline.weight(.medium)) } icon: { Image(systemName: symbol).foregroundStyle(Theme.accent) }
    }

    private func plan(_ isYearly: Bool, _ title: String, _ price: String, _ note: String) -> some View {
        Button { withAnimation(.bouncy) { yearly = isYearly } } label: {
            VStack(alignment: .leading, spacing: 6) {
                HStack {
                    Text(title).font(.subheadline.weight(.semibold))
                    Spacer()
                    Image(systemName: yearly == isYearly ? "checkmark.circle.fill" : "circle").foregroundStyle(Theme.accent)
                }
                Text(price).font(.title2.bold())
                Text(note).font(.caption).foregroundStyle(.secondary)
            }
            .padding(14)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(yearly == isYearly ? Theme.accent.opacity(0.12) : Theme.card, in: .rect(cornerRadius: 20))
            .overlay(RoundedRectangle(cornerRadius: 20).stroke(yearly == isYearly ? Theme.accent : .clear, lineWidth: 2))
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(yearly == isYearly ? .isSelected : [])
    }
}

/// Quatre photos en éventail.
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
