package app.nutkin.core

/**
 * Emoji proposé d'après le nom d'une playlist (« Idées posters » → 🖼️, « Mangas à lire » → 📚), sans réseau.
 * Les mots sont comparés repliés (accents, casse) et par début de mot : « poster » trouve « posters ».
 * Le premier mot reconnu gagne, dans l'ordre du nom ; null si rien ne parle.
 */
object EmojiGuess {
    private val rules: List<Pair<List<String>, String>> = listOf(
        // manger, boire
        listOf("recette", "recipe", "cuisine", "cuisiner", "cook", "receta", "ricetta", "plat", "diner", "dinner") to "🍝",
        listOf("pate", "pasta", "carbonara") to "🍝",
        listOf("pizza", "pizzeria") to "🍕",
        listOf("burger") to "🍔",
        listOf("steak", "viande", "meat", "bbq", "barbecue", "grill") to "🥩",
        listOf("sushi", "japon", "japan", "ramen") to "🍣",
        listOf("taco", "mexic") to "🌮",
        listOf("dessert", "gateau", "cake", "patisserie", "sucre", "sweet", "cookie") to "🍰",
        listOf("boulangerie", "bakery", "pain", "bread", "viennoiserie") to "🥐",
        listOf("brunch", "petit dej", "breakfast") to "🥞",
        listOf("cafe", "coffee", "coffeeshop") to "☕",
        listOf("the", "tea", "matcha") to "🍵",
        listOf("vin", "wine", "cave", "apero", "aperitif") to "🍷",
        listOf("cocktail", "bar", "biere", "beer", "soiree", "party", "fete") to "🍸",
        listOf("resto", "restaurant", "table", "food", "manger", "eat", "adresse") to "🍽️",
        listOf("healthy", "salade", "salad", "vegan", "vege") to "🥗",
        listOf("courses", "grocery", "epicerie", "marche") to "🛒",
        // voyages, lieux
        listOf("voyage", "travel", "trip", "vacances", "holiday", "escapade", "viaje", "viaggio", "week end", "weekend", "roadtrip", "road trip") to "🧳",
        listOf("plage", "beach", "mer", "ile", "island", "playa", "spiaggia") to "🏖️",
        listOf("montagne", "mountain", "rando", "hike", "hiking", "trek", "ski") to "🏔️",
        listOf("camping", "van", "vanlife") to "🏕️",
        listOf("hotel", "airbnb", "logement") to "🏨",
        listOf("paris", "london", "londres", "rome", "new york", "tokyo", "lisbonne", "barcelone", "ville", "city") to "🏙️",
        listOf("musee", "museum", "expo", "exposition", "galerie") to "🖼️",
        listOf("parc", "park", "jardin", "garden", "nature") to "🌿",
        // maison, création
        listOf("poster", "affiche", "cadre", "tableau", "art", "peinture", "painting", "illustration", "print") to "🖼️",
        listOf("deco", "decoration", "maison", "home", "interieur", "interior", "appart", "salon", "chambre") to "🏠",
        listOf("plante", "plant") to "🪴",
        listOf("diy", "bricolage", "craft", "tuto", "tutorial") to "🛠️",
        listOf("dessin", "drawing", "design", "graphisme", "logo") to "🎨",
        listOf("photo", "photography", "appareil") to "📸",
        listOf("tricot", "couture", "knit", "sewing", "crochet") to "🧶",
        // mode, beauté
        listOf("mode", "fashion", "tenue", "outfit", "look", "style", "vetement", "fringue", "dressing") to "👗",
        listOf("sneaker", "basket", "chaussure", "shoe") to "👟",
        listOf("beaute", "beauty", "maquillage", "makeup", "skincare", "soin") to "💄",
        listOf("cheveux", "hair", "coiffure") to "💇",
        listOf("bijou", "jewelry", "montre", "watch") to "💍",
        // sport, santé
        listOf("sport", "muscu", "gym", "workout", "fitness", "training", "entrainement", "seance") to "💪",
        listOf("course", "running", "run", "marathon", "footing") to "🏃",
        listOf("yoga", "pilates", "meditation", "stretching") to "🧘",
        listOf("velo", "bike", "cycling") to "🚴",
        listOf("foot", "football", "soccer") to "⚽",
        listOf("basket", "nba") to "🏀",
        listOf("tennis", "padel") to "🎾",
        listOf("surf", "natation", "swim", "piscine") to "🏄",
        listOf("sante", "health", "bien etre", "wellness") to "🌿",
        // culture, loisirs
        listOf("film", "movie", "cinema", "serie", "series", "netflix", "watch", "regarder", "action") to "🎬",
        listOf("manga", "anime", "bd", "comic") to "📚",
        listOf("livre", "book", "lecture", "lire", "read", "roman") to "📚",
        listOf("musique", "music", "playlist", "chanson", "song", "concert", "festival") to "🎵",
        listOf("podcast") to "🎙️",
        listOf("jeu", "game", "gaming", "jeux video", "playstation", "nintendo") to "🎮",
        listOf("humour", "drole", "funny", "meme", "lol") to "😂",
        listOf("citation", "quote", "inspiration", "motivation") to "💡",
        listOf("idee", "idea", "astuce", "tips", "hack", "conseil") to "💡",
        listOf("apprendre", "learn", "cours", "etude", "study", "ecole", "school", "langue") to "🎓",
        listOf("science", "espace", "space", "astro") to "🔭",
        listOf("histoire", "history") to "🏛️",
        // vie
        listOf("cadeau", "gift", "noel", "christmas", "anniversaire", "birthday", "wishlist", "envie") to "🎁",
        listOf("shopping", "achat", "acheter", "buy", "produit", "product") to "🛍️",
        listOf("bebe", "baby", "enfant", "kid", "famille", "family", "parent") to "👶",
        listOf("chien", "dog", "chat", "cat", "animal", "animaux", "pet") to "🐶",
        listOf("mariage", "wedding") to "💍",
        listOf("amour", "love", "couple", "date") to "❤️",
        listOf("argent", "money", "finance", "invest", "budget", "crypto", "bourse") to "💰",
        listOf("travail", "work", "boulot", "business", "startup", "entrepreneur", "productivite", "productivity") to "💼",
        listOf("tech", "app", "code", "dev", "ia", "ai", "logiciel", "software") to "💻",
        listOf("voiture", "car", "auto", "moto") to "🚗",
        listOf("todo", "a faire", "projet", "project") to "✅",
        listOf("plus tard", "later", "a voir", "watchlist") to "🔖",
    )

    fun forName(name: String): String? {
        val folded = Gazetteer.normalize(name)
        if (folded.isBlank()) return null
        val words = folded.split(' ').filter { it.isNotEmpty() }
        // expressions de plusieurs mots d'abord (« a faire », « road trip »), puis mot par mot dans l'ordre du nom
        rules.forEach { (keys, emoji) -> if (keys.any { k -> k.contains(' ') && " $folded ".contains(" $k ") }) return emoji }
        for (w in words) {
            if (w.length < 2) continue
            rules.forEach { (keys, emoji) ->
                // pluriels courts compris (« vins », « jeux »)
                val single = w.removeSuffix("s").removeSuffix("x")
                if (keys.any { k -> !k.contains(' ') && (w == k || single == k || (k.length >= 4 && w.startsWith(k)) || (w.length >= 5 && k.startsWith(w))) }) return emoji
            }
        }
        return null
    }
}
