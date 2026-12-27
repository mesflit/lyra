package com.mesflit.lyra.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.Typeface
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
import android.widget.TextView
import com.mesflit.lyra.R
import com.mesflit.lyra.data.ImageLoader
import com.mesflit.lyra.data.InnerTubeClient
import com.mesflit.lyra.model.MediaItem
import com.mesflit.lyra.model.PlayerSnapshot
import com.mesflit.lyra.player.NativeMediaPlayerEngine
import com.mesflit.lyra.prefs.PrefsStore
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

class MainActivity : BaseActivity(), NativeMediaPlayerEngine.Listener {

    private lateinit var searchInput: EditText
    private lateinit var btnClearSearch: ImageButton
    private lateinit var btnAccount: ImageButton
    private lateinit var suggestionsBox: LinearLayout
    private lateinit var chipsRow: LinearLayout
    private lateinit var listView: ListView
    private lateinit var loadingSpinner: ProgressBar
    private lateinit var emptyLabel: TextView

    // Mini-player bar
    private lateinit var miniPlayerBar: LinearLayout
    private lateinit var miniThumb: ImageView
    private lateinit var miniTitle: TextView
    private lateinit var miniAuthor: TextView
    private lateinit var miniPlayBtn: ImageButton

    // Bottom tabs
    private lateinit var tabYoutube: LinearLayout
    private lateinit var tabMusic: LinearLayout
    private lateinit var tabLibrary: LinearLayout
    private lateinit var ytIcon: ImageView
    private lateinit var ytLabel: TextView
    private lateinit var musicIcon: ImageView
    private lateinit var musicLabel: TextView
    private lateinit var libIcon: ImageView
    private lateinit var libLabel: TextView

    private val feedItems = ArrayList<MediaItem>()
    private lateinit var feedAdapter: MediaFeedAdapter
    private val ioExecutor = Executors.newFixedThreadPool(3)
    private val feedGeneration = AtomicInteger(0)
    private val suggestionGeneration = AtomicInteger(0)

    private var currentMode: String = PrefsStore.MODE_YOUTUBE
    private var activeChipIndex: Int = 0
    private var lastAppliedTheme: String = ""
    private var lastAppliedLanguage: String = ""
    private var notifAsked = false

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
                if (suggestionGeneration.get() == gen && searchInput.hasFocus()) {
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

        buildLayout()
        applySystemBarStyle(palette.isDark)
        NativeMediaPlayerEngine.addListener(this)

        if (!handleIncomingIntent(intent)) {
            switchMode(prefs.lastMode, reloadFeed = true)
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
        if (currentMode == PrefsStore.MODE_LIBRARY) {
            loadLibraryChip(activeChipIndex)
        }
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(suggestionDebounce)
        NativeMediaPlayerEngine.removeListener(this)
        ioExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun buildLayout() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(palette.bg)
        }
        applyRootInsetsPadding(root, applyTop = true, applyBottom = true)

        // Top Header + Search Bar
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(8), dp(6))
            setBackgroundColor(palette.bg)
        }

        val searchBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), 0, dp(4), 0)
            background = UiDrawables.card(palette.surface, palette.border, dpF(22f), dp(1))
            layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f).apply {
                marginEnd = dp(6)
            }
        }

        searchBox.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_search)
            setColorFilter(palette.textSecondary, PorterDuff.Mode.SRC_IN)
            layoutParams = LinearLayout.LayoutParams(dp(18), dp(18)).apply {
                marginEnd = dp(8)
            }
        })

        searchInput = EditText(this).apply {
            hint = getString(R.string.search_hint)
            setHintTextColor(palette.textSecondary)
            setTextColor(palette.textPrimary)
            textSize = 14.5f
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
                        mainHandler.postDelayed(suggestionDebounce, 260L)
                    } else {
                        suggestionsBox.visibility = View.GONE
                    }
                }
                override fun afterTextChanged(s: Editable?) {}
            })
        }
        searchBox.addView(searchInput)

        btnClearSearch = makeIconButton(
            iconRes = R.drawable.ic_close,
            contentDesc = getString(R.string.action_clear),
            tintColor = palette.textSecondary,
            sizeDp = 34,
            padDp = 8
        ) {
            searchInput.setText("")
            suggestionsBox.visibility = View.GONE
            hideKeyboard()
            loadCurrentFeed()
        }.apply {
            visibility = View.GONE
        }
        searchBox.addView(btnClearSearch)
        topBar.addView(searchBox)

        btnAccount = makeIconButton(
            iconRes = R.drawable.ic_account,
            contentDesc = getString(R.string.account_title),
            tintColor = palette.textSecondary,
            sizeDp = 40,
            padDp = 8
        ) {
            startActivity(Intent(this, AccountActivity::class.java))
        }
        topBar.addView(btnAccount)

        val btnSettings = makeIconButton(
            iconRes = R.drawable.ic_settings,
            contentDesc = getString(R.string.cd_settings),
            tintColor = palette.textSecondary,
            sizeDp = 40,
            padDp = 8
        ) {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        topBar.addView(btnSettings)
        root.addView(topBar)

        // Autocomplete Suggestions Dropdown
        suggestionsBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(palette.surface)
            visibility = View.GONE
        }
        root.addView(suggestionsBox)

        // Category Chips Row
        val chipsScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(dp(12), dp(2), dp(12), dp(6))
        }
        chipsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        chipsScroll.addView(chipsRow)
        root.addView(chipsScroll)

        // Main Feed Stack
        val contentStack = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }

        feedAdapter = MediaFeedAdapter()
        listView = ListView(this).apply {
            adapter = feedAdapter
            divider = null
            dividerHeight = 0
            setSelector(android.R.color.transparent)
            setPadding(0, dp(4), 0, dp(12))
            clipToPadding = false
            setOnItemClickListener { _, _, position, _ ->
                val item = feedItems.getOrNull(position) ?: return@setOnItemClickListener
                openInNativePlayer(item, feedItems.toList())
            }
        }
        contentStack.addView(
            listView,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )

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
        root.addView(contentStack)

        // Persistent Mini-Player Bar
        miniPlayerBar = buildMiniPlayerBar()
        root.addView(miniPlayerBar)

        // Divider + Bottom Navigation Bar
        root.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
            setBackgroundColor(palette.border)
        })

        val bottomBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(palette.surface)
            setPadding(dp(8), dp(4), dp(8), dp(4))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(54))
        }

        val ytT = makeBottomTab(R.drawable.ic_youtube, getString(R.string.mode_youtube)) {
            switchMode(PrefsStore.MODE_YOUTUBE, reloadFeed = true)
        }
        tabYoutube = ytT.first; ytIcon = ytT.second; ytLabel = ytT.third

        val musT = makeBottomTab(R.drawable.ic_music, getString(R.string.mode_music)) {
            switchMode(PrefsStore.MODE_MUSIC, reloadFeed = true)
        }
        tabMusic = musT.first; musicIcon = musT.second; musicLabel = musT.third

        val libT = makeBottomTab(R.drawable.ic_library, getString(R.string.mode_library)) {
            switchMode(PrefsStore.MODE_LIBRARY, reloadFeed = true)
        }
        tabLibrary = libT.first; libIcon = libT.second; libLabel = libT.third

        bottomBar.addView(tabYoutube, LinearLayout.LayoutParams(0, dp(42), 1f).apply { marginEnd = dp(4) })
        bottomBar.addView(tabMusic, LinearLayout.LayoutParams(0, dp(42), 1f).apply { marginEnd = dp(4) })
        bottomBar.addView(tabLibrary, LinearLayout.LayoutParams(0, dp(42), 1f))
        root.addView(bottomBar)

        setContentView(root)
        updateAccountIndicator()
    }

    private fun buildMiniPlayerBar(): LinearLayout {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(palette.surfaceElevated)
            setPadding(dp(10), dp(6), dp(6), dp(6))
            visibility = View.GONE
            isClickable = true
            isFocusable = true
            setOnClickListener {
                startActivity(Intent(this@MainActivity, PlayerActivity::class.java))
            }
        }

        miniThumb = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setBackgroundColor(palette.bg)
            layoutParams = LinearLayout.LayoutParams(dp(52), dp(36)).apply {
                marginEnd = dp(10)
            }
        }
        bar.addView(miniThumb)

        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(6)
            }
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

        miniPlayBtn = makeIconButton(
            iconRes = R.drawable.ic_play,
            contentDesc = getString(R.string.cd_play),
            tintColor = palette.textPrimary,
            sizeDp = 38,
            padDp = 8
        ) {
            NativeMediaPlayerEngine.togglePlayPause()
        }
        bar.addView(miniPlayBtn)

        bar.addView(
            makeIconButton(
                iconRes = R.drawable.ic_next,
                contentDesc = getString(R.string.cd_next),
                tintColor = palette.textSecondary,
                sizeDp = 36,
                padDp = 8
            ) {
                NativeMediaPlayerEngine.playNext()
            }
        )

        bar.addView(
            makeIconButton(
                iconRes = R.drawable.ic_close,
                contentDesc = getString(R.string.cd_stop),
                tintColor = palette.textSecondary,
                sizeDp = 34,
                padDp = 8
            ) {
                NativeMediaPlayerEngine.stopAndRelease()
            }
        )

        return bar
    }

    private fun makeBottomTab(
        iconRes: Int,
        labelText: String,
        onClick: () -> Unit
    ): Triple<LinearLayout, ImageView, TextView> {
        val icon = ImageView(this).apply {
            setImageResource(iconRes)
            layoutParams = LinearLayout.LayoutParams(dp(18), dp(18)).apply {
                marginEnd = dp(6)
            }
        }
        val label = TextView(this).apply {
            text = labelText
            textSize = 13f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            maxLines = 1
        }
        val pill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(6), dp(8), dp(6))
            isClickable = true
            isFocusable = true
            addView(icon)
            addView(label)
            setOnClickListener { onClick() }
        }
        return Triple(pill, icon, label)
    }

    private fun switchMode(mode: String, reloadFeed: Boolean) {
        currentMode = mode
        prefs.lastMode = mode
        activeChipIndex = 0
        suggestionsBox.visibility = View.GONE
        updateTabsVisual()
        rebuildChips()
        if (reloadFeed) loadCurrentFeed()
    }

    private fun updateTabsVisual() {
        styleTab(tabYoutube, ytIcon, ytLabel, currentMode == PrefsStore.MODE_YOUTUBE, palette.accentYoutube)
        styleTab(tabMusic, musicIcon, musicLabel, currentMode == PrefsStore.MODE_MUSIC, palette.accentMusic)
        styleTab(tabLibrary, libIcon, libLabel, currentMode == PrefsStore.MODE_LIBRARY, palette.accentShield)
    }

    private fun styleTab(pill: LinearLayout, icon: ImageView, label: TextView, active: Boolean, accent: Int) {
        pill.background = UiDrawables.clickableCard(
            bgColor = if (active) withAlpha(accent, 0x26) else Color.TRANSPARENT,
            borderColor = if (active) withAlpha(accent, 0x80) else Color.TRANSPARENT,
            rippleColor = palette.ripple,
            radiusPx = dpF(12f),
            strokePx = if (active) dp(1) else 0
        )
        icon.setColorFilter(if (active) accent else palette.textSecondary, PorterDuff.Mode.SRC_IN)
        label.setTextColor(if (active) palette.textPrimary else palette.textSecondary)
    }

    private fun rebuildChips() {
        chipsRow.removeAllViews()
        val chips = when (currentMode) {
            PrefsStore.MODE_YOUTUBE -> listOf(
                getString(R.string.chip_home),
                getString(R.string.chip_music),
                getString(R.string.chip_tech),
                getString(R.string.chip_gaming),
                getString(R.string.chip_science),
                getString(R.string.chip_podcasts)
            )
            PrefsStore.MODE_MUSIC -> listOf(
                getString(R.string.chip_explore),
                "Top Hits",
                "Lo-Fi",
                "Rock",
                "Electronic",
                "Jazz",
                "Türkçe Pop"
            )
            else -> listOf(
                getString(R.string.chip_favorites),
                getString(R.string.chip_history),
                getString(R.string.chip_subscriptions)
            )
        }

        val activeAccent = when (currentMode) {
            PrefsStore.MODE_MUSIC -> palette.accentMusic
            PrefsStore.MODE_LIBRARY -> palette.accentShield
            else -> palette.accentYoutube
        }

        chips.forEachIndexed { idx, title ->
            val selected = idx == activeChipIndex
            val chip = TextView(this).apply {
                text = title
                textSize = 12.5f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(if (selected) palette.textPrimary else palette.textSecondary)
                setPadding(dp(14), dp(6), dp(14), dp(6))
                background = UiDrawables.clickableCard(
                    bgColor = if (selected) withAlpha(activeAccent, 0x33) else palette.surface,
                    borderColor = if (selected) activeAccent else palette.border,
                    rippleColor = palette.ripple,
                    radiusPx = dpF(16f),
                    strokePx = dp(1)
                )
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    marginEnd = dp(8)
                }
                setOnClickListener {
                    activeChipIndex = idx
                    rebuildChips()
                    loadChip(idx, title)
                }
            }
            chipsRow.addView(chip)
        }
    }

    private fun loadCurrentFeed() {
        loadChip(activeChipIndex, "")
    }

    private fun loadChip(idx: Int, label: String) {
        if (currentMode == PrefsStore.MODE_LIBRARY) {
            loadLibraryChip(idx)
            return
        }
        val gen = feedGeneration.incrementAndGet()
        setLoading(true)
        ioExecutor.execute {
            val items = when (currentMode) {
                PrefsStore.MODE_YOUTUBE -> {
                    when (idx) {
                        0 -> InnerTubeClient.fetchYouTubeHome(prefs)
                        1 -> InnerTubeClient.searchYouTube(prefs, "official music videos 2026")
                        2 -> InnerTubeClient.searchYouTube(prefs, "technology review programming 2026")
                        3 -> InnerTubeClient.searchYouTube(prefs, "gaming gameplay highlights 2026")
                        4 -> InnerTubeClient.searchYouTube(prefs, "science documentary space physics")
                        else -> InnerTubeClient.searchYouTube(prefs, "podcast full episode interview")
                    }
                }
                else -> {
                    when (idx) {
                        0 -> InnerTubeClient.fetchMusicHome(prefs)
                        else -> InnerTubeClient.searchMusic(prefs, label.ifBlank { "top hits" })
                    }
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

    private fun loadLibraryChip(idx: Int) {
        when (idx) {
            0 -> {
                setLoading(false)
                updateFeedItems(prefs.getFavorites(), getString(R.string.empty_favorites))
            }
            1 -> {
                setLoading(false)
                updateFeedItems(prefs.getHistory(), getString(R.string.empty_history))
            }
            else -> {
                if (!prefs.getAccountProfile().signedIn) {
                    setLoading(false)
                    updateFeedItems(emptyList(), getString(R.string.empty_subs_guest))
                    return
                }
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
        }
    }

    private fun performSearch(rawQuery: String) {
        val query = rawQuery.trim()
        if (query.isBlank()) return
        suggestionsBox.visibility = View.GONE
        hideKeyboard()
        searchInput.clearFocus()

        // If user pasted a direct YouTube/YouTube Music URL into search bar, open straight in player!
        extractVideoIdFromUrl(query)?.let { vid ->
            val isMusic = query.contains("music.youtube.com", ignoreCase = true)
            openInNativePlayer(MediaItem(videoId = vid, title = "", author = "", isMusic = isMusic), null)
            return
        }

        val searchInMusic = currentMode == PrefsStore.MODE_MUSIC
        if (currentMode == PrefsStore.MODE_LIBRARY) {
            currentMode = PrefsStore.MODE_YOUTUBE
            updateTabsVisual()
            rebuildChips()
        }

        val gen = feedGeneration.incrementAndGet()
        setLoading(true)
        ioExecutor.execute {
            val results = if (searchInMusic) {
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
                background = UiDrawables.clickableCard(
                    bgColor = Color.TRANSPARENT,
                    borderColor = Color.TRANSPARENT,
                    rippleColor = palette.ripple,
                    radiusPx = 0f,
                    strokePx = 0
                )
                setOnClickListener {
                    searchInput.setText(s)
                    searchInput.setSelection(s.length)
                    performSearch(s)
                }
            })
        }
        suggestionsBox.visibility = View.VISIBLE
    }

    private fun setLoading(loading: Boolean) {
        loadingSpinner.visibility = if (loading) View.VISIBLE else View.GONE
        if (loading) emptyLabel.visibility = View.GONE
    }

    private fun updateFeedItems(items: List<MediaItem>, emptyMsg: String) {
        feedItems.clear()
        feedItems.addAll(items)
        feedAdapter.notifyDataSetChanged()
        listView.setSelection(0)
        emptyLabel.text = emptyMsg
        emptyLabel.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun openInNativePlayer(item: MediaItem, queue: List<MediaItem>?) {
        requestNotifPermissionOnce()
        NativeMediaPlayerEngine.playItem(this, item, newQueue = queue)
        startActivity(Intent(this, PlayerActivity::class.java))
    }

    private fun updateAccountIndicator() {
        val signedIn = prefs.getAccountProfile().signedIn
        btnAccount.setColorFilter(
            if (signedIn) palette.accentShield else palette.textSecondary,
            PorterDuff.Mode.SRC_IN
        )
    }

    override fun onSnapshotChanged(snapshot: PlayerSnapshot) {
        val item = snapshot.item
        if (item == null) {
            miniPlayerBar.visibility = View.GONE
            return
        }
        miniPlayerBar.visibility = View.VISIBLE
        miniTitle.text = item.title.ifBlank { item.videoId }
        miniAuthor.text = item.author.ifBlank { snapshot.activeQuality }
        ImageLoader.loadInto(miniThumb, item.thumbnailUrl)
        miniPlayBtn.setImageResource(if (snapshot.isPlaying) R.drawable.ic_pause else R.drawable.ic_play)
    }

    private fun handleIncomingIntent(intent: Intent?): Boolean {
        if (intent == null) return false
        when (intent.action) {
            ACTION_OPEN_YOUTUBE -> {
                switchMode(PrefsStore.MODE_YOUTUBE, reloadFeed = true)
                return true
            }
            ACTION_OPEN_MUSIC -> {
                switchMode(PrefsStore.MODE_MUSIC, reloadFeed = true)
                return true
            }
            Intent.ACTION_VIEW -> {
                val url = intent.dataString ?: return false
                val vid = extractVideoIdFromUrl(url) ?: return false
                val isMusic = url.contains("music.youtube.com", ignoreCase = true)
                switchMode(if (isMusic) PrefsStore.MODE_MUSIC else PrefsStore.MODE_YOUTUBE, reloadFeed = true)
                openInNativePlayer(MediaItem(videoId = vid, title = "", author = "", isMusic = isMusic), null)
                return true
            }
            Intent.ACTION_SEND -> {
                val txt = intent.getStringExtra(Intent.EXTRA_TEXT) ?: return false
                val vid = extractVideoIdFromUrl(txt) ?: return false
                val isMusic = txt.contains("music.youtube.com", ignoreCase = true)
                switchMode(if (isMusic) PrefsStore.MODE_MUSIC else PrefsStore.MODE_YOUTUBE, reloadFeed = true)
                openInNativePlayer(MediaItem(videoId = vid, title = "", author = "", isMusic = isMusic), null)
                return true
            }
        }
        return false
    }

    private fun extractVideoIdFromUrl(text: String): String? {
        val url = Regex("""https?://\S+""").find(text)?.value ?: text.trim()
        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return null
        val host = uri.host?.lowercase() ?: return null
        if (host == "youtu.be") {
            return uri.pathSegments.firstOrNull()?.takeIf { it.length >= 8 }
        }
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

    private fun withAlpha(color: Int, alpha: Int): Int = (color and 0x00FFFFFF) or ((alpha and 0xFF) shl 24)

    private inner class MediaFeedAdapter : BaseAdapter() {
        override fun getCount(): Int = feedItems.size
        override fun getItem(position: Int): MediaItem = feedItems[position]
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val item = feedItems[position]
            val holder: RowHolder
            val row: LinearLayout

            if (convertView == null) {
                row = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(12), dp(8), dp(12), dp(8))
                    background = UiDrawables.clickableCard(
                        bgColor = Color.TRANSPARENT,
                        borderColor = Color.TRANSPARENT,
                        rippleColor = palette.ripple,
                        radiusPx = dpF(10f),
                        strokePx = 0
                    )
                }

                val thumbFrame = FrameLayout(this@MainActivity).apply {
                    setBackgroundColor(palette.surface)
                }
                val thumb = ImageView(this@MainActivity).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                }
                val badge = TextView(this@MainActivity).apply {
                    textSize = 10.5f
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    setTextColor(Color.WHITE)
                    setPadding(dp(5), dp(2), dp(5), dp(2))
                    background = UiDrawables.card(Color.parseColor("#CC000000"), Color.TRANSPARENT, dpF(4f), 0)
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        Gravity.BOTTOM or Gravity.END
                    ).apply {
                        setMargins(0, 0, dp(4), dp(4))
                    }
                }
                thumbFrame.addView(thumb)
                thumbFrame.addView(badge)
                row.addView(thumbFrame)

                val infoCol = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginStart = dp(12)
                    }
                }
                val titleView = TextView(this@MainActivity).apply {
                    textSize = 14.5f
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    setTextColor(palette.textPrimary)
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                }
                val authorView = TextView(this@MainActivity).apply {
                    textSize = 12.5f
                    setTextColor(palette.textSecondary)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(0, dp(3), 0, 0)
                }
                val subView = TextView(this@MainActivity).apply {
                    textSize = 11.5f
                    setTextColor(palette.textSecondary)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(0, dp(1), 0, 0)
                }
                infoCol.addView(titleView)
                infoCol.addView(authorView)
                infoCol.addView(subView)
                row.addView(infoCol)

                holder = RowHolder(thumbFrame, thumb, badge, titleView, authorView, subView)
                row.tag = holder
            } else {
                row = convertView as LinearLayout
                holder = row.tag as RowHolder
            }

            // Music mode uses crisp square cover art; Video mode uses 16:9 thumbnail
            val targetW = if (item.isMusic) dp(64) else dp(132)
            val targetH = if (item.isMusic) dp(64) else dp(74)
            val lp = holder.thumbFrame.layoutParams
            if (lp == null || lp.width != targetW || lp.height != targetH) {
                holder.thumbFrame.layoutParams = LinearLayout.LayoutParams(targetW, targetH)
            }

            holder.title.text = item.title
            holder.author.text = item.author
            holder.author.visibility = if (item.author.isBlank()) View.GONE else View.VISIBLE
            holder.subtitle.text = item.subtitle
            holder.subtitle.visibility = if (item.subtitle.isBlank()) View.GONE else View.VISIBLE
            holder.badge.text = item.durationText
            holder.badge.visibility = if (item.durationText.isBlank()) View.GONE else View.VISIBLE

            ImageLoader.loadInto(holder.thumb, item.thumbnailUrl)
            return row
        }
    }

    private class RowHolder(
        val thumbFrame: FrameLayout,
        val thumb: ImageView,
        val badge: TextView,
        val title: TextView,
        val author: TextView,
        val subtitle: TextView
    )

    companion object {
        const val ACTION_OPEN_YOUTUBE = "com.mesflit.lyra.ACTION_OPEN_YOUTUBE"
        const val ACTION_OPEN_MUSIC = "com.mesflit.lyra.ACTION_OPEN_MUSIC"
    }
}
