package com.lagradost.cloudstream3.ui.next

import android.graphics.Rect
import android.view.View
import com.lagradost.cloudstream3.R

/** Focus entry targets must be actionable and actually visible. In particular, do not
 * enter the old carousel's zero-size left/right sentinels through a vertical key. */
internal object HomeContentFocus {
    private val sentinels = setOf(R.id.home_preview_hidden_prev_focus, R.id.home_preview_hidden_next_focus)
    fun visible(view: View?): Boolean {
        if (view == null || !view.isShown || !view.isFocusable || !view.isEnabled || !view.isClickable || view.id in sentinels) return false
        val rect = Rect()
        return view.width > 0 && view.height > 0 && view.getGlobalVisibleRect(rect) && rect.width() > 0 && rect.height() > 0
    }
    fun request(view: View?): Boolean = visible(view) && view?.requestFocus(View.FOCUS_DOWN) == true
    fun requestFirst(root: View, exclude: Set<Int> = emptySet()): Boolean {
        if (!root.isShown) return false
        return root.getFocusables(View.FOCUS_DOWN)
            .asSequence().filter { it !== root && it.id !in exclude && visible(it) }
            .map { view -> view to Rect().apply { view.getGlobalVisibleRect(this) } }
            .sortedWith(compareBy({ it.second.top }, { it.second.left }))
            .map { it.first }
            .any { request(it) }
    }
}
