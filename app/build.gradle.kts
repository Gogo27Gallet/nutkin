import java.util.Base64
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
val revenueCatKey: String = localProps.getProperty("REVENUECAT_API_KEY") ?: ""
val openRouterKey: String = localProps.getProperty("OPENROUTER_API_KEY") ?: System.getenv("OPENROUTER_API_KEY") ?: ""
// Valeurs publiques du projet (la sécurité vient des règles du serveur) : remplaçables dans local.properties.
val supabaseUrl: String = localProps.getProperty("SUPABASE_URL") ?: System.getenv("SUPABASE_URL") ?: "https://smeeiyqrivpuqeujjkzm.supabase.co"
val shareBaseUrl: String = localProps.getProperty("SHARE_BASE_URL") ?: System.getenv("SHARE_BASE_URL") ?: ""
val supabaseAnonKey: String = localProps.getProperty("SUPABASE_ANON_KEY") ?: System.getenv("SUPABASE_ANON_KEY") ?: "sb_publishable__Xg0vh5MhaTVPZFUGAPLWw_FBLJaKY4"
// Connexion directe (import des enregistrés) : identifiants PUBLICS des apps Pinterest / TikTok. Les secrets restent
// côté serveur (supabase/functions/connect). Vides = boutons « Connecter » masqués, l'import par fichier reste.
val pinterestClientId: String = localProps.getProperty("PINTEREST_CLIENT_ID") ?: ""
val tiktokClientKey: String = localProps.getProperty("TIKTOK_CLIENT_KEY") ?: ""
// Jeton PUBLIC Mapbox (pk.…) : globe natif. Vide = l'ancienne carte (WebView) reste.
val mapboxToken: String = localProps.getProperty("MAPBOX_TOKEN") ?: System.getenv("MAPBOX_TOKEN") ?: ""
// Identifiant client OAuth « Web » de Google (public) : « Continuer avec Google ». Vide = bouton masqué.
val googleWebClientId: String = localProps.getProperty("GOOGLE_WEB_CLIENT_ID") ?: ""
// Statistiques (PostHog, Europe). Clé PUBLIQUE d'envoi « phc_… » : vide = aucune mesure ne quitte le téléphone.
val posthogKey: String = localProps.getProperty("POSTHOG_KEY") ?: System.getenv("POSTHOG_KEY") ?: ""
val connectRedirect: String = localProps.getProperty("CONNECT_REDIRECT") ?: "https://nutkin-login.netlify.app/connect/"

/** Voile lu par app.nutkin.core.Veil : la clé n'apparaît pas telle quelle dans l'APK. */
fun veil(value: String): String {
    val pad = "reserve-d-ecureuil".toByteArray()
    val data = value.toByteArray()
    return Base64.getEncoder().encodeToString(ByteArray(data.size) { (data[it].toInt() xor pad[it % pad.size].toInt()).toByte() })
}

android {
    namespace = "app.nutkin"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.nutkin"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.0.0"
        buildConfigField("String", "REVENUECAT_API_KEY", "\"$revenueCatKey\"")
        buildConfigField("String", "ENTITLEMENT_ID", "\"pro\"")
        // Raccourci de TEST : la clé est voilée mais reste récupérable. En production, passer par la fonction serveur (supabase/functions/classify).
        buildConfigField("String", "AI_SEED", "\"${veil(openRouterKey)}\"")
        buildConfigField("String", "SUPABASE_URL", "\"$supabaseUrl\"")
        buildConfigField("String", "SHARE_BASE_URL", "\"$shareBaseUrl\"")
        buildConfigField("String", "SUPABASE_ANON_KEY", "\"$supabaseAnonKey\"")
        buildConfigField("String", "PINTEREST_CLIENT_ID", "\"$pinterestClientId\"")
        buildConfigField("String", "TIKTOK_CLIENT_KEY", "\"$tiktokClientKey\"")
        buildConfigField("String", "CONNECT_REDIRECT", "\"$connectRedirect\"")
        buildConfigField("String", "MAPBOX_TOKEN", "\"$mapboxToken\"")
        buildConfigField("String", "GOOGLE_WEB_CLIENT_ID", "\"$googleWebClientId\"")
        buildConfigField("String", "POSTHOG_KEY", "\"$posthogKey\"")
        buildConfigField("String", "POSTHOG_HOST", "\"https://eu.i.posthog.com\"")
        // téléphones réels seulement (le moteur de la carte est en code natif : x86 doublerait l'APK pour rien)
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }

    signingConfigs {
        create("nutkinTest") {
            storeFile = rootProject.file("app/signing/nutkin-test.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        // Clé d'envoi Google Play (app/signing, hors git) : « ./gradlew :app:bundleRelease -Pupload »
        create("upload") {
            storeFile = rootProject.file("app/signing/nutkin-upload.keystore")
            storePassword = localProps.getProperty("UPLOAD_PASSWORD") ?: ""
            keyAlias = "upload"
            keyPassword = localProps.getProperty("UPLOAD_PASSWORD") ?: ""
        }
    }

    buildTypes {
        release {
            // Sans option : clé de test (app/signing, hors git), pour installer à la main par-dessus les versions précédentes.
            // Avec -Pupload : clé d'envoi Google Play.
            signingConfig = signingConfigs.getByName(
                when {
                    project.hasProperty("upload") -> "upload"
                    rootProject.file("app/signing/nutkin-test.keystore").exists() -> "nutkinTest"
                    else -> "debug"
                },
            )
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    testOptions { unitTests { isReturnDefaultValues = true; isIncludeAndroidResources = true } }
}

ksp { arg("room.schemaLocation", "$projectDir/schemas") }

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-text-google-fonts")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.foundation:foundation")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.navigation:navigation-compose:2.8.5")

    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    implementation("androidx.work:work-runtime-ktx:2.9.1")
    // Connexion Google (YouTube : playlists et « J'aime ») sans mot de passe ni secret dans l'app
    implementation("com.google.android.gms:play-services-auth:21.2.0")
    // « Continuer avec Google » (Credential Manager) et sauvegarde Google Drive
    implementation("androidx.credentials:credentials:1.3.0")
    implementation("androidx.credentials:credentials-play-services-auth:1.3.0")
    implementation("com.google.android.libraries.identity.googleid:googleid:1.1.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.9.0")
    // Globe natif (rendu OpenGL/Metal, comme Google Maps) : pas de WebView, ouverture instantanée, zoom fluide
    implementation("com.mapbox.maps:android-ndk27:11.18.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("com.revenuecat.purchases:purchases:8.10.6")
    // d'où vient l'installation (lien d'affiliation vers le Play Store)
    implementation("com.android.installreferrer:installreferrer:2.2")
    // Carte : MapLibre GL JS (assets/map) dans une WebView, servie par WebViewAssetLoader (pas de file://).
    implementation("androidx.webkit:webkit:1.12.1")
    // installe les profils de compilation (Compose, et le nôtre : baseline-prof.txt) même pour un APK installé à la main
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.9.0")
    testImplementation("org.json:json:20240303")
    testImplementation("com.squareup.okhttp3:okhttp:4.12.0")
    // Captures d'écran Compose sur la JVM (pas d'émulateur dans ce conteneur).
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation(platform("androidx.compose:compose-bom:2024.12.01"))
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.32.0")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.32.0")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}

tasks.withType<Test>().configureEach {
    // interface en français dans les tests (textes vérifiés) ; les captures anglaises le changent à la demande
    jvmArgs("-Duser.language=fr", "-Duser.country=FR")
    systemProperty("linkcheck", System.getProperty("linkcheck") ?: "")
    systemProperty("roborazzi.test.record", "true")
    testLogging {
        showStandardStreams = true
        events("passed", "failed", "skipped")
    }
}
