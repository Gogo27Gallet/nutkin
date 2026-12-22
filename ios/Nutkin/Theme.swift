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

/// Vignette d'une trouvaille : image distante, photo embarquée (« demo:42 ») ou emoji de la niche.
struct Thumb: View {
    let save: Save

    var body: some View {
        let cat = Categories.by(save.category)
        ZStack {
            Rectangle().fill(Theme.card)
            Rectangle().fill(Theme.color(cat.hex).opacity(0.18))
            Text(cat.emoji).font(.largeTitle)
            if let t = save.thumbnail {
                if t.hasPrefix("demo:"), let n = Int(t.dropFirst(5)), let img = DemoImages.image(n) {
                    Image(uiImage: img).resizable().scaledToFill()
                } else if let url = URL(string: t), t.hasPrefix("http") {
                    AsyncImage(url: url) { img in img.resizable().scaledToFill() } placeholder: { Color.clear }
                }
            }
        }
        .clipped()
        .accessibilityLabel(save.displayTitle)
    }
}

enum DemoImages {
    private static let cache = NSCache<NSNumber, UIImage>()

    static func image(_ n: Int) -> UIImage? {
        if let c = cache.object(forKey: n as NSNumber) { return c }
        guard let path = Bundle.main.path(forResource: "nk_demo_\(n)", ofType: "webp", inDirectory: "drawable-nodpi"),
              let full = UIImage(contentsOfFile: path) else { return nil }
        let img = full.preparingThumbnail(of: CGSize(width: 320, height: 416)) ?? full
        cache.setObject(img, forKey: n as NSNumber)
        return img
    }
}
