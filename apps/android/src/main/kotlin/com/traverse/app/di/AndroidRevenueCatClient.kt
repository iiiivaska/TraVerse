package com.traverse.app.di

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle
import com.revenuecat.purchases.CacheFetchPolicy
import com.revenuecat.purchases.CustomerInfo
import com.revenuecat.purchases.LogLevel
import com.revenuecat.purchases.Offering
import com.revenuecat.purchases.Package
import com.revenuecat.purchases.PeriodType
import com.revenuecat.purchases.PurchaseParams
import com.revenuecat.purchases.Purchases
import com.revenuecat.purchases.PurchasesConfiguration
import com.revenuecat.purchases.PurchasesErrorCode
import com.revenuecat.purchases.PurchasesException
import com.revenuecat.purchases.PurchasesTransactionException
import com.revenuecat.purchases.awaitCustomerInfo
import com.revenuecat.purchases.awaitLogOut
import com.revenuecat.purchases.awaitOfferings
import com.revenuecat.purchases.awaitPurchase
import com.revenuecat.purchases.awaitRestore
import com.traverse.adapters.billing.RevenueCatClient
import com.traverse.adapters.billing.RevenueCatCustomerSnapshot
import com.traverse.adapters.billing.RevenueCatEntitlementAdapter
import com.traverse.adapters.redactor.TraVerseRedactor
import com.traverse.domain.entitlements.ProductSku
import com.traverse.domain.entitlements.RemoteEntitlementSnapshot
import com.traverse.domain.model.UuidV7Generator
import com.traverse.domain.ports.RedactorPort
import com.traverse.presentation.paywall.BillingActionPort
import com.traverse.presentation.paywall.BillingActionResult
import kotlinx.coroutines.CancellationException
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicBoolean

object RevenueCatApiKeyPolicy {
    private val forbiddenPlaceholders = listOf(
        "YOUR_",
        "REPLACE_",
        "PLACEHOLDER",
        "CHANGEME",
        "DUMMY",
        "EXAMPLE",
        "TODO",
        "UNCONFIGURED",
        "<",
        ">",
    )

    fun sanitizeOrNull(rawKey: String?): String? {
        val trimmed = rawKey?.trim().orEmpty()
        if (trimmed.length < 8) return null
        if (trimmed.any { it.isWhitespace() }) return null
        if (forbiddenPlaceholders.any { trimmed.contains(it, ignoreCase = true) }) return null
        return trimmed
    }

    fun isUsable(rawKey: String?): Boolean = sanitizeOrNull(rawKey) != null

    // INVARIANT: ADR-004 §4.2 & Apple 5.1.3(i) — anonymous appUserId only (never email or HealthKit ID).
    fun isValidAnonymousAppUserId(appUserId: String?): Boolean {
        val trimmed = appUserId?.trim().orEmpty()
        if (trimmed.length < 8) return false
        if (trimmed.any { it.isWhitespace() }) return false
        if (trimmed.contains("@")) return false
        if (trimmed.contains("healthkit", ignoreCase = true)) return false
        return true
    }
}

interface BillingIdentityStore {
    fun getOrCreateAnonymousUserId(): String
    fun resetAnonymousUserId(): String
}

class SharedPrefsBillingIdentityStore(
    context: Context,
    private val idGenerator: UuidV7Generator,
) : BillingIdentityStore {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Synchronized
    override fun getOrCreateAnonymousUserId(): String {
        val existing = prefs.getString(KEY_ANON_USER_ID, null)
        if (RevenueCatApiKeyPolicy.isValidAnonymousAppUserId(existing)) {
            return existing!!
        }
        val created = idGenerator.next().value
        prefs.edit().putString(KEY_ANON_USER_ID, created).apply()
        return created
    }

    @Synchronized
    override fun resetAnonymousUserId(): String {
        val created = idGenerator.next().value
        prefs.edit().putString(KEY_ANON_USER_ID, created).apply()
        return created
    }

    companion object {
        private const val PREFS_NAME = "traverse_billing_identity"
        private const val KEY_ANON_USER_ID = "anonymous_app_user_id"
    }
}

class InMemoryBillingIdentityStore(
    private val idGenerator: UuidV7Generator,
    initialUserId: String? = null,
) : BillingIdentityStore {
    private var currentId: String? = initialUserId?.takeIf(RevenueCatApiKeyPolicy::isValidAnonymousAppUserId)

    @Synchronized
    override fun getOrCreateAnonymousUserId(): String {
        val existing = currentId
        if (RevenueCatApiKeyPolicy.isValidAnonymousAppUserId(existing)) {
            return existing!!
        }
        val created = idGenerator.next().value
        currentId = created
        return created
    }

    @Synchronized
    override fun resetAnonymousUserId(): String {
        val created = idGenerator.next().value
        currentId = created
        return created
    }
}

data class BillingLocalizedProduct(
    val sku: ProductSku,
    val formattedPrice: String,
    val currencyCode: String? = null,
    val priceAmountMicros: Long? = null,
    val freeTrialDays: Int = 0,
)

data class BillingStorefrontCatalog(
    val products: Map<ProductSku, BillingLocalizedProduct> = emptyMap(),
    val isFromOnlineOfferings: Boolean = false,
    val foundingLifetimeOfferEnabled: Boolean = false,
) {
    // INVARIANT: ADR-004 §2.1 — Founding Lifetime is strictly remote-gated and default-closed offline.
    val effectiveFoundingLifetimeOfferEnabled: Boolean
        get() = isFromOnlineOfferings && foundingLifetimeOfferEnabled

    fun formattedPrice(sku: ProductSku, fallback: String): String =
        products[sku]?.formattedPrice?.takeIf { it.isNotBlank() } ?: fallback

    companion object {
        fun offlineDefault(): BillingStorefrontCatalog = BillingStorefrontCatalog(
            products = emptyMap(),
            isFromOnlineOfferings = false,
            foundingLifetimeOfferEnabled = false,
        )
    }
}

sealed interface AndroidRevenueCatPurchaseOutcome {
    data class Purchased(val snapshot: RevenueCatCustomerSnapshot) : AndroidRevenueCatPurchaseOutcome
    data object Pending : AndroidRevenueCatPurchaseOutcome
    data object Cancelled : AndroidRevenueCatPurchaseOutcome
    data class Failure(val message: String) : AndroidRevenueCatPurchaseOutcome
}

interface AndroidRevenueCatBackend {
    val isConfigured: Boolean
    fun configure(apiKey: String, appUserId: String)
    suspend fun fetchCustomerSnapshot(): RevenueCatCustomerSnapshot?
    suspend fun fetchStorefrontCatalog(): BillingStorefrontCatalog
    suspend fun purchase(sku: ProductSku): AndroidRevenueCatPurchaseOutcome
    suspend fun restorePurchases(): AndroidRevenueCatPurchaseOutcome
    suspend fun logOut(): RevenueCatCustomerSnapshot?
}

class CurrentActivityTracker(
    private val application: Application?,
) : AutoCloseable {
    private val activeRef = AtomicBoolean(false)
    @Volatile
    private var currentActivity: WeakReference<Activity>? = null

    private val callbacks = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
            currentActivity = WeakReference(activity)
        }

        override fun onActivityStarted(activity: Activity) {
            currentActivity = WeakReference(activity)
        }

        override fun onActivityResumed(activity: Activity) {
            currentActivity = WeakReference(activity)
        }

        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivityStopped(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit

        override fun onActivityDestroyed(activity: Activity) {
            if (currentActivity?.get() === activity) {
                currentActivity = null
            }
        }
    }

    init {
        if (application != null && activeRef.compareAndSet(false, true)) {
            application.registerActivityLifecycleCallbacks(callbacks)
        }
    }

    fun current(): Activity? = currentActivity?.get()?.takeUnless { it.isFinishing || it.isDestroyed }

    override fun close() {
        if (application != null && activeRef.compareAndSet(true, false)) {
            application.unregisterActivityLifecycleCallbacks(callbacks)
        }
        currentActivity = null
    }
}

class LiveAndroidRevenueCatBackend(
    private val context: Context,
    private val activityProvider: () -> Activity?,
) : AndroidRevenueCatBackend {
    @Volatile
    private var configuredLocally = false

    override val isConfigured: Boolean
        get() = configuredLocally || runCatching { Purchases.isConfigured }.getOrDefault(false)

    @Synchronized
    override fun configure(apiKey: String, appUserId: String) {
        val validKey = RevenueCatApiKeyPolicy.sanitizeOrNull(apiKey)
            ?: throw IllegalArgumentException("RevenueCat API key must not be blank or placeholder")
        require(RevenueCatApiKeyPolicy.isValidAnonymousAppUserId(appUserId)) {
            "RevenueCat appUserId must be a valid anonymous identifier"
        }
        if (isConfigured) return
        // INVARIANT: ADR-006 §5.2 — never emit verbose SDK billing debug logs in release builds.
        Purchases.logLevel = LogLevel.WARN
        val config = PurchasesConfiguration.Builder(context.applicationContext, validKey)
            .appUserID(appUserId)
            .build()
        Purchases.configure(config)
        configuredLocally = true
    }

    override suspend fun fetchCustomerSnapshot(): RevenueCatCustomerSnapshot? {
        if (!isConfigured) return null
        val purchases = Purchases.sharedInstance
        val onlineInfo = try {
            purchases.awaitCustomerInfo(CacheFetchPolicy.FETCH_CURRENT)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Throwable) {
            null
        }
        if (onlineInfo != null) {
            val offerEnabled = try {
                parseFoundingLifetimeEnabled(purchases.awaitOfferings().current)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Throwable) {
                false
            }
            return mapCustomerInfo(
                info = onlineInfo,
                isFromCache = false,
                foundingLifetimeOfferEnabled = offerEnabled,
            )
        }

        // INVARIANT: ADR-004 §2.2 anti-loop — fallback cached read MUST set isFromCache = true so lastVerifiedOnlineEpochMs never advances.
        val cachedInfo = try {
            purchases.awaitCustomerInfo(CacheFetchPolicy.CACHE_ONLY)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Throwable) {
            null
        } ?: return null

        return mapCustomerInfo(
            info = cachedInfo,
            isFromCache = true,
            foundingLifetimeOfferEnabled = false,
        )
    }

    override suspend fun fetchStorefrontCatalog(): BillingStorefrontCatalog {
        if (!isConfigured) return BillingStorefrontCatalog.offlineDefault()
        val currentOffering = try {
            Purchases.sharedInstance.awaitOfferings().current
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Throwable) {
            return BillingStorefrontCatalog.offlineDefault()
        } ?: return BillingStorefrontCatalog.offlineDefault()

        val products = buildMap<ProductSku, BillingLocalizedProduct> {
            for (sku in ProductSku.entries) {
                val pkg = findPackageForSku(currentOffering, sku) ?: continue
                val product = pkg.product
                put(
                    sku,
                    BillingLocalizedProduct(
                        sku = sku,
                        formattedPrice = product.price.formatted,
                        currencyCode = product.price.currencyCode,
                        priceAmountMicros = product.price.amountMicros,
                        freeTrialDays = if (sku == ProductSku.PRO_ANNUAL) 14 else 0,
                    ),
                )
            }
        }
        val lifetimeEnabled = parseFoundingLifetimeEnabled(currentOffering)
        return BillingStorefrontCatalog(
            products = products,
            isFromOnlineOfferings = true,
            foundingLifetimeOfferEnabled = lifetimeEnabled,
        )
    }

    override suspend fun purchase(sku: ProductSku): AndroidRevenueCatPurchaseOutcome {
        if (!isConfigured) {
            return AndroidRevenueCatPurchaseOutcome.Failure("Billing SDK not configured")
        }
        val activity = activityProvider()
            ?: return AndroidRevenueCatPurchaseOutcome.Failure("No active Activity available for Google Play Billing")
        val purchases = Purchases.sharedInstance
        val currentOffering = try {
            purchases.awaitOfferings().current
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (err: PurchasesException) {
            return mapPurchaseException(err)
        } catch (err: Throwable) {
            return AndroidRevenueCatPurchaseOutcome.Failure(err.message ?: "Unable to load store offerings")
        } ?: return AndroidRevenueCatPurchaseOutcome.Failure("No active store offering available")

        if (sku == ProductSku.FOUNDING_LIFETIME && !parseFoundingLifetimeEnabled(currentOffering)) {
            return AndroidRevenueCatPurchaseOutcome.Failure("Founding Lifetime offer is currently unavailable")
        }
        val pkg = findPackageForSku(currentOffering, sku)
            ?: return AndroidRevenueCatPurchaseOutcome.Failure("Product ${sku.productId} is unavailable in current offering")

        return try {
            val result = purchases.awaitPurchase(PurchaseParams.Builder(activity, pkg).build())
            val snapshot = mapCustomerInfo(
                info = result.customerInfo,
                isFromCache = false,
                foundingLifetimeOfferEnabled = parseFoundingLifetimeEnabled(currentOffering),
            )
            AndroidRevenueCatPurchaseOutcome.Purchased(snapshot)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (err: PurchasesTransactionException) {
            when {
                err.userCancelled || err.code == PurchasesErrorCode.PurchaseCancelledError ->
                    AndroidRevenueCatPurchaseOutcome.Cancelled
                err.code == PurchasesErrorCode.PaymentPendingError ->
                    AndroidRevenueCatPurchaseOutcome.Pending
                else ->
                    AndroidRevenueCatPurchaseOutcome.Failure(err.underlyingErrorMessage ?: err.message)
            }
        } catch (err: PurchasesException) {
            mapPurchaseException(err)
        } catch (err: Throwable) {
            AndroidRevenueCatPurchaseOutcome.Failure(err.message ?: "Purchase failed")
        }
    }

    override suspend fun restorePurchases(): AndroidRevenueCatPurchaseOutcome {
        if (!isConfigured) {
            return AndroidRevenueCatPurchaseOutcome.Failure("Billing SDK not configured")
        }
        return try {
            val purchases = Purchases.sharedInstance
            val info = purchases.awaitRestore()
            val offerEnabled = try {
                parseFoundingLifetimeEnabled(purchases.awaitOfferings().current)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Throwable) {
                false
            }
            AndroidRevenueCatPurchaseOutcome.Purchased(
                mapCustomerInfo(
                    info = info,
                    isFromCache = false,
                    foundingLifetimeOfferEnabled = offerEnabled,
                ),
            )
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (err: PurchasesException) {
            mapPurchaseException(err)
        } catch (err: Throwable) {
            AndroidRevenueCatPurchaseOutcome.Failure(err.message ?: "Restore Purchases failed")
        }
    }

    override suspend fun logOut(): RevenueCatCustomerSnapshot? {
        if (!isConfigured) return null
        val info = try {
            Purchases.sharedInstance.awaitLogOut()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Throwable) {
            return null
        }
        return mapCustomerInfo(
            info = info,
            isFromCache = false,
            foundingLifetimeOfferEnabled = false,
        )
    }

    private fun mapPurchaseException(err: PurchasesException): AndroidRevenueCatPurchaseOutcome = when (err.code) {
        PurchasesErrorCode.PurchaseCancelledError -> AndroidRevenueCatPurchaseOutcome.Cancelled
        PurchasesErrorCode.PaymentPendingError -> AndroidRevenueCatPurchaseOutcome.Pending
        else -> AndroidRevenueCatPurchaseOutcome.Failure(err.underlyingErrorMessage ?: err.message)
    }

    companion object {
        const val METADATA_FOUNDING_LIFETIME_ENABLED = "founding_lifetime_enabled"

        internal fun normalizePlayProductId(rawId: String): String =
            rawId.substringBefore(':').trim()

        internal fun parseFoundingLifetimeEnabled(offering: Offering?): Boolean {
            if (offering == null) return false
            val raw = offering.metadata[METADATA_FOUNDING_LIFETIME_ENABLED] ?: return false
            return when (raw) {
                is Boolean -> raw
                is String -> raw.equals("true", ignoreCase = true)
                else -> false
            }
        }

        internal fun findPackageForSku(offering: Offering, sku: ProductSku): Package? {
            offering.availablePackages.firstOrNull { pkg ->
                normalizePlayProductId(pkg.product.purchasingData.productId) == sku.productId ||
                    normalizePlayProductId(pkg.product.id) == sku.productId
            }?.let { return it }
            return when (sku) {
                ProductSku.PRO_ANNUAL -> offering.annual
                ProductSku.PRO_MONTHLY -> offering.monthly
                ProductSku.FOUNDING_LIFETIME -> offering.lifetime
            }
        }

        internal fun mapCustomerInfo(
            info: CustomerInfo,
            isFromCache: Boolean,
            foundingLifetimeOfferEnabled: Boolean,
        ): RevenueCatCustomerSnapshot {
            val activeEntitlements = info.entitlements.active.values
            val activeProducts = buildSet {
                info.activeSubscriptions.forEach { add(normalizePlayProductId(it)) }
                activeEntitlements.forEach { add(normalizePlayProductId(it.productIdentifier)) }
            }
            val nonConsumables = info.nonSubscriptionTransactions
                .map { normalizePlayProductId(it.productIdentifier) }
                .toSet()

            val annualEntitlement = activeEntitlements.firstOrNull {
                normalizePlayProductId(it.productIdentifier) == ProductSku.PRO_ANNUAL.productId
            }
            val monthlyEntitlement = activeEntitlements.firstOrNull {
                normalizePlayProductId(it.productIdentifier) == ProductSku.PRO_MONTHLY.productId
            }
            val isTrial = annualEntitlement?.periodType == PeriodType.TRIAL
            val paidThrough = annualEntitlement?.expirationDate?.time
                ?: monthlyEntitlement?.expirationDate?.time
                ?: activeEntitlements.mapNotNull { it.expirationDate?.time }.maxOrNull()
                ?: info.getExpirationDateForProductId(ProductSku.PRO_ANNUAL.productId)?.time
                ?: info.getExpirationDateForProductId(ProductSku.PRO_MONTHLY.productId)?.time

            return RevenueCatCustomerSnapshot(
                appUserId = info.originalAppUserId,
                isFromCache = isFromCache,
                activeProductIds = activeProducts,
                purchasedNonConsumableIds = nonConsumables,
                paidThroughEpochMs = paidThrough,
                isInTrialPeriod = isTrial,
                trialEndsAtEpochMs = if (isTrial) paidThrough else null,
                isPendingPurchase = false,
                isRevokedOrRefunded = false,
                foundingLifetimeOfferEnabled = if (isFromCache) false else foundingLifetimeOfferEnabled,
            )
        }
    }
}

class AndroidRevenueCatClient(
    apiKey: String?,
    private val identityStore: BillingIdentityStore,
    private val backend: AndroidRevenueCatBackend,
    private val redactor: RedactorPort = TraVerseRedactor(),
    private val onDiagnostic: ((String) -> Unit)? = null,
) : RevenueCatClient, BillingActionPort {
    private val sanitizedKey: String? = RevenueCatApiKeyPolicy.sanitizeOrNull(apiKey)
    private val configurationAttempted = AtomicBoolean(false)

    @Volatile
    var isConfigured: Boolean = false
        private set

    val anonymousAppUserId: String
        get() = identityStore.getOrCreateAnonymousUserId()

    init {
        configureIfKeyAvailable()
    }

    // INVARIANT: Never call Purchases.configure with an empty or placeholder API key (dev/CI fail-open Free mode).
    fun configureIfKeyAvailable(): Boolean {
        val key = sanitizedKey ?: return false
        if (isConfigured) return true
        if (!configurationAttempted.compareAndSet(false, true)) {
            return isConfigured
        }
        return try {
            backend.configure(key, anonymousAppUserId)
            isConfigured = backend.isConfigured
            isConfigured
        } catch (err: Throwable) {
            emitDiagnostic("RevenueCat configure skipped (fail-open): ${scrubError(err)}")
            isConfigured = false
            false
        }
    }

    override suspend fun fetchCustomerSnapshot(): RevenueCatCustomerSnapshot? {
        if (!isConfigured) return null
        return try {
            backend.fetchCustomerSnapshot()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (err: Throwable) {
            emitDiagnostic("RevenueCat customer fetch failed (fail-open): ${scrubError(err)}")
            null
        }
    }

    suspend fun fetchStorefrontCatalog(): BillingStorefrontCatalog {
        if (!isConfigured) return BillingStorefrontCatalog.offlineDefault()
        return try {
            backend.fetchStorefrontCatalog()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (err: Throwable) {
            emitDiagnostic("RevenueCat offerings fetch failed (offline fallback): ${scrubError(err)}")
            BillingStorefrontCatalog.offlineDefault()
        }
    }

    override suspend fun purchase(sku: ProductSku): BillingActionResult {
        if (!isConfigured) {
            return BillingActionResult.Failure("Billing SDK not configured")
        }
        return try {
            when (val outcome = backend.purchase(sku)) {
                is AndroidRevenueCatPurchaseOutcome.Purchased ->
                    mapPurchasedSnapshot(outcome.snapshot)
                AndroidRevenueCatPurchaseOutcome.Pending ->
                    BillingActionResult.Pending
                AndroidRevenueCatPurchaseOutcome.Cancelled ->
                    BillingActionResult.Cancelled
                is AndroidRevenueCatPurchaseOutcome.Failure ->
                    BillingActionResult.Failure(redactor.redactMessage(outcome.message).ifBlank { "Purchase failed" })
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (err: Throwable) {
            val scrubbed = scrubError(err)
            emitDiagnostic("RevenueCat purchase failed: $scrubbed")
            BillingActionResult.Failure(scrubbed.ifBlank { "Purchase failed" })
        }
    }

    override suspend fun restorePurchases(): BillingActionResult {
        if (!isConfigured) {
            return BillingActionResult.Failure("Billing SDK not configured")
        }
        return try {
            when (val outcome = backend.restorePurchases()) {
                is AndroidRevenueCatPurchaseOutcome.Purchased ->
                    mapPurchasedSnapshot(outcome.snapshot)
                AndroidRevenueCatPurchaseOutcome.Pending ->
                    BillingActionResult.Pending
                AndroidRevenueCatPurchaseOutcome.Cancelled ->
                    BillingActionResult.Cancelled
                is AndroidRevenueCatPurchaseOutcome.Failure ->
                    BillingActionResult.Failure(redactor.redactMessage(outcome.message).ifBlank { "Restore Purchases failed" })
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (err: Throwable) {
            val scrubbed = scrubError(err)
            emitDiagnostic("RevenueCat restore failed: $scrubbed")
            BillingActionResult.Failure(scrubbed.ifBlank { "Restore Purchases failed" })
        }
    }

    suspend fun logOut(): RevenueCatCustomerSnapshot? {
        identityStore.resetAnonymousUserId()
        if (!isConfigured) return null
        return try {
            backend.logOut()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (err: Throwable) {
            emitDiagnostic("RevenueCat logout failed: ${scrubError(err)}")
            null
        }
    }

    override fun toString(): String =
        "AndroidRevenueCatClient(configured=$isConfigured, apiKey=${TraVerseRedactor.REDACTED_SECRET})"

    private suspend fun mapPurchasedSnapshot(raw: RevenueCatCustomerSnapshot): BillingActionResult {
        val mapped = RevenueCatEntitlementAdapter(
            client = object : RevenueCatClient {
                override suspend fun fetchCustomerSnapshot(): RevenueCatCustomerSnapshot = raw
            },
            redactor = redactor,
        ).fetchRemoteSnapshot()
            ?: return BillingActionResult.Failure("Billing snapshot was empty")

        return if (mapped.isPending) {
            BillingActionResult.Pending
        } else {
            BillingActionResult.Success(mapped)
        }
    }

    private fun scrubError(err: Throwable): String =
        if (redactor is TraVerseRedactor) {
            redactor.redactThrowable(err)
        } else {
            redactor.redactMessage(err.message ?: err::class.simpleName.orEmpty())
        }

    private fun emitDiagnostic(message: String) {
        onDiagnostic?.invoke(redactor.redactMessage(message))
    }
}
