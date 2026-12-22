import Foundation

/// Bibliothèque d'exemple, toutes niches confondues (photos « demo:<n> » embarquées, les mêmes qu'Android).
public enum Demo {
    private static let photos: [String: [Int]] = [
        "cuisine": [102, 75, 23, 107, 98, 112, 113, 30], "escapades": [49, 43, 57, 61, 74, 84, 88, 122, 142, 134, 29, 15, 10, 28, 37, 46, 62, 77],
        "tables": [42, 56, 63, 129, 117, 76, 144], "mouvement": [103, 17, 70, 22, 31, 69, 71, 127],
        "inspirations": [20, 24, 36, 60, 90, 104, 82, 106], "style": [21, 26, 64, 65, 55, 111, 141], "cinema": [39, 137, 117, 91],
        "shopping": [21, 26, 36, 111], "culture": [24, 91, 145], "gaming": [96, 119], "musique": [39, 145],
    ]

    private static func items() -> [(String, String, String, Place?)] {
        func p(_ n: String, _ lat: Double, _ lon: Double) -> Place { Place(name: n, lat: lat, lon: lon) }
        return [
            ("cuisine", tr("Pâtes crémeuses au citron en 15 min", "Creamy lemon pasta in 15 min"), "@cuisinefacile", p("Rome", 41.9028, 12.4964)),
            ("cuisine", tr("Pad thaï de rue chez toi", "Street pad thai at home"), "@streetkitchen", p("Bangkok", 13.7563, 100.5018)),
            ("cuisine", tr("Tacos al pastor maison", "Homemade tacos al pastor"), "@tacoslocos", p("Mexico", 19.4326, -99.1332)),
            ("cuisine", tr("Cheesecake sans cuisson", "No-bake cheesecake"), "@brunchclub", nil),
            ("escapades", tr("Kyoto en 4 jours", "Kyoto in 4 days"), "@petitsvoyages", p("Kyoto", 35.0116, 135.7681)),
            ("escapades", tr("Road trip en Islande", "Iceland road trip"), "@nordictrips", p("Reykjavik", 64.1466, -21.9426)),
            ("escapades", tr("Lisbonne : les spots cachés", "Lisbon: hidden spots"), "@wanderlena", p("Lisbonne", 38.7223, -9.1393)),
            ("escapades", tr("Marrakech en 48 h", "Marrakech in 48 hours"), "@medina.diary", p("Marrakech", 31.6295, -7.9811)),
            ("escapades", tr("Le Cap vu d'en haut", "Cape Town from above"), "@capetownlife", p("Le Cap", -33.9249, 18.4241)),
            ("escapades", tr("Big Sur, la route de rêve", "Big Sur, the dream drive"), "@westcoast", p("Big Sur", 36.2704, -121.8081)),
            ("tables", tr("Le meilleur ramen de Tokyo", "The best ramen in Tokyo"), "@tokyofoodie", p("Tokyo", 35.6762, 139.6503)),
            ("tables", tr("Brunch à Brooklyn", "Brooklyn brunch"), "@nycbites", p("New York", 40.6782, -73.9442)),
            ("tables", tr("Un bar à vins caché à Porto", "A hidden wine bar in Porto"), "@portowine", p("Porto", 41.1579, -8.6291)),
            ("tables", tr("Tapas à Barcelone", "Tapas in Barcelona"), "@bcnfood", p("Barcelone", 41.3874, 2.1686)),
            ("mouvement", tr("Séance jambes en 20 minutes", "20-minute leg day"), "@fitwithmaya", nil),
            ("mouvement", tr("Courir à Central Park", "Running Central Park"), "@runnyc", p("Central Park", 40.7829, -73.9654)),
            ("mouvement", tr("Le trail de Chamonix", "The Chamonix trail"), "@trailrunner", p("Chamonix", 45.9237, 6.8694)),
            ("style", tr("Une garde-robe en 12 pièces", "A 12-piece wardrobe"), "@minimalcloset", p("Paris", 48.8566, 2.3522)),
            ("style", tr("Looks de Copenhague", "Copenhagen looks"), "@nordicstyle", p("Copenhague", 55.6761, 12.5683)),
            ("inspirations", tr("Un bureau minimaliste", "A minimalist desk"), "@homebyclara", nil),
            ("inspirations", tr("DIY : étagère en bois", "DIY wooden shelf"), "@ideesmaison", nil),
            ("cinema", tr("5 films à voir ce mois-ci", "5 movies to watch this month"), "@cineclub", nil),
            ("cinema", tr("La série dont tout le monde parle", "The show everyone talks about"), "@serieaddict", nil),
            ("shopping", tr("Les baskets qui partent en une heure", "The sneakers that sell out in an hour"), "@dropalert", nil),
            ("culture", tr("Le livre qui change les matins", "The book that changes mornings"), "@booktok", nil),
            ("gaming", tr("Les indés à ne pas rater", "Indie games not to miss"), "@pixelpete", nil),
            ("musique", tr("La playlist pour travailler", "The focus playlist"), "@lofihouse", nil),
        ]
    }

    public static func saves(now: Date = Date()) -> [Save] {
        var used: [String: Int] = [:]
        let platforms: [Platform] = [.tiktok, .instagram, .youtube, .tiktok, .pinterest]
        return items().enumerated().map { i, it in
            let pool = photos[it.0] ?? [42]
            let n = used[it.0, default: 0]
            used[it.0] = n + 1
            return Save(url: "https://nutkin.app/exemple/\(i)", platform: platforms[i % platforms.count], title: it.1, author: it.2,
                        thumbnail: "demo:\(pool[n % pool.count])", category: it.0, place: it.3,
                        createdAt: now.addingTimeInterval(Double(-(i + 1) * 9 * 3600)), isExample: true)
        }
    }
}
