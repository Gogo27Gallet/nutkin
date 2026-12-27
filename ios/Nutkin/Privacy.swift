import NutkinCore
import SwiftUI

enum Legal {
    private static let site = "https://nutkin-login.netlify.app"
    static var terms: URL { URL(string: "\(site)/terms?lang=\(tr("fr", "en"))")! }
    static var privacy: URL { URL(string: "\(site)/privacy?lang=\(tr("fr", "en"))")! }
}

struct LegalLinks: View {
    var body: some View {
        HStack(spacing: 20) {
            Link(tr("Conditions", "Terms"), destination: Legal.terms)
            Link(tr("Confidentialité", "Privacy"), destination: Legal.privacy)
        }
        .font(.footnote.weight(.semibold))
    }
}

/// « En continuant, tu acceptes… » : une ligne, les deux textes à un toucher.
struct AcceptLine: View {
    var body: some View {
        Text(.init(tr("En continuant, tu acceptes les [Conditions](\(Legal.terms.absoluteString)) et la [Politique de confidentialité](\(Legal.privacy.absoluteString)).",
                      "By continuing, you accept the [Terms](\(Legal.terms.absoluteString)) and the [Privacy Policy](\(Legal.privacy.absoluteString)).")))
            .font(.caption).foregroundStyle(.secondary).tint(.primary)
            .multilineTextAlignment(.center).frame(maxWidth: .infinity)
    }
}

/// Accepter en continuant : les mesures d'audience anonymes, décrites dans la politique, démarrent ; elles se coupent
/// dans Moi. Un refus déjà donné reste un refus.
@MainActor func acceptTerms() {
    if Analytics.shared.consent == nil { Analytics.shared.setConsent(true) }
}

/// D'où tu viens et ton code.
struct AboutPage: View {
    let next: () -> Void
    @State private var source = Analytics.shared.source
    @State private var code = Analytics.shared.ref

    private var sources: [(String, String)] {
        [("tiktok", "TikTok"), ("instagram", "Instagram"), ("youtube", "YouTube"),
         ("friend", tr("Un proche", "A friend")), ("store", "App Store"), ("other", tr("Autre", "Other"))]
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                Text(tr("Comment tu as connu Nutkin ?", "How did you hear about Nutkin?")).font(.system(.largeTitle, design: .serif).bold())
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 104), spacing: 8)], spacing: 8) {
                    ForEach(sources, id: \.0) { key, label in chip(key, label) }
                }
                TextField(tr("Tu as un code ? (facultatif)", "Got a code? (optional)"), text: $code)
                    .textInputAutocapitalization(.characters).autocorrectionDisabled().submitLabel(.done)
                    .padding(16).background(Theme.card, in: .rect(cornerRadius: 18))
            }
            .padding(.horizontal, 20).padding(.vertical, 16)
        }
        .scrollDismissesKeyboard(.interactively)
        .safeAreaInset(edge: .bottom) {
            PrimaryButton(tr("Continuer", "Continue"), action: done).padding(.vertical, 8)
        }
    }

    private func chip(_ key: String, _ label: String) -> some View {
        Button { source = source == key ? "" : key } label: {
            Text(label).font(.subheadline.weight(.semibold))
                .foregroundStyle(source == key ? Color.white : Color.primary)
                .frame(maxWidth: .infinity).frame(height: 44)
                .background(source == key ? Theme.accent : Theme.card, in: .capsule)
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(source == key ? .isSelected : [])
    }

    private func done() {
        let analytics = Analytics.shared
        analytics.source = source
        if let c = Telemetry.refCode(code) { analytics.ref = c }
        next()
    }
}
