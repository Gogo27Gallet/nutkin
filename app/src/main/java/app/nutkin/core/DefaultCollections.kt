package app.nutkin.core

/** Collections proposées au départ. Chacune répond à une envie de l'onboarding ; « En vrac » reçoit le reste. */
object DefaultCollections {
    /** [parent] : pour une catégorie à la demande, la playlist de départ qui reçoit ses vidéos tant qu'elle n'existe pas (ou plus). */
    data class Def(val key: String, val name: String, val emoji: String, val goal: String, val hint: String, val parent: String = "")

    val goals get() = listOf(
        Def("cuisine", tr("À cuisiner", "To cook"), "🍝", tr("Des recettes", "Recipes"), tr("Plats, desserts, batch cooking", "Mains, desserts, meal prep")),
        Def("escapades", tr("Escapades", "Getaways"), "🧳", tr("Des idées de voyage", "Travel ideas"), tr("Villes, spots, itinéraires", "Cities, spots, itineraries")),
        Def("tables", tr("Bonnes tables", "Good eats"), "🍷", tr("Restos, bars, cafés", "Restaurants, bars, cafés"), tr("Les adresses à tester", "Places to try")),
        Def("mouvement", tr("En mouvement", "On the move"), "🏃", tr("Sport et bien-être", "Fitness & wellness"), tr("Séances, routines, conseils", "Workouts, routines, tips")),
        Def("inspirations", tr("Inspirations", "Inspiration"), "💡", tr("Idées, déco, DIY", "Ideas, decor, DIY"), tr("Pour la maison et au-delà", "For the home and beyond")),
        Def("style", "Style", "👗", tr("Mode et beauté", "Fashion & beauty"), tr("Looks, soins, tendances", "Looks, skincare, trends")),
    )

    /** Toujours créées, même si l'onboarding n'a retenu qu'une envie : celles choisies passent en premier. */
    val extras get() = listOf(
        Def("culture", tr("À voir et à écouter", "To watch & listen"), "🎬", "", tr("Livres, expos, spectacles, podcasts", "Books, shows, exhibitions, podcasts")),
        Def("apprendre", tr("À apprendre", "To learn"), "🧠", "", tr("Tutos, idées, savoir-faire", "Tutorials, ideas, know-how")),
        Def("shopping", tr("Bons plans", "Good deals"), "🛍️", "", tr("Trouvailles à acheter", "Finds to buy")),
    )

    /** Clés des playlists créées au départ (toujours les mêmes, quel que soit l'ordre choisi). */
    val seededKeys: List<String> get() = (goals + extras).map { it.key }

    /**
     * Catégories créées à la demande : jamais au départ, seulement quand une vidéo partagée s'y range avec un indice net
     * (hashtag, expression ou plusieurs mots ; voir [Playlists.suggest]). Elle apparaît alors dans la liste, avant « En vrac ».
     */
    val onDemand get() = listOf(
        Def("musique", tr("Musique", "Music"), "🎵", "", tr("Clips, concerts, instruments, DJ", "Music videos, concerts, instruments, DJ"), parent = "culture"),
        Def("cinema", tr("Films et séries", "Movies & shows"), "🎞️", "", tr("Films, séries, anime", "Movies, series, anime"), parent = "culture"),
        Def("gaming", "Gaming", "🎮", "", tr("Jeux vidéo, consoles, jeux de société", "Video games, consoles, board games"), parent = "culture"),
        Def("humour", tr("Pour rire", "For laughs"), "😂", "", tr("Sketchs, memes, stand-up", "Sketches, memes, stand-up"), parent = "culture"),
        Def("animaux", tr("Animaux", "Pets"), "🐶", "", tr("Chiens, chats et compagnie", "Dogs, cats and friends")),
        Def("famille", tr("Famille", "Family"), "👶", "", tr("Bébé, enfants, grossesse, parentalité", "Baby, kids, pregnancy, parenting")),
        Def("auto", tr("Auto-moto", "Cars & bikes"), "🚗", "", tr("Voitures, motos, mécanique", "Cars, motorbikes, mechanics")),
        Def("tech", "Tech", "💻", "", tr("Gadgets, smartphones, IA, code", "Gadgets, smartphones, AI, code"), parent = "apprendre"),
        Def("argent", tr("Argent", "Money"), "💰", "", tr("Finances, investissement, business", "Finance, investing, business"), parent = "apprendre"),
        Def("sante", tr("Santé", "Health"), "🩺", "", tr("Santé, médecine, psycho, sommeil", "Health, medicine, psychology, sleep"), parent = "mouvement"),
        Def("nature", tr("Nature et jardin", "Nature & garden"), "🌿", "", tr("Plantes, jardin, écologie", "Plants, gardening, ecology"), parent = "inspirations"),
        Def("danse", tr("Danse", "Dance"), "💃", "", tr("Chorés, cours, tendances", "Choreos, classes, trends"), parent = "mouvement"),
        Def("art", tr("Art et créa", "Art & crafts"), "🎨", "", tr("Dessin, photo, artisanat", "Drawing, photography, crafts"), parent = "inspirations"),
        Def("actu", tr("Actu et histoire", "News & history"), "📰", "", tr("Actualité, société, histoire", "News, society, history"), parent = "apprendre"),
        Def("spiritualite", tr("Spiritualité", "Spirituality"), "✨", "", tr("Religion, astrologie, méditation", "Religion, astrology, meditation"), parent = "apprendre"),
        Def("evenements", tr("Fêtes et mariage", "Parties & weddings"), "🎉", "", tr("Mariage, anniversaires, fêtes", "Weddings, birthdays, parties"), parent = "inspirations"),
    )

    /** Toutes les playlists de départ, celles choisies d'abord. */
    fun ordered(chosen: Collection<String>): List<Def> {
        val picked = goals.filter { it.key in chosen }.ifEmpty { goals.filter { it.key in fallbackKeys } }
        return picked + (goals - picked.toSet()) + extras
    }

    /** Courte description d'une playlist de départ, donnée à l'IA pour qu'elle comprenne l'intention. */
    fun hintFor(slug: String): String = (goals + extras + onDemand).firstOrNull { it.key == slug }?.hint.orEmpty()

    val inbox get() = Def("vrac", tr("En vrac", "Unsorted"), "📥", "", "")
    const val INBOX_POSITION = 999

    /** Sans réponse à l'onboarding (ou partage avant la fin), on part sur ces quatre-là. */
    val fallbackKeys = listOf("cuisine", "escapades", "tables", "inspirations")

    val emojiChoices = listOf("🍝", "🧳", "🍷", "🏃", "💡", "👗", "🎬", "🎵", "📚", "🌿", "🎁", "🏠", "☕", "🍰", "🏖️", "🎨", "💪", "🐶", "🛍️", "✨")
}
