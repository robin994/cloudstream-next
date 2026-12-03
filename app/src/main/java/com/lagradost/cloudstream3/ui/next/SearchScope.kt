package com.lagradost.cloudstream3.ui.next

/** Search is independent of the category currently browsed on Home. */
enum class SearchScope {
    ALL, CURRENT, CUSTOM;

    fun providers(eligible: Set<String>, current: String?, custom: Set<String>): Set<String> = when (this) {
        ALL -> eligible
        CURRENT -> setOfNotNull(current).intersect(eligible)
        CUSTOM -> eligible.intersect(custom)
    }
}
