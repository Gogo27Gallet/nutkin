package app.nutkin.core

/** Collections proposées au départ. Chacune répond à une envie de l'onboarding ; « En vrac » reçoit le reste. */
object DefaultCollections {
    /** [parent] : pour une catégorie à la demande, la playlist de départ qui reçoit ses vidéos tant qu'elle n'existe pas (ou plus). */
    data class Def(val key: String, val name: String, val emoji: String, val goal: String, val hint: String, val parent: String = "")

    val goals = listOf(
        Def("cuisine", "À cuisiner", "🍝", "Des recettes", "Plats, desserts, batch cooking"),
        Def("escapades", "Escapades", "🧳", "Des idées de voyage", "Villes, spots, itinéraires"),
        Def("tables", "Bonnes tables", "🍷", "Restos, bars, cafés", "Les adresses à tester"),
        Def("mouvement", "En mouvement", "🏃", "Sport et bien-être", "Séances, routines, conseils"),
        Def("inspirations", "Inspirations", "💡", "Idées, déco, DIY", "Pour la maison et au-delà"),
        Def("style", "Style", "👗", "Mode et beauté", "Looks, soins, tendances"),
    )

    /** Toujours créées, même si l'onboarding n'a retenu qu'une envie : celles choisies passent en premier. */
    val extras = listOf(
        Def("culture", "À voir et à écouter", "🎬", "", "Livres, expos, spectacles, podcasts"),
        Def("apprendre", "À apprendre", "🧠", "", "Tutos, idées, savoir-faire"),
        Def("shopping", "Bons plans", "🛍️", "", "Trouvailles à acheter"),
    )

    /** Clés des playlists créées au départ (toujours les mêmes, quel que soit l'ordre choisi). */
    val seededKeys: List<String> get() = (goals + extras).map { it.key }

    /**
     * Catégories créées à la demande : jamais au départ, seulement quand une vidéo partagée s'y range avec un indice net
     * (hashtag, expression ou plusieurs mots ; voir [Playlists.suggest]). Elle apparaît alors dans la liste, avant « En vrac ».
     */
    val onDemand = listOf(
        Def("musique", "Musique", "🎵", "", "Clips, concerts, instruments, DJ", parent = "culture"),
        Def("cinema", "Films et séries", "🎞️", "", "Films, séries, anime", parent = "culture"),
        Def("gaming", "Gaming", "🎮", "", "Jeux vidéo, consoles, jeux de société", parent = "culture"),
        Def("humour", "Pour rire", "😂", "", "Sketchs, memes, stand-up", parent = "culture"),
        Def("animaux", "Animaux", "🐶", "", "Chiens, chats et compagnie"),
        Def("famille", "Famille", "👶", "", "Bébé, enfants, grossesse, parentalité"),
        Def("auto", "Auto-moto", "🚗", "", "Voitures, motos, mécanique"),
        Def("tech", "Tech", "💻", "", "Gadgets, smartphones, IA, code", parent = "apprendre"),
        Def("argent", "Argent", "💰", "", "Finances, investissement, business", parent = "apprendre"),
        Def("sante", "Santé", "🩺", "", "Santé, médecine, psycho, sommeil", parent = "mouvement"),
        Def("nature", "Nature et jardin", "🌿", "", "Plantes, jardin, écologie", parent = "inspirations"),
        Def("danse", "Danse", "💃", "", "Chorés, cours, tendances", parent = "mouvement"),
        Def("art", "Art et créa", "🎨", "", "Dessin, photo, artisanat", parent = "inspirations"),
        Def("actu", "Actu et histoire", "📰", "", "Actualité, société, histoire", parent = "apprendre"),
        Def("spiritualite", "Spiritualité", "✨", "", "Religion, astrologie, méditation", parent = "apprendre"),
        Def("evenements", "Fêtes et mariage", "🎉", "", "Mariage, anniversaires, fêtes", parent = "inspirations"),
    )

    /** Toutes les playlists de départ, celles choisies d'abord. */
    fun ordered(chosen: Collection<String>): List<Def> {
        val picked = goals.filter { it.key in chosen }.ifEmpty { goals.filter { it.key in fallbackKeys } }
        return picked + (goals - picked.toSet()) + extras
    }

    /** Courte description d'une playlist de départ, donnée à l'IA pour qu'elle comprenne l'intention. */
    fun hintFor(slug: String): String = (goals + extras + onDemand).firstOrNull { it.key == slug }?.hint.orEmpty()

    val inbox = Def("vrac", "En vrac", "📥", "", "")
    const val INBOX_POSITION = 999

    /** Sans réponse à l'onboarding (ou partage avant la fin), on part sur ces quatre-là. */
    val fallbackKeys = listOf("cuisine", "escapades", "tables", "inspirations")

    val emojiChoices = listOf("🍝", "🧳", "🍷", "🏃", "💡", "👗", "🎬", "🎵", "📚", "🌿", "🎁", "🏠", "☕", "🍰", "🏖️", "🎨", "💪", "🐶", "🛍️", "✨")
}
