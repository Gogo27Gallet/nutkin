import Foundation

// Généré depuis DemoData.kt et DemoPhotos.kt (Android) : les mêmes 412 trouvailles de démonstration.

private struct City {
    let fr: String, en: String, lat: Double, lon: Double
    var name: String { tr(fr, en) }
    var place: Place { Place(name: name, lat: lat, lon: lon) }
}

private func c(_ fr: String, _ en: String, _ countryFr: String, _ countryEn: String, _ lat: Double, _ lon: Double) -> City {
    City(fr: fr, en: en, lat: lat, lon: lon)
}

private struct Dish {
    let fr: String, en: String, city: String
    init(_ fr: String, _ en: String, _ city: String) { self.fr = fr; self.en = en; self.city = city }
}

/// Mélange reproductible (même bibliothèque à chaque fois).
private struct Seeded: RandomNumberGenerator {
    var state: UInt64
    mutating func next() -> UInt64 {
        state &+= 0x9E3779B97F4A7C15
        var z = state
        z = (z ^ (z >> 30)) &* 0xBF58476D1CE4E5B9
        z = (z ^ (z >> 27)) &* 0x94D049BB133111EB
        return z ^ (z >> 31)
    }
}

public enum DemoData {
    public static let total = 412

    /// Numéros des photos embarquées (nk_demo_<n>).
    public static let photos: [Int] = [49, 43, 57, 61, 74, 84, 88, 122, 142, 134, 29, 15, 10, 28, 37, 46, 62, 77, 116, 78, 118, 108, 100, 12, 13, 124, 128, 45, 79, 102, 75, 23, 107, 98, 112, 113, 30, 42, 56, 63, 129, 117, 76, 144, 103, 17, 70, 22, 31, 69, 71, 127, 20, 24, 36, 60, 90, 104, 91, 39, 82, 106, 35, 145, 137, 119, 21, 26, 64, 65, 55, 111, 141]
    /// Rangs dans `photos`, par playlist.
    public static let pools: [String: [Int]] = [
        "escapades": [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28],
        "cuisine": [29, 30, 31, 32, 33, 34, 35, 36],
        "tables": [37, 38, 39, 40, 41, 42, 43],
        "mouvement": [44, 45, 46, 47, 48, 49, 50, 51],
        "inspirations": [52, 53, 54, 55, 56, 57, 58, 59, 60, 61, 62, 63, 64, 65],
        "style": [66, 67, 68, 69, 70, 71, 72],
    ]

    private static let cities: [City] = [
        c("Tokyo", "Tokyo", "Japon", "Japan", 35.6762, 139.6503), c("Kyoto", "Kyoto", "Japon", "Japan", 35.0116, 135.7681),
        c("Séoul", "Seoul", "Corée du Sud", "South Korea", 37.5665, 126.9780), c("Bangkok", "Bangkok", "Thaïlande", "Thailand", 13.7563, 100.5018),
        c("Hanoï", "Hanoi", "Vietnam", "Vietnam", 21.0285, 105.8542), c("Bali", "Bali", "Indonésie", "Indonesia", -8.5069, 115.2625),
        c("Singapour", "Singapore", "Singapour", "Singapore", 1.3521, 103.8198), c("Hong Kong", "Hong Kong", "Chine", "China", 22.3193, 114.1694),
        c("Mumbai", "Mumbai", "Inde", "India", 19.0760, 72.8777), c("Dubaï", "Dubai", "Émirats arabes unis", "UAE", 25.2048, 55.2708),
        c("Istanbul", "Istanbul", "Turquie", "Türkiye", 41.0082, 28.9784), c("Athènes", "Athens", "Grèce", "Greece", 37.9838, 23.7275),
        c("Santorin", "Santorini", "Grèce", "Greece", 36.3932, 25.4615), c("Rome", "Rome", "Italie", "Italy", 41.9028, 12.4964),
        c("Naples", "Naples", "Italie", "Italy", 40.8518, 14.2681), c("Florence", "Florence", "Italie", "Italy", 43.7696, 11.2558),
        c("Venise", "Venice", "Italie", "Italy", 45.4408, 12.3155), c("Milan", "Milan", "Italie", "Italy", 45.4642, 9.1900),
        c("Barcelone", "Barcelona", "Espagne", "Spain", 41.3874, 2.1686), c("Madrid", "Madrid", "Espagne", "Spain", 40.4168, -3.7038),
        c("Séville", "Seville", "Espagne", "Spain", 37.3891, -5.9845), c("Lisbonne", "Lisbon", "Portugal", "Portugal", 38.7223, -9.1393),
        c("Porto", "Porto", "Portugal", "Portugal", 41.1579, -8.6291), c("Paris", "Paris", "France", "France", 48.8566, 2.3522),
        c("Lyon", "Lyon", "France", "France", 45.7640, 4.8357), c("Marseille", "Marseille", "France", "France", 43.2965, 5.3698),
        c("Bordeaux", "Bordeaux", "France", "France", 44.8378, -0.5792), c("Biarritz", "Biarritz", "France", "France", 43.4832, -1.5586),
        c("Chamonix", "Chamonix", "France", "France", 45.9237, 6.8694), c("Nice", "Nice", "France", "France", 43.7102, 7.2620),
        c("Londres", "London", "Royaume-Uni", "United Kingdom", 51.5074, -0.1278), c("Édimbourg", "Edinburgh", "Royaume-Uni", "United Kingdom", 55.9533, -3.1883),
        c("Dublin", "Dublin", "Irlande", "Ireland", 53.3498, -6.2603), c("Amsterdam", "Amsterdam", "Pays-Bas", "Netherlands", 52.3676, 4.9041),
        c("Bruxelles", "Brussels", "Belgique", "Belgium", 50.8503, 4.3517), c("Berlin", "Berlin", "Allemagne", "Germany", 52.5200, 13.4050),
        c("Munich", "Munich", "Allemagne", "Germany", 48.1351, 11.5820), c("Vienne", "Vienna", "Autriche", "Austria", 48.2082, 16.3738),
        c("Prague", "Prague", "Tchéquie", "Czechia", 50.0755, 14.4378), c("Budapest", "Budapest", "Hongrie", "Hungary", 47.4979, 19.0402),
        c("Copenhague", "Copenhagen", "Danemark", "Denmark", 55.6761, 12.5683), c("Stockholm", "Stockholm", "Suède", "Sweden", 59.3293, 18.0686),
        c("Reykjavik", "Reykjavik", "Islande", "Iceland", 64.1466, -21.9426), c("Oslo", "Oslo", "Norvège", "Norway", 59.9139, 10.7522),
        c("Marrakech", "Marrakech", "Maroc", "Morocco", 31.6295, -7.9811), c("Le Caire", "Cairo", "Égypte", "Egypt", 30.0444, 31.2357),
        c("Le Cap", "Cape Town", "Afrique du Sud", "South Africa", -33.9249, 18.4241), c("Zanzibar", "Zanzibar", "Tanzanie", "Tanzania", -6.1659, 39.2026),
        c("New York", "New York", "États-Unis", "United States", 40.7128, -74.0060), c("Los Angeles", "Los Angeles", "États-Unis", "United States", 34.0522, -118.2437),
        c("San Francisco", "San Francisco", "États-Unis", "United States", 37.7749, -122.4194), c("Big Sur", "Big Sur", "États-Unis", "United States", 36.2704, -121.8081),
        c("Miami", "Miami", "États-Unis", "United States", 25.7617, -80.1918), c("Chicago", "Chicago", "États-Unis", "United States", 41.8781, -87.6298),
        c("Montréal", "Montreal", "Canada", "Canada", 45.5017, -73.5673), c("Vancouver", "Vancouver", "Canada", "Canada", 49.2827, -123.1207),
        c("Mexico", "Mexico City", "Mexique", "Mexico", 19.4326, -99.1332), c("Tulum", "Tulum", "Mexique", "Mexico", 20.2114, -87.4654),
        c("La Havane", "Havana", "Cuba", "Cuba", 23.1136, -82.3666), c("Cartagena", "Cartagena", "Colombie", "Colombia", 10.3910, -75.4794),
        c("Lima", "Lima", "Pérou", "Peru", -12.0464, -77.0428), c("Rio", "Rio de Janeiro", "Brésil", "Brazil", -22.9068, -43.1729),
        c("Buenos Aires", "Buenos Aires", "Argentine", "Argentina", -34.6037, -58.3816), c("El Calafate", "El Calafate", "Argentine", "Argentina", -50.3375, -72.2647),
        c("Sydney", "Sydney", "Australie", "Australia", -33.8688, 151.2093), c("Melbourne", "Melbourne", "Australie", "Australia", -37.8136, 144.9631),
        c("Auckland", "Auckland", "Nouvelle-Zélande", "New Zealand", -36.8485, 174.7633), c("Queenstown", "Queenstown", "Nouvelle-Zélande", "New Zealand", -45.0312, 168.6626)
    ]
    private static let handles: [String] = [
        "nonnaroma", "streetkitchen", "petitsvoyages", "wanderlena", "cityguide.hugo", "foodietour", "fitwithmaya", "homebyclara", "minimalcloset", "tastyjules",
        "roamwithsam", "chefmarco", "bonnesadresses", "weekendtrips", "dailyworkout", "decoetmoi", "stylebynina", "lesmeilleurscafes", "trailrunner", "voyagevoyage",
        "cuisinefacile", "brunchclub", "nomadlife", "thecoffeemap", "yogaavecli", "ideesmaison", "lookdujour", "globetrotteuse", "pizzaboy", "citybreaks"
    ]
    private static let dishes: [Dish] = [
        Dish("Carbonara", "Carbonara", "Rome"), Dish("Pad thaï", "Pad thai", "Bangkok"), Dish("Tacos al pastor", "Tacos al pastor", "Mexico"),
        Dish("Gnocchis", "Gnocchi", "Naples"), Dish("Ramen", "Ramen", "Tokyo"), Dish("Paëlla", "Paella", "Madrid"), Dish("Moussaka", "Moussaka", "Athènes"),
        Dish("Phở", "Phở", "Hanoï"), Dish("Couscous", "Couscous", "Marrakech"), Dish("Risotto", "Risotto", "Milan"), Dish("Bibimbap", "Bibimbap", "Séoul"),
        Dish("Poulet rôti", "Roast chicken", "Lyon"), Dish("Tarte tatin", "Tarte tatin", "Paris"), Dish("Feijoada", "Feijoada", "Rio"), Dish("Ceviche", "Ceviche", "Lima"),
        Dish("Pastel de nata", "Pastel de nata", "Lisbonne"), Dish("Goulash", "Goulash", "Budapest"), Dish("Fish and chips", "Fish and chips", "Londres"),
        Dish("Empanadas", "Empanadas", "Buenos Aires"), Dish("Tajine", "Tagine", "Marrakech"), Dish("Pizza napolitaine", "Neapolitan pizza", "Naples"),
        Dish("Sushis maison", "Homemade sushi", "Tokyo"), Dish("Tiramisu", "Tiramisu", "Venise"), Dish("Bouillabaisse", "Bouillabaisse", "Marseille"),
        Dish("Smørrebrød", "Smørrebrød", "Copenhague"), Dish("Poke bowl", "Poke bowl", "Los Angeles"), Dish("Pancakes", "Pancakes", "New York"),
        Dish("Shakshuka", "Shakshuka", "Le Caire"), Dish("Curry vert", "Green curry", "Bangkok"), Dish("Tortilla", "Tortilla", "Séville"),
        Dish("Raclette", "Raclette", "Chamonix"), Dish("Mochi", "Mochi", "Kyoto"), Dish("Dumplings", "Dumplings", "Hong Kong"), Dish("Falafels", "Falafel", "Istanbul"),
        Dish("Pavlova", "Pavlova", "Auckland"), Dish("Poutine", "Poutine", "Montréal"), Dish("Churros", "Churros", "Madrid"), Dish("Cheesecake", "Cheesecake", "New York"),
        Dish("Dal et naans", "Dal and naan", "Mumbai"), Dish("Gaufres", "Waffles", "Bruxelles")
    ]
    private static var cookT: [(Dish) -> String] { [
        { d in tr("\(d.fr) en 15 minutes", "\(d.en) in 15 minutes") }, { d in tr("La vraie recette : \(d.fr)", "The real recipe: \(d.en)") },
        { d in tr("\(d.fr) facile, même pour débutants", "Easy \(d.en), even for beginners") }, { d in tr("\(d.fr) : le secret que personne ne dit", "\(d.en): the secret nobody tells you") }
    ] }
    private static var tripT: [(City) -> String] { [
        { tr("\($0.fr) en 3 jours", "\($0.en) in 3 days") }, { tr("Que faire à \($0.fr) ?", "What to do in \($0.en)?") },
        { tr("\($0.fr) : mon itinéraire", "\($0.en): my itinerary") }, { tr("Les spots cachés de \($0.fr)", "Hidden spots in \($0.en)") },
        { tr("Un week-end à \($0.fr)", "A weekend in \($0.en)") }, { tr("\($0.fr) sans se ruiner", "\($0.en) on a budget") }
    ] }
    private static var foods: [String] { [
        tr("Le meilleur ramen", "The best ramen"), tr("Un brunch incroyable", "An amazing brunch"), tr("Les meilleures tapas", "The best tapas"), tr("La pizza dont tout le monde parle", "The pizza everyone talks about"),
        tr("Un bar à vins caché", "A hidden wine bar"), tr("Le café de spécialité", "The specialty café"), tr("La pâtisserie à tester", "The pastry shop to try"), tr("Un rooftop au coucher du soleil", "A rooftop at sunset"),
        tr("Le burger de l'année", "Burger of the year"), tr("Le meilleur sushi", "The best sushi"), tr("Un dîner en terrasse", "Dinner on a terrace"), tr("Le street food du quartier", "The neighbourhood street food"),
        tr("Un petit resto de quartier", "A little neighbourhood spot"), tr("Le meilleur croissant", "The best croissant")
    ] }
    private static var sportT: [(String, String?)] { [
        (tr("Séance jambes en 20 minutes", "20-minute leg workout"), nil), (tr("Yoga du matin pour se réveiller", "Morning yoga to wake up"), nil),
        (tr("Abdos sans matériel", "No-equipment abs"), nil), (tr("Mobilité : 10 minutes par jour", "Mobility: 10 minutes a day"), nil),
        (tr("Natation : bien débuter", "Swimming: getting started"), nil), (tr("Étirements après la course", "Post-run stretches"), nil),
        (tr("Courir à", "Running in"), "run"), (tr("Le plus beau parcours de", "The most beautiful route in"), "run"),
        (tr("Un trail inoubliable près de", "An unforgettable trail near"), "run"), (tr("Louer un vélo à", "Renting a bike in"), "run")
    ] }
    private static var ideasT: [(String, Bool)] { [
        (tr("Déco salon scandinave", "Scandinavian living room decor"), false), (tr("DIY : une étagère en bois", "DIY: a wooden shelf"), false),
        (tr("Un bureau minimaliste", "A minimalist desk"), false), (tr("Plantes d'intérieur faciles", "Easy houseplants"), false),
        (tr("Rénover une vieille commode", "Restoring an old dresser"), false), (tr("Idées de cadeaux faits maison", "Homemade gift ideas"), false),
        (tr("Une chambre cosy pour pas cher", "A cosy bedroom on a budget"), false), (tr("Ranger sa cuisine", "Organising your kitchen"), false),
        (tr("Les meilleures brocantes de", "The best flea markets in"), true), (tr("Photographier", "Photographing"), true),
        (tr("Les plus beaux marchés de", "The most beautiful markets in"), true), (tr("Une expo à ne pas rater à", "An exhibition not to miss in"), true)
    ] }
    private static var styleT: [(String, Bool)] { [
        (tr("Une garde-robe capsule en 12 pièces", "A 12-piece capsule wardrobe"), false), (tr("Routine soin du visage", "Skincare routine"), false),
        (tr("Tenues d'été faciles", "Easy summer outfits"), false), (tr("Comment porter le blazer", "How to wear a blazer"), false),
        (tr("Les looks de", "The looks of"), true), (tr("Où shopper à", "Where to shop in"), true), (tr("Une coiffure en 5 minutes", "A 5-minute hairstyle"), false),
        (tr("Vintage : les adresses à", "Vintage: the addresses in"), true)
    ] }
    private static var quals: [String] { [
        tr("version débutant", "beginner version"), tr("mes 5 conseils", "my 5 tips"), tr("ça change tout", "it changes everything"),
        tr("le guide complet", "the complete guide"), tr("sans se compliquer", "no fuss"), tr("pour cette saison", "for this season"),
        tr("testé pour toi", "tested for you"), tr("la version rapide", "the quick version"), tr("ce que j'aurais aimé savoir", "what I wish I knew"),
        tr("à refaire chaque semaine", "to repeat every week"), tr("version avancée", "advanced version"), tr("en 2 minutes", "in 2 minutes")
    ] }

    private static func again(_ title: String, _ round: Int) -> String {
        round == 0 ? title : "\(title) : \(quals[(round - 1) % quals.count])"
    }

    public static func saves(now: Date = Date()) -> [Save] {
        let platforms: [Platform] = [.tiktok, .tiktok, .tiktok, .instagram, .instagram, .youtube, .pinterest]
        let shares: [(String, Double)] = [("cuisine", 0.27), ("escapades", 0.25), ("tables", 0.19), ("mouvement", 0.10), ("inspirations", 0.11), ("style", 0.08)]
        var counts = shares.map { Int($0.1 * Double(total)) }
        counts[0] += total - counts.reduce(0, +)
        var rng = Seeded(state: 2027)
        let shuffled = cities.shuffled(using: &rng)
        var out: [(slug: String, platform: Platform, title: String, author: String, place: Place?, photo: Int)] = []
        var g = 0
        for (ci, count) in counts.enumerated() {
            let slug = shares[ci].0
            let pool = pools[slug]!
            for n in 0..<count {
                g += 1
                let platform = platforms[(g + g / 5 + g / 11) % platforms.count]
                let who = "@" + handles[(g * 11 + 5) % handles.count]
                let photo = photos[pool[n % pool.count]]
                let title: String
                var place: Place?
                switch slug {
                case "cuisine":
                    let d = dishes[n % dishes.count]
                    title = cookT[(n / dishes.count + n) % cookT.count](d)
                    place = cities.first { $0.fr == d.city }?.place
                case "escapades":
                    let city = shuffled[n % shuffled.count]
                    title = tripT[(n / shuffled.count * 2 + n) % tripT.count](city)
                    place = city.place
                case "tables":
                    let city = shuffled[(n * 3 + 1 + n / 70) % shuffled.count]
                    title = tr("\(foods[n % foods.count]) à \(city.fr)", "\(foods[n % foods.count]) in \(city.en)")
                    place = city.place
                case "mouvement":
                    let (t, kind) = sportT[n % sportT.count]
                    let city = shuffled[(n * 5 + 2) % shuffled.count]
                    if kind == nil { title = again(t, n / sportT.count) } else { title = "\(t) \(city.name)"; place = city.place }
                case "inspirations":
                    let (t, withCity) = ideasT[n % ideasT.count]
                    let city = shuffled[(n * 7 + 4) % shuffled.count]
                    if !withCity { title = again(t, n / ideasT.count) } else { title = "\(t) \(city.name)"; place = city.place }
                default:
                    let (t, withCity) = styleT[n % styleT.count]
                    let city = shuffled[(n * 9 + 6) % shuffled.count]
                    if !withCity { title = again(t, n / styleT.count) } else { title = "\(t) \(city.name)"; place = city.place }
                }
                out.append((slug, platform, title, who, place, photo))
            }
        }
        var mix = Seeded(state: 7)
        return out.shuffled(using: &mix).enumerated().map { i, d in
            Save(url: "\(Demo.prefix)demo-\(i + 1)", platform: d.platform, title: d.title, author: d.author,
                 thumbnail: "demo:\(d.photo)", category: d.slug, place: d.place,
                 createdAt: now.addingTimeInterval(Double(-(i + 1) * 2_100)), isExample: true)
        }
    }
}
