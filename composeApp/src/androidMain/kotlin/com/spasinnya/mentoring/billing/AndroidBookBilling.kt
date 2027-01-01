package com.spasinnya.mentoring.billing

import android.app.Activity
import android.content.Context
import android.icu.number.NumberFormatter
import android.icu.text.NumberFormat
import android.icu.util.Currency
import android.os.Build
import android.util.Base64
import com.spasinnya.mentoring.data.storage.datastore.TokenStore
import org.json.JSONObject
import com.android.billingclient.api.*
import com.spasinnya.mentoring.domain.model.BookMeta
import com.spasinnya.mentoring.domain.model.PurchaseStatus
import com.spasinnya.mentoring.domain.repository.BookBilling
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.*
import io.ktor.http.isSuccess
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import java.lang.ref.WeakReference
import java.math.BigDecimal
import java.util.Locale
import kotlin.coroutines.resume

/** Non-consumable books. Google retains tokens until the backend acknowledges them. */
class AndroidBookBilling(context: Context, private val http: HttpClient, private val tokens: TokenStore) : BookBilling {
    private val cache = context.getSharedPreferences("confirmed_book_access", Context.MODE_PRIVATE)
    private val refreshMutex = Mutex()

    // The JWT subject only namespaces the offline cache. The server decides all grants.
    private suspend fun cacheKey(): String? = attempt {
        val payload = tokens.read()?.accessToken?.split('.')?.getOrNull(1) ?: return@attempt null
        val json = String(Base64.decode(payload, Base64.URL_SAFE or Base64.NO_WRAP), Charsets.UTF_8)
        JSONObject(json).getString("sub").toLong().toString()
    }

    private suspend fun <T> attempt(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }
    private var activity = WeakReference<Activity>(null)
    private val connectionMutex = Mutex()
    private val purchaseMutex = Mutex()
    @Volatile private var checkout: CompletableDeferred<Pair<BillingResult, List<Purchase>>>? = null
    private val client = BillingClient.newBuilder(context.applicationContext)
        .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
        .enableAutoServiceReconnection()
        .setListener { result, purchases -> checkout?.complete(result to purchases.orEmpty()) }
        .build()

    fun attach(activity: Activity) { this.activity = WeakReference(activity) }
    fun detach(activity: Activity) { if (this.activity.get() === activity) this.activity.clear() }

    private suspend fun connect() = connectionMutex.withLock {
        if (client.isReady) return@withLock
        billingTimeout(20_000) {
            suspendCancellableCoroutine { continuation ->
                client.startConnection(object : BillingClientStateListener {
                    override fun onBillingSetupFinished(result: BillingResult) {
                        if (continuation.isActive) continuation.resume(result)
                    }
                    override fun onBillingServiceDisconnected() = Unit
                })
            }.requireSuccess()
        }
    }

    private suspend inline fun <reified T> get(path: String): T {
        val response = http.get(path)
        check(response.status.isSuccess()) { "Purchase service unavailable (${response.status.value})" }
        return response.body()
    }

    private suspend fun submit(purchase: Purchase): StoreAccess {
        check(purchase.purchaseState == Purchase.PurchaseState.PURCHASED)
        val response = http.post("purchases/android") { setBody(PurchaseProof(purchase.purchaseToken)) }
        check(response.status.isSuccess()) { "Purchase verification failed (${response.status.value})" }
        return response.body<StoreAccess>().also { check(it.granted) }
    }

    private suspend fun owned(): List<Purchase> = billingTimeout(20_000) {
        suspendCancellableCoroutine { continuation ->
            client.queryPurchasesAsync(QueryPurchasesParams.newBuilder()
                .setProductType(BillingClient.ProductType.INAPP).build()) { result, purchases ->
                if (continuation.isActive) continuation.resume(result to purchases)
            }
        }.let { (result, purchases) -> result.requireSuccess(); purchases }
    }

    private suspend fun details(ids: List<String>): List<ProductDetails> {
        if (ids.isEmpty()) return emptyList()
        return billingTimeout(20_000) {
            suspendCancellableCoroutine { continuation ->
                client.queryProductDetailsAsync(QueryProductDetailsParams.newBuilder()
                    .setProductList(ids.distinct().map { id -> QueryProductDetailsParams.Product.newBuilder()
                        .setProductId(id).setProductType(BillingClient.ProductType.INAPP).build() }).build()) { result, products ->
                    if (continuation.isActive) continuation.resume(result to products.productDetailsList)
                }
            }.let { (result, products) -> result.requireSuccess(); products }
        }
    }

    override suspend fun refresh(books: List<BookMeta>): List<BookMeta> = refreshMutex.withLock {
        val key = cacheKey()
        val products = attempt {
            val account = get<StoreAccount>("purchases/android/account")
            if (account.billingEnabled) loadProducts(books, account.obfuscatedAccountId) else emptyList()
        }.orEmpty()
        val confirmed = attempt { get<Entitlements>("me/entitlements").products.toSet() }
        if (key == null || key != cacheKey()) return@withLock books.map { it.withAccess(emptySet(), emptyList()) }
        val access = if (confirmed != null) {
            cache.edit().putStringSet(key, confirmed.map { it.toString() }.toSet()).apply()
            confirmed
        } else cache.getStringSet(key, emptySet()).orEmpty().mapNotNull { it.toLongOrNull() }.toSet()
        books.map { it.withAccess(access, products) }
    }

    private suspend fun loadProducts(books: List<BookMeta>, account: String): List<ProductDetails> {
        connect()
        if (checkout == null) {
            for (purchase in owned()) {
                if (purchase.purchaseState == Purchase.PurchaseState.PURCHASED &&
                    purchase.accountIdentifiers?.obfuscatedAccountId == account) {
                    // Retry all completed purchases, including already acknowledged purchases.
                    try { submit(purchase) } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { /* Retry on next foreground/catalog refresh. */ }
                }
            }
        }
        return details(books.mapNotNull { it.playProduct()?.storeId })
    }

    private fun BookMeta.withAccess(access: Set<Long>, products: List<ProductDetails>): BookMeta {
        val product = playProduct() ?: return withFreeAccess()
        val offer = products.singleOrNull { it.productId == product.storeId }?.permanentOffer()
        return copy(
            isPurchased = product.accessId in access,
            priceLabel = offer?.localizedPrice(language).orEmpty(),
            canPurchase = offer != null,
        )
    }

    private fun ProductDetails.OneTimePurchaseOfferDetails.localizedPrice(language: String): String {
        val locale = Locale.forLanguageTag(language)
        val amount = BigDecimal.valueOf(priceAmountMicros, 6)
        val currency = Currency.getInstance(priceCurrencyCode)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            NumberFormatter.withLocale(locale)
                .unit(currency)
                .unitWidth(NumberFormatter.UnitWidth.NARROW)
                .format(amount)
                .toString()
        } else {
            NumberFormat.getCurrencyInstance(locale).apply {
                this.currency = currency
            }.format(amount)
        }
    }

    private fun BookMeta.playProduct(): PlayBookProduct? = when (bookNumber to language) {
        1 to "uk" -> PlayBookProduct("mentorship_1_uk", 20)
        1 to "en" -> PlayBookProduct("mentorship_1_en", 10)
        0 to "uk" -> PlayBookProduct("mentorship_0_uk", 21)
        else -> null
    }

    private fun BookMeta.withFreeAccess() = copy(isPurchased = true, priceLabel = "", canPurchase = false)

    override suspend fun purchase(book: BookMeta): PurchaseStatus = purchaseMutex.withLock {
        val key = checkNotNull(cacheKey())
        suspend fun grant(purchase: Purchase): PurchaseStatus {
            val access = submit(purchase)
            refreshMutex.withLock {
                check(key == cacheKey())
                val ids = cache.getStringSet(key, emptySet()).orEmpty() + access.productId.toString()
                cache.edit().putStringSet(key, ids).apply()
            }
            return PurchaseStatus(access.productId.toInt(), access.granted)
        }
        val productId = checkNotNull(book.playProduct()?.storeId) { "Product unavailable" }
        val storeAccount = get<StoreAccount>("purchases/android/account")
        check(storeAccount.billingEnabled) { "Android billing is disabled" }
        connect()
        val account = storeAccount.obfuscatedAccountId
        val previous = owned().firstOrNull { productId in it.products }
        if (previous != null) {
            if (previous.purchaseState == Purchase.PurchaseState.PENDING)
                return@withLock PurchaseStatus(0, false, pending = true)
            check(previous.accountIdentifiers?.obfuscatedAccountId == account) { "Purchase belongs to another account" }
            return@withLock grant(previous)
        }
        val product = details(listOf(productId)).singleOrNull() ?: error("Product unavailable")
        val offer = product.permanentOffer() ?: error("Purchase offer unavailable")
        val deferred = CompletableDeferred<Pair<BillingResult, List<Purchase>>>()
        checkout = deferred
        try {
            val launchResult = withContext(Dispatchers.Main.immediate) {
                val host = activity.get()?.takeUnless { it.isFinishing || it.isDestroyed }
                    ?: error("No active purchase screen")
                val productBuilder = BillingFlowParams.ProductDetailsParams.newBuilder().setProductDetails(product)
                offer.offerToken?.let(productBuilder::setOfferToken)
                val productParams = productBuilder.build()
                client.launchBillingFlow(host, BillingFlowParams.newBuilder()
                    .setObfuscatedAccountId(account).setProductDetailsParamsList(listOf(productParams)).build())
            }
            if (launchResult.responseCode == BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED) {
                val purchase = owned().first { productId in it.products }
                if (purchase.purchaseState == Purchase.PurchaseState.PENDING)
                    return@withLock PurchaseStatus(0, false, pending = true)
                return@withLock grant(purchase)
            }
            launchResult.requireSuccess()
            val (result, purchases) = billingTimeout(5 * 60_000L) { deferred.await() }
            if (result.responseCode == BillingClient.BillingResponseCode.USER_CANCELED)
                return@withLock PurchaseStatus(0, false)
            result.requireSuccess()
            val purchase = purchases.firstOrNull { productId in it.products } ?: error("Purchase missing")
            if (purchase.purchaseState == Purchase.PurchaseState.PENDING)
                return@withLock PurchaseStatus(0, false, pending = true)
            // Server checks the token, account, product mapping and Google state before granting access.
            grant(purchase)
        } finally {
            checkout = null
        }
    }

    private fun ProductDetails.permanentOffer(): ProductDetails.OneTimePurchaseOfferDetails? =
        (oneTimePurchaseOfferDetailsList.orEmpty().ifEmpty { listOfNotNull(oneTimePurchaseOfferDetails) })
            .filter { it.rentalDetails == null && it.preorderDetails == null }
            .minByOrNull { it.priceAmountMicros }

    private suspend fun <T> billingTimeout(timeout: Long, block: suspend CoroutineScope.() -> T): T {
        // Only a store timeout becomes an error; cancellation of the screen still propagates.
        return withTimeoutOrNull(timeout) { Result.success(block()) }?.getOrThrow()
            ?: error("Google Play timed out")
    }

    private fun BillingResult.requireSuccess() {
        check(responseCode == BillingClient.BillingResponseCode.OK) { "Google Play billing error ($responseCode)" }
    }
}

@Serializable private data class StoreAccount(val obfuscatedAccountId: String, val billingEnabled: Boolean = true)
@Serializable private data class PurchaseProof(val purchaseToken: String)
@Serializable private data class StoreAccess(val productId: Long, val granted: Boolean)
@Serializable private data class Entitlements(val products: List<Long>)
private data class PlayBookProduct(val storeId: String, val accessId: Long)
