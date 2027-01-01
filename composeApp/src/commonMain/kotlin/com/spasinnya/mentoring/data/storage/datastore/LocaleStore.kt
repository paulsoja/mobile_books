package com.spasinnya.mentoring.data.storage.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.spasinnya.mentoring.domain.enums.Language
import io.github.aakira.napier.Napier
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map
import okio.Path
import kotlin.time.ExperimentalTime

interface LocaleStore {
    fun flow(): Flow<String?>
    suspend fun read(): String?
    suspend fun save(langTag: String)
    suspend fun clear()
}

private object LocaleStoreKeys {
    val LocaleTagKey = stringPreferencesKey("locale_tag")
}

@OptIn(ExperimentalTime::class)
internal fun localeStoreFromPath(filePath: Path, deviceTag: String?): LocaleStore {
    val initialTag = Language.fromTag(deviceTag).tag
    val key = LocaleStoreKeys.LocaleTagKey
    val ds: DataStore<Preferences> = PreferenceDataStoreFactory.createWithPath(
        corruptionHandler = null,
        migrations = emptyList(),
        produceFile = { filePath }
    )

    return object : LocaleStore {
        override fun flow(): Flow<String?> =
            ds.data
                .map { prefs ->
                    val saved = prefs[key]
                    if (saved != null && Language.supportedLanguages.any { it.tag == saved }) {
                        return@map saved
                    }
                    ds.edit { current ->
                        current[key] = current[key]?.let { Language.fromTag(it).tag } ?: initialTag
                    }[key] ?: initialTag
                }
                .catch {
                    Napier.e(it) { "LocaleStore: ds.data failed. filePath=$filePath" }
                    emit(initialTag)
                }
                .distinctUntilChanged()

        override suspend fun read(): String? = flow().firstOrNull()

        override suspend fun save(langTag: String) {
            Napier.d { "LocaleStore: save langTag=$langTag" }
            ds.edit { p -> p[key] = Language.fromTag(langTag).tag }
        }

        override suspend fun clear() { ds.edit { it.clear() } }
    }
}

expect fun provideLocaleStore(appContext: Any): LocaleStore