package app.nutkin.core

/**
 * Moteur de [PlaceExtractor.extractAll] : règles simples et prudentes, sans IA ni réseau.
 *
 * 1. Le texte est découpé en segments : lignes, puis repères en ligne (« 1. A 2. B », 1️⃣, ①, 📍, « Adresse : »).
 * 2. Chaque segment marqué donne au plus un lieu : 📍/« Adresse : » (confiance forte) ; élément de liste (confiance
 *    selon le contexte : le texte parle-t-il de restos, de spots, d'une ville ? est-ce une recette ?).
 * 3. Villes, pays et destinations du dictionnaire (mots et hashtags) ; @comptes cités comme adresses.
 * 4. Fusion des doublons, ville de contexte la plus proche pour chaque lieu précis.
 */
internal object PlaceExtraction {

    private enum class SegType { PIN, LABEL, NUMBERED, BULLET, EMOJI_LINE, TEXT }

    private data class Segment(val text: String, val start: Int, val line: Int, val type: SegType, val lineStart: Boolean, val label: String = "")

    private data class Raw(
        val name: String,
        val start: Int,
        val end: Int,
        val line: Int,
        val source: PlaceSource,
        val confidence: Float,
        val kind: PlaceKind = PlaceKind.VENUE,
        val address: String = "",
        val lat: Double? = null,
        val lon: Double? = null,
        val category: PlaceCategory = PlaceCategory.OTHER,
        val context: Gazetteer.Hit? = null,
        val fromHandle: Boolean = false,
    )

    // ---------- expressions ----------

    private const val EMOJI = "[\\x{1F000}-\\x{1FAFF}\\x{2600}-\\x{27BF}\\x{2B00}-\\x{2BFF}\\x{2190}-\\x{21FF}\\x{2300}-\\x{23FF}\\x{3030}\\x{303D}\\x{3297}\\x{3299}\\uFE0F\\u200D\\u20E3]"
    private val emojiRun = Regex("(?:$EMOJI)+")
    private val leadingJunk = Regex("^(?:$EMOJI|[\\s\\-–—•*·▪◦●►▶➤→✔☑:.)\\]#])+")
    private val pinRe = Regex("(?:\\x{1F4CD}|\\x{1F4CC}|\\x{1F5FA}\\uFE0F?)")
    private val keycap = Regex("(?:[0-9]\\uFE0F?\\u20E3|\\x{1F51F})")
    private val circled = Regex("[\\u2460-\\u2473\\u24F5-\\u24FE\\u2776-\\u2793]")
    private val inlineNumber = Regex("(?<=^|\\s)#?(\\d{1,2})[.)]\\s+(?=\\S)")
    private val labelRe = Regex(
        "(?i)(?<![\\p{L}])(adresse|address|addr|lieu|localisation|location|where|où|direcci[oó]n|indirizzo|endere[cç]o|morada|ubicaci[oó]n|dove|donde|dónde|onde)\\s*[:：]\\s*",
    )
    private val numberedStart = Regex(
        "(?i)^\\s*(?:" +
            "(?:#|n°|nº|no\\.\\s?)?\\d{1,2}\\s*(?:[.)\\]/]|[-–—:]\\s)|#\\d{1,2}\\s+" +
            "|[0-9]\\uFE0F?\\u20E3|\\x{1F51F}" +
            "|[\\u2460-\\u2473\\u24F5-\\u24FE\\u2776-\\u2793]" +
            "|(?:spot|stop|top|day|jour|étape|etape|d[ií]a|giorno|adresse|address|place|lieu|n°)\\s*#?\\d{1,2}\\s*[:.)\\-–—]" +
            ")\\s*",
    )
    private val bulletStart = Regex("^\\s*[-–—•*·▪◦●►▶➤→✔☑✓]\\s*")
    private val emojiStart = Regex("^\\s*(?:$EMOJI)+\\s*")
    private val hashtagRe = Regex("#[\\p{L}\\p{N}_]+")
    private val longNote = Regex("\\(([^()]{2,160})\\)")
    private val mentionRe = Regex("(?<![\\w@.])@([A-Za-z0-9_.]{3,30})")
    private val parenRe = Regex("\\(([^()]{2,60})\\)")
    private val separators = Regex("\\s+[–—-]\\s+|\\s*[:：|/]\\s+|,\\s*|\\s+[•·]\\s+|\\s*…\\s*|\\s+\\+\\s+")
    private val connectors = Regex("(?i)\\s+(chez|at|@|à|in|en|em|bei|dans)\\s+")
    private val leadingVerb = Regex("(?i)^(?:visit(?:ez|er)?|go to|aller (?:à|au|aux)|see|voir|try|tester|goûter|gouter|explore[rz]?|découvr(?:ir|ez)|decouvr(?:ir|ez)|check out|book|réserve[rz]?|eat at|manger (?:à|au|chez)|drink at|stay at)\\s+(?:the\\s+|le\\s+|la\\s+|les\\s+)?")
    private val quantity = Regex(
        "(?i)(?:^|\\s)\\d+(?:[.,/]\\d+)?\\s?(?:g|gr|grammes?|grams?|kg|mg|ml|cl|dl|l|litres?|liters?|oz|lbs?|cups?|tasses?|c\\.|cs|cc|càs|càc|cas|cac|tbsp|tsp|cuill\\p{L}*|pinc\\p{L}*|pinch|sachets?|tranches?|slices?|gousses?|cloves?|min|mins|minutes?|h|heures?|hours?|°c?|€|\\$|£|km|m|k|x|pcs?|pièces?|oeufs?|œufs?|eggs?)(?=\\s|$|[,.;)])",
    )
    private val addressRe = Regex(
        "(?i)(?:\\d{1,4}\\s*(?:bis|ter)?,?\\s+(?:rue|avenue|av\\.?|bd|boulevard|place|pl\\.?|chemin|impasse|quai|allée|allee|cours|route|via|viale|piazza|piazzale|vicolo|largo|corso|calle|carrer|avinguda|avenida|av|plaza|paseo|rua|travessa|praça|praca|street|st\\.?|road|rd\\.?|lane|blvd)\\b)" +
            "|(?:\\b(?:rue|avenue|boulevard|via|viale|piazza|vicolo|corso|calle|carrer|avenida|plaza|paseo|rua|travessa|praça|largo)\\s+[\\p{L}'’ .-]{2,40}\\s*,?\\s*\\d{1,4}\\b)" +
            "|(?:\\b\\p{L}[\\p{L}-]*(?:straße|strasse|str\\.|platz|weg|gasse|laan|straat|gatan|gade|vej)\\s*\\d{1,4}\\b)" +
            "|(?:\\b\\d{4,5}\\s+\\p{Lu}\\p{L}+)",
    )

    /** Le texte parle de lieux : adresses, spots, voyages, sorties (repli sans accents). */
    private val placeCue = Regex(
        "\\b(restaurants?|restos?|restau|bars?|cafes?|coffee ?shops?|spots?|adresses?|places? to (?:eat|visit|go|stay|see)|where to (?:eat|go|stay|drink)|" +
            "endroits?|lieux|ou manger|ou boire|a faire|a visiter|a tester|a voir|things to do|must (?:visit|see|try)|hidden gems?|pepites?|food ?guide|guide|" +
            "itinerary|itineraire|travel|voyage|trip|road ?trip|viaje|viaggio|viagem|donde comer|dove mangiare|onde comer|lugares|sitios|posti|locali|" +
            "brunch|rooftops?|hotels?|plages?|beaches|playas?|praias?|spiagge?|musees?|museums?|visit|visiter|eat|eats|manger|comer|mangiare|" +
            "best (?:food|pizza|pasta|coffee|brunch|burger|ramen|sushi|tacos|croissant)|meilleure?s? (?:adresses?|restos?|pizzas?|cafes?|brunchs?|bars?)|" +
            "pizzerias?|trattorias?|bakeries|boulangeries|patisseries|gelaterias?|weekend|week end|vacances|holiday|vacation|vacaciones|vacanze|ferias|" +
            "foodie|foodtok|traveltok|bucket ?list|bonnes tables|tables)\\b",
    )
    /** Une recette ou un tuto (liste d'ingrédients, d'étapes) : les listes ne sont pas des lieux. */
    private val recipeCue = Regex(
        "\\b(ingredients?|ingredientes|ingredienti|recette|recettes|recipe|recipes|receta|ricetta|receita|preparation|preparacion|preparazione|modo de preparo|" +
            "etapes?|steps?|instructions|prechauffer|prechauffez|preheat|four a|au four|oven|melanger|melangez|mix|fouetter|whisk|cuire|bake|cuisson|" +
            "cuillere|tbsp|tsp|pincee|tutorial|tuto|routine|workout|exercices?|reps|series|sets)\\b",
    )
    /** Mots qui disent « c'est un établissement » dans un nom (« Pizzeria da Remo », « Praia da Marinha »). */
    private val venueWord = Regex(
        "\\b(restaurant|restaurante|ristorante|resto|cafe|caffe|coffee|bar|pub|bistro|bistrot|brasserie|trattoria|osteria|pizzeria|taqueria|cantine|cantina|" +
            "taverna|tasca|tasquinha|cerveceria|cervejaria|enoteca|vineria|gelateria|pasticceria|panificio|forno|boulangerie|patisserie|bakery|panaderia|" +
            "padaria|pastelaria|confeitaria|hotel|hostel|auberge|riad|albergo|pousada|musee|museum|museo|museu|galerie|gallery|plage|beach|playa|praia|spiaggia|" +
            "parc|park|parque|parco|jardin|garden|jardim|giardino|market|marche|mercado|mercato|rooftop|club|spa|hammam|eglise|church|cathedrale|cathedral|" +
            "basilique|basilica|palais|palace|palazzo|chateau|castle|castillo|castelo|castello|tower|torre|pont|bridge|ponte|piazza|plaza|praca|miradouro|" +
            "mirador|belvedere|viewpoint|lac|lake|lago|cascade|waterfall|cascata|mont|monte|ile|isla|ilha|isola|sushi|ramen|burger|kitchen|cuisine|deli|" +
            "grill|steakhouse|izakaya|bodega|chiringuito|shop|store|boutique|epicerie|cave|tea ?room|salon de the|cinema|theatre|teatro|opera|gare|station|aeroport|airport)\\b",
    )
    private val venueCue = Regex("\\b(restaurants?|restos?|restau|bars?|cafes?|coffee|trattorias?|pizzerias?|brunch|eat|eats|manger|comer|mangiare|food|foodie|hotels?|spots?|adresses?|rooftops?|chez|steak ?house|steaks?|burgers?|pizzas?|sushi|ramen|bakery|boulangerie|patisserie|bistrots?|bistros?|brasserie|tacos|diner|dinner|lunch|dejeuner|diner)\\b")

    /** Type de lieu ajouté au nom tiré du compte (« karv_london » + « steakhouse » → « Karv Steakhouse »). */
    private val venueType = Regex("\\b(steak ?house|pizzeria|trattoria|osteria|bistrot|bistro|brasserie|boulangerie|bakery|patisserie|ramen|izakaya|taqueria|rooftop|cafe|coffee shop|sushi bar|wine bar|cocktail bar)\\b")

    /** Comptes de créateurs, pas de lieux (« foodie_paris », « eats.london ») : jamais lus comme un lieu. */
    private val creatorWords = setOf("food", "foodie", "foodies", "eat", "eats", "eating", "travel", "travels", "traveler", "guide", "guides", "blog", "blogger", "life", "vlog", "tv", "tips", "best", "top", "spots", "explore", "explorer", "diaries", "daily", "with", "and", "by", "the", "my", "mes", "les", "le", "la")

    /** Mots minuscules admis dans un nom (« Pastéis de Belém », « Pizzeria da Remo », « Bar à vins »). */
    private val particles = setOf(
        "de", "del", "dela", "della", "delle", "dei", "degli", "di", "da", "do", "dos", "das", "du", "des", "la", "le", "les", "el", "los", "las",
        "al", "all", "alla", "allo", "il", "lo", "of", "the", "and", "y", "e", "i", "et", "a", "au", "aux", "on", "en", "sur", "sous", "von",
        "van", "der", "den", "het", "und", "zum", "zur", "am", "im", "con", "per", "na", "no", "nas", "nos", "em", "d", "l", "by", "&", "n", "o",
        "san", "st", "ste", "s", "bis", "dal", "dalla", "sul", "sulla",
    )

    /** Premiers mots qui annoncent autre chose qu'un nom (étape, conseil, prix…). */
    private val stopFirst = setOf(
        "step", "etape", "ingredients", "ingredient", "bonus", "tip", "tips", "astuce", "astuces", "conseil", "conseils", "total", "prix", "price",
        "budget", "note", "nb", "ps", "info", "infos", "horaires", "hours", "open", "ouvert", "ferme", "closed", "menu", "reservation", "booking",
        "instagram", "tiktok", "youtube", "link", "lien", "code", "promo", "pro", "part", "partie", "chapitre", "episode", "saison", "season", "intro",
        "outro", "conclusion", "verdict", "avis", "review", "rating", "note", "transport", "logement", "metro", "bus", "taxi", "uber", "parking",
        "duree", "duration", "distance", "difficulte", "difficulty", "temps", "cost", "cout", "tarif", "entree", "entry", "ticket", "tickets",
        "book", "buy", "bring", "avoid", "take", "get", "use", "wear", "dont", "always", "never", "add", "mix", "stir", "cook", "bake", "cut", "pour",
        "let", "serve", "preheat", "heat", "whisk", "combine", "put", "remove", "ajouter", "ajoutez", "melanger", "melangez", "faire", "faites",
        "mettre", "mettez", "cuire", "couper", "coupez", "verser", "versez", "laisser", "laissez", "prechauffer", "prechauffez", "servir", "servez",
        "reserver", "reservez", "evitez", "eviter", "prendre", "prenez", "acheter", "achetez", "pensez", "oubliez", "toujours", "jamais", "aucun",
        "pas", "not", "no", "si", "if", "when", "quand", "pour", "for", "avec", "with", "sans", "without", "je", "j", "on", "nous", "we", "i", "you",
        "tu", "vous", "il", "elle", "they", "ils", "my", "mon", "ma", "mes", "our", "nos", "notre", "your", "ton", "ta", "tes", "votre", "vos",
        "this", "these", "ce", "cette", "ces", "ici", "here", "there", "la-bas", "very", "tres", "trop", "super", "really", "vraiment", "so",
        "go", "come", "viens", "venez", "allez", "va", "aller", "best", "meilleur", "meilleurs", "meilleure", "meilleures", "mejor", "mejores",
        "migliore", "migliori", "melhor", "melhores", "top", "must", "favorite", "favourite", "prefere", "preferes", "follow", "abonne", "abonnez",
        "like", "share", "partage", "comment", "commente", "save", "enregistre",
    )

    /** Noms communs seuls (plat, repas, vue) : pas un lieu. */
    private val generic = setOf(
        "pizza", "pizzas", "pasta", "pates", "carbonara", "cacio", "pepe", "amatriciana", "gricia", "tiramisu", "gelato", "gelati", "glace", "glaces",
        "brunch", "breakfast", "lunch", "dinner", "diner", "dejeuner", "petit", "dessert", "desserts", "coffee", "cafe", "croissant", "croissants", "burger",
        "burgers", "sushi", "ramen", "tacos", "taco", "cocktail", "cocktails", "wine", "vin", "vins", "beer", "biere", "bieres", "view", "views", "vue", "sunset",
        "sunrise", "coucher", "lever", "soleil", "food", "starter", "plat", "plats", "main", "mains", "drinks", "boissons", "apero", "aperitivo", "supplì",
        "suppli", "caffe", "pastel", "pasteis", "nata", "flan", "churros", "paella", "tapas", "pintxos", "gyros", "kebab", "falafel", "bagel", "bagels", "donut",
        "donuts", "cookie", "cookies", "cake", "cakes", "matcha", "latte", "espresso", "cappuccino", "chocolat", "chocolate", "pain", "bread", "fromage",
        "cheese", "salade", "salad", "soupe", "soup", "steak", "frites", "fries", "poulet", "chicken", "boeuf", "beef", "poisson", "fish", "noodles", "dumplings",
        "dim", "sum", "bao", "pho", "poke", "bowl", "smoothie", "juice", "jus", "the", "tea", "et", "and", "or", "ou", "y", "e", "plus", "more", "bonus",
        "free", "gratuit", "gratis", "cheap", "pas", "cher", "chere", "expensive", "romantic", "romantique", "cosy", "cozy", "local", "locals", "hidden",
        "gem", "gems", "pepite", "secret", "nice", "good", "great", "amazing", "incroyable", "parfait", "perfect", "delicious", "delicieux", "trop", "bon",
        "bonne", "bons", "bonnes", "top", "wow", "omg", "yum", "miam",
    )

    private val blockedHandles = setOf("tiktok", "instagram", "capcut", "youtube", "tiktokfood", "foodtok", "tiktoktravel", "traveltok", "tiktokfr", "reels", "netflix", "spotify", "airbnb", "booking", "tripadvisor", "thefork", "lafourchette", "ubereats", "deliveroo", "googlemaps", "gmail")
    private val peopleBefore = setOf("with", "avec", "by", "par", "feat", "ft", "cc", "merci", "thanks", "thx", "credit", "credits", "credito", "video", "music", "musique", "son", "song", "w", "x", "follow", "suivez", "suis", "abonne", "abonnez", "tag", "tague", "taguez", "moi", "me", "ig", "insta", "tiktok", "grazie", "gracias", "obrigado", "obrigada", "con", "com")
    private val atBefore = setOf("chez", "at", "a", "au", "aux", "en", "in", "da", "na", "no", "em", "en", "bei", "dans")
    private val andWords = setOf("et", "and", "y", "e", "&", "ou", "or", "o", "und")

    /** Phrases qui ne sont pas un nom après un 📍 (« Ecco tutti gli indirizzi », « Suivez-moi »). */
    private val markerNoise = Regex("\\b(indirizzi|adresses|addresses|direcciones|enderecos|seguimi|seguici|follow|abonne|abonnez|suivez|segui me|curiosit\\w*|in bio|en bio|comment(?:e|ez)?|ecco tutti|here are|voici les|link)\\b")

    /** « Domus Grano Via Trincea delle Frasche 90 » : le nom, puis la rue sur la même ligne. */
    private val inlineStreet = Regex(
        "(?i)\\s*[,–—-]?\\s+((?:via|viale|piazza|piazzale|vicolo|largo|corso|lungotevere|rue|avenue|boulevard|bd|calle|carrer|avenida|plaza|paseo|rua|travessa|praça)\\s+" +
            "[\\p{L}'’. ]{2,45}?\\s*,?\\s*\\d{1,4}(?:\\s?/\\s?[A-Za-z])?|\\d{1,4},?\\s+(?:rue|avenue|boulevard)\\s+[\\p{L}'’ ]{2,45})(?![\\p{L}\\d])",
    )

    private fun splitStreet(body: String): Pair<String, String>? {
        val m = inlineStreet.find(body) ?: return null
        val name = clean(body.substring(0, m.range.first))
        if (name.length !in 2..48 || name.count { it.isLetter() } < 2 || name.first().isLowerCase()) return null
        return name to clean(m.groupValues[1])
    }

    // ---------- ce qui est dit ----------

    private val spokenCue = Regex(
        "(?i)(?<![\\p{L}])(?:" +
            "(?:first|second|third|fourth|fifth|sixth|seventh|next|then|final)(?: up| one| spot| stop| place)?(?: on (?:the|my|our|this) list)?(?: is| we have| we've got)|" +
            "(?:first|next) up(?: is| we have)?|up next(?: is| we have)?|on the list(?:,)? (?:is|we have)|" +
            "number (?:one|two|three|four|five|six|seven|eight|nine|ten|\\d{1,2})(?:,)?(?: is| we have)?|" +
            "last but not least(?:,)?(?: we have| is| there's)?|" +
            "(?:go|head|run|walk)(?: over| straight)? to|make sure (?:you |to )?(?:visit|try|go to)|check out|(?:have|need) to (?:try|visit|go to)|" +
            "called|(?:place|spot|restaurant|favou?rite)(?: [^.!?]{0,50}?)? is|" +
            "c'est chez|direction|allez (?:chez|à|au)|rendez-vous (?:chez|à)|on commence (?:par|avec|chez)|on finit (?:par|avec|chez)|" +
            "(?:premi(?:er|ère)|deuxième|troisième|quatrième|cinquième|dernier|dernière)(?: adresse| spot| resto| lieu)?(?:,| c'est| il y a| on a)|" +
            "(?:ensuite|puis|enfin)(?:,)?(?: c'est| il y a| on a| on va chez| direction| chez)|" +
            "numéro (?:un|deux|trois|quatre|cinq|\\d{1,2})(?:,)?(?: c'est)?|qui s'appelle|appelée?|chez|" +
            "andiamo (?:da|al|alla)|vai da|si chiama|chiamat[oa]|se llama|vayan a" +
            ")(?![\\p{L}])[\\s,:]*",
    )
    /** Après ces amorces, le nom est accepté même écrit en minuscules par la reconnaissance vocale. */
    private val namingCue = Regex("(?i)(called|on the list|s'appelle|si chiama|se llama)")
    private val spokenLocated = Regex("(\\p{Lu}[\\p{L}'’&-]*(?: [\\p{Lu}\\d][\\p{L}\\d'’&-]*){0,4}) is (?:located|situated)")
    private val spokenVenue = Regex(
        "(?<![\\p{L}])((?:[Tt]rattoria|[Oo]steria|[Pp]izzeria|[Rr]istorante|[Gg]elateria|[Bb]rasserie|[Bb]istrot?|[Bb]oulangerie|[Pp]âtisserie|[Cc]af[ée]|[Rr]estaurant)" +
            "(?: (?:da|di|del|della|de la|chez|le|la|Le|La))? \\p{Lu}[\\p{L}'’-]*(?: [\\p{Lu}\\d][\\p{L}\\d'’-]*){0,3})",
    )
    private val nameToken = Regex("[\\p{L}\\p{N}][\\p{L}\\p{N}'’&-]*")
    private val nameParticles = setOf("de", "del", "della", "dei", "degli", "di", "da", "do", "dos", "das", "du", "des", "la", "le", "les", "el", "los", "las", "al", "alla", "allo", "il", "lo", "of", "y", "e", "et", "l", "d", "san", "st", "aux", "au", "sur", "sous")
    private val notNames = setOf(
        "i", "the", "a", "an", "this", "that", "these", "those", "it", "its", "he", "she", "we", "you", "they", "my", "your", "our", "their", "so", "and", "or", "but", "if",
        "also", "then", "next", "first", "last", "here", "there", "very", "really", "just", "after", "before", "with", "from", "about", "like", "some", "over", "best", "most",
        "each", "every", "because", "one", "two", "three", "italian", "roman", "french", "japanese", "american", "english", "spanish", "google", "tiktok", "instagram",
        "youtube", "netflix", "monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday", "january", "february", "march", "april", "may", "june", "july",
        "august", "september", "october", "november", "december", "le", "la", "les", "un", "une", "des", "ce", "cette", "ces", "on", "nous", "vous", "tu", "je", "il", "elle",
        "ici", "vraiment", "super", "tres", "pour", "avec", "dans", "chez", "moi", "toi", "lui", "eux", "quoi", "tout", "bien", "questo", "questa", "uno", "una", "esto", "esta",
    )

    /** Le nom qui suit une amorce : des mots en majuscules (et leurs particules), jusqu'à la ponctuation. */
    private fun spokenName(text: String, from: Int, lowercaseAllowed: Boolean): String? {
        var i = from
        Regex("^(?:the|a|an) ").find(text.substring(i, minOf(text.length, i + 4)))?.let { i += it.value.length }
        val words = ArrayList<String>()
        while (words.size < 6) {
            val m = nameToken.find(text, i) ?: break
            val between = text.substring(i, m.range.first)
            if (between.isNotBlank() || (words.isNotEmpty() && '\n' in between)) break // ponctuation ou phrase suivante : le nom est fini
            val w = m.value
            val folded = Gazetteer.normalize(w)
            val capital = w.first().isUpperCase()
            val ok = if (words.isEmpty()) {
                (capital && folded !in notNames) || (lowercaseAllowed && w.length >= 4 && w.first().isLowerCase() && folded !in notNames && folded !in stopFirst && folded !in generic)
            } else {
                capital || w.first().isDigit() ||
                    (folded in nameParticles && nameToken.find(text, m.range.last + 1)?.value?.first()?.let { it.isUpperCase() || it.isDigit() } == true)
            }
            if (!ok || (capital && words.isNotEmpty() && folded in setOf("i", "it", "they", "we", "you", "the", "this"))) break
            words += w
            i = m.range.last + 1
        }
        while (words.isNotEmpty() && words.last().first().isLowerCase() && Gazetteer.normalize(words.last()) in nameParticles) words.removeAt(words.lastIndex)
        if (words.isEmpty()) return null
        return words.joinToString(" ").replaceFirstChar { it.titlecase() }
    }

    private fun spokenPlaces(spoken: String, offset: Int, gaz: Gazetteer?, hint: PlaceCategory?): List<Raw> {
        val found = ArrayList<Raw>()
        fun add(name: String?, at: Int, confidence: Float) {
            val n = name?.let { clean(it) } ?: return
            if (n.length !in 3..48 || isAllGeneric(n) || Gazetteer.normalize(n) in notNames) return
            if (areaInfo(n, gaz)?.first == PlaceKind.AREA) return // une ville : lue par le dictionnaire
            found += Raw(n, offset + at, offset + at + n.length, line = -2, source = PlaceSource.LIST, confidence = confidence, category = hint ?: PlaceCategory.OTHER)
        }
        for (m in spokenCue.findAll(spoken)) add(spokenName(spoken, m.range.last + 1, namingCue.containsMatchIn(m.value)), m.range.last + 1, 0.7f)
        for (m in spokenLocated.findAll(spoken)) add(m.groupValues[1].takeIf { Gazetteer.normalize(it.substringBefore(' ')) !in notNames }, m.range.first, 0.7f)
        for (m in spokenVenue.findAll(spoken)) add(m.groupValues[1].replaceFirstChar { it.titlecase() }, m.range.first, 0.65f)
        return found.sortedBy { it.start }
    }

    /** « Da Enzo (arriver tôt) Roma Sparita (réserver) Casa Manco (au marché) » : des noms suivis chacun d'une note. */
    private fun notedList(src: String, gaz: Gazetteer?, hint: PlaceCategory?): List<Pair<Raw, IntRange>> {
        val out = ArrayList<Pair<Raw, IntRange>>()
        var lineNo = -1
        for (lm in Regex("[^\\n\\r]+").findAll(src)) {
            lineNo++
            val line = lm.value
            // les listes numérotées ou à repères sont déjà découpées ailleurs
            if (keycap.containsMatchIn(line) || circled.containsMatchIn(line) || pinRe.containsMatchIn(line) || inlineStreet.containsMatchIn(line)) continue
            val notes = longNote.findAll(line).toList()
            if (notes.size < 3) continue
            var prevEnd = 0
            for (note in notes) {
                var before = line.substring(prevEnd, note.range.first)
                val start = prevEnd
                prevEnd = note.range.last + 1
                val cut = maxOf(before.lastIndexOfAny(charArrayOf('.', '!', '?', ':', '…')) + 1, emojiRun.findAll(before).lastOrNull()?.range?.last?.plus(1) ?: 0)
                before = before.substring(cut).trim()
                if (before.isEmpty()) continue
                val words = before.split(Regex("\\s+"))
                var fromHandle = false
                val name = if (words.last().startsWith("@")) {
                    fromHandle = true
                    handleName(words.last().drop(1).trimEnd('.', '_'), gaz)?.first
                } else {
                    words.takeLastWhile { w -> w.first().isUpperCase() || w.first().isDigit() || Gazetteer.normalize(w) in nameParticles }
                        .dropWhile { it.first().isLowerCase() }
                        .takeIf { it.isNotEmpty() && !(it.size > 2 && it.all { w -> w == w.uppercase() }) }
                        ?.joinToString(" ")
                } ?: continue
                if (name.length !in 3..48 || isAllGeneric(name) || areaInfo(name, gaz) != null) continue
                val inside = clean(note.groupValues[1])
                val context = gaz?.let { g -> areaHitFor(inside, g, lm.range.first + start) }
                val pos = lm.range.first + line.indexOf(before, start).coerceAtLeast(start)
                out += Raw(
                    name, pos, pos + name.length, lineNo, PlaceSource.LIST, 0.75f, category = hint ?: PlaceCategory.OTHER,
                    context = context, fromHandle = fromHandle,
                ) to (pos..lm.range.first + note.range.last)
            }
        }
        return out
    }

    // ---------- entrée ----------

    fun extract(
        text: String?, gaz: Gazetteer?, poi: Place?, poiSource: PlaceSource, author: String? = null, transcript: String = "",
    ): List<PlaceCandidate> {
        val timed = Transcript.parse(transcript)
        // ce qui est écrit à l'écran se lit comme la légende ; ce qui est dit a ses propres règles
        val screen = timed.filter { it.seconds < 0 }.map { it.text }
        val src = (listOf(text.orEmpty()) + screen).filter { it.isNotBlank() }.joinToString("\n")
        val spoken = timed.filter { it.seconds >= 0 }.joinToString("\n") { it.text }
        val folded = Gazetteer.normalize((src + "\n" + spoken).replace('#', ' '))
        val raws = ArrayList<Raw>()

        poi?.takeIf { it.name.isNotBlank() }?.let { p ->
            val info = areaInfo(p.name, gaz)
            raws += Raw(
                name = p.name.trim(), start = -1, end = -1, line = -1, source = poiSource, confidence = 0.95f,
                kind = info?.first ?: PlaceKind.VENUE, address = p.address, lat = p.lat ?: info?.third?.lat, lon = p.lon ?: info?.third?.lon,
                category = info?.second ?: PlaceCategory.OTHER,
            )
        }
        if (src.isBlank() && spoken.isBlank()) return finish(raws, emptyList(), folded)

        val spokenAt = src.length + 1
        val areaHits = gaz?.findAll(src, affixes = true, strict = true).orEmpty()
        val spokenAreas = if (spoken.isBlank()) emptyList() else gaz?.findAll(spoken, affixes = true, strict = true).orEmpty()
            .filter { h -> areaHits.none { it.place.name == h.place.name } }
            .map { Gazetteer.Hit(it.place, it.kind, it.start + spokenAt, it.end + spokenAt, hashtag = false, cued = it.cued, population = it.population) }
        val hasPlaceCue = placeCue.containsMatchIn(folded)
        val isRecipe = recipeCue.containsMatchIn(folded) || quantity.findAll(src).count() >= 3
        val globalHint = PlaceCategory.hintFromText(folded)

        val segments = segments(src)
        val emojiLines = segments.count { it.type == SegType.EMOJI_LINE }
        val listLike = segments.count { it.type == SegType.NUMBERED || it.type == SegType.BULLET }
        var lastItem: Int = -1 // index dans raws du dernier élément de liste ou repère
        val spans = ArrayList<IntRange>() // zones déjà lues comme lieux précis : leurs villes servent de contexte

        for (seg in segments) {
            when (seg.type) {
                SegType.PIN, SegType.LABEL -> {
                    val value = markerValue(seg.text)
                    if (value.length < 2 || value.none { it.isLetter() }) continue
                    val prev = raws.getOrNull(lastItem)
                    val sameOrNextLine = prev != null && prev.source != PlaceSource.TIKTOK_POI && seg.line - prev.line in 0..1
                    val addressLabel = seg.type == SegType.LABEL && seg.label.lowercase().let { it.startsWith("adr") || it.startsWith("addr") || it.startsWith("direc") || it.startsWith("indir") || it.startsWith("ender") || it.startsWith("morada") }
                    val asArea = areaInfo(value, gaz)
                    // « 1. Tonnarello 📍 Via della Paglia 1 » ou « Adresse : … » sous un élément : c'est son adresse
                    val attach = prev != null && sameOrNextLine && prev.address.isBlank() && prev.kind == PlaceKind.VENUE && (
                        looksLikeAddress(value) || addressLabel || (prev.source == PlaceSource.LIST && (seg.line == prev.line || asArea?.first == PlaceKind.AREA))
                        )
                    if (prev != null && attach) {
                        raws[lastItem] = if (asArea != null && asArea.first == PlaceKind.AREA && !looksLikeAddress(value)) {
                            prev.copy(context = prev.context ?: gaz?.let { areaHitFor(value, it, seg.start) })
                        } else prev.copy(address = value.take(120))
                        spans += span(seg)
                        continue
                    }
                    parseMarker(value, seg, gaz)?.let { r ->
                        raws += r; lastItem = raws.lastIndex
                        if (r.kind == PlaceKind.VENUE) spans += span(seg)
                    }
                }
                SegType.NUMBERED, SegType.BULLET, SegType.EMOJI_LINE -> {
                    if (seg.type == SegType.EMOJI_LINE && emojiLines < 2) continue
                    if (seg.type == SegType.BULLET && listLike < 2 && !hasPlaceCue) continue
                    val item = parseItem(seg, gaz, hasPlaceCue, isRecipe, globalHint, areaHits) ?: continue
                    raws += item; lastItem = raws.lastIndex
                    spans += span(seg)
                }
                SegType.TEXT -> Unit // texte libre : seulement les villes et @comptes (plus bas)
            }
        }

        if (!isRecipe && hasPlaceCue) {
            notedList(src, gaz, globalHint).forEach { (r, range) -> raws += r; spans += range }
        }
        if (!isRecipe && (hasPlaceCue || venueCue.containsMatchIn(folded))) raws += spokenPlaces(spoken, spokenAt, gaz, globalHint)

        // @comptes cités comme adresses (« chez @septime_paris »)
        if (venueCue.containsMatchIn(folded) || hasPlaceCue) {
            var prevCued = false
            var prevEnd = -10
            for (m in mentionRe.findAll(src)) {
                val handle = m.groupValues[1].trimEnd('.', '_')
                if (handle.lowercase() in blockedHandles) { prevCued = false; continue }
                val before = src.substring(maxOf(0, m.range.first - 24), m.range.first)
                val prevWord = Regex("([\\p{L}&]+)\\W*$").find(before)?.groupValues?.get(1)?.let { Gazetteer.normalize(it) }.orEmpty()
                val pinned = pinRe.containsMatchIn(before.takeLast(4))
                if (prevWord in peopleBefore || before.trimEnd().endsWith("📸") || before.trimEnd().endsWith("🎥")) { prevCued = false; continue }
                val chained = (prevWord in andWords || before.trimEnd().endsWith(",")) && prevCued && m.range.first - prevEnd < 30
                val cued = pinned || prevWord in atBefore || chained
                val (name, ctxName) = handleName(handle, gaz) ?: continue
                val inList = spans.any { m.range.first in it }
                raws += Raw(
                    name = name, start = m.range.first, end = m.range.last + 1, line = lineOf(src, m.range.first), source = PlaceSource.MENTION,
                    confidence = when { inList -> 0.35f; cued -> 0.55f; else -> 0.3f },
                    category = globalHint ?: PlaceCategory.OTHER,
                    context = ctxName?.let { gaz?.let { g -> areaHitFor(it, g, m.range.first) } },
                    fromHandle = true,
                )
                prevCued = cued
                prevEnd = m.range.last + 1
            }
        }

        // le compte de l'auteur, quand c'est le lieu lui-même : « karv_london » sous « The best steakhouse in london »
        authorVenue(author, src, folded, gaz, globalHint, raws)?.let { raws += it }

        // villes, pays, destinations : hors des zones déjà lues comme lieux précis
        for (h in areaHits + spokenAreas) {
            if (spans.any { h.start in it }) continue
            val conf = when {
                h.hashtag -> 0.6f
                h.cued -> 0.75f
                else -> 0.65f
            } - (if (h.isCountry) 0.05f else 0f) - (if (isRecipe) 0.2f else 0f) // « Carbonara #rome » : une recette, pas un voyage
            val (kind, cat) = hitKind(h)
            raws += Raw(
                name = h.place.name, start = h.start, end = h.end, line = lineOf(src, h.start.coerceAtMost(src.length)),
                source = if (h.hashtag) PlaceSource.HASHTAG else PlaceSource.GAZETTEER, confidence = conf,
                kind = kind, lat = h.place.lat, lon = h.place.lon, category = cat,
            )
        }
        return finish(raws, (areaHits + spokenAreas).filter { h -> spans.none { h.start in it } }, folded)
    }

    // ---------- découpage ----------

    private fun segments(src: String): List<Segment> {
        val out = ArrayList<Segment>()
        var lineNo = 0
        for (lm in Regex("[^\\n\\r]+").findAll(src)) {
            val line = lm.value
            val base = lm.range.first
            val cuts = sortedSetOf(0)
            keycap.findAll(line).forEach { cuts += it.range.first }
            circled.findAll(line).forEach { cuts += it.range.first }
            pinRe.findAll(line).forEach { cuts += it.range.first }
            labelRe.findAll(line).forEach { cuts += it.range.first }
            // « 1. A 2. B 3. C » sur une seule ligne : seulement si les numéros se suivent
            val nums = inlineNumber.findAll(line).toList()
            if (nums.size >= 2) {
                var expected = nums.first().groupValues[1].toInt()
                val seq = ArrayList<MatchResult>()
                for (n in nums) {
                    if (n.groupValues[1].toInt() == expected) { seq += n; expected++ }
                }
                if (seq.size >= 2) seq.forEach { cuts += it.range.first }
            }
            // puces en ligne « • A • B »
            val dots = Regex("(?<=\\s|^)[•▪◦●►▶➤✔☑✓](?=\\s)").findAll(line).toList()
            if (dots.size >= 2) dots.forEach { cuts += it.range.first }
            val points = cuts.toList()
            for ((i, c) in points.withIndex()) {
                val end = points.getOrNull(i + 1) ?: line.length
                val piece = line.substring(c, end)
                if (piece.isBlank()) continue
                val lead = piece.length - piece.trimStart().length
                val text = piece.trimStart()
                val start = base + c + lead
                val label = labelRe.find(text)?.takeIf { it.range.first == 0 }
                val type = when {
                    pinRe.find(text)?.range?.first == 0 -> SegType.PIN
                    label != null -> SegType.LABEL
                    numberedStart.find(text) != null -> SegType.NUMBERED
                    bulletStart.find(text) != null -> SegType.BULLET
                    c == 0 && emojiStart.find(text) != null -> SegType.EMOJI_LINE
                    else -> SegType.TEXT
                }
                out += Segment(text, start, lineNo, type, c == 0, label?.groupValues?.get(1).orEmpty())
            }
            lineNo++
        }
        return out
    }

    /** Zone d'un segment sans ses hashtags de fin (« 4. Mariuccia #rome #italy » : #italy reste une proposition). */
    private fun span(seg: Segment): IntRange = seg.start until seg.start + (seg.text.indexOf('#').takeIf { it >= 0 } ?: seg.text.length)

    private fun lineOf(src: String, pos: Int): Int = if (pos <= 0) 0 else src.substring(0, minOf(pos, src.length)).count { it == '\n' }

    /** Texte après 📍 ou « Adresse : », jusqu'au hashtag, à l'emoji ou à la puce suivante. */
    private fun markerValue(seg: String): String {
        var v = seg.replaceFirst(pinRe, "").let { s -> labelRe.find(s)?.takeIf { it.range.first == 0 }?.let { s.substring(it.range.last + 1) } ?: s }
        v = v.trimStart(' ', ':', '：', '-', '–', '️')
        val cut = listOf(v.indexOf('#'), v.indexOf('|'), v.indexOf('•'), emojiRun.find(v)?.range?.first ?: -1, Regex("\\s@").find(v)?.range?.first ?: -1)
            .filter { it >= 0 }.minOrNull()
        if (cut != null) v = v.substring(0, cut)
        return clean(v)
    }

    private fun clean(s: String): String =
        s.replace(Regex("\\s+"), " ").trim()
            .trim('"', '\'', '«', '»', '“', '”', '‘', '’', '*', '_', '~', '`')
            .trimEnd('.', ',', ';', ':', '!', '?', '-', '–', '—', ' ', '…', '(', '/')
            .trimStart('.', ',', ';', ':', '!', '?', '-', '–', '—', ' ', ')', '/')
            .trim('"', '\'', '«', '»', '“', '”', '*', ' ')

    // ---------- repères ----------

    private fun parseMarker(value: String, seg: Segment, gaz: Gazetteer?): Raw? {
        val end = seg.start + seg.text.length
        // « 📍 Lisbonne » ou « 📍 Lisbonne, Portugal » : une zone connue
        val parts = value.split(Regex("\\s*,\\s*|\\s+[–—-]\\s+|\\s*/\\s*")).map { clean(it) }.filter { it.isNotEmpty() }
        val first = parts.firstOrNull() ?: return null
        val whole = areaInfo(value, gaz)
        if (whole != null) return areaRaw(value, whole, seg, end, PlaceSource.MARKER, 0.9f)
        if (markerNoise.containsMatchIn(Gazetteer.normalize(value))) return null
        splitStreet(value)?.let { (n, a) ->
            return Raw(name = n, start = seg.start, end = end, line = seg.line, source = PlaceSource.MARKER, confidence = 0.85f, address = a.take(120))
        }
        // « Nannarella (Trastevere) » : la note n'est pas le nom
        parenRe.find(value)?.let { m ->
            val name = clean(value.substring(0, m.range.first))
            if (name.length >= 2 && name.first() != '@' && lowerWords(name) < 4) {
                val inside = clean(m.groupValues[1])
                return Raw(
                    name = name.take(60), start = seg.start, end = end, line = seg.line, source = PlaceSource.MARKER, confidence = 0.85f,
                    address = if (looksLikeAddress(inside)) inside else "", context = gaz?.let { g -> areaHitFor(inside, g, seg.start) },
                )
            }
        }
        if (looksLikeAddress(value)) {
            return Raw(name = value.take(120), start = seg.start, end = end, line = seg.line, source = PlaceSource.MARKER, confidence = 0.8f, address = value.take(120))
        }
        val firstArea = areaInfo(first, gaz)
        if (firstArea != null && parts.drop(1).all { areaInfo(it, gaz) != null }) {
            return areaRaw(first, firstArea, seg, end, PlaceSource.MARKER, 0.9f)
        }
        if (first.startsWith("@")) {
            val (n, ctx) = handleName(first.drop(1), gaz) ?: return null
            return Raw(n, seg.start, end, seg.line, PlaceSource.MARKER, 0.75f, context = ctx?.let { gaz?.let { g -> areaHitFor(it, g, seg.start) } }, fromHandle = true)
        }
        if (lowerWords(first) >= 4 || first.length > 70 || first.split(' ').size > 8) return null
        val rest = parts.drop(1)
        val ctx = rest.firstNotNullOfOrNull { p -> gaz?.let { g -> areaHitFor(p, g, seg.start) } }
        val address = rest.filter { p -> gaz?.lookup(p) == null }.joinToString(", ").take(120)
        val cat = PlaceCategory.hintFromText(Gazetteer.normalize(first)) ?: PlaceCategory.OTHER
        return Raw(
            name = first, start = seg.start, end = end, line = seg.line, source = PlaceSource.MARKER,
            confidence = if (first.firstOrNull()?.isLowerCase() == true) 0.6f else 0.85f,
            address = if (rest.isEmpty()) "" else address, category = cat, context = ctx,
        )
    }

    private fun areaRaw(name: String, info: Triple<PlaceKind, PlaceCategory, Place>, seg: Segment, end: Int, source: PlaceSource, conf: Float) =
        Raw(name = info.third.name, start = seg.start, end = end, line = seg.line, source = source, confidence = conf, kind = info.first,
            lat = info.third.lat, lon = info.third.lon, category = info.second, address = if (name != info.third.name && name.contains(',')) name.substringAfter(',').trim() else "")

    // ---------- éléments de liste ----------

    private fun parseItem(seg: Segment, gaz: Gazetteer?, hasPlaceCue: Boolean, isRecipe: Boolean, globalHint: PlaceCategory?, areaHits: List<Gazetteer.Hit>): Raw? {
        val end = seg.start + seg.text.length
        var body = when (seg.type) {
            SegType.NUMBERED -> seg.text.replaceFirst(numberedStart, "")
            SegType.BULLET -> seg.text.replaceFirst(bulletStart, "")
            else -> seg.text
        }
        body = body.replaceFirst(leadingJunk, "")
        val hashCut = body.indexOf('#').takeIf { it >= 0 }
        if (hashCut != null) body = body.substring(0, hashCut)
        body = body.trim()
        if (body.isEmpty()) return null

        // « 6️⃣ Eden Via Carlo Gherardini 107 (Giustiniana) » : une rue suit le nom, c'est bien une adresse
        if (!isRecipe) splitStreet(body)?.let { (n, a) ->
            val note = parenRe.find(body)?.let { clean(it.groupValues[1]) }?.takeIf { it.length <= 30 && lowerWords(it) == 0 }
            return Raw(
                name = n.trimEnd('(').trim(), start = seg.start, end = end, line = seg.line, source = PlaceSource.LIST, confidence = 0.85f,
                address = listOfNotNull(a, note).joinToString(", ").take(120), category = globalHint ?: PlaceCategory.OTHER,
            )
        }

        val foldedItem = Gazetteer.normalize(body)
        val hasVenueWord = venueWord.containsMatchIn(foldedItem)
        val strongContext = hasPlaceCue || hasVenueWord || areaHits.any { !it.isCountry }
        if (!strongContext) return null

        // « 1. @tonnarello » : nom tiré du compte
        if (body.startsWith("@")) {
            val handle = mentionRe.find(body)?.groupValues?.get(1) ?: return null
            val (n, ctx) = handleName(handle, gaz) ?: return null
            val conf = score(base = 0.5f, hasPlaceCue, isRecipe, hasVenueWord, areaHits.isNotEmpty(), n)
            if (conf < 0.4f) return null
            return Raw(n, seg.start, end, seg.line, PlaceSource.LIST, conf, category = globalHint ?: PlaceCategory.OTHER,
                context = ctx?.let { gaz?.let { g -> areaHitFor(it, g, seg.start) } }, fromHandle = true)
        }
        body = body.replace(Regex("\\s@[A-Za-z0-9_.]+"), " ")

        var address = ""
        var ctxName: String? = null
        // emojis au milieu : séparateurs (« Tonnarello 🍝 la carbonara »)
        body = emojiRun.replace(body, " – ").replace(Regex("\\s+"), " ").trim()
        // parenthèses : quartier, adresse ou ville
        parenRe.find(body)?.let { m ->
            val inside = clean(m.groupValues[1])
            if (gaz?.lookup(inside) != null) ctxName = inside
            else if (looksLikeAddress(inside) || (inside.firstOrNull()?.isUpperCase() == true && lowerWords(inside) == 0)) address = inside
            body = (body.substring(0, m.range.first) + " " + body.substring(m.range.last + 1)).replace(Regex("\\s+"), " ").trim()
        }

        // connecteurs : « Carbonara chez Mimi », « Two Sizes in Trastevere », « Pizza à Naples »
        connectors.find(body)?.let { m ->
            val before = clean(body.substring(0, m.range.first))
            val afterFull = body.substring(m.range.last + 1)
            val after = clean(separators.split(afterFull).first())
            val conn = m.groupValues[1].lowercase()
            val afterArea = gaz?.lookup(after)
            when {
                afterArea != null && isNameLike(before, venueWord.containsMatchIn(Gazetteer.normalize(before))) -> { ctxName = after; body = before }
                afterArea != null && before.isNotEmpty() -> { ctxName = after; body = before }
                isNameLike(before, false) && !isAllGeneric(before) -> {
                    if (address.isEmpty() && isNameLike(after, true)) address = after
                    body = before
                }
                isNameLike(after, true) && (conn == "chez" || conn == "at" || conn == "@" || !isNameLike(before, true)) -> body = after
                else -> Unit
            }
        }

        val parts = separators.split(body).map { clean(it) }.filter { it.isNotEmpty() }
        var name: String? = null
        var nameIdx = -1
        for ((i, p0) in parts.withIndex()) {
            val p = clean(p0.replaceFirst(leadingVerb, ""))
            if (p.isEmpty()) continue
            val area = areaInfo(p, gaz)
            if (area != null && i < parts.lastIndex && name == null && area.first == PlaceKind.AREA) { ctxName = ctxName ?: p; continue }
            if (isNameLike(p, hasVenueWord) && !isAllGeneric(p)) { name = p; nameIdx = i; break }
            // la première partie est une description : on ne cherche le nom que dans une partie suivante courte
            if (i >= 2) break
        }
        name ?: return null
        parts.getOrNull(nameIdx + 1)?.let { next ->
            if (address.isEmpty() && looksLikeAddress(next)) address = next
            else if (ctxName == null && gaz?.lookup(next) != null) ctxName = next
        }

        // l'élément est lui-même une ville ou un pays (« 1. Lisbonne 2. Porto »)
        areaInfo(name, gaz)?.let { info ->
            if (info.first == PlaceKind.AREA) {
                return Raw(info.third.name, seg.start, end, seg.line, PlaceSource.LIST, if (isRecipe) 0.4f else 0.8f, kind = PlaceKind.AREA,
                    lat = info.third.lat, lon = info.third.lon, category = info.second)
            }
            // monument connu du dictionnaire (« Tour Eiffel ») : lieu précis avec coordonnées
            return Raw(info.third.name, seg.start, end, seg.line, PlaceSource.LIST, if (isRecipe) 0.3f else 0.8f, kind = PlaceKind.VENUE,
                lat = info.third.lat, lon = info.third.lon, category = info.second, address = address)
        }

        val base = when (seg.type) { SegType.EMOJI_LINE -> 0.4f; SegType.BULLET -> 0.42f; else -> 0.45f }
        val conf = score(base, hasPlaceCue, isRecipe, venueWord.containsMatchIn(Gazetteer.normalize(name)) || hasVenueWord, areaHits.isNotEmpty(), name)
        if (conf < 0.4f) return null
        val cat = PlaceCategory.hintFromText(foldedItem) ?: globalHint ?: PlaceCategory.OTHER
        return Raw(
            name = name, start = seg.start, end = end, line = seg.line, source = PlaceSource.LIST, confidence = conf,
            address = address, category = cat, context = ctxName?.let { c -> gaz?.let { areaHitFor(c, it, seg.start) } },
        )
    }

    private fun score(base: Float, hasPlaceCue: Boolean, isRecipe: Boolean, hasVenueWord: Boolean, hasArea: Boolean, name: String): Float {
        var c = base
        if (hasPlaceCue) c += 0.2f
        if (hasArea) c += 0.1f
        if (hasVenueWord) c += 0.15f
        if (isRecipe && !hasVenueWord) c -= 0.5f
        if (name.split(' ').size >= 5) c -= 0.1f
        return c.coerceIn(0f, 0.9f)
    }

    // ---------- noms ----------

    private fun tokens(s: String) = s.split(Regex("\\s+")).filter { it.isNotEmpty() }

    /** Mots en minuscules qui ne sont pas des particules (« de », « da », « la »…). */
    private fun lowerWords(s: String): Int = tokens(s).count { t ->
        val first = t.firstOrNull { it.isLetter() } ?: return@count false
        val cased = first.isLowerCase() || first.isUpperCase()
        cased && first.isLowerCase() && Gazetteer.normalize(t).substringBefore(' ') !in particles
    }

    private fun isAllGeneric(s: String): Boolean {
        val words = Gazetteer.normalize(s).split(' ').filter { it.isNotEmpty() }
        return words.isNotEmpty() && words.all { it in generic || it in particles || it.all(Char::isDigit) }
    }

    /** Ressemble à un nom d'établissement : court, en majuscules, sans quantité ni phrase. */
    internal fun isNameLike(raw: String, venueHint: Boolean): Boolean {
        val s = clean(raw)
        if (s.length < 2 || s.length > 48) return false
        if (s.count { it.isLetter() } < 2) return false
        val words = tokens(s)
        if (words.size > 6) return false
        if (s.first().isDigit()) return false
        if (quantity.containsMatchIn(s)) return false
        if (s.endsWith("?")) return false
        val f = Gazetteer.normalize(s)
        val firstWord = f.substringBefore(' ')
        if (firstWord in stopFirst) return false
        val hasCase = s.any { it.isUpperCase() || it.isLowerCase() }
        if (!hasCase) return s.length <= 25 // écritures sans majuscules (japonais, arabe…)
        val upperStart = words.any { w -> w.firstOrNull { it.isLetter() }?.isUpperCase() == true }
        if (!upperStart) return false
        if (words.first().firstOrNull { it.isLetter() }?.isLowerCase() == true && Gazetteer.normalize(words.first()) !in particles) return false
        val allow = if (venueHint || venueWord.containsMatchIn(f)) 1 else 0
        return lowerWords(s) <= allow
    }

    /**
     * Le lieu tiré du compte de l'auteur, prudemment : seulement si le texte parle d'un endroit où manger ou boire, si le
     * compte contient une ville (« karv_london ») et pas un mot de créateur (« foodie_paris »), et si aucun lieu précis
     * n'a déjà été lu dans le texte. Le type cité (« steakhouse ») complète le nom pour le géocodage.
     */
    private fun authorVenue(author: String?, src: String, folded: String, gaz: Gazetteer?, hint: PlaceCategory?, raws: List<Raw>): Raw? {
        val handle = author?.trim()?.removePrefix("@")?.replace(' ', '_')?.takeIf { it.length in 3..40 } ?: return null
        if (handle.lowercase() in blockedHandles || !venueCue.containsMatchIn(folded)) return null
        if (raws.any { it.kind == PlaceKind.VENUE && it.confidence >= 0.5f }) return null
        val (name, ctx) = handleName(handle, gaz) ?: return null
        if (ctx == null) return null
        val words = Gazetteer.normalize(name).split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty() || words.size > 3 || words.any { it in creatorWords }) return null
        val type = venueType.find(folded)?.value?.replace(" ", "")?.takeIf { t -> words.none { it == t } }
        val full = if (type != null) name + " " + type.replaceFirstChar { it.titlecase() } else name
        val pos = Gazetteer.normalize(src).indexOf(Gazetteer.normalize(ctx)).takeIf { it >= 0 } ?: 0
        return Raw(
            name = full, start = -1, end = -1, line = -1, source = PlaceSource.MENTION, confidence = 0.62f,
            category = hint ?: PlaceCategory.OTHER,
            context = gaz?.let { areaHitFor(ctx, it, pos) },
            fromHandle = true,
        )
    }

    /** « tonnarello_roma » → « Tonnarello » + contexte « Roma » ; « le.comptoir.paris » → « Le Comptoir » + « Paris ». */
    private fun handleName(handle: String, gaz: Gazetteer?): Pair<String, String?>? {
        val parts = handle.split('_', '.').filter { it.isNotEmpty() }.flatMap { p ->
            // « SeptimeParis » → Septime, Paris
            p.split(Regex("(?<=\\p{Ll})(?=\\p{Lu})"))
        }.filter { it.isNotEmpty() && !it.all(Char::isDigit) }
        if (parts.isEmpty()) return null
        val drop = setOf("official", "officiel", "oficial", "ufficiale", "officialpage", "fr", "it", "es", "pt", "uk", "us", "the")
        var words = parts.filter { it.lowercase() !in drop }
        var ctx: String? = null
        if (words.size >= 2 && gaz?.kindOf(words.last()) in setOf(Gazetteer.KIND_CITY, Gazetteer.KIND_COUNTRY)) {
            ctx = words.last(); words = words.dropLast(1)
        }
        val name = words.joinToString(" ") { w -> w.replaceFirstChar { it.titlecase() } }
        if (name.count { it.isLetter() } < 3) return null
        return name to ctx
    }

    internal fun looksLikeAddress(s: String) = addressRe.containsMatchIn(s)

    // ---------- dictionnaire ----------

    private val landmarks = mapOf(
        "tour eiffel" to PlaceCategory.MONUMENT, "louvre" to PlaceCategory.MUSEUM, "colisee" to PlaceCategory.MONUMENT,
        "sagrada familia" to PlaceCategory.MONUMENT, "machu picchu" to PlaceCategory.MONUMENT, "grand canyon" to PlaceCategory.NATURE,
        "mont saint michel" to PlaceCategory.MONUMENT, "versailles" to PlaceCategory.MONUMENT, "disneyland paris" to PlaceCategory.ATTRACTION,
        "santa luzia" to PlaceCategory.VIEWPOINT, "yosemite" to PlaceCategory.NATURE, "dolomites" to PlaceCategory.NATURE,
        "etretat" to PlaceCategory.NATURE, "cinque terre" to PlaceCategory.NATURE, "lac de come" to PlaceCategory.NATURE,
        "trastevere" to PlaceCategory.CITY, "montmartre" to PlaceCategory.CITY, "le marais" to PlaceCategory.CITY, "alfama" to PlaceCategory.CITY,
        "belem" to PlaceCategory.CITY, "brooklyn" to PlaceCategory.CITY, "manhattan" to PlaceCategory.CITY, "hollywood" to PlaceCategory.CITY,
        "chamonix" to PlaceCategory.CITY, "annecy" to PlaceCategory.CITY, "biarritz" to PlaceCategory.CITY, "oia" to PlaceCategory.CITY,
    )
    private val venueLandmarks = setOf("tour eiffel", "louvre", "colisee", "sagrada familia", "machu picchu", "mont saint michel", "versailles", "disneyland paris", "santa luzia")

    /** Genre et coordonnées d'un nom connu du dictionnaire ; null s'il est inconnu. */
    internal fun areaInfo(name: String, gaz: Gazetteer?): Triple<PlaceKind, PlaceCategory, Place>? {
        gaz ?: return null
        val p = gaz.lookup(name) ?: return null
        val kind = gaz.kindOf(name) ?: return null
        return when (kind) {
            Gazetteer.KIND_CITY -> Triple(PlaceKind.AREA, PlaceCategory.CITY, p)
            Gazetteer.KIND_COUNTRY -> Triple(PlaceKind.AREA, PlaceCategory.COUNTRY, p)
            else -> {
                val k = Gazetteer.normalize(p.name)
                val cat = landmarks[k] ?: PlaceCategory.REGION
                Triple(if (k in venueLandmarks) PlaceKind.VENUE else PlaceKind.AREA, cat, p)
            }
        }
    }

    private fun hitKind(h: Gazetteer.Hit): Pair<PlaceKind, PlaceCategory> = when (h.kind) {
        Gazetteer.KIND_CITY -> PlaceKind.AREA to PlaceCategory.CITY
        Gazetteer.KIND_COUNTRY -> PlaceKind.AREA to PlaceCategory.COUNTRY
        else -> {
            val k = Gazetteer.normalize(h.place.name)
            (if (k in venueLandmarks) PlaceKind.VENUE else PlaceKind.AREA) to (landmarks[k] ?: PlaceCategory.REGION)
        }
    }

    private fun areaHitFor(name: String, gaz: Gazetteer, pos: Int): Gazetteer.Hit? {
        val p = gaz.lookup(name) ?: return null
        val kind = gaz.kindOf(name) ?: return null
        return Gazetteer.Hit(p, kind, pos, pos, hashtag = false, cued = true, population = 0)
    }

    // ---------- fusion ----------

    private fun finish(raws: List<Raw>, areaHits: List<Gazetteer.Hit>, folded: String): List<PlaceCandidate> {
        val sorted = raws.sortedBy { it.start }
        val merged = ArrayList<Raw>()
        for (r in sorted) {
            val k = PlaceCandidate.keyOf(r.name)
            if (k.length < 2) continue
            val i = merged.indexOfFirst { sameKey(PlaceCandidate.keyOf(it.name), k) || samePlace(it.name, r.name) }
            if (i < 0) { merged += r; continue }
            val a = merged[i]
            val keepName = when {
                a.source == PlaceSource.TIKTOK_POI || a.source == PlaceSource.PAGE -> a.name
                a.fromHandle && !r.fromHandle -> r.name
                else -> a.name
            }
            merged[i] = a.copy(
                name = keepName,
                confidence = maxOf(a.confidence, r.confidence).let { if (a.source != r.source) minOf(0.95f, it + 0.05f) else it },
                address = a.address.ifBlank { r.address },
                lat = a.lat ?: r.lat, lon = if (a.lat != null) a.lon else r.lon,
                category = if (a.category == PlaceCategory.OTHER) r.category else a.category,
                context = a.context ?: r.context,
                kind = if (a.lat == null && r.lat != null) r.kind else a.kind,
                fromHandle = a.fromHandle && r.fromHandle,
                source = if (a.source == PlaceSource.TIKTOK_POI || a.source == PlaceSource.PAGE) a.source else if (a.fromHandle && !r.fromHandle) r.source else a.source,
            )
        }

        // contexte : la ville citée juste avant (sinon la première du texte), à défaut un pays
        val cities = (areaHits.filter { !it.isCountry } + merged.filter { it.kind == PlaceKind.AREA && it.category != PlaceCategory.COUNTRY && it.lat != null }
            .map { Gazetteer.Hit(Place(it.name, lat = it.lat, lon = it.lon), Gazetteer.KIND_CITY, it.start, it.end, false, false, 0) })
            .sortedBy { it.start }
        val countries = areaHits.filter { it.isCountry }.sortedBy { it.start }
        fun nearest(list: List<Gazetteer.Hit>, pos: Int) = list.lastOrNull { it.start < pos } ?: list.firstOrNull()

        return merged.asSequence()
            .filter { it.confidence >= 0.3f }
            .take(MAX)
            .map { r ->
                val ctx: Gazetteer.Hit? = if (r.kind == PlaceKind.VENUE) r.context ?: nearest(cities, r.start) ?: nearest(countries, r.start)
                else r.context?.takeIf { Gazetteer.normalize(it.place.name) != Gazetteer.normalize(r.name) }
                PlaceCandidate(
                    name = r.name, address = r.address, lat = r.lat, lon = r.lon, kind = r.kind, confidence = r.confidence,
                    source = r.source, context = ctx?.place?.takeIf { PlaceCandidate.keyOf(it.name) != PlaceCandidate.keyOf(r.name) },
                    contextIsCountry = ctx?.isCountry == true,
                    category = r.category.takeIf { it != PlaceCategory.OTHER } ?: if (r.kind == PlaceKind.AREA) PlaceCategory.CITY else PlaceCategory.OTHER,
                    position = r.start,
                )
            }.toList()
    }

    private val kindWords = Regex("\\b(pizzeria|restaurant|ristorante|gelateria|trattoria|osteria|cafe|caffe|bar|bistrot|bistro|brasserie)\\b")

    /** Le même lieu dit ou écrit autrement : sans son genre (« Emma » / « Emma Pizzeria »), ou à une lettre près. */
    private fun samePlace(a: String, b: String): Boolean {
        val x = Gazetteer.normalize(a).replace(kindWords, "").replace(" ", "")
        val y = Gazetteer.normalize(b).replace(kindWords, "").replace(" ", "")
        if (x.length >= 4 && x == y) return true
        val slack = if (minOf(x.length, y.length) >= 11) 2 else 1
        return minOf(x.length, y.length) >= 7 && FuzzySearch.distance(x, y, slack) <= slack
    }

    /** Mêmes lettres, ou l'un commence par l'autre (« Tonnarello » / « @tonnarelloroma »). */
    private fun sameKey(a: String, b: String): Boolean {
        if (a == b) return true
        val (short, long) = if (a.length <= b.length) a to b else b to a
        return short.length >= 5 && long.startsWith(short)
    }

    private const val MAX = 20
}
