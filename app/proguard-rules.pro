# Room, RevenueCat et Coil fournissent leurs propres règles consommateur.

# Pont JS → Kotlin de la carte (WebView) : appelé par réflexion depuis la page.
-keepclassmembers class app.nutkin.ui.map.** { @android.webkit.JavascriptInterface <methods>; }

# Contre la lecture de l'APK : noms de classes aplatis, noms de fichiers et journaux retirés.
-repackageclasses ''
-allowaccessmodification
-renamesourcefileattribute x
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}
