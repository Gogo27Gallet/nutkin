package app.nutkin.core

/** Pages légales du site. */
object Legal {
    private const val SITE = "https://nutkin-login.netlify.app"
    val terms get() = "$SITE/terms?lang=${if (Lang.fr) "fr" else "en"}"
    val privacy get() = "$SITE/privacy?lang=${if (Lang.fr) "fr" else "en"}"
}
