package app.nutkin.ui

import app.nutkin.core.Lang
import app.nutkin.core.tr
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.nutkin.core.DefaultCollections
import app.nutkin.core.Place
import app.nutkin.core.Platform
import app.nutkin.data.CollectionWithCount
import app.nutkin.data.Draft
import app.nutkin.data.MetaStatus
import app.nutkin.data.SaveEntity
import app.nutkin.data.SaveRepository
import app.nutkin.R
import app.nutkin.ui.theme.NK
import app.nutkin.ui.theme.ThemeMode
import app.nutkin.ui.theme.Theming
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

/**
 * État propre à l'interface (premiers pas, astuces vues, étapes fêtées, recherches récentes).
 * Rangé à part des réglages de l'app (fichier « nutkin_ui ») et observable par Compose.
 */
class UiPrefs private constructor(val app: Context) {
    private val sp = app.getSharedPreferences("nutkin_ui", Context.MODE_PRIVATE)

    private inner class Flag(private val key: String) : ReadWriteProperty<Any?, Boolean> {
        private val state = mutableStateOf(sp.getBoolean(key, false))
        override fun getValue(thisRef: Any?, property: KProperty<*>) = state.value
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: Boolean) {
            state.value = value; sp.edit().putBoolean(key, value).apply()
        }
    }

    private inner class Words(private val key: String) : ReadWriteProperty<Any?, List<String>> {
        private val state = mutableStateOf(sp.getString(key, "").orEmpty().split('\n').filter { it.isNotBlank() })
        override fun getValue(thisRef: Any?, property: KProperty<*>) = state.value
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: List<String>) {
            state.value = value; sp.edit().putString(key, value.joinToString("\n")).apply()
        }
    }

    /** Carte « Pour bien démarrer » fermée. */
    var checklistDismissed by Flag("checklist_dismissed")
    /** L'onglet Carte a été ouvert au moins une fois (étape de la carte « Pour bien démarrer »). */
    var mapVisited by Flag("map_visited")
    var coachMapSeen by Flag("coach_map")
    var coachAutoSortSeen by Flag("coach_autosort")
    var coachSwipeSeen by Flag("coach_swipe")
    /** Étapes déjà fêtées : « 1 », « 5 », « 10 », « 25 », « map ». */
    var celebrated by Words("celebrated")
    var recentSearches by Words("recent_searches")
    /** Trouvailles déjà resurgies (« Tu avais gardé ça »), pour ne pas reproposer la même. */
    var rediscovered by Words("rediscovered")
    /** Choix du jour : « jour:id » (id -1 = carte fermée pour aujourd'hui). */
    var rediscoverPick: String
        get() = rediscoverPickState.value
        set(v) { rediscoverPickState.value = v; sp.edit().putString("rediscover_pick", v).apply() }
    private val rediscoverPickState = mutableStateOf(sp.getString("rediscover_pick", "").orEmpty())

    /** Astuce « Active l'IA dans Profil » fermée (feuille de partage). */
    var aiHintSeen by Flag("ai_hint_seen")
    /** Jour (epoch / 86 400 000) où « Quota d'analyses atteint » a été montré : une fois par jour. */
    var aiQuotaShownDay: String
        get() = aiQuotaState.value
        set(v) { aiQuotaState.value = v; sp.edit().putString("ai_quota_day", v).apply() }
    private val aiQuotaState = mutableStateOf(sp.getString("ai_quota_day", "").orEmpty())

    /** Trouvailles gardées dans « Nettoyer » : on ne les repropose pas. */
    var cleanKept by Words("clean_kept")

    /** Recherches épinglées (« lieu:Lisbonne #brunch tri:az ») : texte et filtres, rejouables d'un tap. */
    var pinnedSearches by Words("pinned_searches")

    fun togglePinned(spec: String): Boolean {
        val t = spec.trim()
        if (t.isEmpty()) return false
        val on = pinnedSearches.none { it.equals(t, ignoreCase = true) }
        pinnedSearches = if (on) (listOf(t) + pinnedSearches).take(12) else pinnedSearches.filterNot { it.equals(t, ignoreCase = true) }
        return on
    }

    /** Apparence choisie dans Profil. Appliquée tout de suite, sans redémarrer. */
    var themeMode: ThemeMode
        get() = themeState.value
        set(v) {
            themeState.value = v
            sp.edit().putString("theme_mode", v.name).apply()
            NK.mode = v
            Theming.applyNightMode(app, v)
        }
    private val themeState = mutableStateOf(
        ThemeMode.entries.firstOrNull { it.name == sp.getString("theme_mode", null) } ?: ThemeMode.Light, // clair par défaut : crème et noisette, c'est l'identité de Nutkin
    )

    /** Langue choisie dans Profil : "fr", "en", ou null pour suivre le téléphone. Appliquée tout de suite. */
    var language: String?
        get() = languageState.value
        set(v) {
            languageState.value = v
            sp.edit().putString("language", v).apply()
            Lang.apply(v)
        }
    private val languageState = mutableStateOf(sp.getString("language", null)?.takeIf { it == "fr" || it == "en" })

    fun addRecentSearch(q: String) {
        val t = q.trim()
        if (t.length < 2) return
        recentSearches = (listOf(t) + recentSearches.filterNot { it.equals(t, ignoreCase = true) }).take(6)
    }

    /** Rejoue les astuces et la carte « Pour bien démarrer » (depuis Profil). */
    fun replayTips() { coachMapSeen = false; coachAutoSortSeen = false; coachSwipeSeen = false; checklistDismissed = false }

    fun clear() {
        // l'apparence et la langue ne sont pas des données personnelles : elles survivent à « Supprimer mes données »
        val theme = themeState.value
        sp.edit().clear().putString("theme_mode", theme.name).putString("language", languageState.value).apply()
        instance = null
    }

    companion object {
        // Contexte d'application seulement (jamais une activité) : pas de fuite.
        @android.annotation.SuppressLint("StaticFieldLeak")
        @Volatile private var instance: UiPrefs? = null
        fun get(context: Context): UiPrefs {
            val app = context.applicationContext
            return instance?.takeIf { it.app === app } ?: synchronized(this) {
                instance?.takeIf { it.app === app } ?: UiPrefs(app).also { instance = it }
            }
        }
    }
}

val Context.uiPrefs: UiPrefs get() = UiPrefs.get(this)

fun isUserPlaylist(c: CollectionWithCount) = c.slug.isBlank() && c.position != DefaultCollections.INBOX_POSITION

// ---------- exemples ----------

/**
 * Jeu d'exemples : de vraies photos (licence Unsplash), des lieux réels, rangés dans tes playlists.
 * Marqués « Exemple » partout, retirés d'un tap, et retirés d'eux-mêmes dès ta première vraie trouvaille.
 */
object Examples {
    const val PREFIX = "https://nutkin.app/exemple/"

    private data class Ex(val photo: String, val slug: String, val platform: Platform, val title: String, val caption: String, val author: String, val place: Place)

    private val set get() = listOf(
        Ex("pasta", "cuisine", Platform.TikTok, tr("Pâtes crémeuses au citron en 15 min", "Creamy lemon pasta in 15 min"), tr("Le plat du soir quand on n'a rien prévu #recette #pates", "The weeknight dinner when you've planned nothing #recipe #pasta"), tr("@cuisinefacile", "@easycooking"), Place("Rome", tr("Italie", "Italy"), 41.9028, 12.4964)),
        Ex("lisbon", "escapades", Platform.Instagram, tr("Lisbonne en 3 jours : mon itinéraire", "Lisbon in 3 days: my itinerary"), tr("Miradouros, pastéis et tram 28 #voyage", "Miradouros, pastéis and tram 28 #travel"), tr("@petitsvoyages", "@littletrips"), Place(tr("Lisbonne", "Lisbon"), "Portugal", 38.7223, -9.1393)),
        Ex("table", "tables", Platform.TikTok, tr("Le bistrot qu'on garde pour nous", "The bistro we keep to ourselves"), tr("Réservez, c'est petit #restaurant", "Book ahead, it's tiny #restaurant"), tr("@parisgourmand", "@parisfoodie"), Place(tr("Paris 11e", "Paris 11th"), "Paris, France", 48.8589, 2.3796)),
        Ex("run", "mouvement", Platform.YouTube, tr("Ton premier 5 km en 4 semaines", "Your first 5K in 4 weeks"), tr("Trois sorties par semaine, pas plus #running", "Three runs a week, no more #running"), tr("@courirlibre", "@runfree"), Place("Bordeaux", "France", 44.8378, -0.5792)),
        Ex("coffee", "inspirations", Platform.TikTok, tr("Latte art maison en 2 minutes", "Homemade latte art in 2 minutes"), tr("Sans machine pro #diy #cafe", "No fancy machine #diy #coffee"), tr("@cafedumatin", "@morningcoffee"), Place("Lyon", "France", 45.7640, 4.8357)),
        Ex("style", "style", Platform.Instagram, tr("Une garde-robe en 12 pièces", "A 12-piece wardrobe"), tr("Le minimalisme sans s'ennuyer #mode", "Minimalism without the boring #fashion"), tr("@dressingminimal", "@minimalcloset"), Place("Marseille", "France", 43.2965, 5.3698)),
        Ex("roadtrip", "escapades", Platform.YouTube, tr("Road trip sur la côte basque", "Road trip along the Basque coast"), tr("Cinq étapes entre Biarritz et Saint-Jean-de-Luz #roadtrip", "Five stops between Biarritz and Saint-Jean-de-Luz #roadtrip"), tr("@petitsvoyages", "@littletrips"), Place("Biarritz", "France", 43.4832, -1.5586)),
    )

    fun photoRes(save: SaveEntity): Int? = if (!save.isExample) null else when (save.url.removePrefix(PREFIX).substringBefore('-')) {
        "pasta" -> R.drawable.nk_photo_pasta
        "lisbon" -> R.drawable.nk_photo_lisbon
        "table" -> R.drawable.nk_photo_table
        "run" -> R.drawable.nk_photo_run
        "coffee" -> R.drawable.nk_photo_coffee
        "style" -> R.drawable.nk_photo_style
        "roadtrip" -> R.drawable.nk_photo_roadtrip
        else -> R.drawable.nk_photo_pasta
    }

    /** Range les exemples (du plus ancien au plus récent) dans les playlists qui existent, sinon dans « En vrac ». */
    suspend fun add(repo: SaveRepository) {
        repo.ensureCollections()
        val cols = repo.collectionList()
        set.reversed().forEach { e ->
            repo.save(
                Draft(
                    url = PREFIX + e.photo, platform = e.platform, title = e.title, caption = e.caption, author = e.author,
                    collectionId = cols.firstOrNull { it.slug == e.slug }?.id, place = e.place, metaStatus = MetaStatus.DONE,
                ),
            )
        }
    }

    suspend fun remove(repo: SaveRepository) {
        repo.observeAll().first().filter { it.isExample }.forEach { repo.delete(it.id) }
    }

    private data class Dm(val photo: String, val slug: String, val platform: Platform, val title: String, val author: String, val place: Place)

    /** Pour la démo : une bibliothèque bien remplie (30 lieux sur tous les continents, vraies photos), retirable d'un tap. */
    private val world get() = listOf(
        Dm("table", "tables", Platform.TikTok, tr("Le meilleur ramen de Tokyo", "The best ramen in Tokyo"), "@tokyofoodie", Place("Tokyo", "Japon", 35.6762, 139.6503)),
        Dm("lisbon", "escapades", Platform.Instagram, tr("Kyoto en 4 jours", "Kyoto in 4 days"), "@petitsvoyages", Place("Kyoto", "Japon", 35.0116, 135.7681)),
        Dm("pasta", "cuisine", Platform.TikTok, tr("La vraie carbonara", "The real carbonara"), "@nonnaroma", Place("Rome", "Italie", 41.9028, 12.4964)),
        Dm("roadtrip", "escapades", Platform.YouTube, tr("Road trip en Islande", "Iceland road trip"), "@nordictrips", Place("Reykjavik", "Islande", 64.1466, -21.9426)),
        Dm("coffee", "inspirations", Platform.Instagram, tr("Café de spécialité à Melbourne", "Specialty coffee in Melbourne"), "@flatwhite", Place("Melbourne", "Australie", -37.8136, 144.9631)),
        Dm("table", "tables", Platform.TikTok, tr("Brunch à Brooklyn", "Brooklyn brunch"), "@nycbites", Place("New York", "États-Unis", 40.6782, -73.9442)),
        Dm("lisbon", "escapades", Platform.TikTok, tr("Marrakech en 48 h", "Marrakech in 48 hours"), "@medina.diary", Place("Marrakech", "Maroc", 31.6295, -7.9811)),
        Dm("pasta", "cuisine", Platform.TikTok, tr("Pad thaï en 10 minutes", "10-minute pad thai"), "@streetkitchen", Place("Bangkok", "Thaïlande", 13.7563, 100.5018)),
        Dm("roadtrip", "escapades", Platform.YouTube, tr("Big Sur, la route de rêve", "Big Sur, the dream drive"), "@westcoastdrives", Place("Big Sur", "États-Unis", 36.2704, -121.8081)),
        Dm("table", "tables", Platform.Instagram, tr("Les tapas de Barcelone", "Barcelona tapas"), "@bcnfood", Place("Barcelone", "Espagne", 41.3874, 2.1686)),
        Dm("lisbon", "escapades", Platform.Instagram, tr("Istanbul : l'itinéraire parfait", "Istanbul: the perfect itinerary"), "@bosphorus", Place("Istanbul", "Turquie", 41.0082, 28.9784)),
        Dm("coffee", "inspirations", Platform.TikTok, tr("Le café caché de Vienne", "Vienna's hidden café"), "@wienkaffee", Place("Vienne", "Autriche", 48.2082, 16.3738)),
        Dm("pasta", "cuisine", Platform.TikTok, tr("Tacos al pastor maison", "Homemade tacos al pastor"), "@tacoslocos", Place("Mexico", "Mexique", 19.4326, -99.1332)),
        Dm("run", "mouvement", Platform.YouTube, tr("Courir à Central Park", "Running Central Park"), "@runnyc", Place("New York", "États-Unis", 40.7829, -73.9654)),
        Dm("style", "style", Platform.Instagram, tr("Looks de Copenhague", "Copenhagen looks"), "@nordicstyle", Place("Copenhague", "Danemark", 55.6761, 12.5683)),
        Dm("lisbon", "escapades", Platform.TikTok, tr("Le Cap en 5 jours", "Cape Town in 5 days"), "@capetownlife", Place("Le Cap", "Afrique du Sud", -33.9249, 18.4241)),
        Dm("table", "tables", Platform.TikTok, tr("Dîner coréen à Séoul", "Korean dinner in Seoul"), "@seoulbites", Place("Séoul", "Corée du Sud", 37.5665, 126.9780)),
        Dm("roadtrip", "escapades", Platform.YouTube, tr("La côte amalfitaine en van", "Amalfi coast by van"), "@vanlifeitaly", Place("Amalfi", "Italie", 40.6340, 14.6027)),
        Dm("pasta", "cuisine", Platform.TikTok, tr("Gnocchis maison", "Homemade gnocchi"), "@nonnaroma", Place("Naples", "Italie", 40.8518, 14.2681)),
        Dm("coffee", "inspirations", Platform.Instagram, tr("Flat white à Londres", "Flat white in London"), "@ldncafe", Place("Londres", "Royaume-Uni", 51.5074, -0.1278)),
        Dm("style", "style", Platform.TikTok, tr("Tenues d'été à Lisbonne", "Summer outfits in Lisbon"), "@lisbonstyle", Place("Lisbonne", "Portugal", 38.7223, -9.1393)),
        Dm("table", "tables", Platform.Instagram, tr("Un bar à vins caché à Porto", "A hidden wine bar in Porto"), "@portowine", Place("Porto", "Portugal", 41.1579, -8.6291)),
        Dm("run", "mouvement", Platform.TikTok, tr("Le plus beau trail de Chamonix", "Chamonix's best trail"), "@trailmontblanc", Place("Chamonix", "France", 45.9237, 6.8694)),
        Dm("lisbon", "escapades", Platform.YouTube, tr("Prague en 3 jours", "Prague in 3 days"), "@europetrips", Place("Prague", "Tchéquie", 50.0755, 14.4378)),
        Dm("roadtrip", "escapades", Platform.TikTok, tr("Patagonie : le road trip", "Patagonia road trip"), "@ruta40", Place("El Calafate", "Argentine", -50.3375, -72.2647)),
        Dm("table", "tables", Platform.TikTok, tr("Street food à Hanoï", "Hanoi street food"), "@vietfoodtour", Place("Hanoï", "Vietnam", 21.0285, 105.8542)),
        Dm("pasta", "cuisine", Platform.TikTok, tr("Poulet rôti en 40 minutes", "40-minute roast chicken"), "@cuisinefacile", Place("Lyon", "France", 45.7640, 4.8357)),
        Dm("style", "style", Platform.Instagram, tr("Une garde-robe en 12 pièces", "A 12-piece wardrobe"), "@minimalcloset", Place("Paris", "France", 48.8566, 2.3522)),
        Dm("lisbon", "escapades", Platform.TikTok, tr("Bali : les spots à ne pas rater", "Bali: spots you can't miss"), "@baliguide", Place("Ubud", "Indonésie", -8.5069, 115.2625)),
        Dm("coffee", "inspirations", Platform.Instagram, tr("Les cafés de Mexico", "Mexico City cafés"), "@cdmxcafe", Place("Mexico", "Mexique", 19.4284, -99.1676)),
    )

    /** Remplit la bibliothèque de démonstration (en plus des exemples habituels) : 37 trouvailles réparties sur le globe. */
    suspend fun addDemo(repo: SaveRepository) {
        // repart toujours d'une base propre : ajouter deux fois ne double rien
        remove(repo)
        repo.ensureCollections()
        add(repo)
        val cols = repo.collectionList()
        world.reversed().forEachIndexed { i, d ->
            repo.save(
                Draft(
                    url = PREFIX + d.photo + "-" + (i + 1), platform = d.platform, title = d.title, caption = "", author = d.author,
                    collectionId = cols.firstOrNull { it.slug == d.slug }?.id, place = d.place, metaStatus = MetaStatus.DONE,
                    createdAt = System.currentTimeMillis() - (i + 1) * 3_600_000L * 5,
                ),
                ignoreLimit = true,
            )
        }
    }
}

val SaveEntity.isExample: Boolean get() = url.startsWith(Examples.PREFIX)

// ---------- suppression annulable ----------

/**
 * Suppression avec « Annuler » : la trouvaille disparaît tout de suite des listes et n'est vraiment effacée
 * qu'après quelques secondes. Le délai tourne hors des écrans, pour survivre à un retour arrière.
 */
object UndoDeletes {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** Trouvailles masquées en attendant la suppression définitive. */
    val hidden = mutableStateListOf<Long>()

    class Pending(val ids: List<Long>, val title: String, internal val repo: SaveRepository, internal var job: Job? = null) {
        val id: Long get() = ids.first()
        /** « Trouvaille supprimée » ou « 3 trouvailles supprimées ». */
        val message: String get() = if (ids.size > 1) tr("${ids.size} trouvailles supprimées", "${ids.size} finds deleted") else tr("Trouvaille supprimée", "Find deleted")
    }

    var current by mutableStateOf<Pending?>(null)
        private set

    const val WINDOW_MS = 5_000L

    fun delete(repo: SaveRepository, save: SaveEntity) = deleteAll(repo, listOf(save))

    /** Suppression groupée (sélection multiple), annulable d'un seul « Annuler ». */
    fun deleteAll(repo: SaveRepository, saves: List<SaveEntity>) {
        if (saves.isEmpty()) return
        current?.let { commit(it) }
        val ids = saves.map { it.id }.distinct()
        hidden += ids.filterNot { it in hidden }
        val p = Pending(ids, saves.first().displayTitle(), repo)
        p.job = scope.launch { delay(WINDOW_MS); commit(p) }
        current = p
    }

    fun undo() {
        val p = current ?: return
        p.job?.cancel()
        hidden.removeAll(p.ids)
        current = null
    }

    private fun commit(p: Pending) {
        p.job?.cancel()
        if (current === p) current = null
        scope.launch {
            p.ids.forEach { id -> runCatching { p.repo.delete(id) } }
            hidden.removeAll(p.ids)
        }
    }
}

fun List<SaveEntity>.visible(): List<SaveEntity> = if (UndoDeletes.hidden.isEmpty()) this else filterNot { it.id in UndoDeletes.hidden }
