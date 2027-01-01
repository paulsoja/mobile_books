package com.spasinnya.mentoring.domain.enums

enum class Language(val tag: String) {
    UA("uk"),
    EN("en"),
    RU("ru"),
    DE("de"),
    System("en");

    companion object {
        val supportedLanguages = listOf(UA, EN)
        val default: Language = EN

        fun fromTag(tag: String?): Language {
            if (tag.isNullOrBlank()) return default

            val normalized = tag.trim().lowercase()

            val base = normalized
                .replace('_', '-')
                .substringBefore('-')

            return supportedLanguages.firstOrNull { it.tag == base } ?: default
        }
    }
}