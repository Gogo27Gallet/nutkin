package app.nutkin.ui

import app.nutkin.core.Place
import app.nutkin.core.Platform
import app.nutkin.core.tr
import kotlin.random.Random

/**
 * La bibliothèque de démonstration : exactement [TOTAL] trouvailles, réparties dans les six playlists comme l'animation
 * de la démo les range (les compteurs de la démo et le contenu de la bibliothèque sont les mêmes chiffres).
 * Titres, lieux, plateformes et photos variés ; tout est généré de façon déterministe (même résultat à chaque fois).
 */
object DemoData {
    const val TOTAL = 412

    class Cat(val slug: String, val share: Float)

    /** Dans l'ordre des tuiles de la démo. */
    val cats = listOf(Cat("cuisine", 0.27f), Cat("escapades", 0.25f), Cat("tables", 0.19f), Cat("mouvement", 0.10f), Cat("inspirations", 0.11f), Cat("style", 0.08f))

    /** Nombre de trouvailles par playlist (le reste des arrondis va à la première). */
    val counts: List<Int> by lazy {
        val c = cats.map { (it.share * TOTAL).toInt() }.toMutableList()
        c[0] += TOTAL - c.sum()
        c
    }

    class Item(val slug: String, val platform: Platform, val title: String, val author: String, val place: Place?, val photo: Int)

    private class City(val fr: String, val en: String, val countryFr: String, val countryEn: String, val lat: Double, val lon: Double) {
        val place get() = Place(tr(fr, en), tr(countryFr, countryEn), lat, lon)
        val name get() = tr(fr, en)
    }

    private fun c(fr: String, en: String, cfr: String, cen: String, lat: Double, lon: Double) = City(fr, en, cfr, cen, lat, lon)

    private val cities = listOf(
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
        c("Auckland", "Auckland", "Nouvelle-Zélande", "New Zealand", -36.8485, 174.7633), c("Queenstown", "Queenstown", "Nouvelle-Zélande", "New Zealand", -45.0312, 168.6626),
    )

    private val handles = listOf(
        "nonnaroma", "streetkitchen", "petitsvoyages", "wanderlena", "cityguide.hugo", "foodietour", "fitwithmaya", "homebyclara", "minimalcloset", "tastyjules",
        "roamwithsam", "chefmarco", "bonnesadresses", "weekendtrips", "dailyworkout", "decoetmoi", "stylebynina", "lesmeilleurscafes", "trailrunner", "voyagevoyage",
        "cuisinefacile", "brunchclub", "nomadlife", "thecoffeemap", "yogaavecli", "ideesmaison", "lookdujour", "globetrotteuse", "pizzaboy", "citybreaks",
    )

    private val platforms = listOf(Platform.TikTok, Platform.TikTok, Platform.TikTok, Platform.Instagram, Platform.Instagram, Platform.YouTube, Platform.Pinterest)

    private class Dish(val fr: String, val en: String, val city: String)

    private val dishes = listOf(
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
        Dish("Dal et naans", "Dal and naan", "Mumbai"), Dish("Gaufres", "Waffles", "Bruxelles"),
    )

    private fun cityNamed(fr: String) = cities.first { it.fr == fr }

    private val cookT get() = listOf(
        { d: Dish -> tr("${d.fr} en 15 minutes", "${d.en} in 15 minutes") }, { d: Dish -> tr("La vraie recette : ${d.fr}", "The real recipe: ${d.en}") },
        { d: Dish -> tr("${d.fr} facile, même pour débutants", "Easy ${d.en}, even for beginners") }, { d: Dish -> tr("${d.fr} : le secret que personne ne dit", "${d.en}: the secret nobody tells you") },
    )

    private val tripT get() = listOf<(City) -> String>(
        { tr("${it.fr} en 3 jours", "${it.en} in 3 days") }, { tr("Que faire à ${it.fr} ?", "What to do in ${it.en}?") },
        { tr("${it.fr} : mon itinéraire", "${it.en}: my itinerary") }, { tr("Les spots cachés de ${it.fr}", "Hidden spots in ${it.en}") },
        { tr("Un week-end à ${it.fr}", "A weekend in ${it.en}") }, { tr("${it.fr} sans se ruiner", "${it.en} on a budget") },
    )

    private val foods get() = listOf(
        tr("Le meilleur ramen", "The best ramen"), tr("Un brunch incroyable", "An amazing brunch"), tr("Les meilleures tapas", "The best tapas"), tr("La pizza dont tout le monde parle", "The pizza everyone talks about"),
        tr("Un bar à vins caché", "A hidden wine bar"), tr("Le café de spécialité", "The specialty café"), tr("La pâtisserie à tester", "The pastry shop to try"), tr("Un rooftop au coucher du soleil", "A rooftop at sunset"),
        tr("Le burger de l'année", "Burger of the year"), tr("Le meilleur sushi", "The best sushi"), tr("Un dîner en terrasse", "Dinner on a terrace"), tr("Le street food du quartier", "The neighbourhood street food"),
        tr("Un petit resto de quartier", "A little neighbourhood spot"), tr("Le meilleur croissant", "The best croissant"),
    )

    private val sportT get() = listOf(
        tr("Séance jambes en 20 minutes", "20-minute leg workout") to null, tr("Yoga du matin pour se réveiller", "Morning yoga to wake up") to null,
        tr("Abdos sans matériel", "No-equipment abs") to null, tr("Mobilité : 10 minutes par jour", "Mobility: 10 minutes a day") to null,
        tr("Natation : bien débuter", "Swimming: getting started") to null, tr("Étirements après la course", "Post-run stretches") to null,
        tr("Courir à", "Running in") to "run", tr("Le plus beau parcours de", "The most beautiful route in") to "run",
        tr("Un trail inoubliable près de", "An unforgettable trail near") to "run", tr("Louer un vélo à", "Renting a bike in") to "run",
    )

    private val ideasT get() = listOf(
        tr("Déco salon scandinave", "Scandinavian living room decor") to false, tr("DIY : une étagère en bois", "DIY: a wooden shelf") to false,
        tr("Un bureau minimaliste", "A minimalist desk") to false, tr("Plantes d'intérieur faciles", "Easy houseplants") to false,
        tr("Rénover une vieille commode", "Restoring an old dresser") to false, tr("Idées de cadeaux faits maison", "Homemade gift ideas") to false,
        tr("Une chambre cosy pour pas cher", "A cosy bedroom on a budget") to false, tr("Ranger sa cuisine", "Organising your kitchen") to false,
        tr("Les meilleures brocantes de", "The best flea markets in") to true, tr("Photographier", "Photographing") to true,
        tr("Les plus beaux marchés de", "The most beautiful markets in") to true, tr("Une expo à ne pas rater à", "An exhibition not to miss in") to true,
    )

    private val styleT get() = listOf(
        tr("Une garde-robe capsule en 12 pièces", "A 12-piece capsule wardrobe") to false, tr("Routine soin du visage", "Skincare routine") to false,
        tr("Tenues d'été faciles", "Easy summer outfits") to false, tr("Comment porter le blazer", "How to wear a blazer") to false,
        tr("Les looks de", "The looks of") to true, tr("Où shopper à", "Where to shop in") to true, tr("Une coiffure en 5 minutes", "A 5-minute hairstyle") to false,
        tr("Vintage : les adresses à", "Vintage: the addresses in") to true,
    )

    /** Variantes ajoutées quand un même titre revient : chaque trouvaille de la démo a son propre titre. */
    private val quals get() = listOf(
        tr("version débutant", "beginner version"), tr("mes 5 conseils", "my 5 tips"), tr("ça change tout", "it changes everything"),
        tr("le guide complet", "the complete guide"), tr("sans se compliquer", "no fuss"), tr("pour cette saison", "for this season"),
        tr("testé pour toi", "tested for you"), tr("la version rapide", "the quick version"), tr("ce que j'aurais aimé savoir", "what I wish I knew"),
        tr("à refaire chaque semaine", "to repeat every week"), tr("version avancée", "advanced version"), tr("en 2 minutes", "in 2 minutes"),
    )
    private fun again(title: String, round: Int) = if (round == 0) title else "$title : ${quals[(round - 1) % quals.size]}"

    /** Les [TOTAL] trouvailles de démonstration, playlist par playlist, de la plus ancienne à la plus récente à l'envers (la dernière est la plus récente). */
    val items: List<Item> by lazy {
        val rnd = Random(2027)
        val out = ArrayList<Item>(TOTAL)
        fun photoOf(pool: List<Int>, n: Int) = pool[n % pool.size]
        fun plat(n: Int) = platforms[(n + n / 5 + n / 11) % platforms.size]
        fun who(n: Int) = "@" + handles[(n * 11 + 5) % handles.size]
        val shuffledCities = cities.shuffled(rnd)
        var g = 0
        counts.forEachIndexed { ci, count ->
            val slug = cats[ci].slug
            for (n in 0 until count) {
                g++
                val item = when (slug) {
                    "cuisine" -> {
                        val d = dishes[n % dishes.size]
                        val t = cookT[(n / dishes.size + n) % cookT.size](d)
                        Item(slug, plat(g), t, who(g), cityNamed(d.city).place, photoOf(DemoPhotos.cuisine, n))
                    }
                    "escapades" -> {
                        val city = shuffledCities[n % shuffledCities.size]
                        Item(slug, plat(g), tripT[(n / shuffledCities.size * 2 + n) % tripT.size](city), who(g), city.place, photoOf(DemoPhotos.escapades, n))
                    }
                    "tables" -> {
                        val city = shuffledCities[(n * 3 + 1 + n / 70) % shuffledCities.size]
                        Item(slug, plat(g), tr("${foods[n % foods.size]} à ${city.fr}", "${foods[n % foods.size]} in ${city.en}"), who(g), city.place, photoOf(DemoPhotos.tables, n))
                    }
                    "mouvement" -> {
                        val (title, kind) = sportT[n % sportT.size]
                        val city = shuffledCities[(n * 5 + 2) % shuffledCities.size]
                        if (kind == null) Item(slug, plat(g), again(title, n / sportT.size), who(g), null, photoOf(DemoPhotos.mouvement, n))
                        else Item(slug, plat(g), "$title ${city.name}", who(g), city.place, photoOf(DemoPhotos.mouvement, n))
                    }
                    "inspirations" -> {
                        val (title, withCity) = ideasT[n % ideasT.size]
                        val city = shuffledCities[(n * 7 + 4) % shuffledCities.size]
                        if (!withCity) Item(slug, plat(g), again(title, n / ideasT.size), who(g), null, photoOf(DemoPhotos.inspirations, n))
                        else Item(slug, plat(g), "$title ${city.name}", who(g), city.place, photoOf(DemoPhotos.inspirations, n))
                    }
                    else -> {
                        val (title, withCity) = styleT[n % styleT.size]
                        val city = shuffledCities[(n * 9 + 6) % shuffledCities.size]
                        if (!withCity) Item(slug, plat(g), again(title, n / styleT.size), who(g), null, photoOf(DemoPhotos.style, n))
                        else Item(slug, plat(g), "$title ${city.name}", who(g), city.place, photoOf(DemoPhotos.style, n))
                    }
                }
                out += item
            }
        }
        // mélange déterministe : la bibliothèque n'est pas rangée playlist par playlist
        out.shuffled(Random(7))
    }
}
