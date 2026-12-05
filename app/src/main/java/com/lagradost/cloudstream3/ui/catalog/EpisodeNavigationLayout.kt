package com.lagradost.cloudstream3.ui.catalog

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout

/** Keep the episode controls within the same horizontal bounds as the episode rows. */
internal fun episodeNavigationLayout(
    context: Context,
    wide: Boolean,
    title: View,
    jump: View,
    season: View,
    previous: View,
    range: View,
    next: View,
): LinearLayout {
    fun dp(value: Int) = (value * context.resources.displayMetrics.density + .5f).toInt()
    fun row() = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(46)
        clipChildren = false
        clipToPadding = false
    }
    val gap = dp(8)
    val controls = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        clipChildren = false
        clipToPadding = false
    }
    val heading = row()
    if (wide) {
        heading.addView(title, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = gap })
        heading.addView(jump, LinearLayout.LayoutParams(-2, -1).apply { marginEnd = gap })
        heading.addView(season, LinearLayout.LayoutParams(-2, -1))
    } else {
        // On phones, keep the two actions together without squeezing the heading.
        controls.addView(title, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = gap })
        heading.addView(jump, LinearLayout.LayoutParams(0, -1, 1f).apply { marginEnd = gap })
        heading.addView(season, LinearLayout.LayoutParams(0, -1, 1f))
    }
    controls.addView(heading, LinearLayout.LayoutParams(-1, -2))

    val pages = row()
    previous.setPadding(0, previous.paddingTop, 0, previous.paddingBottom)
    next.setPadding(0, next.paddingTop, 0, next.paddingBottom)
    pages.addView(previous, LinearLayout.LayoutParams(dp(46), -1).apply { marginEnd = gap })
    pages.addView(range, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = gap })
    pages.addView(next, LinearLayout.LayoutParams(dp(46), -1))
    controls.addView(pages, LinearLayout.LayoutParams(-1, -2).apply { topMargin = gap })
    return controls
}
