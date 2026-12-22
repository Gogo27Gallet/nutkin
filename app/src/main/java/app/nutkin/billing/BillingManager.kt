package app.nutkin.billing

import app.nutkin.core.tr
import android.app.Activity
import android.app.Application
import app.nutkin.BuildConfig
import app.nutkin.data.Analytics
import app.nutkin.data.Prefs
import com.revenuecat.purchases.CustomerInfo
import com.revenuecat.purchases.Package
import com.revenuecat.purchases.Purchases
import com.revenuecat.purchases.PurchasesConfiguration
import com.revenuecat.purchases.PurchaseParams
import com.revenuecat.purchases.getCustomerInfoWith
import com.revenuecat.purchases.getOfferingsWith
import com.revenuecat.purchases.purchaseWith
import com.revenuecat.purchases.restorePurchasesWith
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

enum class Plan { Annual, Monthly }

data class PlanOffer(val plan: Plan, val price: String, val trialDays: Int?)

sealed interface PurchaseResult {
    data object Success : PurchaseResult
    data object Cancelled : PurchaseResult
    data class Error(val message: String) : PurchaseResult
}

/**
 * RevenueCat + Google Play Billing. Sans clé (REVENUECAT_API_KEY dans local.properties),
 * les achats sont indisponibles et l'app reste en offre gratuite.
 */
class BillingManager(private val app: Application, private val prefs: Prefs) {

    val isConfigured: Boolean get() = BuildConfig.REVENUECAT_API_KEY.isNotBlank()
    private var packages: Map<Plan, Package> = emptyMap()

    fun start() {
        if (!isConfigured) return
        Purchases.configure(PurchasesConfiguration.Builder(app, BuildConfig.REVENUECAT_API_KEY).build())
        Purchases.sharedInstance.updatedCustomerInfoListener =
            com.revenuecat.purchases.interfaces.UpdatedCustomerInfoListener { apply(it) }
        refresh()
    }

    private fun apply(info: CustomerInfo) {
        prefs.setPro(info.entitlements[BuildConfig.ENTITLEMENT_ID]?.isActive == true)
    }

    fun refresh() {
        if (!isConfigured) return
        Purchases.sharedInstance.getCustomerInfoWith(onError = {}, onSuccess = { apply(it) })
    }

    suspend fun offers(): List<PlanOffer> {
        if (!isConfigured) return emptyList()
        return suspendCancellableCoroutine { cont ->
            Purchases.sharedInstance.getOfferingsWith(
                onError = { cont.resume(emptyList()) },
                onSuccess = { offerings ->
                    val current = offerings.current
                    val map = buildMap {
                        current?.annual?.let { put(Plan.Annual, it) }
                        current?.monthly?.let { put(Plan.Monthly, it) }
                    }
                    packages = map
                    cont.resume(
                        map.map { (plan, pkg) ->
                            PlanOffer(plan, pkg.product.price.formatted, if (plan == Plan.Annual) 3 else null)
                        },
                    )
                },
            )
        }
    }

    suspend fun purchase(activity: Activity, plan: Plan): PurchaseResult {
        val pkg = packages[plan] ?: return PurchaseResult.Error(tr("L'offre n'est pas disponible. Réessaie dans un instant.", "This plan isn't available right now. Try again in a moment."))
        val label = plan.name.lowercase()
        Analytics.log("purchase_started", "plan" to label)
        // le code d'affiliation suit l'achat chez RevenueCat : c'est lui qui sert à payer les commissions
        Analytics.ref.takeIf { it.isNotEmpty() }?.let { Purchases.sharedInstance.setAttributes(mapOf("ref" to it)) }
        return suspendCancellableCoroutine { cont ->
            Purchases.sharedInstance.purchaseWith(
                PurchaseParams.Builder(activity, pkg).build(),
                onError = { error, cancelled ->
                    Analytics.log(if (cancelled) "purchase_cancelled" else "purchase_failed", "plan" to label)
                    cont.resume(if (cancelled) PurchaseResult.Cancelled else PurchaseResult.Error(error.message))
                },
                onSuccess = { _, info ->
                    Analytics.log("purchase_done", "plan" to label)
                    Analytics.flush()
                    apply(info)
                    cont.resume(PurchaseResult.Success)
                },
            )
        }
    }

    /** true si un abonnement actif a été retrouvé. */
    suspend fun restore(): Boolean {
        if (!isConfigured) return false
        return suspendCancellableCoroutine { cont ->
            Purchases.sharedInstance.restorePurchasesWith(
                onError = { cont.resume(false) },
                onSuccess = { info ->
                    apply(info)
                    cont.resume(info.entitlements[BuildConfig.ENTITLEMENT_ID]?.isActive == true)
                },
            )
        }
    }
}
