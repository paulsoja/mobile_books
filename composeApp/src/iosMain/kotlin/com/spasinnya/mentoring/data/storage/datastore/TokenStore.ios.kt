package com.spasinnya.mentoring.data.storage.datastore

import okio.Path.Companion.toPath
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSUserDomainMask

actual fun provideTokenStore(appContext: Any): TokenStore = provideIosTokenStore(null)

internal fun provideIosTokenStore(testHost: String?): TokenStore {
    val documents = (NSSearchPathForDirectoriesInDomains(
        NSDocumentDirectory, NSUserDomainMask, true
    ).first() as String).toPath()
    val fileName = testHost?.let { "tokens-$it.preferences_pb" } ?: "tokens.preferences_pb"
    val file = documents / "datastore" / fileName
    return tokenStoreFromPath(file)
}
