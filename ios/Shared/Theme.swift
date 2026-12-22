import NutkinCore
import SwiftUI
import UIKit

/// La palette de Nutkin (crème et noisette, une seule couleur vive) sur les composants d'Apple.
/// Règle des directives Apple suivie partout : le verre est réservé à la navigation et aux commandes,
/// le contenu reste sur des fonds pleins, lisibles.
enum Theme {
    static func color(_ hex: UInt32) -> Color {
        Color(red: Double((hex >> 16) & 0xFF) / 255, green: Double((hex >> 8) & 0xFF) / 255, blue: Double(hex & 0xFF) / 255)
    }

    private static func dynamic(_ light: UInt32, _ dark: UInt32) -> Color {
        Color(uiColor: UIColor { t in UIColor(color(t.userInterfaceStyle == .dark ? dark : light)) })
    }

    static let accent = dynamic(0xE8590C, 0xFF7A33)
    static let canvas = dynamic(0xFBF7F0, 0x13100D)
    static let card = dynamic(0xFFFDF9, 0x201B16)
    static let soft = dynamic(0xF3ECE1, 0x2D261F)
    static let line = dynamic(0xE7DCCB, 0x3A322A)
}

extension View {
    /// Fond chaud de l'app, sous les listes qui défilent.
    func nutkinBackground() -> some View { background(Theme.canvas.ignoresSafeArea()) }

    func card(radius: CGFloat = 22) -> some View {
        background(Theme.card, in: .rect(cornerRadius: radius))
            .shadow(color: .black.opacity(0.06), radius: 10, y: 4)
    }

    /// Titres en serif (New York), la signature de Nutkin.
    func serifTitle() -> some View { font(.system(.title2, design: .serif).bold()) }
}

/// Vignette d'une trouvaille : image distante, photo embarquée (« demo:42 », « photo:pasta ») ou emoji de sa playlist.
struct Thumb: View {
    let save: Save
    var emoji: String = "🔖"
    var tint: UInt32 = 0xE8590C

    var body: some View {
        ZStack {
            Rectangle().fill(Theme.card)
            Rectangle().fill(Theme.color(tint).opacity(0.18))
            Text(emoji).font(.largeTitle)
            if let t = save.thumbnail {
                if t.hasPrefix("http"), let url = URL(string: t) {
                    AsyncImage(url: url) { img in img.resizable().scaledToFill() } placeholder: { Color.clear }
                } else if let img = DemoImages.image(named: t) {
                    Image(uiImage: img).resizable().scaledToFill()
                }
            }
        }
        .frame(minWidth: 0, minHeight: 0)
        .clipped()
        .accessibilityLabel(save.displayTitle)
    }
}

enum DemoImages {
    private static let cache = NSCache<NSString, UIImage>()

    /// « demo:42 » ou « photo:pasta » → la photo embarquée.
    static func image(named t: String) -> UIImage? {
        if let c = cache.object(forKey: t as NSString) { return c }
        let file: String
        if t.hasPrefix("demo:") { file = "nk_demo_" + t.dropFirst(5) }
        else if t.hasPrefix("photo:") { file = "nk_photo_" + t.dropFirst(6) }
        else { return nil }
        guard let path = Bundle.main.path(forResource: file, ofType: "webp", inDirectory: "drawable-nodpi"),
              let full = UIImage(contentsOfFile: path) else { return nil }
        let img = full.preparingThumbnail(of: CGSize(width: 320, height: 416)) ?? full
        cache.setObject(img, forKey: t as NSString)
        return img
    }

    static func image(_ n: Int) -> UIImage? { image(named: "demo:\(n)") }
}
