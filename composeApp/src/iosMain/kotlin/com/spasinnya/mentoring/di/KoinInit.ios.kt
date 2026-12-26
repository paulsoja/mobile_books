package com.spasinnya.mentoring.di

import com.spasinnya.mentoring.data.storage.datastore.provideLocaleStore
import com.spasinnya.mentoring.data.storage.datastore.provideIosTokenStore
import com.spasinnya.mentoring.billing.IosBookBilling
import com.spasinnya.mentoring.billing.iosStoreKit
import com.spasinnya.mentoring.domain.repository.BookBilling
import org.koin.dsl.module

actual fun platformModule() = module {
    single<BookBilling> { IosBookBilling(get(), iosStoreKit) }
    single { provideIosTokenStore(getPropertyOrNull<String>("apiHost")) }
    single { provideLocaleStore(Any()) }
}
