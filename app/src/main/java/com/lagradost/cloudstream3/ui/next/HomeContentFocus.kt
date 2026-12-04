package com.lagradost.cloudstream3.ui.next

import android.graphics.Rect
import android.view.View
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.core.view.doOnNextLayout
import com.lagradost.cloudstream3.ui.catalog.CatalogPage
import com.lagradost.cloudstream3.R

/** Focus entry targets must be actionable and actually visible. In particular, do not
 * enter the old carousel's zero-size left/right sentinels through a vertical key. */
internal object HomeContentFocus {
    private val sentinels = setOf(R.id.home_preview_hidden_prev_focus, R.id.home_preview_hidden_next_focus)
    fun contains(root: View, child: View?): Boolean {
        var current = child
        while (current != null) {
            if (current === root) return true
            current = current.parent as? View
        }
        return false
    }
    private fun actionable(view: View?): Boolean = view != null && view.isShown && view.isFocusable && view.isEnabled && view.isClickable && view.id !in sentinels
    fun visible(view: View?): Boolean {
        if (!actionable(view) || view == null) return false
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
    /** A row can already be laid out below the viewport. It is a valid DOWN target:
     * requestFocus/requestRectangleOnScreen lets the outer recycler reveal it. */
    fun requestFirstAttached(root: View): Boolean {
        if (!root.isShown || !root.isAttachedToWindow) return false
        return root.getFocusables(View.FOCUS_DOWN).asSequence()
            .filter { it !== root && actionable(it) && it.width > 0 && it.height > 0 }
            .map { view -> view to IntArray(2).apply { view.getLocationOnScreen(this) } }
            .sortedWith(compareBy({ it.second[1] }, { it.second[0] }))
            .map { it.first }
            .any { target ->
                if (!target.requestFocus(View.FOCUS_DOWN)) false
                else { target.requestRectangleOnScreen(Rect(0,0,target.width,target.height),true); true }
            }
    }

    /** Source Home is a vertical recycler: item 0 is the banner and personal shelves,
     * subsequent items are horizontal provider rows. Follow that order, not stale XML IDs. */
    class SourceRows {
        private var generation = 0
        fun cancel() { generation++ }
        fun down(master: RecyclerView, focused: View): Boolean {
            if (!master.isShown || !contains(master,focused)) return false
            val item = master.findContainingItemView(focused) ?: return false
            val position = master.getChildAdapterPosition(item)
            if (position == RecyclerView.NO_POSITION) return false
            val token = ++generation
            val header = item.findViewById<View>(R.id.home_header)
            if (header != null) {
                val banner = header.findViewById<View>(R.id.home_preview_info_btt)
                val personal = header.findViewById<CatalogPage>(R.id.next_source_personal_shelves)
                if (banner != null && contains(banner,focused)) {
                    if (personal?.requestNextSourceShelf(null) == true) return true
                } else if (personal != null && contains(personal,focused)) {
                    if (personal.requestNextSourceShelf(focused)) return true
                } else return false
            } else if (item.findViewById<View>(R.id.home_child_recyclerview) == null) return false
            focusFollowing(master,position+1,token)
            // No populated row? Keep the current focus. Never let framework navigation wrap to Home.
            return true
        }
        private fun focusFollowing(master: RecyclerView, start: Int, token: Int) {
            if (token != generation || !master.isShown || !master.isAttachedToWindow) return
            val count = master.adapter?.itemCount ?: return
            for (position in start until count) {
                val item = master.findViewHolderForAdapterPosition(position)?.itemView
                if (item == null) {
                    // The next row has not been materialized yet. Scroll it into layout, then
                    // request its actual card, never a placeholder or the old carousel sentinels.
                    val manager = master.layoutManager as? LinearLayoutManager ?: return
                    master.doOnNextLayout {
                        if (token == generation && master.isShown && master.isAttachedToWindow) {
                            val next = master.findViewHolderForAdapterPosition(position)?.itemView
                            val row = next?.findViewById<View>(R.id.home_child_recyclerview)
                            if (row == null) {
                                master.postOnAnimation { focusFollowing(master,position+1,token) }
                            } else if (!requestFirstAttached(row)) {
                                // Nested ListAdapter may commit on the next frame.
                                master.postOnAnimation {
                                    if (token == generation && master.isShown && !requestFirstAttached(row)) focusFollowing(master,position+1,token)
                                }
                            }
                        }
                    }
                    manager.scrollToPositionWithOffset(position,0)
                    return
                }
                val row = item.findViewById<View>(R.id.home_child_recyclerview) ?: continue
                if (requestFirstAttached(row)) return
            }
        }
    }

}
