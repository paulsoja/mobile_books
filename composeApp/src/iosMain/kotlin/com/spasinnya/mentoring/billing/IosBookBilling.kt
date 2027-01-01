package com.spasinnya.mentoring.billing

import com.spasinnya.mentoring.domain.model.BookMeta
import com.spasinnya.mentoring.di.initKoin
import com.spasinnya.mentoring.domain.model.PurchaseStatus
import com.spasinnya.mentoring.domain.repository.BookBilling
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.*
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlin.concurrent.Volatile
import kotlin.coroutines.resume

interface IosStoreKit {
    fun loadPrice(productId: String, language: String, complete: (String?) -> Unit)
    fun buy(productId: String, accountToken: String, complete: (IosCheckoutResult) -> Unit)
    fun recover(accountToken: String, complete: () -> Unit)
    fun sync(complete: (Boolean) -> Unit)
    fun listen(submit: (String, (Boolean) -> Unit) -> Unit, onGranted: () -> Unit)
}

enum class IosCheckoutResult { Purchased, Pending, Cancelled, Failed }

internal lateinit var iosStoreKit: IosStoreKit

fun startIosApp(store: IosStoreKit, sandboxApiHost: String?) {
    iosStoreKit = store
    val testHost = sandboxApiHost?.trim()?.takeIf { it.isNotEmpty() }
    require(testHost == null || Regex("[a-zA-Z0-9][a-zA-Z0-9.-]*").matches(testHost))
    initKoin {
        if (testHost != null) properties(mapOf("apiHost" to testHost))
    }
}

internal class IosBookBilling(private val http: HttpClient, private val store: IosStoreKit) : BookBilling {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val checkout = Mutex()
    private val grants = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    override val purchaseUpdates = grants.asSharedFlow()
    @Volatile
    override var canRestorePurchases = false
        private set

    init {
        store.listen(submit = { signedTransaction, complete ->
            scope.launch {
                val granted = attempt {
                    val response = http.post("purchases/ios") {
                        setBody(IosPurchaseProof(signedTransaction))
                    }
                    response.status.isSuccess() && response.body<IosAccess>().granted
                } ?: false
                complete(granted)
            }
        }, onGranted = { grants.tryEmit(Unit) })
    }

    override suspend fun refresh(books: List<BookMeta>): List<BookMeta> = checkout.withLock {
        val account = attempt { get<IosAccount>("purchases/ios/account") }
        canRestorePurchases = account?.billingEnabled == true
        if (account?.billingEnabled == false) return@withLock books
        if (account != null) {
            suspendCancellableCoroutine { continuation ->
                store.recover(account.appAccountToken) { continuation.resume(Unit) }
            }
        }
        val products = attempt { get<IosEntitlements>("me/entitlements").products }.orEmpty()
        books.map { book ->
            val product = book.iosProduct() ?: return@map book
            val purchased = product.accessId in products
            val price = if (account?.billingEnabled == true && !purchased) {
                suspendCancellableCoroutine<String?> { continuation ->
                    store.loadPrice(product.storeId, book.language) { continuation.resume(it) }
                }
            } else null
            book.copy(
                isPurchased = purchased,
                priceLabel = price.orEmpty(),
                canPurchase = price != null,
            )
        }
    }

    override suspend fun restorePurchases() = checkout.withLock {
        val account = get<IosAccount>("purchases/ios/account")
        check(account.billingEnabled) { "iOS billing is disabled" }
        val synced = suspendCancellableCoroutine<Boolean> { continuation ->
            store.sync { continuation.resume(it) }
        }
        check(synced) { "App Store synchronization failed" }
    }

    override suspend fun purchase(book: BookMeta): PurchaseStatus = checkout.withLock {
        val product = checkNotNull(book.iosProduct()) { "Unknown App Store product" }
        val account = get<IosAccount>("purchases/ios/account")
        check(account.billingEnabled) { "iOS billing is disabled" }
        when (suspendCancellableCoroutine<IosCheckoutResult> { continuation ->
            store.buy(product.storeId, account.appAccountToken) { continuation.resume(it) }
        }) {
            IosCheckoutResult.Purchased -> PurchaseStatus(product.accessId, purchased = true)
            IosCheckoutResult.Pending -> PurchaseStatus(0, purchased = false, pending = true)
            IosCheckoutResult.Cancelled -> PurchaseStatus(0, purchased = false)
            IosCheckoutResult.Failed -> error("App Store purchase could not be confirmed")
        }
    }

    private suspend inline fun <reified T> get(path: String): T {
        val response = http.get(path)
        check(response.status.isSuccess()) { "Purchase service unavailable" }
        return response.body()
    }

    private suspend fun <T> attempt(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private fun BookMeta.iosProduct(): IosBookProduct? = when (bookNumber to language) {
        1 to "uk" -> IosBookProduct("mentorship_1_uk", 20)
        1 to "en" -> IosBookProduct("mentorship_1_en", 10)
        0 to "uk" -> IosBookProduct("mentorship_0_uk", 21)
        else -> null
    }
}

private data class IosBookProduct(val storeId: String, val accessId: Int)

@Serializable private data class IosAccount(val appAccountToken: String, val billingEnabled: Boolean)
@Serializable private data class IosPurchaseProof(val signedTransaction: String)
@Serializable private data class IosAccess(val granted: Boolean)
@Serializable private data class IosEntitlements(val products: List<Int>)
