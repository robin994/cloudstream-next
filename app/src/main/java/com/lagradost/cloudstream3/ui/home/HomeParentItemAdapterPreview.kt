package com.lagradost.cloudstream3.ui.home

import android.content.Context
import android.os.Bundle
import android.os.Parcelable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.SearchView
import androidx.core.content.ContextCompat
import androidx.core.view.isGone
import androidx.core.view.isVisible
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import androidx.viewbinding.ViewBinding
import androidx.viewpager2.widget.ViewPager2
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.navigation.NavigationBarItemView
import com.lagradost.cloudstream3.CloudStreamApp.Companion.getActivity
import com.lagradost.cloudstream3.CommonActivity.activity
import com.lagradost.cloudstream3.HomePageList
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.MainActivity
import com.lagradost.cloudstream3.R
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.databinding.FragmentHomeHeadBinding
import com.lagradost.cloudstream3.databinding.FragmentHomeHeadTvBinding
import com.lagradost.cloudstream3.mvvm.Resource
import com.lagradost.cloudstream3.mvvm.debugException
import com.lagradost.cloudstream3.mvvm.logError
import com.lagradost.cloudstream3.mvvm.observe
import com.lagradost.cloudstream3.ui.ViewHolderState
import com.lagradost.cloudstream3.ui.WatchType
import com.lagradost.cloudstream3.ui.account.AccountHelper.showAccountEditDialog
import com.lagradost.cloudstream3.ui.account.AccountHelper.showAccountSelectLinear
import com.lagradost.cloudstream3.ui.account.AccountViewModel
import com.lagradost.cloudstream3.ui.result.FOCUS_SELF
import com.lagradost.cloudstream3.ui.result.ResultFragment.bindLogo
import com.lagradost.cloudstream3.ui.result.ResultViewModel2
import com.lagradost.cloudstream3.ui.result.START_ACTION_RESUME_LATEST
import com.lagradost.cloudstream3.ui.result.getId
import com.lagradost.cloudstream3.ui.result.setLinearListLayout
import com.lagradost.cloudstream3.ui.search.SEARCH_ACTION_LOAD
import com.lagradost.cloudstream3.ui.search.SEARCH_ACTION_SHOW_METADATA
import com.lagradost.cloudstream3.ui.search.SearchClickCallback
import com.lagradost.cloudstream3.ui.settings.Globals.EMULATOR
import com.lagradost.cloudstream3.ui.settings.Globals.TV
import com.lagradost.cloudstream3.ui.settings.Globals.isLayout
import com.lagradost.cloudstream3.utils.AppContextUtils.html
import com.lagradost.cloudstream3.utils.AppContextUtils.setDefaultFocus
import com.lagradost.cloudstream3.utils.DataStoreHelper
import com.lagradost.cloudstream3.utils.ImageLoader.loadImage
import com.lagradost.cloudstream3.utils.SingleSelectionHelper.showBottomDialog
import com.lagradost.cloudstream3.utils.SingleSelectionHelper.showOptionSelectStringRes
import com.lagradost.cloudstream3.utils.UIHelper.fixPaddingStatusbarMargin
import com.lagradost.cloudstream3.utils.UIHelper.fixPaddingStatusbarView
import com.lagradost.cloudstream3.utils.UIHelper.populateChips
import androidx.core.graphics.toColorInt
import com.lagradost.cloudstream3.ui.setRecycledViewPool
import com.lagradost.cloudstream3.ui.next.NextTvStyle
import com.lagradost.cloudstream3.ui.catalog.CatalogStore
import com.lagradost.cloudstream3.tracking.TrackingJournal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class HomeParentItemAdapterPreview(
    private val viewModel: HomeViewModel,
    private val accountViewModel: AccountViewModel,
) : ParentItemAdapter(
    id = "HomeParentItemAdapterPreview".hashCode(),
    clickCallback = {
        viewModel.click(it)
    }, moreInfoClickCallback = {
        viewModel.popup(it)
    }, expandCallback = {
        viewModel.expand(it)
    }) {
    override val headers = 1
    override fun onCreateHeader(parent: ViewGroup): ViewHolderState<Bundle> {
        val inflater = LayoutInflater.from(parent.context)
        val binding = if (isLayout(TV or EMULATOR)) FragmentHomeHeadTvBinding.inflate(
            inflater,
            parent,
            false
        ) else FragmentHomeHeadBinding.inflate(inflater, parent, false)

        if (binding is FragmentHomeHeadTvBinding && isLayout(EMULATOR)) {
            binding.homeBookmarkParentItemMoreInfo.isVisible = true

            val marginInDp = 50
            val density = binding.horizontalScrollChips.context.resources.displayMetrics.density
            val marginInPixels = (marginInDp * density).toInt()

            val params = binding.horizontalScrollChips.layoutParams as ViewGroup.MarginLayoutParams
            params.marginEnd = marginInPixels
            binding.horizontalScrollChips.layoutParams = params
            binding.homeWatchParentItemTitle.setCompoundDrawablesWithIntrinsicBounds(
                null,
                null,
                ContextCompat.getDrawable(
                    parent.context,
                    R.drawable.ic_baseline_arrow_forward_24
                ),
                null
            )
        }

        return HeaderViewHolder(binding, viewModel, accountViewModel)
    }

    override fun onBindHeader(holder: ViewHolderState<Bundle>) {
        (holder as? HeaderViewHolder)?.bind()
    }

    override fun onViewDetachedFromWindow(holder: ViewHolderState<Bundle>) {
        when (holder) {
            is HeaderViewHolder -> {
                holder.onViewDetachedFromWindow()
            }
        }
    }

    override fun onViewAttachedToWindow(holder: ViewHolderState<Bundle>) {
        when (holder) {
            is HeaderViewHolder -> {
                holder.onViewAttachedToWindow()
            }
        }
    }

    private class HeaderViewHolder(
        val binding: ViewBinding,
        val viewModel: HomeViewModel,
        accountViewModel: AccountViewModel,
    ) :
        ViewHolderState<Bundle>(binding) {

        override fun save(): Bundle =
            Bundle().apply {
                putParcelable(
                    "resumeRecyclerView",
                    resumeRecyclerView.layoutManager?.onSaveInstanceState()
                )
                putParcelable(
                    "bookmarkRecyclerView",
                    bookmarkRecyclerView.layoutManager?.onSaveInstanceState()
                )
                //putInt("previewViewpager", previewViewpager.currentItem)
            }

        override fun restore(state: Bundle) {
            state.getSafeParcelable<Parcelable>("resumeRecyclerView")?.let { recycle ->
                resumeRecyclerView.layoutManager?.onRestoreInstanceState(recycle)
            }
            state.getSafeParcelable<Parcelable>("bookmarkRecyclerView")?.let { recycle ->
                bookmarkRecyclerView.layoutManager?.onRestoreInstanceState(recycle)
            }
        }

        val previewAdapter = HomeScrollAdapter { view, position, item ->
            viewModel.click(
                LoadClickCallback(0, view, position, item)
            )
        }

        private val resumeAdapter = ResumeItemAdapter(
            nextFocusUp = itemView.nextFocusUpId,
            nextFocusDown = itemView.nextFocusDownId,
            removeCallback = { v ->
                try {
                    val context = v.context ?: return@ResumeItemAdapter
                    val builder: AlertDialog.Builder =
                        AlertDialog.Builder(context)
                    // Copy pasted from https://github.com/recloudstream/cloudstream/pull/1658/files
                    builder.apply {
                        setTitle(R.string.clear_history)
                        setMessage(
                            context.getString(R.string.delete_message).format(
                                context.getString(
                                    R.string.continue_watching
                                )
                            )
                        )
                        setNegativeButton(R.string.cancel) { _, _ -> /*NO-OP*/ }
                        setPositiveButton(R.string.delete) { _, _ ->
                            DataStoreHelper.deleteAllResumeStateIds()
                            viewModel.reloadStored()
                        }
                        show().setDefaultFocus()
                    }
                } catch (t: Throwable) {
                    // This may throw a formatting error
                    logError(t)
                }
            },
            clickCallback = { callback ->
                if (callback.action != SEARCH_ACTION_SHOW_METADATA) {
                    viewModel.click(callback)
                    return@ResumeItemAdapter
                }
                callback.view.context?.getActivity()?.showOptionSelectStringRes(
                    callback.view,
                    callback.card.posterUrl,
                    listOf(
                        R.string.action_open_watching,
                        R.string.action_remove_watching
                    ),
                    listOf(
                        R.string.action_open_play,
                        R.string.action_open_watching,
                        R.string.action_remove_watching
                    )
                ) { (isTv, actionId) ->
                    when (actionId + if (isTv) 0 else 1) {
                        // play
                        0 -> {
                            viewModel.click(
                                SearchClickCallback(
                                    START_ACTION_RESUME_LATEST,
                                    callback.view,
                                    -1,
                                    callback.card
                                )
                            )
                        }
                        //info
                        1 -> {
                            viewModel.click(
                                SearchClickCallback(
                                    SEARCH_ACTION_LOAD,
                                    callback.view,
                                    -1,
                                    callback.card
                                )
                            )
                        }
                        // remove
                        2 -> {
                            val card = callback.card
                            if (card is DataStoreHelper.ResumeWatchingResult) {
                                DataStoreHelper.removeLastWatched(card.parentId)
                                viewModel.reloadStored()
                            }
                        }
                    }
                }
            })
        private val bookmarkAdapter = HomeChildItemAdapter(
            id = "bookmarkAdapter".hashCode(),
            nextFocusUp = itemView.nextFocusUpId,
            nextFocusDown = itemView.nextFocusDownId
        ) { callback ->
            if (callback.action != SEARCH_ACTION_SHOW_METADATA) {
                viewModel.click(callback)
                return@HomeChildItemAdapter
            }

            (callback.view.context?.getActivity() as? MainActivity)?.loadPopup(
                callback.card,
                load = false
            )
            /*
            callback.view.context?.getActivity()?.showOptionSelectStringRes(
                callback.view,
                callback.card.posterUrl,
                listOf(
                    R.string.action_open_watching,
                    R.string.action_remove_from_bookmarks,
                ),
                listOf(
                    R.string.action_open_play,
                    R.string.action_open_watching,
                    R.string.action_remove_from_bookmarks
                )
            ) { (isTv, actionId) ->
                when (actionId + if (isTv) 0 else 1) { // play
                    0 -> {
                        viewModel.click(
                            SearchClickCallback(
                                START_ACTION_RESUME_LATEST,
                                callback.view,
                                -1,
                                callback.card
                            )
                        )
                    }

                    1 -> { // info
                        viewModel.click(
                            SearchClickCallback(
                                SEARCH_ACTION_LOAD,
                                callback.view,
                                -1,
                                callback.card
                            )
                        )
                    }

                    2 -> { // remove
                        DataStoreHelper.setResultWatchState(
                            callback.card.id,
                            WatchType.NONE.internalId
                        )
                        viewModel.reloadStored()
                    }
                }
            }
            */
        }

        private val previewViewpager: ViewPager2 =
            itemView.findViewById(R.id.home_preview_viewpager)

        private val homePreviewShimmer: com.facebook.shimmer.ShimmerFrameLayout? =
            itemView.findViewById(R.id.home_preview_shimmer)

        private val previewViewpagerText: ViewGroup =
            itemView.findViewById(R.id.home_preview_viewpager_text)

        // private val previewHeader: FrameLayout = itemView.findViewById(R.id.home_preview)
        private val resumeHolder: View = itemView.findViewById(R.id.home_watch_holder)
        private val resumeRecyclerView: RecyclerView =
            itemView.findViewById(R.id.home_watch_child_recyclerview)
        private val bookmarkHolder: View = itemView.findViewById(R.id.home_bookmarked_holder)
        private val bookmarkRecyclerView: RecyclerView =
            itemView.findViewById(R.id.home_bookmarked_child_recyclerview)

        private val headProfilePic: ImageView? = itemView.findViewById(R.id.home_head_profile_pic)
        private val headProfilePicCard: View? =
            itemView.findViewById(R.id.home_head_profile_padding)

        private val alternateHeadProfilePic: ImageView? =
            itemView.findViewById(R.id.alternate_home_head_profile_pic)
        private val alternateHeadProfilePicCard: View? =
            itemView.findViewById(R.id.alternate_home_head_profile_padding)

        private val topPadding: View? = itemView.findViewById(R.id.home_padding)

        private val alternativeAccountPadding: View? =
            itemView.findViewById(R.id.alternative_account_padding)

        private val homeNonePadding: View = itemView.findViewById(R.id.home_none_padding)
        private var featured: LoadResponse? = null
        private var featuredRead: Job? = null
        private var featuredSave: Job? = null
        private var lastFeaturedInteraction = 0L
        private var featuredDots = -1 to -1
        private var featuredHost: View? = null
        private var featuredHeader: View? = null
        private val featuredLayoutListener = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            (binding as? FragmentHomeHeadTvBinding)?.let(::sizeFeatured)
        }
        private val featuredTimer = object : Runnable {
            override fun run() {
                val tv = binding as? FragmentHomeHeadTvBinding ?: return
                if (!itemView.isAttachedToWindow) return
                val visible = android.graphics.Rect()
                if (tv.homePreviewInfoBtt.isShown && itemView.hasWindowFocus() && !tv.homePreviewInfoBtt.hasFocus() &&
                    tv.homePreviewInfoBtt.getGlobalVisibleRect(visible) && visible.height() >= tv.homePreviewInfoBtt.height/2 &&
                    android.os.SystemClock.elapsedRealtime()-lastFeaturedInteraction >= 6000L) cycleFeatured(1,false)
                itemView.postDelayed(this,6000L)
            }
        }
        private fun cycleFeatured(step: Int,manual: Boolean=true) {
            if (manual) lastFeaturedInteraction=android.os.SystemClock.elapsedRealtime()
            val count=previewAdapter.itemCount
            if (count > 1) previewViewpager.setCurrentItem((previewViewpager.currentItem+step+count)%count,false)
        }
        private fun sizeFeatured(tv: FragmentHomeHeadTvBinding) {
            val density=itemView.resources.displayMetrics.density
            val root=itemView.rootView
            val host=root.findViewById<View>(R.id.nav_host_fragment)
            val header=root.findViewById<com.lagradost.cloudstream3.ui.next.NextNavigationBar>(R.id.next_top_bar)
            val width=itemView.width.takeIf { it>0 } ?: itemView.resources.displayMetrics.widthPixels
            val overlay=header?.immersiveHome == true
            val reserved=if (overlay) 0 else header?.height ?: 0
            val viewport=(host?.height ?: 0)+reserved
            val height=NextTvStyle.heroHeight(viewport.takeIf { it>0 } ?: itemView.resources.displayMetrics.heightPixels,density)
                .minus(reserved).coerceAtLeast((300*density+.5f).toInt())
            if (tv.homePreviewInfoBtt.layoutParams.height != height) tv.homePreviewInfoBtt.layoutParams = tv.homePreviewInfoBtt.layoutParams.apply { this.height=height }
            NextTvStyle.fitHeroCaption(tv.homePreviewViewpagerText,tv.homePreviewText,tv.homePreviewDescription,
                tv.homeBackgroundPosterWatermarkBadgeHolder,width,height,if (overlay) header?.height ?: 0 else 0)
            // If a provider has no featured artwork, keep its first shelf below the overlay.
            val inset=if (overlay && !tv.homePreviewInfoBtt.isVisible) header?.height ?: 0 else 0
            if (homeNonePadding.layoutParams.height != inset) homeNonePadding.layoutParams = homeNonePadding.layoutParams.apply { this.height=inset }
        }
        private fun updateFeaturedDots(tv: FragmentHomeHeadTvBinding,position:Int) {
            val count=previewAdapter.itemCount.coerceAtMost(10)
            val index=position.coerceIn(0,9)
            if (featuredDots == (count to index)) return
            featuredDots=count to index
            val dots=tv.nextSourceHeroDots
            dots.removeAllViews()
            val density=dots.resources.displayMetrics.density
            fun dp(n:Int)=(n*density+.5f).toInt()
            repeat(count) { i ->
                dots.addView(View(dots.context).apply { background=android.graphics.drawable.GradientDrawable().apply {
                    setColor(if(i==index) android.graphics.Color.WHITE else 0x66ffffff);cornerRadius=dp(4).toFloat()
                } },android.widget.LinearLayout.LayoutParams(dp(if(i==index)18 else 6),dp(5)).apply { marginEnd=dp(5) })
            }
            dots.isVisible=count>1
            tv.nextSourceHeroPrev.isVisible=count>1; tv.nextSourceHeroNext.isVisible=count>1
        }
        private fun refreshFeaturedAction(tv: FragmentHomeHeadTvBinding,item: LoadResponse) {
            featuredRead?.cancel()
            val profile=DataStoreHelper.currentAccount
            val owner=itemView.findViewTreeLifecycleOwner() ?: return
            featuredRead=owner.lifecycleScope.launch {
                val state=withContext(Dispatchers.IO) {
                    if (DataStoreHelper.currentAccount!=profile) return@withContext null
                    val media=TrackingJournal.title(item)
                    val saved=media?.let { CatalogStore.contains(profile,it) } ?: false
                    val resume=DataStoreHelper.getLastWatched(item.getId())?.takeUnless { it.isFromDownload }
                    Triple(media,saved,resume)
                } ?: return@launch
                if (featured !== item || DataStoreHelper.currentAccount!=profile || !itemView.isAttachedToWindow) return@launch
                tv.nextSourceHeroSave.isVisible=state.first!=null
                val label=if (state.second) R.string.next_catalog_remove else R.string.next_catalog_save
                tv.nextSourceHeroSave.contentDescription=itemView.context.getString(label)
                NextTvStyle.setHeroIcon(tv.nextSourceHeroSave,if(state.second)R.drawable.ic_baseline_check_24 else R.drawable.ic_baseline_add_24)
                tv.nextSourceHeroPlay.text=state.third?.episode?.takeIf { it>0 }?.let { itemView.context.getString(R.string.next_hero_resume_episode,it) }
                    ?: itemView.context.getString(if (state.third!=null)R.string.next_hero_resume else R.string.next_catalog_play)
            }
        }

        fun onSelect(item: LoadResponse, position: Int) {
            (binding as? FragmentHomeHeadTvBinding)?.apply {
                featured=item
                val profile=DataStoreHelper.currentAccount
                    homePreviewDescription.isGone = item.plot.isNullOrBlank()
                homePreviewDescription.text = item.plot?.html() ?: ""

                val scoreText = item.score?.toStringNull(0.1, 10, 1, false)

                scoreText?.let { score -> homePreviewScore.text = "★ $score" }
                homePreviewScore.isGone = scoreText == null

                item.year?.let { year ->
                    homePreviewYear.text = year.toString()
                }
                homePreviewYear.isGone = item.year == null

                val duration = item.duration
                duration?.let { min ->
                    homePreviewDuration.text =
                        homePreviewDuration.context.getString(R.string.duration_format, min)
                }
                homePreviewDuration.isGone = duration == null || duration <= 0

                homePreviewCast.isVisible = false

                homePreviewText.text = item.name.html()


                bindLogo(
                    url = item.logoUrl,
                    headers = item.posterHeaders,
                    titleView = homePreviewText,
                    logoView = homeBackgroundPosterWatermarkBadgeHolder
                )

                homePreviewTags.isGone = true
                nextSourceHeroPlay.isVisible=!item.comingSoon
                nextSourceHeroPlay.setText(R.string.next_catalog_play)
                nextSourceHeroSave.isVisible=TrackingJournal.title(item)!=null
                nextSourceHeroSave.contentDescription=itemView.context.getString(R.string.next_catalog_save)
                NextTvStyle.setHeroIcon(nextSourceHeroSave,R.drawable.ic_baseline_add_24)
                fun open(view: View,play: Boolean) {
                    if (featured !== item || DataStoreHelper.currentAccount!=profile) return
                    if ((activity as? MainActivity)?.openSourcePreview(item,play)!=true)
                        viewModel.click(LoadClickCallback(if(play) START_ACTION_RESUME_LATEST else 0,view,position,item))
                }
                nextSourceHeroPlay.setOnClickListener { open(it,true) }
                nextSourceHeroInfo.setOnClickListener { open(it,false) }
                nextSourceHeroSave.setOnClickListener {
                    if (featured !== item || featuredSave?.isActive==true || DataStoreHelper.currentAccount!=profile) return@setOnClickListener
                    val owner=itemView.findViewTreeLifecycleOwner() ?: return@setOnClickListener
                    featuredSave=owner.lifecycleScope.launch {
                        withContext(Dispatchers.IO) {
                            if (DataStoreHelper.currentAccount==profile) TrackingJournal.title(item)?.let { media -> CatalogStore.toggle(profile,media) }
                        }
                        if (featured === item && itemView.isAttachedToWindow) refreshFeaturedAction(this@apply,item)
                    }
                }
                updateFeaturedDots(this,position)
                refreshFeaturedAction(this,item)
            }
            (binding as? FragmentHomeHeadBinding)?.apply {
                //homePreviewImage.setImage(item.posterUrl, item.posterHeaders)

                homePreviewPlay.setOnClickListener { view ->
                    viewModel.click(
                        LoadClickCallback(
                            START_ACTION_RESUME_LATEST,
                            view,
                            position,
                            item
                        )
                    )
                }

                homePreviewInfo.setOnClickListener { view ->
                    viewModel.click(
                        LoadClickCallback(0, view, position, item)
                    )
                }

                // very ugly code, but I don't care
                val id = item.getId()
                val watchType =
                    DataStoreHelper.getResultWatchState(id)
                homePreviewBookmark.setText(watchType.stringRes)
                homePreviewBookmark.setCompoundDrawablesWithIntrinsicBounds(
                    null,
                    ContextCompat.getDrawable(
                        homePreviewBookmark.context,
                        watchType.iconRes
                    ),
                    null,
                    null
                )

                homePreviewBookmark.setOnClickListener { fab ->
                    fab.context.getActivity()?.showBottomDialog(
                        WatchType.entries
                            .map { fab.context.getString(it.stringRes) }
                            .toList(),
                        DataStoreHelper.getResultWatchState(id).ordinal,
                        fab.context.getString(R.string.action_add_to_bookmarks),
                        showApply = false,
                        {}) {
                        val newValue = WatchType.entries[it]

                        ResultViewModel2().updateWatchStatus(
                            newValue,
                            fab.context,
                            item
                        ) { statusChanged: Boolean ->
                            if (!statusChanged) return@updateWatchStatus

                            homePreviewBookmark.setCompoundDrawablesWithIntrinsicBounds(
                                null,
                                ContextCompat.getDrawable(
                                    homePreviewBookmark.context,
                                    newValue.iconRes
                                ),
                                null,
                                null
                            )
                            homePreviewBookmark.setText(newValue.stringRes)
                        }
                    }
                }
            }
        }

        private val previewCallback: ViewPager2.OnPageChangeCallback =
            object : ViewPager2.OnPageChangeCallback() {
                override fun onPageSelected(position: Int) {
                    previewAdapter.apply {
                        if (position >= itemCount - 1 && hasMoreItems) {
                            hasMoreItems = false // don't make two requests
                            viewModel.loadMoreHomeScrollResponses()
                        }
                    }
                    val item = previewAdapter.getItemOrNull(position) ?: return
                    onSelect(item, position)
                }
            }

        fun onViewDetachedFromWindow() {
            previewViewpager.unregisterOnPageChangeCallback(previewCallback)
            itemView.removeCallbacks(featuredTimer)
            featuredHost?.removeOnLayoutChangeListener(featuredLayoutListener); featuredHost=null
            featuredHeader?.removeOnLayoutChangeListener(featuredLayoutListener); featuredHeader=null
            featuredRead?.cancel(); featuredRead=null
        }

        private val toggleList = listOf<Pair<Chip, WatchType>>(
            Pair(itemView.findViewById(R.id.home_type_watching_btt), WatchType.WATCHING),
            Pair(itemView.findViewById(R.id.home_type_completed_btt), WatchType.COMPLETED),
            Pair(itemView.findViewById(R.id.home_type_dropped_btt), WatchType.DROPPED),
            Pair(itemView.findViewById(R.id.home_type_on_hold_btt), WatchType.ONHOLD),
            Pair(itemView.findViewById(R.id.home_plan_to_watch_btt), WatchType.PLANTOWATCH),
        )

        private val toggleListHolder: ChipGroup? = itemView.findViewById(R.id.home_type_holder)

        fun bind() = Unit

        init {
            resumeHolder.isVisible = false; bookmarkHolder.isVisible = false
            if (binding !is FragmentHomeHeadTvBinding) previewViewpager.setPageTransformer(HomeScrollTransformer())

            previewViewpager.adapter = previewAdapter
            resumeRecyclerView.adapter = resumeAdapter
            bookmarkRecyclerView.setRecycledViewPool(HomeChildItemAdapter.sharedPool)
            bookmarkRecyclerView.adapter = bookmarkAdapter

            resumeRecyclerView.setLinearListLayout(
                nextLeft = FOCUS_SELF,
                nextRight = FOCUS_SELF
            )

            bookmarkRecyclerView.setLinearListLayout(
                nextLeft = FOCUS_SELF,
                nextRight = FOCUS_SELF
            )

            fixPaddingStatusbarMargin(topPadding)

            for ((chip, watch) in toggleList) {
                chip.isChecked = false
                chip.setOnCheckedChangeListener { _, isChecked ->
                    if (isChecked) {
                        viewModel.loadStoredData(setOf(watch))
                    }
                    // Else if all are unchecked -> Do not load data
                    else if (toggleList.all { !it.first.isChecked }) {
                        viewModel.loadStoredData(emptySet())
                    }
                }
            }

            headProfilePicCard?.isGone = isLayout(TV or EMULATOR)
            alternateHeadProfilePicCard?.isGone = isLayout(TV or EMULATOR)

            (headProfilePic ?: alternateHeadProfilePic)?.observe(viewModel.currentAccount) { currentAccount ->
                headProfilePic?.loadImage(currentAccount?.image)
                alternateHeadProfilePic?.loadImage(currentAccount?.image)
            }

            headProfilePicCard?.setOnClickListener {
                activity?.showAccountSelectLinear()
            }

            fun showAccountEditBox(context: Context): Boolean {
                val currentAccount = DataStoreHelper.getCurrentAccount()
                return if (currentAccount != null) {
                    showAccountEditDialog(
                        context = context,
                        account = currentAccount,
                        isNewAccount = false,
                        accountEditCallback = { accountViewModel.handleAccountUpdate(it, context) },
                        accountDeleteCallback = {
                            accountViewModel.handleAccountDelete(
                                it,
                                context
                            )
                        }
                    )
                    true
                } else false
            }

            alternateHeadProfilePicCard?.setOnLongClickListener {
                showAccountEditBox(it.context)
            }
            headProfilePicCard?.setOnLongClickListener {
                showAccountEditBox(it.context)
            }

            alternateHeadProfilePicCard?.setOnClickListener {
                activity?.showAccountSelectLinear()
            }

            (binding as? FragmentHomeHeadTvBinding)?.apply {
                /*homePreviewChangeApi.setOnClickListener { view ->
                    view.context.selectHomepage(viewModel.repo?.name) { api ->
                        viewModel.loadAndCancel(api, forceReload = true, fromUI = true)
                    }
                }
                homePreviewReloadProvider.setOnClickListener {
                    viewModel.loadAndCancel(
                        viewModel.apiName.value ?: noneApi.name,
                        forceReload = true,
                        fromUI = true
                    )
                    showToast(R.string.action_reload, Toast.LENGTH_SHORT)
                    true
                }
                homePreviewSearchButton.setOnClickListener { _ ->
                    // Open blank screen.
                    viewModel.queryTextSubmit("")
                }*/

                homePreviewInfoBtt.isFocusable=false
                homePreviewInfoBtt.isClickable=false
                homePreviewInfoBtt.descendantFocusability=ViewGroup.FOCUS_AFTER_DESCENDANTS
                NextTvStyle.applyHeroAction(nextSourceHeroPlay,R.drawable.ic_baseline_play_arrow_24,true)
                NextTvStyle.applyHeroAction(nextSourceHeroInfo,R.drawable.ic_outline_info_24)
                NextTvStyle.applyHeroAction(nextSourceHeroSave,R.drawable.ic_baseline_add_24)
                NextTvStyle.applyHeroAction(nextSourceHeroPrev)
                NextTvStyle.applyHeroAction(nextSourceHeroNext)
                nextSourceHeroPrev.contentDescription=itemView.context.getString(R.string.next_catalog_prev)
                nextSourceHeroNext.contentDescription=itemView.context.getString(R.string.next_catalog_next)
                nextSourceHeroPrev.setOnClickListener { cycleFeatured(-1) }
                nextSourceHeroNext.setOnClickListener { cycleFeatured(1) }
                nextSourceHeroPlay.maxWidth=(195*itemView.resources.displayMetrics.density+.5f).toInt()
                nextSourceHeroPlay.ellipsize=android.text.TextUtils.TruncateAt.END
                itemView.addOnLayoutChangeListener { _,left,_,right,_,oldLeft,_,oldRight,_ ->
                    if (right-left != oldRight-oldLeft) sizeFeatured(this@apply)
                }

            }

            (binding as? FragmentHomeHeadBinding)?.apply {
                homeSearch.setOnQueryTextListener(object : SearchView.OnQueryTextListener {
                    override fun onQueryTextSubmit(query: String): Boolean {
                        viewModel.queryTextSubmit(query)
                        return true
                    }

                    override fun onQueryTextChange(newText: String): Boolean {
                        viewModel.queryTextChange(newText)
                        return true
                    }
                })
            }
        }

        private fun updatePreview(preview: Resource<Pair<Boolean, List<LoadResponse>>>) {
            if (binding !is FragmentHomeHeadTvBinding) {
                if (preview is Resource.Success) {
                    if (homeNonePadding.layoutParams.height != 0) homeNonePadding.layoutParams = homeNonePadding.layoutParams.apply { height = 0 }
                } else fixPaddingStatusbarView(homeNonePadding)
            }

            when (preview) {
                is Resource.Success -> {
                    homePreviewShimmer?.stopShimmer()
                    homePreviewShimmer?.isGone = true
                    previewAdapter.hasMoreItems = preview.value.first
                    previewAdapter.submitList(preview.value.second,Runnable {
                        if (itemView.isAttachedToWindow) {
                            val pos=previewViewpager.currentItem.coerceAtMost((previewAdapter.itemCount-1).coerceAtLeast(0))
                            previewAdapter.getItemOrNull(pos)?.takeIf { it !== featured }?.let { onSelect(it,pos) }
                        }
                    })
                    /*if (!.setItems(
                            preview.value.second,
                            preview.value.first
                        )
                    ) {
                        // this might seam weird and useless, however this prevents a very weird andrid bug were the viewpager is not rendered properly
                        // I have no idea why that happens, but this is my ducktape solution
                        previewViewpager.setCurrentItem(0, false)
                        previewViewpager.beginFakeDrag()
                        previewViewpager.fakeDragBy(1f)
                        previewViewpager.endFakeDrag()
                        previewCallback.onPageSelected(0)
                        //previewHeader.isVisible = true
                    }*/

                    previewViewpager.isVisible = true
                    previewViewpagerText.isVisible = true
                    alternativeAccountPadding?.isVisible = false
                    (binding as? FragmentHomeHeadTvBinding)?.apply {
                        homePreviewInfoBtt.isVisible = preview.value.second.isNotEmpty()
                        sizeFeatured(this)
                    }
                    // Only bind immediately if the displayed title changed. Incremental additions
                    // must not reload the same artwork or its saved/resume state.
                    val currentPos = previewViewpager.currentItem
                    val item = preview.value.second.getOrNull(currentPos)
                    if (item != null && item !== featured) onSelect(item, currentPos)
                }

                is Resource.Loading -> {
                    featured=null; featuredRead?.cancel()
                    previewViewpager.isGone = true
                    previewViewpagerText.isGone = true
                    homePreviewShimmer?.isVisible = true
                    homePreviewShimmer?.startShimmer()
                    (binding as? FragmentHomeHeadTvBinding)?.let { tv ->
                        tv.homePreviewInfoBtt.isVisible=true
                        sizeFeatured(tv)
                    }
                }

                else -> {
                    featured=null; featuredRead?.cancel()
                    homePreviewShimmer?.stopShimmer()
                    homePreviewShimmer?.isGone = true
                    previewAdapter.submitList(listOf())
                    previewViewpager.setCurrentItem(0, false)
                    previewViewpager.isVisible = false
                    previewViewpagerText.isVisible = false
                    alternativeAccountPadding?.isVisible = true
                    (binding as? FragmentHomeHeadTvBinding)?.apply {
                        homePreviewInfoBtt.isVisible = false
                        sizeFeatured(this)
                    }
                    //previewHeader.isVisible = false
                }
            }
        }

        private fun updateResume(resumeWatching: List<SearchResponse>) {
            resumeHolder.isVisible = resumeWatching.isNotEmpty()
            resumeAdapter.submitList(resumeWatching)

            if (
                binding is FragmentHomeHeadBinding ||
                binding is FragmentHomeHeadTvBinding &&
                isLayout(EMULATOR)
            ) {
                val title = (binding as? FragmentHomeHeadBinding)?.homeWatchParentItemTitle
                    ?: (binding as? FragmentHomeHeadTvBinding)?.homeWatchParentItemTitle

                title?.setOnClickListener {
                    viewModel.popup(
                        HomeViewModel.ExpandableHomepageList(
                            HomePageList(
                                title.text.toString(),
                                resumeWatching,
                                false
                            ), 1, false
                        ),
                        deleteCallback = {
                            viewModel.deleteResumeWatching()
                        }
                    )
                }
            }
        }

        private fun updateBookmarks(data: Pair<Boolean, List<SearchResponse>>) {
            val (visible, list) = data
            bookmarkHolder.isVisible = visible
            bookmarkAdapter.submitList(list)

            if (
                binding is FragmentHomeHeadBinding ||
                binding is FragmentHomeHeadTvBinding &&
                isLayout(EMULATOR)
            ) {
                val title = (binding as? FragmentHomeHeadBinding)?.homeBookmarkParentItemTitle
                    ?: (binding as? FragmentHomeHeadTvBinding)?.homeBookmarkParentItemTitle

                title?.setOnClickListener {
                    val items = toggleList.map { it.first }.filter { it.isChecked }
                    if (items.isEmpty()) return@setOnClickListener // we don't want to show an empty dialog
                    val textSum = items
                        .mapNotNull { it.text }.joinToString()

                    viewModel.popup(
                        HomeViewModel.ExpandableHomepageList(
                            HomePageList(
                                textSum,
                                list,
                                false
                            ), 1, false
                        ), deleteCallback = {
                            viewModel.deleteBookmarks(list)
                        }
                    )
                }
            }
        }

        fun onViewAttachedToWindow() {
            previewViewpager.registerOnPageChangeCallback(previewCallback)
            (binding as? FragmentHomeHeadTvBinding)?.let { tv ->
                featuredHost=itemView.rootView.findViewById(R.id.nav_host_fragment)
                featuredHeader=itemView.rootView.findViewById(R.id.next_top_bar)
                featuredHost?.addOnLayoutChangeListener(featuredLayoutListener)
                featuredHeader?.addOnLayoutChangeListener(featuredLayoutListener)
                sizeFeatured(tv)
                itemView.removeCallbacks(featuredTimer)
                itemView.postDelayed(featuredTimer,6000L)
            }

            previewViewpager.apply {
                observe(viewModel.preview) {
                    updatePreview(it)
                }
                /*if (binding is FragmentHomeHeadTvBinding) {
                    observe(viewModel.apiName) { name ->
                        binding.homePreviewChangeApi.text = name
                        binding.homePreviewReloadProvider.isGone = (name == noneApi.name)
                    }
                }*/

            }
        }
    }
}
