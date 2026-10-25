package app.nutkin.core

/**
 * Genre d'un lieu, déduit des balises OpenStreetMap (Nominatim) ou, à défaut, des mots de la légende.
 * [label] et [emoji] s'affichent tels quels (« 🍽️ Restaurant »). Le nom de l'enum est stocké en base : ne pas renommer.
 */
enum class PlaceCategory(val label: String, val emoji: String, val family: Family) {
    RESTAURANT("Restaurant", "🍽️", Family.FOOD),
    CAFE("Café", "☕", Family.FOOD),
    BAR("Bar", "🍸", Family.FOOD),
    BAKERY("Boulangerie-pâtisserie", "🥐", Family.FOOD),
    ICE_CREAM("Glacier", "🍦", Family.FOOD),
    FAST_FOOD("Fast-food", "🍔", Family.FOOD),
    NIGHTCLUB("Boîte de nuit", "🪩", Family.OUTING),
    HOTEL("Hôtel", "🏨", Family.TRAVEL),
    MUSEUM("Musée", "🏛️", Family.TRAVEL),
    MONUMENT("Monument", "🗼", Family.TRAVEL),
    WORSHIP("Lieu de culte", "⛪", Family.TRAVEL),
    VIEWPOINT("Point de vue", "🌄", Family.TRAVEL),
    ATTRACTION("À visiter", "🎡", Family.TRAVEL),
    BEACH("Plage", "🏖️", Family.TRAVEL),
    PARK("Parc", "🌳", Family.TRAVEL),
    NATURE("Nature et rando", "🥾", Family.TRAVEL),
    SHOP("Boutique", "🛍️", Family.SHOPPING),
    MARKET("Marché", "🧺", Family.FOOD),
    SUPERMARKET("Supermarché", "🛒", Family.SHOPPING),
    GYM("Salle de sport", "🏋️", Family.SPORT),
    SPA("Spa", "💆", Family.SPORT),
    CINEMA("Cinéma", "🎬", Family.OUTING),
    THEATRE("Théâtre", "🎭", Family.OUTING),
    STATION("Gare", "🚉", Family.TRAVEL),
    AIRPORT("Aéroport", "✈️", Family.TRAVEL),
    CITY("Ville", "🏙️", Family.TRAVEL),
    REGION("Région", "🗺️", Family.TRAVEL),
    COUNTRY("Pays", "🌍", Family.TRAVEL),
    OTHER("Lieu", "📍", Family.OTHER);

    enum class Family { FOOD, TRAVEL, OUTING, SHOPPING, SPORT, OTHER }

    val isArea: Boolean get() = this == CITY || this == REGION || this == COUNTRY

    companion object {
        /** Lecture tolérante d'un nom stocké (ancienne version, autre appareil). */
        fun fromName(name: String?): PlaceCategory = entries.firstOrNull { it.name == name } ?: OTHER

        /**
         * Catégorie d'après la classe et le type OSM de Nominatim (`category`/`type` en jsonv2, plus `addresstype`).
         * Ex. amenity/restaurant → RESTAURANT, tourism/museum → MUSEUM, place/city → CITY.
         */
        fun fromOsm(osmClass: String?, osmType: String?, addressType: String? = null): PlaceCategory {
            val c = osmClass.orEmpty().lowercase()
            val t = osmType.orEmpty().lowercase()
            return when (c) {
                "amenity" -> when (t) {
                    "restaurant", "food_court", "canteen" -> RESTAURANT
                    "cafe" -> CAFE
                    "bar", "pub", "biergarten", "wine_bar" -> BAR
                    "fast_food" -> FAST_FOOD
                    "ice_cream" -> ICE_CREAM
                    "nightclub" -> NIGHTCLUB
                    "cinema" -> CINEMA
                    "theatre", "arts_centre", "concert_hall" -> THEATRE
                    "place_of_worship", "monastery" -> WORSHIP
                    "marketplace" -> MARKET
                    "spa", "public_bath" -> SPA
                    else -> OTHER
                }
                "shop" -> when (t) {
                    "bakery", "pastry", "confectionery", "chocolate" -> BAKERY
                    "ice_cream" -> ICE_CREAM
                    "supermarket", "convenience", "greengrocer" -> SUPERMARKET
                    "beauty", "massage" -> SPA
                    else -> SHOP
                }
                "tourism" -> when (t) {
                    "hotel", "hostel", "guest_house", "motel", "apartment", "chalet", "camp_site", "alpine_hut" -> HOTEL
                    "museum", "gallery" -> MUSEUM
                    "viewpoint" -> VIEWPOINT
                    "artwork" -> MONUMENT
                    else -> ATTRACTION
                }
                "historic" -> if (t == "church" || t == "monastery") WORSHIP else MONUMENT
                "man_made" -> if (t in setOf("tower", "lighthouse", "bridge", "windmill", "obelisk")) MONUMENT else OTHER
                "building" -> when (t) {
                    "cathedral", "church", "chapel", "mosque", "temple", "synagogue", "shrine" -> WORSHIP
                    "hotel" -> HOTEL
                    "train_station" -> STATION
                    else -> OTHER
                }
                "leisure" -> when (t) {
                    "park", "garden", "dog_park" -> PARK
                    "nature_reserve" -> NATURE
                    "fitness_centre", "sports_centre", "sports_hall", "climbing" -> GYM
                    "beach_resort" -> BEACH
                    "sauna", "spa" -> SPA
                    "water_park", "theme_park", "amusement_arcade", "miniature_golf" -> ATTRACTION
                    "dance" -> NIGHTCLUB
                    else -> OTHER
                }
                "natural" -> if (t == "beach") BEACH else NATURE
                "waterway" -> if (t == "waterfall") NATURE else OTHER
                "route" -> if (t == "hiking" || t == "foot") NATURE else OTHER
                "railway" -> if (t in setOf("station", "halt", "tram_stop")) STATION else OTHER
                "public_transport" -> if (t == "station") STATION else OTHER
                "aeroway" -> if (t in setOf("aerodrome", "terminal", "airport")) AIRPORT else OTHER
                "place" -> when (t) {
                    "city", "town", "village", "hamlet", "suburb", "neighbourhood", "quarter", "borough", "municipality" -> CITY
                    "island", "islet", "archipelago" -> NATURE
                    "state", "region", "province", "county" -> REGION
                    "country" -> COUNTRY
                    "square" -> MONUMENT
                    else -> OTHER
                }
                "boundary" -> when (addressType?.lowercase() ?: t) {
                    "country" -> COUNTRY
                    "state", "region", "province", "county" -> REGION
                    "city", "town", "village", "municipality", "suburb" -> CITY
                    "national_park", "protected_area" -> NATURE
                    else -> if (t == "national_park" || t == "protected_area") NATURE else REGION
                }
                else -> OTHER
            }
        }

        private val hints: List<Pair<Regex, PlaceCategory>> = listOf(
            "(pizzeria|pizzerie|pizza|trattoria|osteria|ristorante|restaurant|restaurante|restau|resto|bistrot?|brasserie|taqueria|tapas|ramen|sushi|steakhouse|izakaya|cantine|diner|brunch|eat|eats|manger|comer|mangiare|food|foodie|tables?)" to RESTAURANT,
            "(cafe|cafes|caffe|coffee|coffeeshop|coffeeshops|cafeteria|salon de the|tea room)" to CAFE,
            "(bars?|pub|pubs|rooftops?|cocktails?|bar a vins|wine bar|enoteca|vineria|cerveceria|speakeasy)" to BAR,
            "(boulangerie|boulangeries|patisserie|patisseries|bakery|bakeries|panaderia|pasteleria|pasticceria|panificio|forno|padaria|pastelaria|croissant)" to BAKERY,
            "(gelateria|gelato|glacier|glaces|ice cream|heladeria|sorveteria)" to ICE_CREAM,
            "(burgers?|fast food|street food|kebab|smash)" to FAST_FOOD,
            "(hotels?|hostel|hostels|auberge|airbnb|riad|resort|gites?|chambres? d hotes|hospedaje|albergo|pousada)" to HOTEL,
            "(musees?|museums?|museos?|musei|museu|galerie|gallery)" to MUSEUM,
            "(plages?|beach|beaches|playas?|spiaggia|spiagge|praias?|calanques?|criques?)" to BEACH,
            "(parcs?|parks?|parques?|jardins?|gardens?|giardino)" to PARK,
            "(randos?|randonnees?|hiking|hikes?|trails?|sentiers?|cascades?|waterfalls?|lacs?|lakes?|montagnes?|mountains?|senderismo|trekking)" to NATURE,
            "(miradouros?|miradors?|belvederes?|viewpoints?|points? de vue)" to VIEWPOINT,
            "(boutiques?|shops?|shopping|concept store|vintage|friperies?|thrift)" to SHOP,
            "(marches?|markets?|mercados?|mercato|mercati)" to MARKET,
            "(salle de sport|gym|gyms|fitness|crossfit|escalade)" to GYM,
            "(spa|spas|hammam|massages?|thermes)" to SPA,
            "(cinemas?|cine)" to CINEMA,
            "(theatres?|theaters?|opera)" to THEATRE,
            "(eglises?|church|churches|cathedrale|cathedral|basilique|basilica|mosquee|temples?|chapelle)" to WORSHIP,
            "(chateaux?|castles?|castillo|castello|palais|palace|palazzo|tower|monuments?|ruines?|ruins)" to MONUMENT,
        ).map { (words, cat) -> Regex("\\b(?:$words)s?\\b") to cat }

        /**
         * Indice tiré des mots d'un texte déjà replié ([Gazetteer.normalize]) : « 5 pizzerias à Naples » → RESTAURANT.
         * Renvoie la catégorie dont un mot apparaît le plus tôt, null si rien.
         */
        fun hintFromText(folded: String): PlaceCategory? =
            hints.mapNotNull { (re, cat) -> re.find(folded)?.let { it.range.first to cat } }.minByOrNull { it.first }?.second

        /**
         * Playlist de départ à proposer d'après les genres des lieux retenus : « tables » si la majorité des lieux
         * précis sont des restos, cafés, bars ; « escapades » pour des villes, pays, plages, musées… ; null sinon.
         */
        fun playlistKey(categories: Collection<PlaceCategory>): String? {
            if (categories.isEmpty()) return null
            val food = categories.count { it.family == Family.FOOD }
            val travel = categories.count { it.family == Family.TRAVEL }
            return when {
                food > 0 && food >= travel -> "tables"
                travel > 0 -> "escapades"
                else -> null
            }
        }
    }
}
