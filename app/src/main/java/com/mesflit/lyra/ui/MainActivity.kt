package com.mesflit.lyra.ui

import android.Manifest
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.mesflit.lyra.R
import com.mesflit.lyra.data.ImageLoader
import com.mesflit.lyra.data.InnerTubeClient
import com.mesflit.lyra.model.FeedChip
import com.mesflit.lyra.model.FeedShelf
import com.mesflit.lyra.model.MediaItem
import com.mesflit.lyra.model.PlayerSnapshot
import com.mesflit.lyra.model.UserPlaylist
import com.mesflit.lyra.player.NativeMediaPlayerEngine
import com.mesflit.lyra.prefs.PrefsStore
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Dual-personality 100% Native Android UI:
 * - YouTube Mode: Personalized FEwhat_to_watch feed + real dynamic YouTube topic chips,
 *   full-width 16:9 rounded video cards, 2-column rounded Shorts grid, Subscriptions,
 *   Library hub (History, Watch Later, Liked Videos, YouTube Playlists, Local Favorites & Playlists),
 *   and crisp 5-tab YouTube bottom bar.
 * - YouTube Music Mode: Ambient plum dark header, authentic multi-shelf FEmusic_home / FEmusic_explore
 *   (Listen Again, Quick Picks, Mixed for You, Charts — with playable Mixes & Albums!), Mood chips,
 *   Music Library (Liked Music, Music History, YouTube Playlists), and 4-tab Music bottom bar.
 */
class MainActivity : BaseActivity(), NativeMediaPlayerEngine.Listener {

    private lateinit var rootLayout: LinearLayout
    private lateinit var topHeader: LinearLayout
    private lateinit var brandRow: LinearLayout
    private lateinit var brandIcon: ImageView
    private lateinit var brandTitle: TextView
    private lateinit var modeSwitchPill: TextView
    private lateinit var btnAccount: ImageButton

    private lateinit var searchBarRow: LinearLayout
    private lateinit var searchInput: EditText
    private lateinit var btnClearSearch: ImageButton
    private lateinit var suggestionsBox: LinearLayout

    private lateinit var chipsScroll: HorizontalScrollView
    private lateinit var chipsRow: LinearLayout
    private lateinit var feedListView: ListView
    private lateinit var hubScrollView: ScrollView
    private lateinit var hubContent: LinearLayout
    private lateinit var loadingSpinner: ProgressBar
    private lateinit var emptyLabel: TextView

    // Persistent Mini-Player with live 2dp top progress bar
    private lateinit var miniPlayerWrapper: LinearLayout
    private lateinit var miniProgressFill: View
    private lateinit var miniProgressTrack: FrameLayout
    private lateinit var miniThumb: ImageView
    private lateinit var miniTitle: TextView
    private lateinit var miniAuthor: TextView
    private lateinit var miniPlayBtn: ImageButton

    private lateinit var bottomBar: LinearLayout

    private val feedItems = ArrayList<MediaItem>()
    private var dynamicYouTubeChips: List<FeedChip> = emptyList()
    private lateinit var feedAdapter: FeedAdapter
    private val ioExecutor = Executors.newFixedThreadPool(3)
    private val feedGeneration = AtomicInteger(0)
    private val suggestionGeneration = AtomicInteger(0)

    // App personality: APP_YOUTUBE or APP_MUSIC
    private var appSurface: String = APP_YOUTUBE
    private var ytTab: Int = YT_TAB_HOME
    private var musicTab: Int = MUSIC_TAB_HOME
    private var activeChipIndex: Int = 0
    private var searchOpen: Boolean = false

    private var lastAppliedTheme: String = ""
    private var lastAppliedLanguage: String = ""
    private var lastAuthFingerprint: String = ""
    private var notifAsked = false

    private val avatarColors = intArrayOf(
        Color.parseColor("#E11D48"),
        Color.parseColor("#7C3AED"),
        Color.parseColor("#2563EB"),
        Color.parseColor("#059669"),
        Color.parseColor("#D97706"),
        Color.parseColor("#0891B2"),
        Color.parseColor("#DB2777")
    )

    private val suggestionDebounce = Runnable {
        val q = searchInput.text?.toString()?.trim().orEmpty()
        if (q.length < 2) {
            suggestionsBox.visibility = View.GONE
            return@Runnable
        }
        val gen = suggestionGeneration.incrementAndGet()
        ioExecutor.execute {
            val list = InnerTubeClient.fetchSuggestions(q)
            mainHandler.post {
                if (suggestionGeneration.get() == gen && searchOpen) {
                    renderSuggestions(list)
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        NativeMediaPlayerEngine.init(this)
        lastAppliedTheme = prefs.themeMode
        lastAppliedLanguage = prefs.languageCode
        lastAuthFingerprint = currentAuthFingerprint()

        buildLayout()
        applySystemBarStyle(palette.isDark)
        NativeMediaPlayerEngine.addListener(this)

        if (!handleIncomingIntent(intent)) {
            appSurface = if (prefs.lastMode == PrefsStore.MODE_MUSIC) APP_MUSIC else APP_YOUTUBE
            applyAppSurface(reload = true)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        if (prefs.themeMode != lastAppliedTheme || prefs.languageCode != lastAppliedLanguage) {
            recreate()
            return
        }
        updateAccountIndicator()

        // Immediately reload personalized feeds if user signed in, signed out, or switched Brand Channel!
        val authFp = currentAuthFingerprint()
        if (authFp != lastAuthFingerprint) {
            lastAuthFingerprint = authFp
            dynamicYouTubeChips = emptyList()
            activeChipIndex = 0
            loadActiveTab()
            return
        }

        if ((appSurface == APP_YOUTUBE && ytTab == YT_TAB_LIBRARY) ||
            (appSurface == APP_MUSIC && musicTab == MUSIC_TAB_LIBRARY)
        ) {
            renderLibraryHub()
        }
    }

    private fun currentAuthFingerprint(): String {
        val p = prefs.getAccountProfile()
        return "${p.signedIn}|${prefs.brandPageId}|${prefs.authSapisid.take(8)}"
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (searchOpen) {
            toggleSearchBar(false)
            return
        }
        @Suppress("DEPRECATION")
        super.onBackPressed()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(suggestionDebounce)
        NativeMediaPlayerEngine.removeListener(this)
        ioExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun buildLayout() {
        rootLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(palette.bg)
        }
        applyRootInsetsPadding(rootLayout, applyTop = true, applyBottom = true)

        // Top Header (clean compact sizing safe down to 360dp width)
        topHeader = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        brandRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(6), dp(6), dp(6))
        }

        brandIcon = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginEnd = dp(7) }
            setOnClickListener { loadActiveTab() }
        }
        brandTitle = TextView(this).apply {
            textSize = 18.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(palette.textPrimary)
            letterSpacing = -0.02f
            maxLines = 1
            setOnClickListener { loadActiveTab() }
        }
        brandRow.addView(brandIcon)
        brandRow.addView(brandTitle)

        brandRow.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(1), 1f)
        })

        modeSwitchPill = TextView(this).apply {
            textSize = 11.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(palette.textPrimary)
            setPadding(dp(10), dp(5), dp(10), dp(5))
            maxLines = 1
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(2) }
            setOnClickListener {
                appSurface = if (appSurface == APP_YOUTUBE) APP_MUSIC else APP_YOUTUBE
                prefs.lastMode = if (appSurface == APP_MUSIC) PrefsStore.MODE_MUSIC else PrefsStore.MODE_YOUTUBE
                applyAppSurface(reload = true)
            }
        }
        brandRow.addView(modeSwitchPill)

        brandRow.addView(
            makeIconButton(R.drawable.ic_search, getString(R.string.search_hint), palette.textPrimary, sizeDp = 38, padDp = 9) {
                toggleSearchBar(true)
            }
        )

        btnAccount = makeIconButton(R.drawable.ic_account, getString(R.string.account_title), palette.textSecondary, sizeDp = 38, padDp = 9) {
            startActivity(Intent(this, AccountActivity::class.java))
        }
        brandRow.addView(btnAccount)

        brandRow.addView(
            makeIconButton(R.drawable.ic_settings, getString(R.string.cd_settings), palette.textSecondary, sizeDp = 38, padDp = 9) {
                startActivity(Intent(this, SettingsActivity::class.java))
            }
        )
        topHeader.addView(brandRow)

        // Expandable Search Bar Row
        searchBarRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(6), dp(10), dp(6))
            visibility = View.GONE
        }
        searchBarRow.addView(
            makeIconButton(R.drawable.ic_back, getString(R.string.cd_back), palette.textPrimary, sizeDp = 38, padDp = 8) {
                toggleSearchBar(false)
            }
        )
        val searchBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), 0, dp(4), 0)
            background = UiDrawables.card(palette.surface, palette.border, dpF(20f), dp(1))
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f)
        }
        searchInput = EditText(this).apply {
            hint = getString(R.string.search_hint)
            setHintTextColor(palette.textSecondary)
            setTextColor(palette.textPrimary)
            textSize = 14f
            background = null
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE) {
                    performSearch(text?.toString().orEmpty())
                    true
                } else false
            }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    btnClearSearch.visibility = if (s.isNullOrEmpty()) View.GONE else View.VISIBLE
                    mainHandler.removeCallbacks(suggestionDebounce)
                    if (!s.isNullOrBlank() && s.length >= 2) {
                        mainHandler.postDelayed(suggestionDebounce, 240L)
                    } else {
                        suggestionsBox.visibility = View.GONE
                    }
                }
                override fun afterTextChanged(s: Editable?) {}
            })
        }
        searchBox.addView(searchInput)

        btnClearSearch = makeIconButton(R.drawable.ic_close, getString(R.string.action_clear), palette.textSecondary, sizeDp = 32, padDp = 7) {
            searchInput.setText("")
            suggestionsBox.visibility = View.GONE
        }.apply { visibility = View.GONE }
        searchBox.addView(btnClearSearch)
        searchBarRow.addView(searchBox)
        topHeader.addView(searchBarRow)

        // Filter / Topic / Mood Chips
        chipsScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(dp(12), dp(2), dp(12), dp(8))
        }
        chipsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        chipsScroll.addView(chipsRow)
        topHeader.addView(chipsScroll)

        rootLayout.addView(topHeader)

        // Autocomplete Dropdown
        suggestionsBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(palette.surface)
            visibility = View.GONE
        }
        rootLayout.addView(suggestionsBox)

        // Content Stack (Header-free ListView for YouTube Feed / Search + ScrollView for Music Shelves / Shorts / Library)
        val contentStack = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }

        feedAdapter = FeedAdapter()
        feedListView = ListView(this).apply {
            adapter = feedAdapter
            divider = null
            dividerHeight = 0
            setSelector(android.R.color.transparent)
            clipToPadding = false
            setPadding(0, dp(4), 0, dp(12))
        }
        contentStack.addView(
            feedListView,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )

        hubScrollView = ScrollView(this).apply {
            visibility = View.GONE
            isFillViewport = true
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        hubContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(6), dp(12), dp(24))
        }
        hubScrollView.addView(hubContent)
        contentStack.addView(hubScrollView)

        loadingSpinner = ProgressBar(this).apply {
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(dp(38), dp(38), Gravity.CENTER)
        }
        contentStack.addView(loadingSpinner)

        emptyLabel = TextView(this).apply {
            textSize = 14f
            setTextColor(palette.textSecondary)
            gravity = Gravity.CENTER
            setPadding(dp(28), dp(28), dp(28), dp(28))
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        }
        contentStack.addView(emptyLabel)
        rootLayout.addView(contentStack)

        // Persistent Mini-Player with Live Progress Bar
        miniPlayerWrapper = buildMiniPlayerBar()
        rootLayout.addView(miniPlayerWrapper)

        rootLayout.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
            setBackgroundColor(palette.border)
        })

        // Dynamic Bottom Navigation Bar (5 YouTube tabs OR 4 YouTube Music tabs)
        bottomBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(palette.bg)
            setPadding(dp(2), dp(4), dp(2), dp(4))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(56))
        }
        rootLayout.addView(bottomBar)

        setContentView(rootLayout)
        updateAccountIndicator()
    }

    private fun applyAppSurface(reload: Boolean) {
        val isMusic = appSurface == APP_MUSIC
        activeChipIndex = 0
        searchOpen = false
        brandRow.visibility = View.VISIBLE
        searchBarRow.visibility = View.GONE
        suggestionsBox.visibility = View.GONE

        if (isMusic) {
            topHeader.background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(
                    if (palette.isDark) Color.parseColor("#1D2D24") else Color.parseColor("#E6F4EC"),
                    if (palette.isDark) Color.parseColor("#0B100D") else palette.bg,
                    palette.bg
                )
            )
            brandIcon.setImageResource(R.drawable.ic_music)
            brandIcon.setColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN)
            brandIcon.setPadding(dp(5), dp(5), dp(5), dp(5))
            brandIcon.background = UiDrawables.card(palette.accentYoutube, Color.TRANSPARENT, dpF(13f), 0)
            brandTitle.text = "Music"
            modeSwitchPill.text = "YouTube"
            modeSwitchPill.background = UiDrawables.clickableCard(
                Color.parseColor("#26FFFFFF"), Color.parseColor("#33FFFFFF"), palette.ripple, dpF(14f), dp(1)
            )
        } else {
            topHeader.setBackgroundColor(palette.bg)
            brandIcon.setImageResource(R.drawable.ic_youtube)
            brandIcon.setColorFilter(palette.accentYoutube, PorterDuff.Mode.SRC_IN)
            brandIcon.setPadding(0, 0, 0, 0)
            brandIcon.background = null
            brandTitle.text = "YouTube"
            modeSwitchPill.text = "Music"
            modeSwitchPill.background = UiDrawables.clickableCard(
                palette.surfaceElevated, palette.border, palette.ripple, dpF(14f), dp(1)
            )
        }

        rebuildBottomBar()
        if (reload) loadActiveTab()
    }

    private fun rebuildBottomBar() {
        bottomBar.removeAllViews()
        if (appSurface == APP_YOUTUBE) {
            bottomBar.addView(makeNavTab(R.drawable.ic_home, getString(R.string.chip_home), ytTab == YT_TAB_HOME, palette.textPrimary) {
                ytTab = YT_TAB_HOME; activeChipIndex = 0; rebuildBottomBar(); loadActiveTab()
            })
            bottomBar.addView(makeNavTab(R.drawable.ic_shorts, getString(R.string.tab_shorts), ytTab == YT_TAB_SHORTS, palette.accentYoutube) {
                ytTab = YT_TAB_SHORTS; rebuildBottomBar(); loadActiveTab()
            })
            bottomBar.addView(makeNavTab(R.drawable.ic_music, getString(R.string.mode_music), false, palette.accentMusic) {
                appSurface = APP_MUSIC
                prefs.lastMode = PrefsStore.MODE_MUSIC
                applyAppSurface(reload = true)
            })
            bottomBar.addView(makeNavTab(R.drawable.ic_subscriptions, getString(R.string.chip_subscriptions), ytTab == YT_TAB_SUBS, palette.textPrimary) {
                ytTab = YT_TAB_SUBS; rebuildBottomBar(); loadActiveTab()
            })
            bottomBar.addView(makeNavTab(R.drawable.ic_library, getString(R.string.mode_library), ytTab == YT_TAB_LIBRARY, palette.textPrimary) {
                ytTab = YT_TAB_LIBRARY; rebuildBottomBar(); loadActiveTab()
            })
        } else {
            bottomBar.addView(makeNavTab(R.drawable.ic_home, getString(R.string.chip_home), musicTab == MUSIC_TAB_HOME, palette.textPrimary) {
                musicTab = MUSIC_TAB_HOME; activeChipIndex = 0; rebuildBottomBar(); loadActiveTab()
            })
            bottomBar.addView(makeNavTab(R.drawable.ic_explore, getString(R.string.chip_explore), musicTab == MUSIC_TAB_EXPLORE, palette.textPrimary) {
                musicTab = MUSIC_TAB_EXPLORE; activeChipIndex = 0; rebuildBottomBar(); loadActiveTab()
            })
            bottomBar.addView(makeNavTab(R.drawable.ic_library, getString(R.string.mode_library), musicTab == MUSIC_TAB_LIBRARY, palette.textPrimary) {
                musicTab = MUSIC_TAB_LIBRARY; rebuildBottomBar(); loadActiveTab()
            })
            bottomBar.addView(makeNavTab(R.drawable.ic_youtube, getString(R.string.mode_youtube), false, palette.accentYoutube) {
                appSurface = APP_YOUTUBE
                prefs.lastMode = PrefsStore.MODE_YOUTUBE
                applyAppSurface(reload = true)
            })
        }
    }

    private fun makeNavTab(iconRes: Int, label: String, active: Boolean, activeColor: Int, onClick: () -> Unit): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(1), dp(2), dp(1), dp(2))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
            background = UiDrawables.clickableCard(Color.TRANSPARENT, Color.TRANSPARENT, palette.ripple, dpF(10f), 0)
            setOnClickListener { onClick() }

            addView(ImageView(this@MainActivity).apply {
                setImageResource(iconRes)
                setColorFilter(if (active) activeColor else palette.textSecondary, PorterDuff.Mode.SRC_IN)
                layoutParams = LinearLayout.LayoutParams(dp(21), dp(21))
            })
            addView(TextView(this@MainActivity).apply {
                text = label
                textSize = 9.5f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                gravity = Gravity.CENTER
                typeface = Typeface.create("sans-serif-medium", if (active) Typeface.BOLD else Typeface.NORMAL)
                setTextColor(if (active) activeColor else palette.textSecondary)
                setPadding(0, dp(2), 0, 0)
            })
        }
    }

    private fun loadActiveTab() {
        emptyLabel.visibility = View.GONE
        emptyLabel.setOnClickListener(null)

        if (appSurface == APP_YOUTUBE) {
            when (ytTab) {
                YT_TAB_HOME -> {
                    chipsScroll.visibility = View.VISIBLE
                    feedListView.visibility = View.VISIBLE
                    hubScrollView.visibility = View.GONE
                    rebuildChips()
                    loadYouTubeChip(activeChipIndex)
                }
                YT_TAB_SHORTS -> {
                    chipsScroll.visibility = View.GONE
                    feedListView.visibility = View.GONE
                    hubScrollView.visibility = View.VISIBLE
                    loadShortsGrid()
                }
                YT_TAB_SUBS -> {
                    chipsScroll.visibility = View.GONE
                    feedListView.visibility = View.VISIBLE
                    hubScrollView.visibility = View.GONE
                    loadSubscriptionsFeed()
                }
                YT_TAB_LIBRARY -> {
                    chipsScroll.visibility = View.GONE
                    feedListView.visibility = View.GONE
                    hubScrollView.visibility = View.VISIBLE
                    renderLibraryHub()
                }
            }
        } else {
            when (musicTab) {
                MUSIC_TAB_HOME -> {
                    chipsScroll.visibility = View.VISIBLE
                    rebuildChips()
                    if (activeChipIndex == 0) {
                        feedListView.visibility = View.GONE
                        hubScrollView.visibility = View.VISIBLE
                        loadMusicShelves(isExplore = false)
                    } else {
                        feedListView.visibility = View.VISIBLE
                        hubScrollView.visibility = View.GONE
                        loadMusicMoodChip(activeChipIndex, "")
                    }
                }
                MUSIC_TAB_EXPLORE -> {
                    chipsScroll.visibility = View.GONE
                    feedListView.visibility = View.GONE
                    hubScrollView.visibility = View.VISIBLE
                    loadMusicShelves(isExplore = true)
                }
                MUSIC_TAB_LIBRARY -> {
                    chipsScroll.visibility = View.GONE
                    feedListView.visibility = View.GONE
                    hubScrollView.visibility = View.VISIBLE
                    renderLibraryHub()
                }
            }
        }
    }

    private fun rebuildChips() {
        chipsRow.removeAllViews()
        val titles: List<String> = if (appSurface == APP_YOUTUBE) {
            if (dynamicYouTubeChips.isNotEmpty()) {
                dynamicYouTubeChips.map { it.title }
            } else {
                listOf(
                    getString(R.string.chip_all),
                    getString(R.string.chip_music),
                    getString(R.string.chip_gaming),
                    getString(R.string.chip_tech),
                    getString(R.string.chip_science),
                    getString(R.string.chip_podcasts)
                )
            }
        } else {
            listOf(
                getString(R.string.chip_all),
                getString(R.string.mood_energize),
                getString(R.string.mood_party),
                getString(R.string.mood_feel_good),
                getString(R.string.mood_relax),
                getString(R.string.mood_workout),
                getString(R.string.mood_focus),
                "Lo-Fi"
            )
        }

        titles.forEachIndexed { idx, title ->
            val selected = idx == activeChipIndex
            val chipBg = if (selected) {
                if (palette.isDark) Color.WHITE else Color.parseColor("#111827")
            } else {
                palette.surfaceElevated
            }
            val chipFg = if (selected) {
                if (palette.isDark) Color.BLACK else Color.WHITE
            } else {
                palette.textPrimary
            }
            val chip = TextView(this).apply {
                text = title
                textSize = 13f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(chipFg)
                setPadding(dp(14), dp(6), dp(14), dp(6))
                background = UiDrawables.clickableCard(chipBg, Color.TRANSPARENT, palette.ripple, dpF(8f), 0)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(8) }
                setOnClickListener {
                    activeChipIndex = idx
                    rebuildChips()
                    if (appSurface == APP_YOUTUBE) {
                        loadYouTubeChip(idx)
                    } else if (idx == 0) {
                        feedListView.visibility = View.GONE
                        hubScrollView.visibility = View.VISIBLE
                        loadMusicShelves(isExplore = false)
                    } else {
                        feedListView.visibility = View.VISIBLE
                        hubScrollView.visibility = View.GONE
                        loadMusicMoodChip(idx, title)
                    }
                }
            }
            chipsRow.addView(chip)
        }
    }

    private fun loadYouTubeChip(idx: Int) {
        val gen = feedGeneration.incrementAndGet()
        setLoading(true)
        ioExecutor.execute {
            if (idx == 0) {
                val homeRes = InnerTubeClient.fetchYouTubeHomeWithChips(prefs)
                mainHandler.post {
                    if (feedGeneration.get() == gen) {
                        setLoading(false)
                        if (homeRes.isPersonalized && homeRes.chips.size >= 2) {
                            dynamicYouTubeChips = homeRes.chips
                            rebuildChips()
                        } else if (!homeRes.isPersonalized) {
                            dynamicYouTubeChips = emptyList()
                        }
                        updateFeedItems(homeRes.items, getString(R.string.empty_feed))
                    }
                }
                return@execute
            }

            val items = if (dynamicYouTubeChips.isNotEmpty() && idx in dynamicYouTubeChips.indices) {
                val chip = dynamicYouTubeChips[idx]
                val byChip = InnerTubeClient.fetchYouTubeChipFeed(prefs, chip)
                byChip.ifEmpty { InnerTubeClient.searchYouTube(prefs, chip.title) }
            } else {
                when (idx) {
                    1 -> InnerTubeClient.searchYouTube(prefs, "official music video 2026")
                    2 -> InnerTubeClient.searchYouTube(prefs, "gaming highlights gameplay 2026")
                    3 -> InnerTubeClient.searchYouTube(prefs, "teknoloji inceleme yazılım 2026")
                    4 -> InnerTubeClient.searchYouTube(prefs, "bilim uzay belgesel")
                    else -> InnerTubeClient.searchYouTube(prefs, "podcast full episode")
                }
            }
            mainHandler.post {
                if (feedGeneration.get() == gen) {
                    setLoading(false)
                    updateFeedItems(items, getString(R.string.empty_feed))
                }
            }
        }
    }

    /**
     * Renders authentic multi-shelf YouTube Music Home (FEmusic_home) or Explore (FEmusic_explore + Charts).
     */
    private fun loadMusicShelves(isExplore: Boolean) {
        val gen = feedGeneration.incrementAndGet()
        hubContent.removeAllViews()
        setLoading(true)
        ioExecutor.execute {
            val shelves = if (isExplore) {
                InnerTubeClient.fetchMusicExploreShelves(prefs)
            } else {
                InnerTubeClient.fetchMusicHomeShelves(prefs)
            }
            mainHandler.post {
                if (feedGeneration.get() != gen) return@post
                setLoading(false)
                renderMusicShelves(shelves)
            }
        }
    }

    private fun renderMusicShelves(shelves: List<FeedShelf>) {
        hubContent.removeAllViews()
        if (shelves.isEmpty()) {
            emptyLabel.text = getString(R.string.empty_feed)
            emptyLabel.visibility = View.VISIBLE
            return
        }
        emptyLabel.visibility = View.GONE
        hubScrollView.scrollTo(0, 0)

        val playingId = NativeMediaPlayerEngine.snapshot.item?.videoId.orEmpty()
        var renderedSpeedDial = false

        for (shelf in shelves) {
            if (shelf.items.isEmpty()) continue

            // Signature YouTube Music 3x3 Speed Dial Square Grid for the first shelf (matches Screenshot 4!)
            if (!renderedSpeedDial && shelf.items.size >= 6) {
                renderedSpeedDial = true
                val gridItems = shelf.items.take(9)
                val gridGap = dp(8)
                val availW = (resources.displayMetrics.widthPixels - dp(24) - gridGap * 2).coerceAtLeast(dp(240))
                val tileSize = availW / 3

                var idx = 0
                while (idx < gridItems.size) {
                    val row = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = gridGap }
                    }
                    for (col in 0 until 3) {
                        val itemIdx = idx + col
                        if (itemIdx < gridItems.size) {
                            val tileItem = gridItems[itemIdx]
                            val isActive = playingId.isNotBlank() && tileItem.videoId == playingId
                            val outer = FrameLayout(this).apply {
                                layoutParams = LinearLayout.LayoutParams(0, tileSize, 1f).apply {
                                    if (col < 2) marginEnd = gridGap
                                }
                                if (isActive) {
                                    setPadding(dp(2), dp(2), dp(2), dp(2))
                                    background = UiDrawables.card(Color.WHITE, Color.WHITE, dpF(10f), dp(2))
                                }
                            }
                            val tile = FrameLayout(this).apply {
                                setBackgroundColor(palette.surfaceElevated)
                                layoutParams = FrameLayout.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT
                                )
                                isClickable = true
                                isFocusable = true
                                setOnClickListener { onMusicItemTapped(tileItem, shelf.items) }
                            }
                            roundCorners(tile, 8f)

                            val art = ImageView(this).apply {
                                scaleType = ImageView.ScaleType.CENTER_CROP
                                layoutParams = FrameLayout.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT
                                )
                            }
                            ImageLoader.loadInto(art, tileItem.thumbnailUrl)
                            tile.addView(art)

                            // Bottom dark gradient scrim + white 1-line title overlay
                            tile.addView(View(this).apply {
                                background = GradientDrawable(
                                    GradientDrawable.Orientation.TOP_BOTTOM,
                                    intArrayOf(Color.TRANSPARENT, Color.parseColor("#D8000000"))
                                )
                                layoutParams = FrameLayout.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    dp(44),
                                    Gravity.BOTTOM
                                )
                            })
                            tile.addView(TextView(this).apply {
                                text = tileItem.title
                                textSize = 11.5f
                                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                                setTextColor(Color.WHITE)
                                maxLines = 1
                                ellipsize = TextUtils.TruncateAt.END
                                setPadding(dp(7), dp(2), dp(7), dp(6))
                                layoutParams = FrameLayout.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.WRAP_CONTENT,
                                    Gravity.BOTTOM
                                )
                            })
                            outer.addView(tile)
                            row.addView(outer)
                        } else {
                            row.addView(View(this).apply {
                                layoutParams = LinearLayout.LayoutParams(0, tileSize, 1f).apply {
                                    if (col < 2) marginEnd = gridGap
                                }
                            })
                        }
                    }
                    hubContent.addView(row)
                    idx += 3
                }
                continue
            }

            // Authentic YouTube Music section header with outlined "Play all" pill button
            val headerRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(4), dp(16), dp(4), dp(10))
            }
            headerRow.addView(TextView(this).apply {
                text = shelf.title
                textSize = 19.5f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setTextColor(palette.textPrimary)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(8)
                }
            })
            val firstPlayable = shelf.items.firstOrNull { it.videoId.length >= 8 } ?: shelf.items.first()
            headerRow.addView(TextView(this).apply {
                text = getString(R.string.action_play_all)
                textSize = 11.5f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(palette.textPrimary)
                setPadding(dp(12), dp(5), dp(12), dp(5))
                background = UiDrawables.clickableCard(Color.TRANSPARENT, palette.border, palette.ripple, dpF(14f), dp(1))
                setOnClickListener { onMusicItemTapped(firstPlayable, shelf.items) }
            })
            hubContent.addView(headerRow)

            if (shelf.isCarousel) {
                val hScroll = HorizontalScrollView(this).apply {
                    isHorizontalScrollBarEnabled = false
                    clipToPadding = false
                }
                val hRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(dp(2), 0, dp(2), dp(6))
                }
                for (item in shelf.items) {
                    val card = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(dp(140), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                            marginEnd = dp(12)
                        }
                        background = UiDrawables.clickableCard(Color.TRANSPARENT, Color.TRANSPARENT, palette.ripple, dpF(10f), 0)
                        setOnClickListener {
                            onMusicItemTapped(item, shelf.items)
                        }
                    }
                    val art = ImageView(this).apply {
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        setBackgroundColor(palette.surfaceElevated)
                        layoutParams = LinearLayout.LayoutParams(dp(140), dp(140))
                    }
                    roundCorners(art, 10f)
                    ImageLoader.loadInto(art, item.thumbnailUrl)
                    card.addView(art)

                    card.addView(TextView(this).apply {
                        text = item.title
                        textSize = 13.5f
                        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                        setTextColor(palette.textPrimary)
                        maxLines = 2
                        ellipsize = TextUtils.TruncateAt.END
                        setPadding(dp(2), dp(6), dp(2), 0)
                    })
                    val sub = item.subtitle.ifBlank { item.author }
                    if (sub.isNotBlank()) {
                        card.addView(TextView(this).apply {
                            text = sub
                            textSize = 11.5f
                            setTextColor(palette.textSecondary)
                            maxLines = 1
                            ellipsize = TextUtils.TruncateAt.END
                            setPadding(dp(2), dp(2), dp(2), 0)
                        })
                    }
                    hRow.addView(card)
                }
                hScroll.addView(hRow)
                hubContent.addView(hScroll)
            } else {
                // Vertical 56dp rounded-square YouTube Music Song rows (Quick Picks, Song Mixes, Top Songs)
                for (item in shelf.items.take(12)) {
                    val row = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(dp(4), dp(7), dp(2), dp(7))
                        background = UiDrawables.clickableCard(Color.TRANSPARENT, Color.TRANSPARENT, palette.ripple, dpF(8f), 0)
                        setOnClickListener { onMusicItemTapped(item, shelf.items) }
                    }
                    val thumb = ImageView(this).apply {
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        setBackgroundColor(palette.surfaceElevated)
                        layoutParams = LinearLayout.LayoutParams(dp(54), dp(54)).apply { marginEnd = dp(12) }
                    }
                    roundCorners(thumb, 8f)
                    ImageLoader.loadInto(thumb, item.thumbnailUrl)
                    row.addView(thumb)

                    val col = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    }
                    col.addView(TextView(this).apply {
                        text = item.title
                        textSize = 14.5f
                        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                        setTextColor(palette.textPrimary)
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    })
                    col.addView(TextView(this).apply {
                        text = listOf(item.author, item.durationText).filter { it.isNotBlank() }.joinToString(" • ")
                            .ifBlank { item.subtitle }
                        textSize = 12.5f
                        setTextColor(palette.textSecondary)
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        setPadding(0, dp(2), 0, 0)
                    })
                    row.addView(col)

                    if (item.videoId.length >= 8) {
                        row.addView(makeIconButton(R.drawable.ic_more, "More", palette.textSecondary, sizeDp = 36, padDp = 8) {
                            showItemActionMenu(item.copy(isMusic = true))
                        })
                    }
                    hubContent.addView(row)
                }
            }
        }
    }

    /**
     * Plays a direct Music song immediately, OR resolves a personalized Music Mix / Album / Playlist card into tracks!
     */
    private fun onMusicItemTapped(item: MediaItem, shelfSiblings: List<MediaItem>) {
        if (item.videoId.length >= 8) {
            val playableQueue = shelfSiblings.filter { it.videoId.length >= 8 }.map { it.copy(isMusic = true) }
            openInPlayer(item.copy(isMusic = true), playableQueue.ifEmpty { null })
            return
        }
        if (item.playlistId.isNotBlank() || item.browseId.isNotBlank()) {
            Toast.makeText(this, "${item.title} — ${getString(R.string.loading_text)}", Toast.LENGTH_SHORT).show()
            ioExecutor.execute {
                val tracks = InnerTubeClient.fetchPlaylistOrMixTracks(prefs, item.browseId, item.playlistId, isMusic = true)
                mainHandler.post {
                    if (tracks.isEmpty()) {
                        Toast.makeText(this, R.string.empty_feed, Toast.LENGTH_SHORT).show()
                    } else {
                        openInPlayer(tracks.first().copy(isMusic = true), tracks.map { it.copy(isMusic = true) })
                    }
                }
            }
        }
    }

    private fun loadMusicMoodChip(idx: Int, label: String) {
        val gen = feedGeneration.incrementAndGet()
        setLoading(true)
        ioExecutor.execute {
            val items = when (idx) {
                1 -> InnerTubeClient.searchMusic(prefs, "upbeat energetic hits")
                2 -> InnerTubeClient.searchMusic(prefs, "deep focus instrumental study")
                3 -> InnerTubeClient.searchMusic(prefs, "chill relax acoustic")
                4 -> InnerTubeClient.searchMusic(prefs, "workout gym motivation music")
                else -> InnerTubeClient.searchMusic(prefs, label.ifBlank { "top hits" })
            }
            mainHandler.post {
                if (feedGeneration.get() == gen) {
                    setLoading(false)
                    updateFeedItems(items, getString(R.string.empty_feed))
                }
            }
        }
    }

    private fun loadShortsGrid() {
        val gen = feedGeneration.incrementAndGet()
        hubContent.removeAllViews()
        setLoading(true)
        ioExecutor.execute {
            val shorts = InnerTubeClient.fetchShorts(prefs)
            mainHandler.post {
                if (feedGeneration.get() != gen) return@post
                setLoading(false)
                hubContent.removeAllViews()
                if (shorts.isEmpty()) {
                    emptyLabel.text = getString(R.string.empty_feed)
                    emptyLabel.visibility = View.VISIBLE
                    return@post
                }
                emptyLabel.visibility = View.GONE
                hubContent.addView(TextView(this).apply {
                    text = getString(R.string.tab_shorts)
                    textSize = 19f
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    setTextColor(palette.textPrimary)
                    setPadding(dp(4), dp(4), dp(4), dp(10))
                })

                var i = 0
                while (i < shorts.size) {
                    val row = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = dp(10) }
                    }
                    row.addView(makeShortCard(shorts[i], shorts, i, isLeft = true))
                    if (i + 1 < shorts.size) {
                        row.addView(makeShortCard(shorts[i + 1], shorts, i + 1, isLeft = false))
                    } else {
                        row.addView(View(this).apply {
                            layoutParams = LinearLayout.LayoutParams(0, dp(1), 1f).apply { marginStart = dp(5) }
                        })
                    }
                    hubContent.addView(row)
                    i += 2
                }
            }
        }
    }

    private fun makeShortCard(item: MediaItem, allShorts: List<MediaItem>, index: Int, isLeft: Boolean): FrameLayout {
        val card = FrameLayout(this).apply {
            setBackgroundColor(palette.surfaceElevated)
            layoutParams = LinearLayout.LayoutParams(0, dp(268), 1f).apply {
                if (isLeft) marginEnd = dp(5) else marginStart = dp(5)
            }
            isClickable = true
            isFocusable = true
            setOnClickListener { openInShortsPlayer(allShorts, index) }
        }
        roundCorners(card, 12f)

        val img = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        ImageLoader.loadInto(img, item.thumbnailUrl)
        card.addView(img)

        card.addView(View(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.TRANSPARENT, Color.parseColor("#CC000000"))
            )
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(110), Gravity.BOTTOM)
        })

        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(6), dp(10), dp(10))
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM)
        }
        textCol.addView(TextView(this).apply {
            text = item.title
            textSize = 13f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.WHITE)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        })
        if (item.subtitle.isNotBlank()) {
            textCol.addView(TextView(this).apply {
                text = item.subtitle
                textSize = 11f
                setTextColor(Color.parseColor("#D1D5DB"))
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(2), 0, 0)
            })
        }
        card.addView(textCol)
        return card
    }

    private fun loadSubscriptionsFeed() {
        if (!prefs.getAccountProfile().signedIn) {
            feedItems.clear()
            feedAdapter.notifyDataSetChanged()
            setLoading(false)
            emptyLabel.text = getString(R.string.empty_subs_guest)
            emptyLabel.visibility = View.VISIBLE
            emptyLabel.setOnClickListener {
                startActivity(Intent(this, AccountActivity::class.java))
            }
            return
        }
        emptyLabel.setOnClickListener(null)
        val gen = feedGeneration.incrementAndGet()
        setLoading(true)
        ioExecutor.execute {
            val subs = InnerTubeClient.fetchSubscriptions(prefs)
            mainHandler.post {
                if (feedGeneration.get() == gen) {
                    setLoading(false)
                    updateFeedItems(subs, getString(R.string.empty_subs_none))
                }
            }
        }
    }

    private fun renderLibraryHub() {
        setLoading(false)
        emptyLabel.visibility = View.GONE
        hubContent.removeAllViews()
        val isMusic = appSurface == APP_MUSIC
        val profile = prefs.getAccountProfile()

        // 1. Account Banner Card
        val accCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(14))
            background = UiDrawables.clickableCard(palette.surface, palette.border, palette.ripple, dpF(14f), dp(1))
            setOnClickListener { startActivity(Intent(this@MainActivity, AccountActivity::class.java)) }
        }
        accCard.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_account)
            setColorFilter(if (profile.signedIn) palette.accentShield else palette.textSecondary, PorterDuff.Mode.SRC_IN)
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(12) }
        })
        val accText = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        accText.addView(TextView(this).apply {
            text = if (profile.signedIn) profile.displayName.ifBlank { getString(R.string.account_status_signed_in) }
            else getString(R.string.account_sign_in_google)
            textSize = 16f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(palette.textPrimary)
        })
        accText.addView(TextView(this).apply {
            text = if (profile.signedIn) profile.handle.ifBlank { getString(R.string.account_status_signed_in) }
            else getString(R.string.library_signin_prompt)
            textSize = 12.5f
            setTextColor(palette.textSecondary)
        })
        accCard.addView(accText)
        hubContent.addView(accCard)

        // 2. Local Recent History Horizontal Shelf
        val history = prefs.getHistory().let { list ->
            if (isMusic) list.filter { it.isMusic }.ifEmpty { list } else list
        }
        hubContent.addView(makeHubHeader(getString(R.string.chip_history), if (history.isNotEmpty()) getString(R.string.action_clear) else null) {
            prefs.clearHistory()
            renderLibraryHub()
        })
        if (history.isEmpty()) {
            hubContent.addView(makeHintText(getString(R.string.empty_history)))
        } else {
            val hScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
            val hRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (item in history.take(15)) {
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(dp(144), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        marginEnd = dp(10)
                    }
                    setOnClickListener { openInPlayer(item, history) }
                }
                val thumb = ImageView(this).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    setBackgroundColor(palette.surfaceElevated)
                    layoutParams = LinearLayout.LayoutParams(dp(144), if (item.isMusic) dp(120) else dp(82))
                }
                roundCorners(thumb, 8f)
                ImageLoader.loadInto(thumb, item.thumbnailUrl)
                card.addView(thumb)
                card.addView(TextView(this).apply {
                    text = item.title
                    textSize = 12.5f
                    setTextColor(palette.textPrimary)
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(0, dp(4), 0, 0)
                })
                hRow.addView(card)
            }
            hScroll.addView(hRow)
            hubContent.addView(hScroll)
        }

        // 3. Google Account Synced Lists (when signed in!)
        if (profile.signedIn) {
            hubContent.addView(makeHubHeader("Google / YouTube", null) {})

            if (isMusic) {
                hubContent.addView(makePlaylistRow(
                    title = getString(R.string.library_liked_music),
                    subtitle = "YouTube Music",
                    iconRes = R.drawable.ic_favorite,
                    accent = palette.accentYoutube
                ) { loadRemoteCollection(getString(R.string.library_liked_music)) { InnerTubeClient.fetchLikedMusic(prefs) } })

                hubContent.addView(makePlaylistRow(
                    title = getString(R.string.library_music_history),
                    subtitle = "YouTube Music",
                    iconRes = R.drawable.ic_music,
                    accent = palette.accentMusic
                ) { loadRemoteCollection(getString(R.string.library_music_history)) { InnerTubeClient.fetchMusicHistory(prefs) } })

                hubContent.addView(makePlaylistRow(
                    title = getString(R.string.library_google_playlists),
                    subtitle = "YouTube Music",
                    iconRes = R.drawable.ic_library,
                    accent = palette.accentShield
                ) { loadGooglePlaylistsDialog(isMusic = true) })
            } else {
                hubContent.addView(makePlaylistRow(
                    title = getString(R.string.library_liked_videos),
                    subtitle = "YouTube",
                    iconRes = R.drawable.ic_favorite,
                    accent = palette.accentYoutube
                ) { loadRemoteCollection(getString(R.string.library_liked_videos)) { InnerTubeClient.fetchLikedVideos(prefs) } })

                hubContent.addView(makePlaylistRow(
                    title = getString(R.string.library_watch_later),
                    subtitle = "YouTube",
                    iconRes = R.drawable.ic_library,
                    accent = palette.accentShield
                ) { loadRemoteCollection(getString(R.string.library_watch_later)) { InnerTubeClient.fetchWatchLater(prefs) } })

                hubContent.addView(makePlaylistRow(
                    title = getString(R.string.library_google_history),
                    subtitle = "YouTube",
                    iconRes = R.drawable.ic_youtube,
                    accent = palette.accentMusic
                ) { loadRemoteCollection(getString(R.string.library_google_history)) { InnerTubeClient.fetchWatchHistory(prefs) } })

                hubContent.addView(makePlaylistRow(
                    title = getString(R.string.library_google_playlists),
                    subtitle = "YouTube",
                    iconRes = R.drawable.ic_library,
                    accent = palette.accentMusic
                ) { loadGooglePlaylistsDialog(isMusic = false) })
            }
        }

        // 4. Local Favorites & Custom Playlists
        hubContent.addView(makeHubHeader(getString(R.string.sec_playlists), "+ ${getString(R.string.action_new_playlist)}") {
            showCreatePlaylistDialog(null)
        })

        val favs = prefs.getFavorites()
        hubContent.addView(makePlaylistRow(
            title = getString(R.string.chip_favorites),
            subtitle = "${favs.size} ${getString(R.string.items_count)}",
            iconRes = R.drawable.ic_favorite,
            accent = palette.accentYoutube
        ) {
            if (favs.isEmpty()) {
                Toast.makeText(this, R.string.empty_favorites, Toast.LENGTH_SHORT).show()
            } else {
                showPlaylistItemsDialog(getString(R.string.chip_favorites), favs, null)
            }
        })

        for (pl in prefs.getPlaylists()) {
            hubContent.addView(makePlaylistRow(
                title = pl.name,
                subtitle = "${pl.items.size} ${getString(R.string.items_count)}",
                iconRes = R.drawable.ic_library,
                accent = palette.accentMusic
            ) {
                showPlaylistItemsDialog(pl.name, pl.items, pl)
            })
        }
    }

    private fun loadRemoteCollection(title: String, fetcher: () -> List<MediaItem>) {
        Toast.makeText(this, R.string.loading_text, Toast.LENGTH_SHORT).show()
        ioExecutor.execute {
            val items = fetcher()
            mainHandler.post {
                if (items.isEmpty()) {
                    Toast.makeText(this, R.string.empty_feed, Toast.LENGTH_SHORT).show()
                } else {
                    showPlaylistItemsDialog(title, items, null)
                }
            }
        }
    }

    private fun loadGooglePlaylistsDialog(isMusic: Boolean) {
        Toast.makeText(this, R.string.loading_text, Toast.LENGTH_SHORT).show()
        ioExecutor.execute {
            val lists = InnerTubeClient.fetchGooglePlaylists(prefs, isMusic)
            mainHandler.post {
                if (lists.isEmpty()) {
                    Toast.makeText(this, R.string.empty_feed, Toast.LENGTH_SHORT).show()
                    return@post
                }
                val labels = lists.map {
                    if (it.subtitle.isNotBlank()) "${it.title}\n${it.subtitle}" else it.title
                }.toTypedArray()
                AlertDialog.Builder(this)
                    .setTitle(R.string.library_google_playlists)
                    .setItems(labels) { _, which ->
                        val chosen = lists[which]
                        loadRemoteCollection(chosen.title) {
                            InnerTubeClient.fetchPlaylistOrMixTracks(prefs, chosen.browseId, chosen.playlistId, isMusic)
                        }
                    }
                    .setNegativeButton(R.string.action_close, null)
                    .show()
            }
        }
    }

    private fun makeHubHeader(title: String, actionText: String?, onAction: () -> Unit): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(16), dp(4), dp(8))
            addView(TextView(this@MainActivity).apply {
                text = title
                textSize = 17f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setTextColor(palette.textPrimary)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            if (!actionText.isNullOrBlank()) {
                addView(TextView(this@MainActivity).apply {
                    text = actionText
                    textSize = 13f
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    setTextColor(palette.accentMusic)
                    setPadding(dp(10), dp(4), dp(10), dp(4))
                    setOnClickListener { onAction() }
                })
            }
        }
    }

    private fun makeHintText(msg: String): TextView = TextView(this).apply {
        text = msg
        textSize = 13f
        setTextColor(palette.textSecondary)
        setPadding(dp(6), dp(4), dp(6), dp(8))
    }

    private fun makePlaylistRow(
        title: String,
        subtitle: String,
        iconRes: Int,
        accent: Int,
        onClick: () -> Unit
    ): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(11), dp(12), dp(11))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
            background = UiDrawables.clickableCard(palette.surface, palette.border, palette.ripple, dpF(12f), dp(1))
            setOnClickListener { onClick() }

            addView(ImageView(this@MainActivity).apply {
                setImageResource(iconRes)
                setColorFilter(accent, PorterDuff.Mode.SRC_IN)
                setPadding(dp(8), dp(8), dp(8), dp(8))
                background = UiDrawables.card(palette.surfaceElevated, Color.TRANSPARENT, dpF(10f), 0)
                layoutParams = LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(12) }
            })
            val col = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            col.addView(TextView(this@MainActivity).apply {
                text = title
                textSize = 14.5f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(palette.textPrimary)
            })
            col.addView(TextView(this@MainActivity).apply {
                text = subtitle
                textSize = 12f
                setTextColor(palette.textSecondary)
            })
            addView(col)
        }
    }

    private fun showPlaylistItemsDialog(title: String, items: List<MediaItem>, customPlaylist: UserPlaylist?) {
        val labels = items.map { "${it.title}\n${it.author}" }.toTypedArray()
        val builder = AlertDialog.Builder(this).setTitle(title)
        if (labels.isEmpty()) {
            builder.setMessage(R.string.empty_feed)
        } else {
            builder.setItems(labels) { _, which ->
                openInPlayer(items[which], items)
            }
            builder.setPositiveButton(R.string.cd_play) { _, _ ->
                openInPlayer(items.first(), items)
            }
        }
        if (customPlaylist != null) {
            builder.setNeutralButton(R.string.action_delete) { _, _ ->
                prefs.deletePlaylist(customPlaylist.id)
                renderLibraryHub()
            }
        }
        builder.setNegativeButton(R.string.action_close, null).show()
    }

    private fun showCreatePlaylistDialog(itemToAdd: MediaItem?) {
        val input = EditText(this).apply {
            hint = getString(R.string.playlist_name_hint)
            isSingleLine = true
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.action_new_playlist)
            .setView(input)
            .setPositiveButton(R.string.action_save) { _, _ ->
                val name = input.text?.toString().orEmpty().trim()
                if (name.isNotBlank()) {
                    val pl = prefs.createPlaylist(name)
                    if (itemToAdd != null) {
                        prefs.addItemToPlaylist(pl.id, itemToAdd)
                        Toast.makeText(this, getString(R.string.toast_added_to_playlist, pl.name), Toast.LENGTH_SHORT).show()
                    }
                    if ((appSurface == APP_YOUTUBE && ytTab == YT_TAB_LIBRARY) ||
                        (appSurface == APP_MUSIC && musicTab == MUSIC_TAB_LIBRARY)
                    ) {
                        renderLibraryHub()
                    }
                }
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun showItemActionMenu(item: MediaItem) {
        val actions = arrayOf(
            getString(R.string.action_watch_later),
            getString(R.string.action_add_to_playlist),
            getString(if (prefs.isFavorite(item.videoId)) R.string.toast_fav_removed else R.string.toast_fav_added),
            getString(R.string.cd_audio_only),
            getString(R.string.quick_share_url)
        )
        AlertDialog.Builder(this)
            .setTitle(item.title)
            .setItems(actions) { _, which ->
                when (which) {
                    0 -> {
                        if (!prefs.getAccountProfile().signedIn) {
                            Toast.makeText(this, R.string.toast_signin_required, Toast.LENGTH_SHORT).show()
                        } else {
                            ioExecutor.execute {
                                val ok = InnerTubeClient.addToWatchLater(prefs, item.videoId)
                                mainHandler.post {
                                    Toast.makeText(
                                        this,
                                        if (ok) R.string.toast_added_watch_later else R.string.empty_feed,
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }
                        }
                    }
                    1 -> showAddToPlaylistPicker(item)
                    2 -> {
                        val added = prefs.toggleFavorite(item)
                        if (prefs.getAccountProfile().signedIn) {
                            ioExecutor.execute {
                                InnerTubeClient.setVideoLike(prefs, item.videoId, added, item.isMusic)
                            }
                        }
                        Toast.makeText(this, if (added) R.string.toast_fav_added else R.string.toast_fav_removed, Toast.LENGTH_SHORT).show()
                    }
                    3 -> openInPlayer(item, feedItems.toList(), forceAudioOnly = true)
                    4 -> {
                        val url = if (item.isMusic) "https://music.youtube.com/watch?v=${item.videoId}" else "https://youtu.be/${item.videoId}"
                        try {
                            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url), getString(R.string.quick_share_url)))
                        } catch (_: Throwable) {
                        }
                    }
                }
            }
            .show()
    }

    private fun showAddToPlaylistPicker(item: MediaItem) {
        val pls = prefs.getPlaylists()
        val names = ArrayList<String>()
        names.add("+ ${getString(R.string.action_new_playlist)}")
        pls.forEach { names.add("${it.name} (${it.items.size})") }
        AlertDialog.Builder(this)
            .setTitle(R.string.action_add_to_playlist)
            .setItems(names.toTypedArray()) { _, which ->
                if (which == 0) {
                    showCreatePlaylistDialog(item)
                } else {
                    val pl = pls[which - 1]
                    prefs.addItemToPlaylist(pl.id, item)
                    Toast.makeText(this, getString(R.string.toast_added_to_playlist, pl.name), Toast.LENGTH_SHORT).show()
                }
            }
            .show()
    }

    private fun toggleSearchBar(open: Boolean) {
        searchOpen = open
        brandRow.visibility = if (open) View.GONE else View.VISIBLE
        searchBarRow.visibility = if (open) View.VISIBLE else View.GONE
        if (open) {
            searchInput.requestFocus()
            try {
                val imm = getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager
                imm?.showSoftInput(searchInput, InputMethodManager.SHOW_IMPLICIT)
            } catch (_: Throwable) {
            }
        } else {
            suggestionsBox.visibility = View.GONE
            hideKeyboard()
        }
    }

    private fun performSearch(rawQuery: String) {
        val query = rawQuery.trim()
        if (query.isBlank()) return
        suggestionsBox.visibility = View.GONE
        hideKeyboard()
        searchInput.clearFocus()

        extractVideoIdFromUrl(query)?.let { vid ->
            val isMusic = query.contains("music.youtube.com", ignoreCase = true)
            openInPlayer(MediaItem(videoId = vid, title = "", author = "", isMusic = isMusic), null)
            return
        }

        feedListView.visibility = View.VISIBLE
        hubScrollView.visibility = View.GONE

        val gen = feedGeneration.incrementAndGet()
        setLoading(true)
        ioExecutor.execute {
            val results = if (appSurface == APP_MUSIC) {
                InnerTubeClient.searchMusic(prefs, query)
            } else {
                InnerTubeClient.searchYouTube(prefs, query)
            }
            mainHandler.post {
                if (feedGeneration.get() == gen) {
                    setLoading(false)
                    updateFeedItems(results, getString(R.string.empty_search))
                }
            }
        }
    }

    private fun renderSuggestions(suggestions: List<String>) {
        suggestionsBox.removeAllViews()
        if (suggestions.isEmpty()) {
            suggestionsBox.visibility = View.GONE
            return
        }
        for (s in suggestions) {
            suggestionsBox.addView(TextView(this).apply {
                text = s
                textSize = 14f
                setTextColor(palette.textPrimary)
                setPadding(dp(18), dp(10), dp(18), dp(10))
                background = UiDrawables.clickableCard(Color.TRANSPARENT, Color.TRANSPARENT, palette.ripple, 0f, 0)
                setOnClickListener {
                    searchInput.setText(s)
                    searchInput.setSelection(s.length)
                    performSearch(s)
                }
            })
        }
        suggestionsBox.visibility = View.VISIBLE
    }

    private fun buildMiniPlayerBar(): LinearLayout {
        val wrapper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(palette.surfaceElevated)
            visibility = View.GONE
        }

        // 2dp Live Playback Progress Strip on top edge
        miniProgressTrack = FrameLayout(this).apply {
            setBackgroundColor(palette.border)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(2))
        }
        miniProgressFill = View(this).apply {
            setBackgroundColor(palette.accentYoutube)
            layoutParams = FrameLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        miniProgressTrack.addView(miniProgressFill)
        wrapper.addView(miniProgressTrack)

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(6), dp(6), dp(6))
            isClickable = true
            isFocusable = true
            setOnClickListener {
                startActivity(Intent(this@MainActivity, PlayerActivity::class.java))
            }
        }

        miniThumb = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setBackgroundColor(palette.bg)
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(36)).apply { marginEnd = dp(10) }
        }
        roundCorners(miniThumb, 6f)
        bar.addView(miniThumb)

        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) }
        }
        miniTitle = TextView(this).apply {
            textSize = 13.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(palette.textPrimary)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        miniAuthor = TextView(this).apply {
            textSize = 11.5f
            setTextColor(palette.textSecondary)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        textCol.addView(miniTitle)
        textCol.addView(miniAuthor)
        bar.addView(textCol)

        bar.addView(makeIconButton(R.drawable.ic_prev, getString(R.string.cd_prev), palette.textPrimary, sizeDp = 34, padDp = 8) {
            NativeMediaPlayerEngine.playPrevious()
        })
        miniPlayBtn = makeIconButton(R.drawable.ic_play, getString(R.string.cd_play), palette.textPrimary, sizeDp = 38, padDp = 8) {
            NativeMediaPlayerEngine.togglePlayPause()
        }
        bar.addView(miniPlayBtn)
        bar.addView(makeIconButton(R.drawable.ic_next, getString(R.string.cd_next), palette.textPrimary, sizeDp = 34, padDp = 8) {
            NativeMediaPlayerEngine.playNext()
        })
        bar.addView(makeIconButton(R.drawable.ic_close, getString(R.string.cd_stop), palette.textSecondary, sizeDp = 32, padDp = 8) {
            NativeMediaPlayerEngine.stopAndRelease()
        })
        wrapper.addView(bar)
        return wrapper
    }

    private fun openInPlayer(item: MediaItem, queue: List<MediaItem>?, forceAudioOnly: Boolean? = null) {
        requestNotifPermissionOnce()
        NativeMediaPlayerEngine.playItem(this, item, newQueue = queue, forceAudioOnly = forceAudioOnly)
        startActivity(Intent(this, PlayerActivity::class.java))
    }

    private fun openInShortsPlayer(shorts: List<MediaItem>, index: Int) {
        requestNotifPermissionOnce()
        NativeMediaPlayerEngine.playItem(this, shorts[index], newQueue = shorts, forceAudioOnly = false)
        startActivity(Intent(this, ShortsActivity::class.java))
    }

    private fun setLoading(loading: Boolean) {
        loadingSpinner.visibility = if (loading) View.VISIBLE else View.GONE
        if (loading) emptyLabel.visibility = View.GONE
    }

    private fun updateFeedItems(items: List<MediaItem>, emptyMsg: String) {
        feedItems.clear()
        feedItems.addAll(items)
        feedAdapter.notifyDataSetChanged()
        feedListView.setSelection(0)
        emptyLabel.text = emptyMsg
        emptyLabel.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun updateAccountIndicator() {
        val signedIn = prefs.getAccountProfile().signedIn
        btnAccount.setColorFilter(if (signedIn) palette.accentShield else palette.textSecondary, PorterDuff.Mode.SRC_IN)
    }

    override fun onSnapshotChanged(snapshot: PlayerSnapshot) {
        val item = snapshot.item
        if (item == null) {
            miniPlayerWrapper.visibility = View.GONE
            return
        }
        miniPlayerWrapper.visibility = View.VISIBLE
        miniTitle.text = item.title.ifBlank { item.videoId }
        miniAuthor.text = item.author
        ImageLoader.loadInto(miniThumb, item.thumbnailUrl)
        miniPlayBtn.setImageResource(if (snapshot.isPlaying) R.drawable.ic_pause else R.drawable.ic_play)

        val fillColor = if (snapshot.isAudioOnly) {
            if (palette.isDark) Color.WHITE else palette.accentMusic
        } else {
            palette.accentYoutube
        }
        miniProgressFill.setBackgroundColor(fillColor)
        val totalW = miniProgressTrack.width
        if (totalW > 0 && snapshot.durationMs > 0L) {
            val targetW = ((totalW * snapshot.positionMs) / snapshot.durationMs).toInt().coerceIn(0, totalW)
            val lp = miniProgressFill.layoutParams
            if (lp.width != targetW) {
                lp.width = targetW
                miniProgressFill.layoutParams = lp
            }
        }
    }

    private fun handleIncomingIntent(intent: Intent?): Boolean {
        if (intent == null) return false
        when (intent.action) {
            ACTION_OPEN_YOUTUBE -> {
                appSurface = APP_YOUTUBE; ytTab = YT_TAB_HOME; applyAppSurface(reload = true); return true
            }
            ACTION_OPEN_MUSIC -> {
                appSurface = APP_MUSIC; musicTab = MUSIC_TAB_HOME; applyAppSurface(reload = true); return true
            }
            Intent.ACTION_VIEW -> {
                val url = intent.dataString ?: return false
                val vid = extractVideoIdFromUrl(url) ?: return false
                val isMusic = url.contains("music.youtube.com", ignoreCase = true)
                appSurface = if (isMusic) APP_MUSIC else APP_YOUTUBE
                applyAppSurface(reload = true)
                openInPlayer(MediaItem(videoId = vid, title = "", author = "", isMusic = isMusic), null)
                return true
            }
            Intent.ACTION_SEND -> {
                val txt = intent.getStringExtra(Intent.EXTRA_TEXT) ?: return false
                val vid = extractVideoIdFromUrl(txt) ?: return false
                val isMusic = txt.contains("music.youtube.com", ignoreCase = true)
                appSurface = if (isMusic) APP_MUSIC else APP_YOUTUBE
                applyAppSurface(reload = true)
                openInPlayer(MediaItem(videoId = vid, title = "", author = "", isMusic = isMusic), null)
                return true
            }
        }
        return false
    }

    private fun extractVideoIdFromUrl(text: String): String? {
        val url = Regex("""https?://\S+""").find(text)?.value ?: text.trim()
        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return null
        val host = uri.host?.lowercase() ?: return null
        if (host == "youtu.be") return uri.pathSegments.firstOrNull()?.takeIf { it.length >= 8 }
        if (host == "youtube.com" || host.endsWith(".youtube.com")) {
            uri.getQueryParameter("v")?.takeIf { it.length >= 8 }?.let { return it }
            val segs = uri.pathSegments
            if (segs.size >= 2 && (segs[0] == "shorts" || segs[0] == "live" || segs[0] == "embed")) {
                return segs[1].takeIf { it.length >= 8 }
            }
        }
        return null
    }

    private fun requestNotifPermissionOnce() {
        if (notifAsked || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            notifAsked = true
            try {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 902)
            } catch (_: Throwable) {
            }
        }
    }

    private fun hideKeyboard() {
        try {
            val imm = getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.hideSoftInputFromWindow(searchInput.windowToken, 0)
        } catch (_: Throwable) {
        }
    }

    private inner class FeedAdapter : BaseAdapter() {
        override fun getCount(): Int = feedItems.size
        override fun getItem(position: Int): MediaItem = feedItems[position]
        override fun getItemId(position: Int): Long = position.toLong()
        override fun getViewTypeCount(): Int = 2
        override fun getItemViewType(position: Int): Int = if (appSurface == APP_MUSIC) 1 else 0

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val item = feedItems[position]
            return if (appSurface == APP_MUSIC) {
                bindMusicRow(item, convertView)
            } else {
                bindYouTubeCard(item, convertView)
            }
        }

        private fun bindYouTubeCard(item: MediaItem, convertView: View?): View {
            val holder: YtCardHolder
            val card: LinearLayout
            val thumbHeight = (resources.displayMetrics.widthPixels * 9f / 16f).toInt().coerceIn(dp(195), dp(270))

            if (convertView == null || convertView.tag !is YtCardHolder) {
                card = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(0, 0, 0, dp(18))
                    setBackgroundColor(palette.bg)
                }

                // Full-width edge-to-edge 16:9 thumbnail (matches Screenshot 5!)
                val thumbFrame = FrameLayout(this@MainActivity).apply {
                    setBackgroundColor(palette.surfaceElevated)
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, thumbHeight)
                }

                val thumb = ImageView(this@MainActivity).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                }
                val badge = TextView(this@MainActivity).apply {
                    textSize = 11.5f
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    setTextColor(Color.WHITE)
                    setPadding(dp(6), dp(2), dp(6), dp(2))
                    background = UiDrawables.card(Color.parseColor("#CC000000"), Color.TRANSPARENT, dpF(4f), 0)
                    layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.END).apply {
                        setMargins(0, 0, dp(8), dp(8))
                    }
                }
                thumbFrame.addView(thumb)
                thumbFrame.addView(badge)
                card.addView(thumbFrame)

                val infoRow = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.TOP
                    setPadding(dp(12), dp(11), dp(4), dp(2))
                }
                val (avatarBox, avatarImg, avatarFallback) = createCircularAvatar(36)
                (avatarBox.layoutParams as LinearLayout.LayoutParams).apply {
                    marginEnd = dp(12)
                    topMargin = dp(2)
                }
                val textCol = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
                val title = TextView(this@MainActivity).apply {
                    textSize = 15f
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    setTextColor(palette.textPrimary)
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                }
                val meta = TextView(this@MainActivity).apply {
                    textSize = 12.5f
                    setTextColor(palette.textSecondary)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(0, dp(3), 0, 0)
                }
                textCol.addView(title)
                textCol.addView(meta)

                val moreBtn = makeIconButton(R.drawable.ic_more, "More", palette.textSecondary, sizeDp = 34, padDp = 7) {}
                infoRow.addView(avatarBox)
                infoRow.addView(textCol)
                infoRow.addView(moreBtn)
                card.addView(infoRow)

                holder = YtCardHolder(thumb, badge, avatarImg, avatarFallback, title, meta, moreBtn)
                card.tag = holder
            } else {
                card = convertView as LinearLayout
                holder = convertView.tag as YtCardHolder
            }

            holder.title.text = item.title
            val metaLine = listOf(item.author, item.subtitle).filter { it.isNotBlank() }.joinToString(" • ")
            holder.meta.text = metaLine
            holder.badge.text = item.durationText
            holder.badge.visibility = if (item.durationText.isBlank()) View.GONE else View.VISIBLE

            val cIdx = kotlin.math.abs(item.author.hashCode()) % avatarColors.size
            bindCircularAvatar(holder.avatarImg, holder.avatarFallback, item.channelAvatarUrl, item.author, avatarColors[cIdx])

            ImageLoader.loadInto(holder.thumb, item.thumbnailUrl)
            card.setOnClickListener { openInPlayer(item, feedItems.toList()) }
            holder.moreBtn.setOnClickListener { showItemActionMenu(item) }
            return card
        }

        private fun bindMusicRow(item: MediaItem, convertView: View?): View {
            val holder: MusicRowHolder
            val row: LinearLayout
            if (convertView == null || convertView.tag !is MusicRowHolder) {
                row = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(14), dp(8), dp(6), dp(8))
                    background = UiDrawables.clickableCard(Color.TRANSPARENT, Color.TRANSPARENT, palette.ripple, dpF(8f), 0)
                }
                val thumb = ImageView(this@MainActivity).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    setBackgroundColor(palette.surfaceElevated)
                    layoutParams = LinearLayout.LayoutParams(dp(54), dp(54)).apply { marginEnd = dp(12) }
                }
                roundCorners(thumb, 8f)
                val textCol = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
                val title = TextView(this@MainActivity).apply {
                    textSize = 14.5f
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    setTextColor(palette.textPrimary)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }
                val sub = TextView(this@MainActivity).apply {
                    textSize = 12.5f
                    setTextColor(palette.textSecondary)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(0, dp(3), 0, 0)
                }
                textCol.addView(title)
                textCol.addView(sub)
                val moreBtn = makeIconButton(R.drawable.ic_more, "More", palette.textSecondary, sizeDp = 36, padDp = 8) {}

                row.addView(thumb)
                row.addView(textCol)
                row.addView(moreBtn)
                holder = MusicRowHolder(thumb, title, sub, moreBtn)
                row.tag = holder
            } else {
                row = convertView as LinearLayout
                holder = convertView.tag as MusicRowHolder
            }

            holder.title.text = item.title
            holder.sub.text = listOf(item.author, item.durationText).filter { it.isNotBlank() }.joinToString(" • ")
            ImageLoader.loadInto(holder.thumb, item.thumbnailUrl)
            row.setOnClickListener { openInPlayer(item.copy(isMusic = true), feedItems.toList()) }
            holder.moreBtn.setOnClickListener { showItemActionMenu(item.copy(isMusic = true)) }
            return row
        }
    }

    private class YtCardHolder(
        val thumb: ImageView,
        val badge: TextView,
        val avatarImg: ImageView,
        val avatarFallback: TextView,
        val title: TextView,
        val meta: TextView,
        val moreBtn: ImageButton
    )

    private class MusicRowHolder(
        val thumb: ImageView,
        val title: TextView,
        val sub: TextView,
        val moreBtn: ImageButton
    )

    companion object {
        const val ACTION_OPEN_YOUTUBE = "com.mesflit.lyra.ACTION_OPEN_YOUTUBE"
        const val ACTION_OPEN_MUSIC = "com.mesflit.lyra.ACTION_OPEN_MUSIC"

        private const val APP_YOUTUBE = "youtube"
        private const val APP_MUSIC = "music"

        private const val YT_TAB_HOME = 0
        private const val YT_TAB_SHORTS = 1
        private const val YT_TAB_SUBS = 2
        private const val YT_TAB_LIBRARY = 3

        private const val MUSIC_TAB_HOME = 0
        private const val MUSIC_TAB_EXPLORE = 1
        private const val MUSIC_TAB_LIBRARY = 2
    }
}
