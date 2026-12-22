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

/// Les deux réponses ont la même taille et le même poids : refuser est aussi facile qu'accepter.
private struct ConsentAnswers: View {
    let answer: (Bool) -> Void
    var body: some View {
        HStack(spacing: 10) {
            button(tr("Non merci", "No thanks"), Color.black) { answer(false) }
            button(tr("D'accord", "OK"), Theme.accent) { answer(true) }
        }
    }

    private func button(_ title: String, _ color: Color, _ action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title).font(.headline).foregroundStyle(.white)
                .frame(maxWidth: .infinity).frame(height: 56)
                .background(color, in: .capsule)
                .overlay(Capsule().stroke(.white.opacity(0.25)))
        }
        .buttonStyle(.plain)
    }
}

private var consentText: String {
    tr("Écrans ouverts, temps passé, boutons utilisés, langue et provenance, sous un numéro au hasard. Jamais tes liens, titres ou lieux. Modifiable dans Moi.",
       "Screens opened, time spent, buttons used, language and how you found us, under a random number. Never your links, titles or places. You can change this in Me.")
}

/// D'où tu viens, ton code, puis la question des statistiques (qui fait passer à la suite).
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
                VStack(alignment: .leading, spacing: 8) {
                    Text(tr("Tu nous aides à améliorer Nutkin ?", "Help us improve Nutkin?")).font(.headline)
                    Text(consentText).font(.footnote).foregroundStyle(.secondary)
                    LegalLinks()
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(16).card()
            }
            .padding(.horizontal, 20).padding(.vertical, 16)
        }
        .scrollDismissesKeyboard(.interactively)
        .safeAreaInset(edge: .bottom) {
            ConsentAnswers(answer: answer).padding(.horizontal, 20).padding(.vertical, 8)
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

    private func answer(_ yes: Bool) {
        let analytics = Analytics.shared
        analytics.source = source
        if let c = Telemetry.refCode(code) { analytics.ref = c }
        analytics.setConsent(yes)
        next()
    }
}

/// Pour ceux qui avaient Nutkin avant que la question existe.
struct ConsentSheet: View {
    @Environment(\.dismiss) private var dismiss
    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            Text(tr("Tu nous aides à améliorer Nutkin ?", "Help us improve Nutkin?")).font(.title2.bold())
            Text(consentText).foregroundStyle(.secondary)
            LegalLinks()
            ConsentAnswers { Analytics.shared.setConsent($0); dismiss() }
        }
        .padding(24)
        .presentationDetents([.height(320)])
    }
}
