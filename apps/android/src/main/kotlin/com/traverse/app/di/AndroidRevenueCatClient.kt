package com.traverse.app.di

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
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
import com.revenuecat.purchases.VerificationResult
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
import java.security.KeyStore
import java.util.Base64
import java.util.concurrent.atomic.AtomicBoolean
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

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

interface BillingIdentityBackingStore {
    fun getString(key: String): String?
    fun putString(key: String, value: String)
    fun remove(key: String)
}

class SharedPreferencesBillingIdentityBackingStore(
    context: Context,
    prefsName: String = DEFAULT_PREFS_NAME,
) : BillingIdentityBackingStore {
    private val prefs = context.applicationContext.getSharedPreferences(prefsName, Context.MODE_PRIVATE)

    override fun getString(key: String): String? = prefs.getString(key, null)

    override fun putString(key: String, value: String) {
        prefs.edit().putString(key, value).apply()
    }

    override fun remove(key: String) {
        prefs.edit().remove(key).apply()
    }

    companion object {
        const val DEFAULT_PREFS_NAME = "traverse_billing_identity"
    }
}

interface BillingIdentityKeyProvider {
    fun getOrCreateKey(): SecretKey
    fun recreateKey(): SecretKey
}

// INVARIANT: minSdk 28 native AndroidKeyStore AES-256-GCM without deprecated androidx.security:security-crypto.
class AndroidKeyStoreBillingIdentityKeyProvider(
    private val keyAlias: String = DEFAULT_KEY_ALIAS,
) : BillingIdentityKeyProvider {
    @Synchronized
    override fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = runCatching { keyStore.getKey(keyAlias, null) as? SecretKey }.getOrNull()
        if (existing != null) {
            return existing
        }
        return generateKey()
    }

    @Synchronized
    override fun recreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        runCatching {
            if (keyStore.containsAlias(keyAlias)) {
                keyStore.deleteEntry(keyAlias)
            }
        }
        return generateKey()
    }

    private fun generateKey(): SecretKey {
        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(AES_KEY_SIZE_BITS)
            .setRandomizedEncryptionRequired(true)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val AES_KEY_SIZE_BITS = 256
        const val DEFAULT_KEY_ALIAS = "traverse_billing_identity_aes_gcm_v1"
    }
}

interface BillingIdentityCipher {
    fun encrypt(plaintext: String): String
    fun decrypt(encoded: String): String
    fun rotateKey()
}

class AesGcmBillingIdentityCipher(
    private val keyProvider: BillingIdentityKeyProvider,
) : BillingIdentityCipher {
    override fun encrypt(plaintext: String): String {
        val key = keyProvider.getOrCreateKey()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        // INVARIANT: AndroidKeyStore randomizedEncryptionRequired=true generates a fresh 12-byte IV on ENCRYPT_MODE without caller-supplied IV.
        cipher.init(Cipher.ENCRYPT_MODE, key)
        cipher.updateAAD(AAD_BYTES)
        val iv = cipher.iv
        require(iv != null && iv.size == GCM_IV_BYTES) {
            "Expected $GCM_IV_BYTES-byte GCM IV, got ${iv?.size ?: 0}"
        }
        val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        val combined = ByteArray(iv.size + ciphertext.size)
        System.arraycopy(iv, 0, combined, 0, iv.size)
        System.arraycopy(ciphertext, 0, combined, iv.size, ciphertext.size)
        return FORMAT_PREFIX + Base64.getEncoder().encodeToString(combined)
    }

    override fun decrypt(encoded: String): String {
        require(encoded.startsWith(FORMAT_PREFIX)) { "Unsupported ciphertext format prefix" }
        val combined = Base64.getDecoder().decode(encoded.removePrefix(FORMAT_PREFIX))
        require(combined.size > GCM_IV_BYTES + GCM_TAG_BYTES) { "Ciphertext payload truncated" }
        val iv = combined.copyOfRange(0, GCM_IV_BYTES)
        val ciphertext = combined.copyOfRange(GCM_IV_BYTES, combined.size)
        val key = keyProvider.getOrCreateKey()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD(AAD_BYTES)
        val plaintextBytes = cipher.doFinal(ciphertext)
        return String(plaintextBytes, Charsets.UTF_8)
    }

    override fun rotateKey() {
        keyProvider.recreateKey()
    }

    companion object {
        const val FORMAT_PREFIX = "v1:"
        const val GCM_IV_BYTES = 12
        private const val GCM_TAG_BITS = 128
        private const val GCM_TAG_BYTES = GCM_TAG_BITS / 8
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private val AAD_BYTES = "traverse_billing_identity:v1".toByteArray(Charsets.UTF_8)
    }
}

class KeystoreBillingIdentityStore(
    private val backingStore: BillingIdentityBackingStore,
    private val idGenerator: UuidV7Generator,
    private val cipher: BillingIdentityCipher,
) : BillingIdentityStore {
    constructor(
        context: Context,
        idGenerator: UuidV7Generator,
    ) : this(
        backingStore = SharedPreferencesBillingIdentityBackingStore(context),
        idGenerator = idGenerator,
        cipher = AesGcmBillingIdentityCipher(AndroidKeyStoreBillingIdentityKeyProvider()),
    )

    private var inMemoryFallbackId: String? = null

    @Synchronized
    override fun getOrCreateAnonymousUserId(): String {
        val raw = backingStore.getString(KEY_ANON_USER_ID)
        if (raw != null) {
            if (raw.startsWith(AesGcmBillingIdentityCipher.FORMAT_PREFIX)) {
                val decrypted = runCatching { cipher.decrypt(raw) }.getOrNull()?.trim()
                if (RevenueCatApiKeyPolicy.isValidAnonymousAppUserId(decrypted)) {
                    inMemoryFallbackId = null
                    return decrypted!!
                }
                backingStore.remove(KEY_ANON_USER_ID)
                runCatching { cipher.rotateKey() }
                return createAndPersistNewId()
            }

            val normalized = raw.trim()
            if (RevenueCatApiKeyPolicy.isValidAnonymousAppUserId(normalized)) {
                persistEncryptedOrFallback(normalized)
                return normalized
            }

            backingStore.remove(KEY_ANON_USER_ID)
            return createAndPersistNewId()
        }

        val fallback = inMemoryFallbackId
        if (RevenueCatApiKeyPolicy.isValidAnonymousAppUserId(fallback)) {
            return fallback!!
        }
        return createAndPersistNewId()
    }

    @Synchronized
    override fun resetAnonymousUserId(): String = createAndPersistNewId()

    private fun createAndPersistNewId(): String {
        val created = idGenerator.next().value
        persistEncryptedOrFallback(created)
        return created
    }

    private fun persistEncryptedOrFallback(userId: String) {
        val encrypted = runCatching { cipher.encrypt(userId) }.getOrElse {
            runCatching {
                cipher.rotateKey()
                cipher.encrypt(userId)
            }.getOrNull()
        }
        if (encrypted != null) {
            backingStore.putString(KEY_ANON_USER_ID, encrypted)
            inMemoryFallbackId = null
        } else {
            backingStore.remove(KEY_ANON_USER_ID)
            inMemoryFallbackId = userId
        }
    }

    companion object {
        const val KEY_ANON_USER_ID = "anonymous_app_user_id"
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
            // INVARIANT: ADR-004 §2.2 anti-loop — RevenueCat Offline Entitlements (VERIFIED_ON_DEVICE / FAILED) MUST be treated as offline/cached.
            val isConfirmedOnline = !isOfflineOrUnverified(onlineInfo.entitlements.verification)
            val offerEnabled = if (isConfirmedOnline) {
                try {
                    parseFoundingLifetimeEnabled(purchases.awaitOfferings().current)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Throwable) {
                    false
                }
            } else {
                false
            }
            return mapCustomerInfo(
                info = onlineInfo,
                isFromCache = !isConfirmedOnline,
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
        val purchases = Purchases.sharedInstance
        val currentOffering = try {
            purchases.awaitOfferings().current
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
        // INVARIANT: ADR-004 §2.1 — awaitOfferings() can return cached data offline; gate Founding Lifetime behind confirmed live FETCH_CURRENT.
        val isConfirmedOnline = verifyLiveOnlineConnectivity(purchases)
        val rawLifetimeEnabled = parseFoundingLifetimeEnabled(currentOffering)
        return resolveStorefrontCatalog(
            products = products,
            isConfirmedOnline = isConfirmedOnline,
            rawFoundingLifetimeEnabled = rawLifetimeEnabled,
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

        if (sku == ProductSku.FOUNDING_LIFETIME) {
            val isConfirmedOnline = verifyLiveOnlineConnectivity(purchases)
            if (!isConfirmedOnline || !parseFoundingLifetimeEnabled(currentOffering)) {
                return AndroidRevenueCatPurchaseOutcome.Failure("Founding Lifetime offer is currently unavailable")
            }
        }
        val pkg = findPackageForSku(currentOffering, sku)
            ?: return AndroidRevenueCatPurchaseOutcome.Failure("Product ${sku.productId} is unavailable in current offering")

        return try {
            val result = purchases.awaitPurchase(PurchaseParams.Builder(activity, pkg).build())
            val isConfirmedOnline = !isOfflineOrUnverified(result.customerInfo.entitlements.verification)
            val snapshot = mapCustomerInfo(
                info = result.customerInfo,
                isFromCache = !isConfirmedOnline,
                foundingLifetimeOfferEnabled = if (isConfirmedOnline) parseFoundingLifetimeEnabled(currentOffering) else false,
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
            val isConfirmedOnline = !isOfflineOrUnverified(info.entitlements.verification)
            val offerEnabled = if (isConfirmedOnline) {
                try {
                    parseFoundingLifetimeEnabled(purchases.awaitOfferings().current)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Throwable) {
                    false
                }
            } else {
                false
            }
            AndroidRevenueCatPurchaseOutcome.Purchased(
                mapCustomerInfo(
                    info = info,
                    isFromCache = !isConfirmedOnline,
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

    private suspend fun verifyLiveOnlineConnectivity(purchases: Purchases): Boolean {
        val liveInfo = try {
            purchases.awaitCustomerInfo(CacheFetchPolicy.FETCH_CURRENT)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Throwable) {
            return false
        }
        return !isOfflineOrUnverified(liveInfo.entitlements.verification)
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

    internal data class MappedEntitlementRecord(
        val productIdentifier: String,
        val isActive: Boolean,
        val periodType: PeriodType,
        val expirationEpochMs: Long?,
    )

    internal data class RawCustomerInfoInput(
        val originalAppUserId: String,
        val verification: VerificationResult,
        val activeSubscriptions: Set<String>,
        val nonSubscriptionProductIds: Set<String>,
        val allEntitlements: List<MappedEntitlementRecord>,
        val annualExpirationEpochMs: Long? = null,
        val monthlyExpirationEpochMs: Long? = null,
    )

    companion object {
        const val METADATA_FOUNDING_LIFETIME_ENABLED = "founding_lifetime_enabled"

        internal fun isOfflineOrUnverified(verification: VerificationResult): Boolean =
            verification == VerificationResult.VERIFIED_ON_DEVICE || verification == VerificationResult.FAILED

        internal fun resolveStorefrontCatalog(
            products: Map<ProductSku, BillingLocalizedProduct>,
            isConfirmedOnline: Boolean,
            rawFoundingLifetimeEnabled: Boolean,
        ): BillingStorefrontCatalog = BillingStorefrontCatalog(
            products = products,
            isFromOnlineOfferings = isConfirmedOnline,
            foundingLifetimeOfferEnabled = isConfirmedOnline && rawFoundingLifetimeEnabled,
        )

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
            val raw = RawCustomerInfoInput(
                originalAppUserId = info.originalAppUserId,
                verification = info.entitlements.verification,
                activeSubscriptions = info.activeSubscriptions,
                nonSubscriptionProductIds = info.nonSubscriptionTransactions
                    .map { normalizePlayProductId(it.productIdentifier) }
                    .toSet(),
                allEntitlements = info.entitlements.all.values.map { ent ->
                    MappedEntitlementRecord(
                        productIdentifier = normalizePlayProductId(ent.productIdentifier),
                        isActive = ent.isActive,
                        periodType = ent.periodType,
                        expirationEpochMs = ent.expirationDate?.time,
                    )
                },
                annualExpirationEpochMs = info.getExpirationDateForProductId(ProductSku.PRO_ANNUAL.productId)?.time,
                monthlyExpirationEpochMs = info.getExpirationDateForProductId(ProductSku.PRO_MONTHLY.productId)?.time,
            )
            return mapRawCustomerInfo(
                raw = raw,
                isFromCache = isFromCache,
                foundingLifetimeOfferEnabled = foundingLifetimeOfferEnabled,
            )
        }

        internal fun mapRawCustomerInfo(
            raw: RawCustomerInfoInput,
            isFromCache: Boolean,
            foundingLifetimeOfferEnabled: Boolean,
        ): RevenueCatCustomerSnapshot {
            // INVARIANT: ADR-004 §2.2 anti-loop — VERIFIED_ON_DEVICE / FAILED must NEVER claim online verification.
            val effectiveFromCache = isFromCache || isOfflineOrUnverified(raw.verification)
            val activeEntitlements = raw.allEntitlements.filter { it.isActive }
            val normalizedNonSubs = raw.nonSubscriptionProductIds.map(::normalizePlayProductId).toSet()
            val lifetimeId = ProductSku.FOUNDING_LIFETIME.productId

            // INVARIANT: ADR-004 §3 (Refunded / Chargeback) — never grant Founding Lifetime from historical nonSubscriptionTransactions alone; require an active entitlement.
            val lifetimeActiveInEntitlements = activeEntitlements.any { it.productIdentifier == lifetimeId }
            val lifetimeRevokedInEntitlements = raw.allEntitlements.any { it.productIdentifier == lifetimeId && !it.isActive }
            val lifetimeHistoricalTx = lifetimeId in normalizedNonSubs

            val activeProducts = buildSet {
                raw.activeSubscriptions.forEach { add(normalizePlayProductId(it)) }
                activeEntitlements.forEach { add(it.productIdentifier) }
            }
            val effectiveNonConsumables = if (lifetimeActiveInEntitlements) setOf(lifetimeId) else emptySet()
            val isLifetimeRevoked = !lifetimeActiveInEntitlements &&
                activeProducts.isEmpty() &&
                (lifetimeRevokedInEntitlements || lifetimeHistoricalTx)

            val annualEntitlement = activeEntitlements.firstOrNull {
                it.productIdentifier == ProductSku.PRO_ANNUAL.productId
            }
            val monthlyEntitlement = activeEntitlements.firstOrNull {
                it.productIdentifier == ProductSku.PRO_MONTHLY.productId
            }
            val isTrial = annualEntitlement?.periodType == PeriodType.TRIAL
            val paidThrough = annualEntitlement?.expirationEpochMs
                ?: monthlyEntitlement?.expirationEpochMs
                ?: activeEntitlements.mapNotNull { it.expirationEpochMs }.maxOrNull()
                ?: raw.annualExpirationEpochMs
                ?: raw.monthlyExpirationEpochMs

            return RevenueCatCustomerSnapshot(
                appUserId = raw.originalAppUserId,
                isFromCache = effectiveFromCache,
                activeProductIds = activeProducts,
                purchasedNonConsumableIds = effectiveNonConsumables,
                paidThroughEpochMs = paidThrough,
                isInTrialPeriod = isTrial,
                trialEndsAtEpochMs = if (isTrial) paidThrough else null,
                isPendingPurchase = false,
                isRevokedOrRefunded = isLifetimeRevoked,
                foundingLifetimeOfferEnabled = if (effectiveFromCache) false else foundingLifetimeOfferEnabled,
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
