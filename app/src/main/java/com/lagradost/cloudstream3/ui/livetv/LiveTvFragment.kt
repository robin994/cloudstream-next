package com.lagradost.cloudstream3.ui.livetv

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.fragment.findNavController
import com.lagradost.cloudstream3.APIHolder
import com.lagradost.cloudstream3.LiveStreamLoadResponse
import com.lagradost.cloudstream3.MainActivity
import com.lagradost.cloudstream3.MovieLoadResponse
import com.lagradost.cloudstream3.R
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.mvvm.Resource
import com.lagradost.cloudstream3.plugins.PluginManager
import com.lagradost.cloudstream3.ui.APIRepository
import com.lagradost.cloudstream3.ui.player.GeneratorPlayer
import com.lagradost.cloudstream3.ui.player.RepoLinkGenerator
import com.lagradost.cloudstream3.ui.result.buildResultEpisode
import com.lagradost.cloudstream3.ui.result.getId
import com.lagradost.cloudstream3.utils.DataStoreHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** An independent live-TV destination; returning from the player restores the guide. */
class LiveTvFragment : Fragment() {
    private val model: LiveTvViewModel by viewModels()
    private var guideView: LiveTvGuideView? = null
    private var playing: Job? = null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View =
        LiveTvGuideView(requireContext(), ::searchChannel, { model.refresh(true) }, ::play).also { guideView = it }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        model.state.observe(viewLifecycleOwner) { guideView?.render(it) }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (true) { guideView?.tick(); delay(30_000L) }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        MainActivity.afterPluginsLoadedEvent += ::pluginsLoaded
        model.refresh()
    }
    override fun onPause() {
        MainActivity.afterPluginsLoadedEvent -= ::pluginsLoaded
        playing?.cancel()
        super.onPause()
    }
    override fun onDestroyView() { playing?.cancel(); guideView = null; super.onDestroyView() }

    private fun pluginsLoaded(@Suppress("UNUSED_PARAMETER") force: Boolean) {
        activity?.runOnUiThread { if (isResumed && guideView != null) model.refresh() }
    }

    private fun searchChannel() {
        val view = guideView ?: return
        ChannelNumberDialog.show(requireContext(), view::findNumber)
    }

    private fun play(channel: LiveChannel) {
        if (playing?.isActive == true || !isResumed || PluginManager.isSafeMode()) return
        val profile = DataStoreHelper.currentAccount
        guideView?.opening(channel)
        playing = viewLifecycleOwner.lifecycleScope.launch {
            try {
                val resolved = withContext(Dispatchers.IO) {
                    val api = APIHolder.getApiFromNameNull(channel.source) ?: return@withContext null
                    if (TvType.Live !in api.supportedTypes) return@withContext null
                    val page = (APIRepository(api).load(channel.result.url) as? Resource.Success)?.value ?: return@withContext null
                    if (page.type != TvType.Live || page.apiName != channel.source || page.comingSoon) return@withContext null
                    val data = when (page) {
                        is LiveStreamLoadResponse -> page.dataUrl
                        is MovieLoadResponse -> page.dataUrl
                        else -> return@withContext null
                    }
                    if (data.isBlank()) return@withContext null
                    val id = page.getId()
                    val episode = buildResultEpisode(page.name,page.name,page.posterUrl,0,
                        data = data,apiName = page.apiName,id = id,index = 0,tvType = TvType.Live,parentId = id)
                    RepoLinkGenerator(listOf(episode),page)
                }
                if (!isResumed || DataStoreHelper.currentAccount != profile || findNavController().currentDestination?.id != R.id.navigation_live_tv) return@launch
                if (resolved == null) {
                    Toast.makeText(requireContext(),R.string.next_tv_play_failed,Toast.LENGTH_LONG).show()
                } else {
                    findNavController().navigate(R.id.global_to_navigation_player,GeneratorPlayer.newInstance(resolved,0))
                }
            } catch (e: CancellationException) { throw e } catch (_: Exception) {
                if (isResumed) Toast.makeText(requireContext(),R.string.next_tv_play_failed,Toast.LENGTH_LONG).show()
            } finally { guideView?.opening(null) }
        }
    }
}
