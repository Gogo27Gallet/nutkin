package app.nutkin.share

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.nutkin.NutkinApp
import app.nutkin.PaywallActivity
import app.nutkin.ui.theme.NutkinTheme

/**
 * Cible du menu Partager. Fenêtre translucide : la feuille se pose sur l'app d'origine
 * et se ferme d'elle-même. Ne lance jamais l'app principale.
 */
class ShareActivity : ComponentActivity() {

    private val text: String? by lazy { intent?.getStringExtra(Intent.EXTRA_TEXT) }
    private val subject: String? by lazy {
        intent?.getStringExtra(Intent.EXTRA_SUBJECT) ?: intent?.getStringExtra(Intent.EXTRA_TITLE)
    }

    private val vm: ShareViewModel by viewModels {
        viewModelFactory {
            initializer {
                val c = (application as NutkinApp).container
                ShareViewModel(c.repository, c.fetcher, c.prefs, text, subject)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        app.nutkin.ui.theme.Theming.init(this)
        setContent {
            NutkinTheme(paintWindow = false) {
                ShareSheet(
                    vm = vm,
                    onClose = { finishQuietly() },
                    onPaywall = {
                        startActivity(Intent(this, PaywallActivity::class.java).putExtra(Intent.EXTRA_TEXT, text))
                        finishQuietly()
                    },
                )
            }
        }
    }

    private fun finishQuietly() {
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, android.R.anim.fade_out)
    }
}
