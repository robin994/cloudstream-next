package com.lagradost.cloudstream3.ui.catalog

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.lagradost.cloudstream3.MainActivity
import com.lagradost.cloudstream3.R
import com.lagradost.cloudstream3.utils.UIHelper.navigate
import com.lagradost.cloudstream3.tracking.TrackingRegistry
import com.lagradost.cloudstream3.ui.result.START_ACTION_LOAD_EP
import com.lagradost.cloudstream3.ui.settings.Globals.EMULATOR
import com.lagradost.cloudstream3.ui.settings.Globals.TV
import com.lagradost.cloudstream3.ui.settings.Globals.isLayout
import com.lagradost.cloudstream3.utils.AppContextUtils.loadSearchResult
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay

/** Same personal snapshot and card renderer as both Home modes. */
class NextLibraryFragment : Fragment() {
    private val catalog: CatalogViewModel by activityViewModels()
    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View =
        CatalogPage(requireContext(), discover = false, tv = isLayout(TV or EMULATOR),
            refresh = { catalog.refresh(force = true) }, manage = { (activity as? MainActivity)?.openTrackingServices() },
            open = { (activity as? MainActivity)?.openCatalogDetails(it) },
            openLocal = { card, resume -> if ((activity as? MainActivity)?.openSourceDetails(card, resume) != true) activity.loadSearchResult(card, if (resume) START_ACTION_LOAD_EP else 0) },
            changed = { catalog.refreshLocal() }, libraryMode = true,
            openOtherLibraries = { activity?.navigate(R.id.navigation_library_legacy) }, openCloudResume = { (activity as? MainActivity)?.openCloudResume(it) })
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        viewLifecycleOwner.lifecycleScope.launch { viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) { com.lagradost.cloudstream3.tracking.PlaybackSync.request(com.lagradost.cloudstream3.utils.DataStoreHelper.currentAccount); delay(30_000L) }
        } }
        catalog.state.observe(viewLifecycleOwner) { (view as CatalogPage).render(it) }
        viewLifecycleOwner.lifecycleScope.launch { TrackingRegistry.providers.revision.collect { catalog.refresh() } }
    }
    override fun onResume() { super.onResume(); catalog.refresh() }
}
