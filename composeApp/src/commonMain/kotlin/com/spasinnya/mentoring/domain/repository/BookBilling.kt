package com.spasinnya.mentoring.domain.repository

import com.spasinnya.mentoring.domain.model.BookMeta
import com.spasinnya.mentoring.domain.model.PurchaseStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/** Platform store integration. Access is granted only after backend verification. */
interface BookBilling {
    val canRestorePurchases: Boolean get() = false
    val purchaseUpdates: Flow<Unit> get() = emptyFlow()
    suspend fun restorePurchases() = Unit
    suspend fun refresh(books: List<BookMeta>): List<BookMeta>
    suspend fun purchase(book: BookMeta): PurchaseStatus
}
