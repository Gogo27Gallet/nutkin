import NutkinCore
import SwiftUI

/// Chronologie de la démo d'Android (ShareDemo.kt), en millisecondes. Tout ce qui bouge en découle.
private enum Tl {
    static let fingerIn = 300.0, shareTap = 1_350.0, sheet = 1_650.0, nutPop = 2_350.0, nutTap = 3_250.0
    static let nkSheet = 3_550.0, chipTap = 4_650.0, saveTap = 5_650.0, done = 5_900.0, count = 6_700.0
    static let dismiss = 8_500.0, toastEnd = 10_000.0, loop = 10_600.0
    static let finger: [(Double, String)] = [(0, "start"), (1_050, "share"), (2_700, "share"), (3_050, "nutkin"), (4_150, "nutkin"), (4_450, "chip"), (5_150, "chip"), (5_450, "save")]
    static let taps = [shareTap, nutTap, chipTap, saveTap]
}

private func clamp(_ x: Double) -> Double { min(max(x, 0), 1) }
private func phase(_ t: Double, _ start: Double, _ duration: Double) -> Double { clamp((t - start) / duration) }
private func easeOut(_ x: Double) -> Double { 1 - pow(1 - x, 3) }
private func easeInOut(_ x: Double) -> Double { let v = clamp(x); return v * v * (3 - 2 * v) }
/// Ressort amorti : dépasse un peu sa cible puis s'y pose.
private func springOut(_ x: Double, damp: Double = 6.5, freq: Double = 8) -> Double {
    x <= 0 ? 0 : x >= 1 ? 1 : 1 - exp(-damp * x) * cos(freq * x)
}
/// Bosse 0 → 1 → 0 centrée sur `at`.
private func bump(_ t: Double, _ at: Double, _ half: Double) -> Double {
    let d = abs(t - at) / half
    return d >= 1 ? 0 : 0.5 + 0.5 * cos(d * .pi)
}

private struct DemoVideo {
    let photo: String, author: String, title: String, tag: String, likes: String, count: Int

    static func of(_ key: String) -> DemoVideo {
        switch key {
        case "escapades": return DemoVideo(photo: "photo:lisbon", author: tr("@petitsvoyages", "@littletrips"), title: tr("Lisbonne en 3 jours : mon itinéraire", "Lisbon in 3 days: my itinerary"), tag: tr("#voyage", "#travel"), likes: tr("48,1 k", "48.1K"), count: 7)
        case "tables": return DemoVideo(photo: "photo:table", author: tr("@parisgourmand", "@parisfoodie"), title: tr("Le bistrot qu'on garde pour nous", "The bistro we keep to ourselves"), tag: "#restaurant", likes: tr("9 302", "9,302"), count: 5)
        case "mouvement": return DemoVideo(photo: "photo:run", author: tr("@courirlibre", "@runfree"), title: tr("Ton premier 5 km en 4 semaines", "Your first 5K in 4 weeks"), tag: "#running", likes: tr("21,7 k", "21.7K"), count: 9)
        case "inspirations": return DemoVideo(photo: "photo:coffee", author: tr("@cafedumatin", "@morningcoffee"), title: tr("Latte art maison en 2 minutes", "Homemade latte art in 2 minutes"), tag: "#diy", likes: tr("6 418", "6,418"), count: 4)
        case "style": return DemoVideo(photo: "photo:style", author: tr("@dressingminimal", "@minimalcloset"), title: tr("Une garde-robe en 12 pièces", "A 12-piece wardrobe"), tag: "#style", likes: tr("33,9 k", "33.9K"), count: 11)
        default: return DemoVideo(photo: "photo:pasta", author: tr("@cuisinefacile", "@easycooking"), title: tr("Pâtes crémeuses au citron en 15 min", "Creamy lemon pasta in 15 min"), tag: tr("#recette", "#recipe"), likes: tr("12,4 k", "12.4K"), count: 12)
        }
    }
}

private let ink = Theme.color(0x0B0B0D), pale = Theme.color(0xF5F5F6), deep = Theme.color(0xEBEBED), muted = Theme.color(0x86868E)

/// Maquette animée du geste, dans un vrai fil vidéo : la photo défile, le doigt touche Partager, la feuille du
/// système monte et Nutkin y apparaît, la feuille Nutkin propose la playlist, « Ranger », la coche, le compteur +1,
/// et on revient à la vidéo. En dessous : l'étape en cours et « Revoir ».
struct ShareDemoView: View {
    let emoji: String
    let playlist: String
    let key: String
    var height: CGFloat = 420

    @State private var start = Date()
    @State private var targets: [String: CGPoint] = [:]
    @Environment(\.accessibilityReduceMotion) private var reduce

    private var width: CGFloat { height * 0.49 }

    var body: some View {
        TimelineView(.animation(paused: reduce)) { timeline in
            // animations réduites : on montre l'instant clé au lieu de la boucle
            let t = reduce ? 5_500 : (timeline.date.timeIntervalSince(start) * 1000).truncatingRemainder(dividingBy: Tl.loop)
            VStack(spacing: 16) {
                screen(t)
                    .frame(width: width - 12, height: height - 12)
                    .clipShape(.rect(cornerRadius: 32))
                    .padding(6)
                    .background(ink, in: .rect(cornerRadius: 38))
                    .shadow(color: .black.opacity(0.25), radius: 22, y: 12)
                    .accessibilityHidden(true)
                controls(t).frame(width: width + 80)
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityLabel(tr("Démonstration : Partager, Nutkin, ta playlist, Rangé.", "Demo: Share, Nutkin, your playlist, Saved."))
    }

    private var video: DemoVideo { .of(key) }

    private func photo(_ w: CGFloat, _ h: CGFloat) -> some View {
        Color.clear.frame(width: w, height: h).overlay {
            if let img = DemoImages.image(named: video.photo) { Image(uiImage: img).resizable().scaledToFill() }
        }
        .clipped()
    }

    private func target<V: View>(_ name: String, _ view: V) -> some View {
        view.onGeometryChange(for: CGRect.self) { $0.frame(in: .named("phone")) } action: { targets[name] = CGPoint(x: $0.midX, y: $0.midY) }
    }

    private func screen(_ t: Double) -> some View {
        let w: CGFloat = width - 12, h: CGFloat = height - 12
        let k = CGFloat(t / Tl.loop)
        let zoom: CGFloat = 1.06 + 0.07 * k
        let drift: CGFloat = -h * 0.02 * k
        let scrim: Double = 0.5 * phase(t, Tl.sheet, 300) * (1 - phase(t, Tl.dismiss, 350))
        return ZStack {
            // 1. la vidéo : vraie photo, lent travelling, voiles haut et bas pour la lisibilité
            photo(w, h).scaleEffect(zoom).offset(y: drift)
            veils(h)
            feed(t)
            // 2. voile quand une feuille est ouverte
            Color.black.opacity(scrim)
            sheets(t)
            // 5. retour à la vidéo : petite confirmation en haut
            toast(t)
            // 6. le doigt
            finger(t, start: CGPoint(x: w * 0.58, y: h * 0.86))
        }
        .frame(width: w, height: h)
        .coordinateSpace(.named("phone"))
    }

    private func veils(_ h: CGFloat) -> some View {
        VStack(spacing: 0) {
            LinearGradient(colors: [.black.opacity(0.45), .clear], startPoint: .top, endPoint: .bottom).frame(height: 90)
            Spacer()
            LinearGradient(colors: [.clear, .black.opacity(0.7)], startPoint: .top, endPoint: .bottom).frame(height: h * 0.45)
        }
    }

    @ViewBuilder
    private func sheets(_ t: Double) -> some View {
        // 3. feuille de partage du système
        if t >= Tl.sheet && t < Tl.nkSheet + 350 {
            let shown: Double = springOut(phase(t, Tl.sheet, 700), damp: 7, freq: 7) - easeInOut(phase(t, Tl.nkSheet - 100, 380))
            let y = CGFloat((1 - shown) * 190)
            systemSheet(t).offset(y: y).frame(maxHeight: .infinity, alignment: .bottom)
        }
        // 4. feuille Nutkin, qui devient la confirmation
        if t >= Tl.nkSheet && t < Tl.dismiss + 500 {
            let shown: Double = springOut(phase(t, Tl.nkSheet, 700), damp: 7, freq: 7) - easeInOut(phase(t, Tl.dismiss, 450))
            let y = CGFloat((1 - shown) * 240)
            nutkinSheet(t).offset(y: y).frame(maxHeight: .infinity, alignment: .bottom)
            Confetti(progress: phase(t, Tl.done + 120, 1_600), origin: UnitPoint(x: 0.5, y: 0.72), count: 30, power: 0.6)
        }
    }

    @ViewBuilder
    private func toast(_ t: Double) -> some View {
        if t >= Tl.dismiss + 250 && t < Tl.toastEnd {
            let shown: Double = springOut(phase(t, Tl.dismiss + 250, 650), damp: 5.5, freq: 9) - easeInOut(phase(t, Tl.toastEnd - 320, 320))
            let y = CGFloat(-(1 - shown) * 80)
            HStack(spacing: 6) {
                Image(systemName: "checkmark").font(.system(size: 8, weight: .heavy)).foregroundStyle(.white).frame(width: 16, height: 16).background(.green, in: .circle)
                Text(tr("Rangé dans \(emoji) \(playlist)", "Saved in \(emoji) \(playlist)")).font(.system(size: 9.5, weight: .semibold)).foregroundStyle(ink).lineLimit(1)
            }
            .padding(.leading, 5).padding(.trailing, 11).padding(.vertical, 5)
            .background(.white, in: .capsule)
            .offset(y: y)
            .opacity(clamp(shown * 1.5))
            .padding(.top, 30).frame(maxHeight: .infinity, alignment: .top)
        }
    }

    private func rail(_ symbol: String, _ label: String, tint: Color = .white, pop: Double = 0) -> some View {
        VStack(spacing: 1) {
            Image(systemName: symbol).font(.system(size: 19)).foregroundStyle(tint).shadow(color: .black.opacity(0.25), radius: 1, y: 1)
                .frame(width: 24, height: 22).scaleEffect(1 + 0.25 * pop)
            Text(label).font(.system(size: 7.5, weight: .semibold)).foregroundStyle(.white).lineLimit(1)
        }
    }

    private func feed(_ t: Double) -> some View {
        let read = CGFloat(t.truncatingRemainder(dividingBy: 5_200) / 5_200)
        let barWidth: CGFloat = (width - 32) * read
        return ZStack {
            VStack(spacing: 8) {
                HStack {
                    Text("9:41")
                    Spacer()
                    RoundedRectangle(cornerRadius: 2).fill(.white.opacity(0.9)).frame(width: 14, height: 7)
                }
                .font(.system(size: 9, weight: .semibold)).padding(.horizontal, 16).padding(.top, 8)
                HStack(spacing: 12) {
                    Text(tr("Abonnements", "Following")).opacity(0.6)
                    VStack(spacing: 3) {
                        Text(tr("Pour toi", "For You")).fontWeight(.bold)
                        Capsule().frame(width: 16, height: 2)
                    }
                }
                .font(.system(size: 10, weight: .semibold))
                Spacer()
            }
            .foregroundStyle(.white)
            VStack(spacing: 9) {
                photo(27, 27).clipShape(.circle).padding(1.5).background(.white, in: .circle)
                rail("heart.fill", video.likes, tint: t > 600 ? Theme.color(0xFF4D6D) : .white, pop: bump(t, 650, 160))
                rail("ellipsis.bubble.fill", "318")
                rail("bookmark.fill", "2 041")
                target("share", rail("arrowshape.turn.up.right.fill", tr("Partager", "Share"), pop: -bump(t, Tl.shareTap, 140)))
            }
            .padding(.trailing, 6).padding(.bottom, 56)
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottomTrailing)
            VStack(alignment: .leading, spacing: 3) {
                Text(video.author).font(.system(size: 11, weight: .bold))
                Text("\(video.title) \(video.tag)").font(.system(size: 9.5, weight: .medium)).lineLimit(2)
                Text(tr("♪ son original · \(String(video.author.dropFirst()))", "♪ original sound · \(String(video.author.dropFirst()))")).font(.system(size: 9, weight: .medium)).opacity(0.75).lineLimit(1)
            }
            .foregroundStyle(.white)
            .padding(.leading, 11).padding(.trailing, 50).padding(.bottom, 16)
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottomLeading)
            Capsule().fill(.white.opacity(0.25)).frame(height: 2)
                .overlay(alignment: .leading) { Capsule().fill(.white).frame(width: barWidth) }
                .padding(.horizontal, 10).padding(.bottom, 6)
                .frame(maxHeight: .infinity, alignment: .bottom)
        }
    }

    private func sheetFrame<V: View>(@ViewBuilder _ content: () -> V) -> some View {
        VStack(alignment: .leading, spacing: 9) {
            Capsule().fill(Theme.color(0xE6E6E9)).frame(width: 28, height: 3.5).frame(maxWidth: .infinity)
            content()
        }
        .padding(.horizontal, 12).padding(.top, 7).padding(.bottom, 14)
        .frame(maxWidth: .infinity)
        .background(.white, in: UnevenRoundedRectangle(topLeadingRadius: 20, topTrailingRadius: 20))
    }

    private func app(_ label: String, _ symbol: String, _ color: Color, _ tint: Color = .white) -> some View {
        VStack(spacing: 4) {
            Image(systemName: symbol).font(.system(size: 15, weight: .semibold)).foregroundStyle(tint).frame(width: 36, height: 36).background(color, in: .circle)
            Text(label).font(.system(size: 8, weight: .medium)).foregroundStyle(muted).lineLimit(1)
        }
        .frame(width: 40)
    }

    private var logo: some View {
        Group {
            if let path = Bundle.main.path(forResource: "Logo", ofType: "png"), let img = UIImage(contentsOfFile: path) {
                Image(uiImage: img).resizable()
            } else {
                Theme.accent
            }
        }
    }

    private func systemSheet(_ t: Double) -> some View {
        sheetFrame {
            HStack(spacing: 8) {
                photo(26, 34).clipShape(.rect(cornerRadius: 6))
                VStack(alignment: .leading, spacing: 1) {
                    Text(video.title).font(.system(size: 9.5, weight: .bold)).foregroundStyle(ink).lineLimit(1)
                    Text("tiktok.com/\(video.author)").font(.system(size: 8, weight: .semibold)).foregroundStyle(muted).lineLimit(1)
                }
            }
            Rectangle().fill(deep).frame(height: 1)
            Text(tr("Partager avec", "Share with")).font(.system(size: 8.5, weight: .semibold)).foregroundStyle(muted)
            HStack(alignment: .top) {
                app("Messages", "message.fill", Theme.color(0x2F6BFF))
                Spacer()
                app(tr("E-mail", "Email"), "envelope.fill", Theme.color(0xE5483D))
                Spacer()
                nutkinApp(t)
                Spacer()
                app(tr("Copier", "Copy"), "link", pale, ink)
            }
        }
    }

    /// Nutkin apparaît dans la liste, avec un ressort, puis attire l'œil jusqu'au tap.
    private func nutkinApp(_ t: Double) -> some View {
        let pop = springOut(phase(t, Tl.nutPop, 650), damp: 4.5, freq: 10)
        let ring = ((t - Tl.nutPop) / 900).truncatingRemainder(dividingBy: 1)
        return VStack(spacing: 4) {
            ZStack {
                if t > Tl.nutPop && t < Tl.nutTap + 200 {
                    Circle().stroke(Theme.accent.opacity((1 - ring) * 0.6), lineWidth: 2).frame(width: 36, height: 36).scaleEffect(1 + 0.45 * ring)
                }
                Circle().fill(deep).frame(width: 36, height: 36).opacity(1 - clamp(pop))
                target("nutkin", logo.frame(width: 36, height: 36).clipShape(.rect(cornerRadius: 10)))
                    .scaleEffect(pop * (1 - 0.12 * bump(t, Tl.nutTap, 140))).opacity(clamp(pop * 2))
            }
            Text("Nutkin").font(.system(size: 8, weight: .bold)).foregroundStyle(ink).opacity(clamp(pop))
        }
        .frame(width: 40)
    }

    private func nutkinSheet(_ t: Double) -> some View {
        let picker = 1 - phase(t, Tl.done, 180)
        let confirmed = phase(t, Tl.done + 80, 260)
        let picked = t >= Tl.chipTap
        return sheetFrame {
            ZStack {
                VStack(alignment: .leading, spacing: 9) {
                    HStack(spacing: 6) {
                        logo.frame(width: 16, height: 16).clipShape(.rect(cornerRadius: 4))
                        Text(tr("Ranger dans Nutkin", "Save to Nutkin")).font(.system(size: 11, weight: .bold))
                    }
                    HStack(spacing: 9) {
                        photo(40, 52).clipShape(.rect(cornerRadius: 9))
                        VStack(alignment: .leading, spacing: 2) {
                            Text(video.title).font(.system(size: 10, weight: .bold)).lineLimit(2)
                            Text(video.author).font(.system(size: 8, weight: .semibold)).foregroundStyle(muted).lineLimit(1)
                        }
                        Spacer(minLength: 0)
                    }
                    HStack(spacing: 5) {
                        target("chip", HStack(spacing: 3) {
                            Text(emoji).font(.system(size: 9))
                            Text(playlist).font(.system(size: 8.5, weight: .semibold)).lineLimit(1)
                        }
                        .foregroundStyle(picked ? .white : ink)
                        .padding(.horizontal, 8).padding(.vertical, 5)
                        .background(picked ? ink : pale, in: .capsule))
                        .scaleEffect(1 - 0.1 * bump(t, Tl.chipTap, 140))
                        ForEach(["📥", "＋"], id: \.self) { e in
                            Text(e).font(.system(size: 9)).padding(.horizontal, 7).padding(.vertical, 5).background(pale, in: .capsule)
                        }
                    }
                    target("save", Text(tr("Ranger", "Save")).font(.system(size: 10.5, weight: .bold)).foregroundStyle(.white)
                        .frame(maxWidth: .infinity).frame(height: 32)
                        .background(picked ? ink : Theme.color(0xA6A6AB), in: .capsule))
                        .scaleEffect(1 - 0.06 * bump(t, Tl.saveTap, 140))
                }
                .opacity(picker).offset(y: -12 * (1 - picker))
                if confirmed > 0 {
                    VStack(spacing: 6) {
                        Image(systemName: "checkmark").font(.system(size: 18, weight: .heavy)).foregroundStyle(.white)
                            .frame(width: 40, height: 40).background(ink, in: .circle)
                            .scaleEffect(springOut(phase(t, Tl.done, 550), damp: 4.5, freq: 10))
                        Text(tr("Rangé", "Saved")).font(.system(size: 14, weight: .bold))
                        counter(t)
                    }
                    .opacity(confirmed)
                }
            }
            .foregroundStyle(ink)
        }
    }

    /// La carte de la playlist : la vignette s'y pose, le compteur prend +1.
    private func counter(_ t: Double) -> some View {
        let fly = springOut(phase(t, Tl.done + 250, 750), damp: 6, freq: 8)
        let roll = easeOut(phase(t, Tl.count, 380))
        let plus = springOut(phase(t, Tl.count, 500), damp: 4.5, freq: 10) * (1 - phase(t, Tl.count + 1_100, 300))
        return HStack(spacing: 8) {
            ZStack {
                RoundedRectangle(cornerRadius: 8).fill(deep)
                photo(32, 32).clipShape(.rect(cornerRadius: 8))
                    .scaleEffect(1 + 0.5 * (1 - fly))
                    .offset(x: -6 * (1 - fly), y: -46 * (1 - fly))
                    .opacity(clamp(fly * 3))
            }
            .frame(width: 32, height: 32)
            VStack(alignment: .leading, spacing: 1) {
                Text("\(emoji) \(playlist)").font(.system(size: 9.5, weight: .bold)).lineLimit(1)
                ZStack(alignment: .leading) {
                    Text(tr("\(video.count) trouvailles", "\(video.count) finds")).foregroundStyle(muted).offset(y: -11 * roll).opacity(1 - roll)
                    Text(tr("\(video.count + 1) trouvailles", "\(video.count + 1) finds")).foregroundStyle(.green).offset(y: 11 * (1 - roll)).opacity(roll)
                }
                .font(.system(size: 8.5, weight: .semibold)).frame(height: 11)
            }
            Spacer(minLength: 0)
            Text("+1").font(.system(size: 9, weight: .bold)).foregroundStyle(.white)
                .padding(.horizontal, 6).padding(.vertical, 2).background(.green, in: .capsule)
                .scaleEffect(plus).opacity(clamp(plus))
        }
        .padding(6)
        .background(pale, in: .rect(cornerRadius: 12))
    }

    @ViewBuilder
    private func finger(_ t: Double, start: CGPoint) -> some View {
        let alpha = phase(t, Tl.fingerIn, 300) * (1 - phase(t, Tl.saveTap + 250, 300))
        if alpha > 0 {
            let at = fingerPosition(t, start: start)
            let press = Tl.taps.map { bump(t, $0, 150) }.max() ?? 0
            ZStack {
                ForEach(Tl.taps, id: \.self) { tap in
                    let k = phase(t, tap, 520)
                    if k > 0 && k < 1 {
                        Circle().stroke(.white.opacity((1 - k) * 0.85), lineWidth: 2).frame(width: 30, height: 30).scaleEffect(1 + 1.3 * k)
                    }
                }
                Circle().fill(.white.opacity(0.92 * alpha))
                    .overlay(Circle().stroke(ink.opacity(0.12 * alpha), lineWidth: 1))
                    .shadow(color: .black.opacity(0.25 * alpha), radius: 3, y: 2)
                    .frame(width: 30, height: 30).scaleEffect(1 - 0.18 * press)
            }
            .position(at)
            .allowsHitTesting(false)
        }
    }

    private func fingerPosition(_ t: Double, start: CGPoint) -> CGPoint {
        let keys = Tl.finger
        let i = max(keys.lastIndex { $0.0 <= t } ?? 0, 0)
        func pos(_ k: String) -> CGPoint { targets[k] ?? start }
        if i >= keys.count - 1 { return pos(keys[keys.count - 1].1) }
        let (ta, ka) = keys[i], (tb, kb) = keys[i + 1]
        let e = easeInOut((t - ta) / (tb - ta))
        let a = pos(ka), b = pos(kb)
        return CGPoint(x: a.x + (b.x - a.x) * e, y: a.y + (b.y - a.y) * e)
    }

    /// Sous la maquette : quatre segments façon « stories », l'étape en clair et « Revoir ».
    private func controls(_ t: Double) -> some View {
        let bounds = [0, Tl.sheet, Tl.nkSheet, Tl.done, Tl.loop]
        let step = (0...3).last { t >= bounds[$0] } ?? 0
        let caption: String
        switch step {
        case 0: caption = tr("Touche Partager", "Tap Share")
        case 1: caption = tr("Choisis Nutkin", "Pick Nutkin")
        case 2: caption = tr("Touche ta playlist", "Tap your playlist")
        default: caption = t < Tl.dismiss ? tr("C'est rangé", "It's saved") : tr("Et tu restes dans ton app", "And you stay in your app")
        }
        return VStack(spacing: 10) {
            HStack(spacing: 5) {
                ForEach(0..<4, id: \.self) { i in
                    let f = i < step ? 1 : i > step ? 0 : phase(t, bounds[i], bounds[i + 1] - bounds[i])
                    Capsule().fill(Theme.line).frame(height: 3).overlay(alignment: .leading) {
                        GeometryReader { g in Capsule().fill(Color.primary).frame(width: g.size.width * f) }
                    }
                }
            }
            HStack(spacing: 8) {
                Text("\(step + 1)").font(.caption.bold()).foregroundStyle(Color(.systemBackground)).frame(width: 22, height: 22).background(Color.primary, in: .circle)
                Text(caption).font(.subheadline.weight(.semibold)).lineLimit(1).minimumScaleFactor(0.8)
                Spacer(minLength: 0)
                Button(tr("Revoir", "Replay"), systemImage: "arrow.counterclockwise") { start = Date() }
                    .font(.subheadline.weight(.semibold)).buttonStyle(.plain)
                    .padding(.horizontal, 12).frame(minHeight: 40).background(Theme.card, in: .capsule)
            }
        }
    }
}
