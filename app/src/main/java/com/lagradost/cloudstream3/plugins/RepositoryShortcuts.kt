package com.lagradost.cloudstream3.plugins

/** Local aliases are resolved before consulting third-party URL shorteners. */
internal object RepositoryShortcuts {
    private const val ROBIN994_MANIFEST =
        "https://raw.githubusercontent.com/robin994/doGiorsHadEnough/builds/repo.json"

    fun resolve(input: String): String? = when (input.trim().lowercase()) {
        "robin994" -> ROBIN994_MANIFEST
        else -> null
    }
}
