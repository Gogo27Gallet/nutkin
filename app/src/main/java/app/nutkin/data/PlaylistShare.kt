package app.nutkin.data

/** Mise en forme d'une playlist pour la partager (texte lisible partout : messages, mail, notes). */
object PlaylistShare {
    const val MAX_ITEMS = 200
    const val SITE = "https://nutkin-login.netlify.app"

    /** [places] : lieux de chaque sauvegarde (id → lieux) ; sans, seul le lieu principal est cité. */
    fun text(name: String, emoji: String, saves: List<SaveEntity>, places: Map<Long, List<SavePlaceEntity>> = emptyMap()): String = buildString {
        val n = saves.size
        append(emoji.ifBlank { "📁" }).append(' ').append(name).append(" · ").append(app.nutkin.core.plural(n, "$n trouvaille", "$n trouvailles", "$n find", "$n finds")).append('\n')
        append(app.nutkin.core.tr("Rangé avec Nutkin\n", "Saved with Nutkin\n"))
        saves.take(MAX_ITEMS).forEachIndexed { i, s ->
            append('\n').append(i + 1).append(". ").append(label(s))
            if (s.author.isNotBlank()) append(" · ").append(if (s.author.startsWith("@")) s.author else "@" + s.author)
            append('\n').append("   ").append(s.url).append('\n')
            val list = places[s.id].orEmpty()
            if (list.isNotEmpty()) list.forEach { p ->
                append("   ").append(p.emoji.ifBlank { "📍" }).append(' ').append(p.name)
                if (p.address.isNotBlank() && p.address != p.name) append(" · ").append(p.address.split(", ").take(2).joinToString(", "))
                append('\n')
            } else if (s.hasPlace) append("   📍 ").append(s.placeName).append('\n')
        }
        if (n > MAX_ITEMS) append("\n… et ${n - MAX_ITEMS} autres\n")
        append("\nNutkin · Garde tout. Retrouve tout. ").append(SITE)
    }

    /** Markdown (Notion, Obsidian…) : une liste de liens. */
    fun markdown(name: String, emoji: String, saves: List<SaveEntity>, places: Map<Long, List<SavePlaceEntity>> = emptyMap()): String = buildString {
        append("# ").append(emoji).append(' ').append(name).append("\n\n")
        saves.forEach { s ->
            append("- [").append(label(s).replace("]", "\\]")).append("](").append(s.url).append(')')
            val list = places[s.id].orEmpty()
            if (list.isNotEmpty()) {
                append('\n')
                list.forEach { p ->
                    append("  - ").append(p.emoji.ifBlank { "📍" }).append(' ')
                    if (p.located) append('[').append(p.name.replace("]", "\\]")).append("](https://www.openstreetmap.org/?mlat=").append(p.lat).append("&mlon=").append(p.lon).append("#map=18/").append(p.lat).append('/').append(p.lon).append(')')
                    else append(p.name)
                    if (p.address.isNotBlank() && p.address != p.name) append(" · ").append(p.address)
                    append('\n')
                }
            } else {
                if (s.hasPlace) append(" · 📍 ").append(s.placeName)
                append('\n')
            }
        }
    }

    /**
     * CSV (tableur) : une ligne par lieu (une vidéo à 4 adresses donne 4 lignes), une ligne sans lieu sinon.
     * Colonnes : titre, lien, plateforme, auteur, lieu, catégorie, adresse, latitude, longitude, note, date.
     */
    fun csv(saves: List<SaveEntity>, places: Map<Long, List<SavePlaceEntity>> = emptyMap()): String = buildString {
        append(app.nutkin.core.tr("titre,lien,plateforme,auteur,lieu,catégorie,adresse,latitude,longitude,note,date\n", "title,link,platform,author,place,category,address,latitude,longitude,note,date\n"))
        saves.forEach { s ->
            val date = java.time.Instant.ofEpochMilli(s.createdAt).toString()
            val list = places[s.id].orEmpty()
            val rows = if (list.isNotEmpty()) list.map { p ->
                listOf(label(s), s.url, s.platform, s.author, p.name, p.label, p.address, p.lat?.toString().orEmpty(), p.lon?.toString().orEmpty(), listOf(s.note, p.note).filter { it.isNotBlank() }.joinToString(" · "), date)
            } else listOf(
                listOf(label(s), s.url, s.platform, s.author, s.placeName, "", s.placeAddress, s.lat?.toString().orEmpty(), s.lon?.toString().orEmpty(), s.note, date),
            )
            rows.forEach { r ->
                r.joinTo(this, ",") { "\"" + it.replace("\"", "\"\"") + "\"" }
                append('\n')
            }
        }
    }

    private fun label(s: SaveEntity): String =
        s.title.ifBlank { s.caption.lineSequence().firstOrNull().orEmpty() }.trim().take(90).ifBlank { s.url.removePrefix("https://").removePrefix("www.").substringBefore('/') }
}
