package com.lagradost.cloudstream3.ui.next

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.drawable.DrawableCompat

/** Shared lightweight TV controls; no blur, elevation or per-frame animation. */
internal object NextTvStyle {
    /** Flat translucent surface, without gradients, borders or reflections. */
    fun capsule(context: Context, radius: Int = 25) = GradientDrawable().apply {
        setColor(0xb31b2029.toInt())
        cornerRadius = radius * context.resources.displayMetrics.density
    }

    fun applyPill(view: TextView, grouped: Boolean = false) {
        val density = view.resources.displayMetrics.density
        fun dp(value: Int) = (value * density + .5f).toInt()
        fun shape(color: Int) = GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(24).toFloat()
        }
        view.setTextColor(ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf()),
            intArrayOf(0xff10141b.toInt(), Color.WHITE)
        ))
        view.background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), shape(Color.WHITE))
            addState(intArrayOf(android.R.attr.state_selected), shape(0x26ffffff))
            addState(intArrayOf(android.R.attr.state_pressed), shape(0x33ffffff))
            addState(intArrayOf(), if (grouped) shape(Color.TRANSPARENT) else capsule(view.context, 24))
        }
        view.foreground = null
        view.compoundDrawables.filterNotNull().forEach { DrawableCompat.setTintList(it, view.textColors) }
    }
    fun applyHeroAction(view: TextView, icon: Int? = null, primary: Boolean = false) {
        fun dp(value: Int) = (value * view.resources.displayMetrics.density + .5f).toInt()
        fun shape(color: Int) = GradientDrawable().apply {
            setColor(color); cornerRadius = dp(24).toFloat()
        }
        view.background = android.graphics.drawable.StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), shape(Color.WHITE))
            addState(intArrayOf(), if (primary) shape(0xfff4f4f4.toInt()) else capsule(view.context, 24))
        }
        view.setTextColor(ColorStateList(arrayOf(intArrayOf(android.R.attr.state_focused),intArrayOf()), intArrayOf(0xff10141b.toInt(),if (primary) 0xff10141b.toInt() else Color.WHITE)))
        view.foreground = null
        view.minHeight = dp(38)
        view.minWidth = dp(38)
        view.maxLines = 1
        view.textSize = 13f
        view.setPadding(dp(if (primary) 15 else 9),dp(5),dp(if (primary) 15 else 9),dp(5))
        if (!primary && icon != null) { view.contentDescription = view.text; view.text = "" }
        setHeroIcon(view, icon, primary)
    }
    fun setHeroIcon(view: TextView, res: Int?, primary: Boolean = false) {
        val size = (20 * view.resources.displayMetrics.density + .5f).toInt()
        val icon = res?.let { androidx.appcompat.content.res.AppCompatResources.getDrawable(view.context,it)?.mutate() }
        icon?.let { it.setBounds(0,0,size,size); androidx.core.graphics.drawable.DrawableCompat.setTintList(it,view.textColors) }
        view.compoundDrawablePadding = if (primary) (6 * view.resources.displayMetrics.density + .5f).toInt() else 0
        view.setCompoundDrawables(icon,null,null,null)
    }
    fun heroHeight(viewport: Int, density: Float) = (viewport * .79f).toInt().coerceAtLeast((300 * density + .5f).toInt())
    fun captionWidth(width: Int, density: Float) = (width * .57f).toInt().coerceAtLeast((330 * density + .5f).toInt()).coerceAtMost(width)

    /** Keep the artwork full-bleed, but reserve a safe area for the text and actions. */
    fun fitHeroCaption(caption: LinearLayout, title: TextView, description: TextView, logo: ImageView,
                       width: Int, height: Int, headerInset: Int) {
        if (width <= 0 || height <= 0) return
        val density = caption.resources.displayMetrics.density
        fun dp(value: Int) = (value * density + .5f).toInt()
        val inset = (headerInset.coerceAtLeast(0) + dp(8)).coerceAtMost(height)
        val available = (height - inset) / density
        val params = caption.layoutParams as? FrameLayout.LayoutParams ?: return
        val desiredWidth = captionWidth(width,density)
        if (params.width != desiredWidth || params.height != -1 || params.topMargin != inset) {
            params.width = desiredWidth; params.height = -1; params.topMargin = inset
            caption.layoutParams = params
        }
        val gravity = Gravity.BOTTOM or Gravity.START
        if (caption.gravity != gravity) caption.gravity = gravity
        val compact = available < 335f
        val titleSize = when { available >= 335f -> 42f; available >= 275f -> 36f; else -> 30f }
        if (kotlin.math.abs(title.textSize - android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP,titleSize,title.resources.displayMetrics)) > .5f) title.textSize = titleSize
        val lines = if (available >= 335f) 3 else if (available >= 275f) 2 else 1
        if (description.maxLines != lines) description.maxLines = lines
        val logoHeight = dp(if (compact) 60 else 80)
        if (logo.minimumHeight != logoHeight) logo.minimumHeight = logoHeight
        if (logo.layoutParams.height != logoHeight) logo.layoutParams = logo.layoutParams.apply { this.height = logoHeight }
        val paddingTop = dp(if (compact) 6 else 16)
        val paddingBottom = dp(if (compact) 18 else 31)
        if (caption.paddingTop != paddingTop || caption.paddingBottom != paddingBottom)
            caption.setPaddingRelative(caption.paddingStart,paddingTop,caption.paddingEnd,paddingBottom)
    }
}
