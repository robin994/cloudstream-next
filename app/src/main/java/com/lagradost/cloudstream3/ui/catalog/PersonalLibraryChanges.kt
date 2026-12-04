package com.lagradost.cloudstream3.ui.catalog

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

object PersonalLibraryChanges {
    private val counter = MutableStateFlow(0L)
    val revision = counter.asStateFlow()
    fun notifyChanged() { counter.update { it + 1 } }
}
