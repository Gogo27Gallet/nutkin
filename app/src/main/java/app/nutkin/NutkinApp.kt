package app.nutkin

import app.nutkin.core.Veil
import android.app.Application
import app.nutkin.billing.BillingManager
import app.nutkin.core.MetadataFetcher
import app.nutkin.data.GameStore
import app.nutkin.data.Connectors
import app.nutkin.data.Backup
import app.nutkin.data.Importer
import app.nutkin.data.LinkSaver
import app.nutkin.data.NutkinDb
import app.nutkin.data.Prefs
import app.nutkin.data.SaveRepository
import app.nutkin.data.ai.DirectJevClassifier
import app.nutkin.data.ai.EdgeAiClassifier
import app.nutkin.data.sync.LocalOnlyBackend
import app.nutkin.data.sync.SupabaseAuth
import app.nutkin.data.sync.SupabaseBackend
import app.nutkin.data.sync.SyncManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class AppContainer(app: Application) {
    val prefs = Prefs(app)
    val db = NutkinDb.build(app)
    private val http = MetadataFetcher.defaultClient()
    val fetcher = MetadataFetcher(http)
    val game = GameStore(app)
    val repository = SaveRepository(app, db, prefs, http).also { it.game = game }
    val billing = BillingManager(app, prefs)
    val linkSaver = LinkSaver(repository, fetcher)
    val importer = Importer(app, repository, linkSaver, prefs, CoroutineScope(SupervisorJob() + Dispatchers.Default))
    val backup = Backup(app, http, db, prefs, repository, CoroutineScope(SupervisorJob() + Dispatchers.Default))
    val connectors = Connectors(app, http, importer, CoroutineScope(SupervisorJob() + Dispatchers.Default))

    /** Base locale seule tant que SUPABASE_URL / SUPABASE_ANON_KEY ne sont pas fournis (local.properties). */
    val sync: SyncManager = run {
        val url = BuildConfig.SUPABASE_URL
        val key = BuildConfig.SUPABASE_ANON_KEY
        val auth = if (url.isNotBlank() && key.isNotBlank()) SupabaseAuth(http, url, key, prefs) else null
        val backend = if (auth != null) SupabaseBackend(http, url, key, auth) else LocalOnlyBackend
        if (auth != null) repository.ai = EdgeAiClassifier(http, url, key, auth)
        // Test : clé OpenRouter directe (local.properties) -> Jev sans serveur ni compte ; sinon fonction serveur Supabase.
        if (BuildConfig.AI_SEED.isNotBlank()) {
            repository.ai = DirectJevClassifier(http, Veil.reveal(BuildConfig.AI_SEED))
            repository.aiNeedsAccount = false
        }
        SyncManager(app, db, prefs, repository, CoroutineScope(SupervisorJob() + Dispatchers.Default), auth, backend)
    }
}

class NutkinApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        app.nutkin.core.Lang.apply(app.nutkin.ui.UiPrefs.get(this).language)
        app.nutkin.core.Gazetteer.loader = { assets.open("places.tsv").bufferedReader().use { it.readText() } }
        app.nutkin.core.Atlas.loader = { assets.open("countries.tsv").bufferedReader().use { it.readText() } }
        container = AppContainer(this)
        startStats()
        container.billing.start()
        container.sync.start()
        container.backup.start()
    }

    private fun startStats() {
        app.nutkin.data.Analytics.init(this, app.nutkin.core.MetadataFetcher.defaultClient()) { container.prefs.isPro.value }
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: android.app.Activity) = app.nutkin.data.Analytics.activityStarted()
            override fun onActivityStopped(activity: android.app.Activity) = app.nutkin.data.Analytics.activityStopped()
            override fun onActivityCreated(activity: android.app.Activity, state: android.os.Bundle?) {}
            override fun onActivityResumed(activity: android.app.Activity) {}
            override fun onActivityPaused(activity: android.app.Activity) {}
            override fun onActivitySaveInstanceState(activity: android.app.Activity, state: android.os.Bundle) {}
            override fun onActivityDestroyed(activity: android.app.Activity) {}
        })
        app.nutkin.data.InstallRef.read(this)
    }

    /** Langue du téléphone changée pendant que l'app tourne : on suit, sauf si Profil l'impose. */
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        app.nutkin.core.Lang.apply(app.nutkin.ui.UiPrefs.get(this).language)
    }
}
