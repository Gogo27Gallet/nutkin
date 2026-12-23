package app.nutkin.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Réglages locaux. Le statut Pro est mis en cache pour que la feuille de partage marche hors ligne. */
class Prefs(context: Context, name: String = "nutkin") {
    private val sp = context.getSharedPreferences(name, Context.MODE_PRIVATE)
    private val appContext = context.applicationContext ?: context

    private val _isPro = MutableStateFlow(sp.getBoolean(KEY_PRO, false))
    val isPro: StateFlow<Boolean> = _isPro.asStateFlow()

    var onboardingDone: Boolean
        get() = sp.getBoolean(KEY_ONBOARDING, false)
        set(v) = sp.edit().putBoolean(KEY_ONBOARDING, v).apply()

    var pain: String?
        get() = sp.getString(KEY_PAIN, null)
        set(v) = sp.edit().putString(KEY_PAIN, v).apply()

    var sources: Set<String>
        get() = sp.getStringSet(KEY_SOURCES, emptySet()) ?: emptySet()
        set(v) = sp.edit().putStringSet(KEY_SOURCES, v).apply()

    /** Dernière collection choisie : proposée d'office au prochain partage. */
    var lastCollection: Long
        get() = sp.getLong(KEY_LAST_COLLECTION, -1L)
        set(v) = sp.edit().putLong(KEY_LAST_COLLECTION, v).apply()

    var seeded: Boolean
        get() = sp.getBoolean(KEY_SEEDED, false)
        set(v) = sp.edit().putBoolean(KEY_SEEDED, v).apply()

    var goals: Set<String>
        get() = sp.getStringSet(KEY_GOALS, emptySet()) ?: emptySet()
        set(v) = sp.edit().putStringSet(KEY_GOALS, v).apply()

    /** Envies ajoutées à la main pendant l'onboarding, « emoji|nom » : chacune devient une playlist. */
    var customGoals: Set<String>
        get() = sp.getStringSet(KEY_CUSTOM_GOALS, emptySet()) ?: emptySet()
        set(v) = sp.edit().putStringSet(KEY_CUSTOM_GOALS, v).apply()

    var firstName: String
        get() = sp.getString(KEY_NAME, "") ?: ""
        set(v) = sp.edit().putString(KEY_NAME, v.trim()).apply()

    /** Tri assisté par IA : désactivé tant que la personne ne l'a pas demandé. */
    var aiEnabled: Boolean
        get() = sp.getBoolean(KEY_AI, app.nutkin.BuildConfig.AI_SEED.isNotBlank())
        set(v) = sp.edit().putBoolean(KEY_AI, v).apply()

    /** Liens rangés par l'import sans Nutkin Pro (100 offerts). */
    var importedFree: Int
        get() = sp.getInt("imported_free", 0)
        set(v) = sp.edit().putInt("imported_free", v.coerceAtLeast(0)).apply()

    /** Mode démo (caché : 5 touches sur le numéro de version dans Moi) : exemples, démo, limite gratuite réglable. */
    var devMode: Boolean
        get() = !fromStore && sp.getBoolean("dev_mode", false)
        set(v) = sp.edit().putBoolean("dev_mode", v).apply()

    /** Limite des 30 trouvailles gratuites (écran d'offre dans le partage et l'import) : réglable en mode démo. */
    /** Installée par le Play Store : ni mode démo, ni limite désactivable. */
    val fromStore: Boolean by lazy {
        runCatching {
            val pm = appContext.packageManager
            val installer = if (android.os.Build.VERSION.SDK_INT >= 30) pm.getInstallSourceInfo(appContext.packageName).installingPackageName
            else @Suppress("DEPRECATION") pm.getInstallerPackageName(appContext.packageName)
            installer == "com.android.vending"
        }.getOrDefault(false)
    }
    var limitEnabled: Boolean
        get() = fromStore || sp.getBoolean("limit_enabled", true)
        set(v) = sp.edit().putBoolean("limit_enabled", v).apply()

    /** Carte « Importe tes enregistrés » de l'accueil fermée. */
    var importCardHidden: Boolean
        get() = sp.getBoolean("import_card_hidden", false)
        set(v) = sp.edit().putBoolean("import_card_hidden", v).apply()

    // ---------- synchro (Supabase) ----------

    var syncEmail: String
        get() = sp.getString(KEY_SYNC_EMAIL, "") ?: ""
        set(v) = sp.edit().putString(KEY_SYNC_EMAIL, v.trim()).apply()
    var syncUserId: String
        get() = sp.getString(KEY_SYNC_USER, "") ?: ""
        set(v) = sp.edit().putString(KEY_SYNC_USER, v).apply()
    var syncAccessToken: String
        get() = sp.getString(KEY_SYNC_ACCESS, "") ?: ""
        set(v) = sp.edit().putString(KEY_SYNC_ACCESS, v).apply()
    var syncRefreshToken: String
        get() = sp.getString(KEY_SYNC_REFRESH, "") ?: ""
        set(v) = sp.edit().putString(KEY_SYNC_REFRESH, v).apply()
    /** Fin de validité du jeton d'accès (ms epoch). */
    var syncExpiresAt: Long
        get() = sp.getLong(KEY_SYNC_EXP, 0L)
        set(v) = sp.edit().putLong(KEY_SYNC_EXP, v).apply()
    /** Secret temporaire d'une connexion Google / Apple partie dans le navigateur. */
    var syncVerifier: String
        get() = sp.getString("sync_verifier", "") ?: ""
        set(v) = sp.edit().putString("sync_verifier", v).apply()
    /** Plus récente modification distante déjà reçue. */
    var syncPullCursor: Long
        get() = sp.getLong(KEY_SYNC_PULL, 0L)
        set(v) = sp.edit().putLong(KEY_SYNC_PULL, v).apply()
    /** Plus récente modification locale déjà envoyée. */
    var syncPushCursor: Long
        get() = sp.getLong(KEY_SYNC_PUSH, 0L)
        set(v) = sp.edit().putLong(KEY_SYNC_PUSH, v).apply()
    var lastSyncAt: Long
        get() = sp.getLong(KEY_SYNC_LAST, 0L)
        set(v) = sp.edit().putLong(KEY_SYNC_LAST, v).apply()

    fun clearSyncSession() {
        sp.edit().remove(KEY_SYNC_USER).remove(KEY_SYNC_ACCESS).remove(KEY_SYNC_REFRESH).remove(KEY_SYNC_EXP)
            .remove(KEY_SYNC_PULL).remove(KEY_SYNC_PUSH).remove(KEY_SYNC_LAST).apply()
    }

    fun setPro(value: Boolean) {
        sp.edit().putBoolean(KEY_PRO, value).apply()
        _isPro.value = value
    }

    fun clear() {
        sp.edit().clear().apply()
        _isPro.value = false
    }

    private companion object {
        const val KEY_PRO = "is_pro"
        const val KEY_ONBOARDING = "onboarding_done"
        const val KEY_PAIN = "pain"
        const val KEY_SOURCES = "sources"
        const val KEY_SEEDED = "seeded"
        const val KEY_LAST_COLLECTION = "last_collection"
        const val KEY_GOALS = "goals"
        const val KEY_CUSTOM_GOALS = "custom_goals"
        const val KEY_NAME = "first_name"
        const val KEY_AI = "ai_enabled"
        const val KEY_SYNC_EMAIL = "sync_email"
        const val KEY_SYNC_USER = "sync_user"
        const val KEY_SYNC_ACCESS = "sync_access"
        const val KEY_SYNC_REFRESH = "sync_refresh"
        const val KEY_SYNC_EXP = "sync_exp"
        const val KEY_SYNC_PULL = "sync_pull"
        const val KEY_SYNC_PUSH = "sync_push"
        const val KEY_SYNC_LAST = "sync_last"
    }
}
