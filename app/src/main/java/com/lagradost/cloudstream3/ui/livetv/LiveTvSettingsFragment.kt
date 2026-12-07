package com.lagradost.cloudstream3.ui.livetv

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Bundle
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.navigation.fragment.findNavController
import com.lagradost.cloudstream3.MainActivity
import com.lagradost.cloudstream3.R
import com.lagradost.cloudstream3.utils.DataStoreHelper
import com.lagradost.cloudstream3.utils.UIHelper.getResourceColor
import java.text.Collator
import java.util.Locale

/** Profile-specific TV preferences; opening this screen never downloads a playlist or EPG. */
class LiveTvSettingsFragment : Fragment() {
    private var content: LinearLayout? = null
    private var sourceRow: TextView? = null
    private var countryRow: TextView? = null
    private var guideRow: TextView? = null
    private fun dp(value: Int) = (value * resources.displayMetrics.density + .5f).toInt()
    private fun preferences() = LiveTvPreferences.load(DataStoreHelper.currentAccount)

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val ctx = requireContext()
        val fg = ctx.getResourceColor(R.attr.textColor)
        val bg = ctx.getResourceColor(R.attr.primaryBlackBackground)
        val surface = ctx.getResourceColor(R.attr.boxItemBackground)
        fun shape(focused: Boolean) = GradientDrawable().apply {
            cornerRadius = dp(12).toFloat(); setColor(surface)
            if (focused) setStroke(dp(2),Color.WHITE)
        }
        val back = ImageButton(ctx).apply {
            id = R.id.next_tv_settings_back
            setImageResource(R.drawable.ic_baseline_arrow_back_24)
            setColorFilter(fg)
            contentDescription = getString(R.string.next_catalog_back)
            isFocusable = true; isClickable = true
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_focused), shape(true))
                addState(intArrayOf(), shape(false))
            }
            setOnClickListener { findNavController().popBackStack() }
        }
        val column = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24),dp(20),dp(24),dp(24))
            addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                addView(back, LinearLayout.LayoutParams(dp(48), dp(48)))
                addView(TextView(ctx).apply {
                    setText(R.string.next_tv_settings); textSize = 26f; setTextColor(fg)
                    typeface = Typeface.create("sans-serif-medium",Typeface.NORMAL)
                    setPadding(dp(16), 0, 0, 0)
                }, LinearLayout.LayoutParams(0, -2, 1f))
            }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(16) })
        }
        fun row(action: () -> Unit) = TextView(ctx).apply {
            id = View.generateViewId(); textSize = 17f; setTextColor(fg); isFocusable = true; isClickable = true
            minHeight = dp(76); gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(dp(18),dp(12),dp(18),dp(12))
            background = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_focused),shape(true)); addState(intArrayOf(),shape(false))
            }
            setOnClickListener { action() }
            column.addView(this,LinearLayout.LayoutParams(-1,-2).apply { bottomMargin = dp(10) })
        }
        sourceRow = row(::chooseSource)
        countryRow = row(::chooseCountry)
        guideRow = row(::chooseGuide)
        val rows = listOfNotNull(back,sourceRow,countryRow,guideRow)
        rows.forEachIndexed { i, row ->
            row.nextFocusUpId = rows.getOrNull(i-1)?.id ?: R.id.next_nav_settings
            row.nextFocusDownId = rows.getOrNull(i+1)?.id ?: row.id
        }
        column.addView(TextView(ctx).apply {
            setText(R.string.next_tv_epg_help); textSize = 14f; setTextColor(ctx.getResourceColor(R.attr.grayTextColor))
            setPadding(dp(4),dp(10),dp(4),0)
        })
        content = column
        return ScrollView(ctx).apply {
            setBackgroundColor(bg); isFillViewport = true; isFocusable = false
            descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
            addView(column,ViewGroup.LayoutParams(-1,-2))
        }
    }

    override fun onResume() {
        super.onResume(); MainActivity.afterPluginsLoadedEvent += ::pluginsLoaded; render()
    }
    override fun onPause() { MainActivity.afterPluginsLoadedEvent -= ::pluginsLoaded; super.onPause() }
    override fun onDestroyView() { content = null; sourceRow = null; countryRow = null; guideRow = null; super.onDestroyView() }
    private fun pluginsLoaded(@Suppress("UNUSED_PARAMETER") force: Boolean) {
        activity?.runOnUiThread { if (isResumed) render() }
    }
    private fun label(country: String) = if (country.isBlank()) getString(R.string.next_tv_country_none)
        else Locale("",country).getDisplayCountry(Locale.getDefault()).ifBlank { country }
    private fun render() {
        if (content == null) return
        val pref = preferences()
        val names = LiveTvPreferences.providers(requireContext()).map { it.name }
        val source = pref.selected(names) ?: if (pref.source == null) getString(R.string.next_tv_source_disabled)
            else getString(R.string.next_tv_source_unavailable,pref.source)
        sourceRow?.text = "${getString(R.string.next_tv_preferred_source)}\n$source"
        countryRow?.text = "${getString(R.string.next_tv_epg_country)}\n${label(pref.country)}"
        guideRow?.text = "${getString(R.string.next_tv_epg)}\n${if (pref.guideUrl.isBlank()) getString(R.string.next_tv_epg_automatic) else getString(R.string.next_tv_epg_custom)}"
    }
    private fun save(profile: String, pref: LiveTvPreferences) {
        if (profile != DataStoreHelper.currentAccount) return
        pref.save(profile); render()
        (activity as? MainActivity)?.refreshLiveTvNavigation()
    }
    private fun chooseSource() {
        val profile = DataStoreHelper.currentAccount
        val pref = preferences()
        val names = LiveTvPreferences.providers(requireContext()).map { it.name }
        val sources = listOf(null) + names
        val labels = sources.map { it ?: getString(R.string.next_tv_source_disabled) }.toTypedArray()
        AlertDialog.Builder(requireContext()).setTitle(R.string.next_tv_preferred_source)
            .setSingleChoiceItems(labels,sources.indexOf(pref.source)) { dialog, index ->
                save(profile,pref.copy(source = sources[index])); dialog.dismiss()
            }.setNegativeButton(android.R.string.cancel,null).show()
    }
    private fun chooseCountry() {
        val profile = DataStoreHelper.currentAccount
        val pref = preferences()
        val collator = Collator.getInstance(Locale.getDefault())
        val countries = listOf("") + (Locale.getISOCountries().toList() + "XK").distinct().sortedWith { a,b -> collator.compare(label(a),label(b)) }
        val labels = countries.map(::label).toTypedArray()
        AlertDialog.Builder(requireContext()).setTitle(R.string.next_tv_epg_country)
            .setSingleChoiceItems(labels,countries.indexOf(pref.country)) { dialog,index ->
                save(profile,pref.copy(country = countries[index])); dialog.dismiss()
            }.setNegativeButton(android.R.string.cancel,null).show()
    }
    private fun chooseGuide() {
        val profile = DataStoreHelper.currentAccount
        val pref = preferences()
        val options = arrayOf(getString(R.string.next_tv_epg_automatic),getString(R.string.next_tv_epg_custom))
        AlertDialog.Builder(requireContext()).setTitle(R.string.next_tv_epg)
            .setSingleChoiceItems(options,if (pref.guideUrl.isBlank()) 0 else 1) { dialog,index ->
                dialog.dismiss()
                if (index == 0) save(profile,pref.copy(guideUrl = "")) else editGuide(profile,pref)
            }.setNegativeButton(android.R.string.cancel,null).show()
    }
    private fun editGuide(profile: String, pref: LiveTvPreferences) {
        val input = EditText(requireContext()).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine(true); setHint(R.string.next_tv_epg_hint); setText(pref.guideUrl)
        }
        val dialog = AlertDialog.Builder(requireContext()).setTitle(R.string.next_tv_epg_custom).setView(input)
            .setPositiveButton(android.R.string.ok,null).setNegativeButton(android.R.string.cancel,null).show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val url = CountryGuides.validUrl(input.text.toString())
            if (url == null) input.error = getString(R.string.next_tv_invalid_url)
            else { save(profile,pref.copy(guideUrl = url)); dialog.dismiss() }
        }
    }
}
