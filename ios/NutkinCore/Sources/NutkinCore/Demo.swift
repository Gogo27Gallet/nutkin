import Foundation

/// Les sept exemples d'Android (Engagement.kt), ceux de « Voir avec des exemples ».
public enum Demo {
    public static let prefix = "https://nutkin.app/exemple/"

    private struct Ex {
        let photo: String, slug: String, platform: Platform, title: String, caption: String, author: String, place: Place
        init(_ photo: String, _ slug: String, _ platform: Platform, _ title: String, _ caption: String, _ author: String, _ place: Place) {
            self.photo = photo; self.slug = slug; self.platform = platform; self.title = title
            self.caption = caption; self.author = author; self.place = place
        }
    }

    public static func saves(now: Date = Date()) -> [Save] {
        func p(_ n: String, _ lat: Double, _ lon: Double) -> Place { Place(name: n, lat: lat, lon: lon) }
        let set: [Ex] = [
            Ex("pasta", "cuisine", .tiktok, tr("Pâtes crémeuses au citron en 15 min", "Creamy lemon pasta in 15 min"), tr("Le plat du soir quand on n'a rien prévu #recette #pates", "The weeknight dinner when you've planned nothing #recipe #pasta"), tr("@cuisinefacile", "@easycooking"), p("Rome", 41.9028, 12.4964)),
            Ex("lisbon", "escapades", .instagram, tr("Lisbonne en 3 jours : mon itinéraire", "Lisbon in 3 days: my itinerary"), tr("Miradouros, pastéis et tram 28 #voyage", "Miradouros, pastéis and tram 28 #travel"), tr("@petitsvoyages", "@littletrips"), p(tr("Lisbonne", "Lisbon"), 38.7223, -9.1393)),
            Ex("table", "tables", .tiktok, tr("Le bistrot qu'on garde pour nous", "The bistro we keep to ourselves"), tr("Réservez, c'est petit #restaurant", "Book ahead, it's tiny #restaurant"), tr("@parisgourmand", "@parisfoodie"), p(tr("Paris 11e", "Paris 11th"), 48.8589, 2.3796)),
            Ex("run", "mouvement", .youtube, tr("Ton premier 5 km en 4 semaines", "Your first 5K in 4 weeks"), tr("Trois sorties par semaine, pas plus #running", "Three runs a week, no more #running"), tr("@courirlibre", "@runfree"), p("Bordeaux", 44.8378, -0.5792)),
            Ex("coffee", "inspirations", .tiktok, tr("Latte art maison en 2 minutes", "Homemade latte art in 2 minutes"), tr("Sans machine pro #diy #cafe", "No fancy machine #diy #coffee"), tr("@cafedumatin", "@morningcoffee"), p("Lyon", 45.7640, 4.8357)),
            Ex("style", "style", .instagram, tr("Une garde-robe en 12 pièces", "A 12-piece wardrobe"), tr("Le minimalisme sans s'ennuyer #mode", "Minimalism without the boring #fashion"), tr("@dressingminimal", "@minimalcloset"), p("Marseille", 43.2965, 5.3698)),
            Ex("roadtrip", "escapades", .youtube, tr("Road trip sur la côte basque", "Road trip along the Basque coast"), tr("Cinq étapes entre Biarritz et Saint-Jean-de-Luz #roadtrip", "Five stops between Biarritz and Saint-Jean-de-Luz #roadtrip"), tr("@petitsvoyages", "@littletrips"), p("Biarritz", 43.4832, -1.5586)),
        ]
        return set.enumerated().map { i, e in
            Save(url: prefix + e.photo, platform: e.platform, title: e.title, caption: e.caption, author: e.author,
                 thumbnail: "photo:" + e.photo, category: e.slug, place: e.place,
                 createdAt: now.addingTimeInterval(Double(-(i + 1) * 3_600)), isExample: true)
        }
    }
}
