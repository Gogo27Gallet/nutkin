package app.nutkin

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.nutkin.share.ShareActivity
import app.nutkin.ui.screens.PaywallScreen
import app.nutkin.ui.screens.PaywallViewModel
import app.nutkin.ui.theme.NutkinTheme

/** Offre ouverte depuis la feuille de partage à la 31e sauvegarde. Après achat, la feuille revient. */
class PaywallActivity : ComponentActivity() {

    private val vm: PaywallViewModel by viewModels {
        viewModelFactory { initializer { PaywallViewModel((application as NutkinApp).container.billing) } }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        app.nutkin.ui.theme.Theming.init(this)
        val pending = intent.getStringExtra(Intent.EXTRA_TEXT)
        setContent {
            NutkinTheme {
                PaywallScreen(
                    vm = vm,
                    from = "share",
                    onClose = { finish() },
                    onUnlocked = {
                        if (pending != null) {
                            startActivity(
                                Intent(this, ShareActivity::class.java)
                                    .setAction(Intent.ACTION_SEND).setType("text/plain")
                                    .putExtra(Intent.EXTRA_TEXT, pending),
                            )
                        }
                        finish()
                    },
                )
            }
        }
    }
}
