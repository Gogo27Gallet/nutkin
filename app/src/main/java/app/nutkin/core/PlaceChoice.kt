package app.nutkin.core

/** Où en est le géocodage d'un lieu proposé. */
enum class PlaceStatus { LOADING, DONE, FAILED }

/**
 * Un lieu proposé dans la feuille de partage : la proposition, cochée ou non, et l'état de son géocodage.
 * [userSet] : l'utilisateur l'a coché/décoché lui-même (on ne revient plus sur son choix).
 */
data class PlaceChoice(
    val candidate: PlaceCandidate,
    val selected: Boolean,
    val status: PlaceStatus = PlaceStatus.LOADING,
    val userSet: Boolean = false,
) {
    val key: String get() = candidate.key
    val name: String get() = candidate.name
    val category: PlaceCategory get() = candidate.displayCategory
    val emoji: String get() = category.emoji
    val photoUrl: String? get() = candidate.details?.photoUrl
    val located: Boolean get() = candidate.located

    /** « Restaurant · Trastevere, Rome » : genre, puis adresse ou ville du texte. */
    val subtitle: String get() {
        val where = candidate.details?.address?.takeIf { it.isNotBlank() }?.let { shortAddress(it) }
            ?: candidate.address.takeIf { it.isNotBlank() }
            ?: candidate.context?.name
        return listOfNotNull(category.label, where).joinToString(" · ")
    }

    private fun shortAddress(a: String): String = a.split(", ").take(2).joinToString(", ")
}

/** Règles de la liste de lieux de la feuille de partage, sans Android (testables en JVM). */
object PlaceChoices {

    /** Propositions → choix, avec la sélection par défaut de [PlaceExtractor.defaultSelection]. */
    fun fromCandidates(candidates: List<PlaceCandidate>): List<PlaceChoice> {
        val sel = PlaceExtractor.defaultSelection(candidates)
        return candidates.mapIndexed { i, c -> PlaceChoice(c, sel[i], initialStatus(c)) }
    }

    private fun initialStatus(c: PlaceCandidate) = when {
        c.details != null -> PlaceStatus.DONE
        else -> PlaceStatus.LOADING
    }

    /**
     * Ajoute les nouvelles propositions (aperçu arrivé après la légende partagée) sans perdre l'état des anciennes :
     * même clé = même lieu (on garde le géocodage déjà fait et le choix de l'utilisateur). Les lieux retirés
     * ([removed], par clé) ne reviennent pas. La sélection par défaut est recalculée pour ce que l'utilisateur
     * n'a pas touché.
     */
    fun merge(old: List<PlaceChoice>, fresh: List<PlaceCandidate>, removed: Set<String> = emptySet()): List<PlaceChoice> {
        val out = old.toMutableList()
        for (c in fresh) {
            if (c.key in removed) continue
            val i = out.indexOfFirst { it.key == c.key || similarKey(it.key, c.key) }
            if (i >= 0) {
                val o = out[i]
                // une meilleure source (balise TikTok, coordonnées) complète l'ancienne proposition
                val better = o.candidate.copy(
                    address = o.candidate.address.ifBlank { c.address },
                    lat = o.candidate.lat ?: c.lat, lon = if (o.candidate.lat != null) o.candidate.lon else c.lon,
                    context = o.candidate.context ?: c.context,
                    confidence = maxOf(o.candidate.confidence, c.confidence),
                    category = if (o.candidate.category == PlaceCategory.OTHER) c.category else o.candidate.category,
                )
                out[i] = o.copy(candidate = better)
            } else {
                out += PlaceChoice(c, selected = false, status = initialStatus(c))
            }
        }
        return reselect(out)
    }

    /** Recalcule la sélection par défaut des choix que l'utilisateur n'a pas touchés. */
    fun reselect(list: List<PlaceChoice>): List<PlaceChoice> {
        val sel = PlaceExtractor.defaultSelection(list.map { it.candidate })
        return list.mapIndexed { i, c -> if (c.userSet) c else c.copy(selected = sel[i]) }
    }

    private fun similarKey(a: String, b: String): Boolean {
        val (s, l) = if (a.length <= b.length) a to b else b to a
        return s.length >= 5 && l.startsWith(s)
    }

    fun toggle(list: List<PlaceChoice>, index: Int): List<PlaceChoice> =
        list.mapIndexed { i, c -> if (i == index) c.copy(selected = !c.selected, userSet = true) else c }

    fun remove(list: List<PlaceChoice>, index: Int): List<PlaceChoice> = list.filterIndexed { i, _ -> i != index }

    /** Lieu cherché à la main : ajouté coché, en tête des lieux ajoutés (ou remplace le même lieu). */
    fun add(list: List<PlaceChoice>, candidate: PlaceCandidate): List<PlaceChoice> {
        // même placé (résultat de recherche), un lieu précis gagne à être enrichi (genre, horaires, photo)
        val status = if (candidate.details != null) PlaceStatus.DONE else PlaceStatus.LOADING
        val choice = PlaceChoice(candidate, selected = true, status = status, userSet = true)
        val i = list.indexOfFirst { it.key == candidate.key }
        return if (i >= 0) list.toMutableList().also { it[i] = choice } else list + choice
    }

    /** Résultat du géocodage du lieu de clé [key]. */
    fun apply(list: List<PlaceChoice>, key: String, result: EnrichResult): List<PlaceChoice> = list.map { c ->
        if (c.key != key) c else when (result) {
            is EnrichResult.Found -> c.copy(candidate = c.candidate.withDetails(result.details), status = PlaceStatus.DONE)
            EnrichResult.NotFound -> c.copy(status = PlaceStatus.FAILED)
            // pas de réseau : le travail de fond s'en chargera après l'enregistrement
            EnrichResult.Offline -> c.copy(status = PlaceStatus.FAILED)
        }
    }

    /** « On a trouvé 4 lieux » (lieux cochés, sinon tous) ; null s'il n'y a rien. */
    fun summary(list: List<PlaceChoice>): String? {
        if (list.isEmpty()) return null
        val n = list.count { it.selected }.takeIf { it > 0 } ?: list.size
        return if (n == 1) tr("On a trouvé 1 lieu", "Found 1 place") else tr("On a trouvé $n lieux", "Found $n places")
    }

    /** Lieux à enregistrer : les cochés, dans l'ordre affiché. */
    fun selected(list: List<PlaceChoice>): List<PlaceCandidate> = list.filter { it.selected }.map { it.candidate }
}
