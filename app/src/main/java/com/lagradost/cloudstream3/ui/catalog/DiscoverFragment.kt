package com.lagradost.cloudstream3.ui.catalog

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import com.lagradost.cloudstream3.MainActivity
import com.lagradost.cloudstream3.tracking.TrackingRegistry
import com.lagradost.cloudstream3.ui.settings.Globals.EMULATOR
import com.lagradost.cloudstream3.ui.settings.Globals.TV
import com.lagradost.cloudstream3.ui.settings.Globals.isLayout
import kotlinx.coroutines.launch

/** Dedicated navigation destination, distinct from the personalized Home. */
class DiscoverFragment : Fragment() {
    private val catalog: CatalogViewModel by activityViewModels()
    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View =
        CatalogPage(requireContext(), discover = true, tv = isLayout(TV or EMULATOR),
            refresh = { catalog.refresh(discover = true, force = true) },
            manage = { (activity as? MainActivity)?.openTrackingServices() },
            open = { (activity as? MainActivity)?.openCatalogDetails(it) },
            openLocal = { _, _ -> }, changed = { catalog.refreshLocal() })
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        catalog.state.observe(viewLifecycleOwner) { (view as CatalogPage).render(it) }
        viewLifecycleOwner.lifecycleScope.launch { TrackingRegistry.providers.revision.collect { catalog.refresh(discover = true) } }
    }
    override fun onResume() { super.onResume(); catalog.refresh(discover = true) }
}
