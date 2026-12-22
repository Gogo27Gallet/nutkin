import NutkinCore
import StoreKit
import SwiftUI
import UserNotifications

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
        let plan: [String: TelemetryEvent.Value] = ["plan": .text(product.id == Self.yearly ? "annual" : "monthly")]
        Analytics.shared.log("purchase_started", plan)
        do {
            switch try await product.purchase() {
            case .success(let r):
                guard case .verified(let t) = r else { Analytics.shared.log("purchase_failed", plan); return }
                await t.finish()
                await refresh()
                Analytics.shared.log("purchase_done", plan)
                Analytics.shared.flush()
                if product.id == Self.yearly { await remindBeforeTrialEnds() }
            case .userCancelled: Analytics.shared.log("purchase_cancelled", plan)
            default: break
            }
        } catch {
            Analytics.shared.log("purchase_failed", plan)
        }
    }

    /// La promesse de la frise : une notification la veille de la fin de l'essai.
    private func remindBeforeTrialEnds() async {
        let center = UNUserNotificationCenter.current()
        guard (try? await center.requestAuthorization(options: [.alert, .sound])) == true else { return }
        let content = UNMutableNotificationContent()
        content.title = tr("Nutkin : ton essai se termine demain", "Nutkin: your free trial ends tomorrow")
        content.body = tr("Pour arrêter sans payer : Réglages > ton nom > Abonnements.", "To stop without paying: Settings > your name > Subscriptions.")
        let trigger = UNTimeIntervalNotificationTrigger(timeInterval: 2 * 86_400, repeats: false)
        try? await center.add(UNNotificationRequest(identifier: "trial", content: content, trigger: trigger))
    }

    func restore() async {
        try? await AppStore.sync()
        await refresh()
    }
}

struct PaywallView: View {
    /// D'où l'on vient : « onboarding », « settings », « app »…
    var from = "app"
    @Environment(Store.self) private var store
    @Environment(Pro.self) private var pro
    @Environment(\.dismiss) private var dismiss
    @State private var yearly = true

    private var product: Product? { pro.products.first { $0.id == (yearly ? Pro.yearly : Pro.monthly) } }
    private func price(_ id: String, _ fallback: String) -> String { pro.products.first { $0.id == id }?.displayPrice ?? fallback }

    /// Les envies choisies à l'accueil, reprises dans le titre.
    private var headline: String {
        let goals = store.library.focus.prefix(2).map { store.playlist($0).name }.joined(separator: tr(" et ", " and "))
        if from == "onboarding" && !goals.isEmpty { return tr("\(goals) : garde tout, sans compter", "\(goals): keep it all, no counting") }
        return tr("Garde tout, sans limite", "Keep it all, no limits")
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 18) {
                    EmojiHero(size: 180).frame(maxWidth: .infinity)
                    Text(headline).font(.system(.largeTitle, design: .serif).bold()).multilineTextAlignment(.center)
                    comparison
                    HStack(spacing: 10) {
                        plan(true, tr("Annuel", "Yearly"), price(Pro.yearly, "39,99 €"), tr("3 jours gratuits", "3 days free"))
                        plan(false, tr("Mensuel", "Monthly"), price(Pro.monthly, "4,99 €"), tr("Sans engagement", "No commitment"))
                    }
                    if yearly { trialSteps }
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
                    Text(yearly ? tr("Puis \(price(Pro.yearly, "39,99 €")) par an, renouvelé automatiquement. Annulable à tout moment dans les réglages de ton identifiant Apple.",
                                     "Then \(price(Pro.yearly, "39,99 €")) per year, renews automatically. Cancel anytime in your Apple ID settings.")
                                : tr("\(price(Pro.monthly, "4,99 €")) par mois, renouvelé automatiquement. Annulable à tout moment dans les réglages de ton identifiant Apple.",
                                     "\(price(Pro.monthly, "4,99 €")) per month, renews automatically. Cancel anytime in your Apple ID settings."))
                        .font(.caption2).foregroundStyle(.secondary).multilineTextAlignment(.center)
                    HStack(spacing: 20) {
                        Button(tr("Restaurer", "Restore")) { Task { await pro.restore() } }.font(.footnote.weight(.semibold))
                        LegalLinks()
                    }
                }
                .padding(.horizontal, 20).padding(.vertical, 8)
                .frame(maxWidth: .infinity)
                .background(Theme.canvas)
            }
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button(role: .close) { dismiss() } } }
            .onChange(of: pro.isPro) { _, on in if on { dismiss() } }
        }
        .task { Analytics.shared.log("paywall_viewed", ["from": .text(from)]) }
        .tracked("paywall")
    }

    /// Gratuit ou Pro, côte à côte : seulement ce qui change vraiment, puis ce qui reste offert.
    private var comparison: some View {
        Grid(horizontalSpacing: 18, verticalSpacing: 12) {
            GridRow {
                Color.clear.gridCellUnsizedAxes([.horizontal, .vertical])
                Text(tr("Gratuit", "Free")).foregroundStyle(.secondary)
                Text("Pro").foregroundStyle(Theme.accent)
            }
            .font(.footnote.weight(.bold))
            line(tr("Trouvailles", "Finds"), "\(Library.freeLimit)", "∞")
            line(tr("Import TikTok, Insta…", "TikTok, Insta… import"), "100", "∞")
            line(tr("Carte et globe", "Map and globe"), "✓", "✓")
            line(tr("Tri automatique", "Auto-sorting"), "✓", "✓")
        }
        .padding(18).card()
    }

    private func line(_ label: String, _ free: String, _ paid: String) -> some View {
        GridRow {
            Text(label).font(.subheadline.weight(.medium)).frame(maxWidth: .infinity, alignment: .leading)
            Text(free).font(.subheadline.bold()).foregroundStyle(.secondary)
            Text(paid).font(.headline).foregroundStyle(Theme.accent)
        }
    }

    /// L'essai en trois temps.
    private var trialSteps: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(tr("Comment marche l'essai", "How the trial works")).font(.headline)
            step("🔓", tr("Aujourd'hui", "Today"), tr("Tout est débloqué, rien à payer", "Everything unlocked, nothing to pay"))
            step("🔔", tr("Dans 2 jours", "In 2 days"), tr("Notification de rappel, si tu l'autorises", "A reminder notification, if you allow it"))
            step("⭐", tr("Dans 3 jours", "In 3 days"), tr("L'abonnement commence, sauf si tu as annulé", "The subscription starts unless you cancelled"))
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(18).card()
    }

    private func step(_ emoji: String, _ when: String, _ what: String) -> some View {
        HStack(alignment: .top, spacing: 12) {
            Text(emoji).font(.title3)
            VStack(alignment: .leading, spacing: 2) {
                Text(when).font(.subheadline.weight(.bold))
                Text(what).font(.footnote).foregroundStyle(.secondary)
            }
        }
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
