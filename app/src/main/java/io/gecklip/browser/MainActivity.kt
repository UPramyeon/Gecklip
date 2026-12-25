package io.gecklip.browser

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.pm.ActivityInfo
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import android.widget.BaseAdapter
import android.widget.ListView
import android.view.KeyEvent
import android.view.ViewGroup
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.URLUtil
import org.mozilla.geckoview.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.widget.ImageViewCompat
import androidx.core.widget.TextViewCompat
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import io.gecklip.browser.BrowserTab.Companion.HOME_URL
import org.json.JSONObject
import java.net.URLEncoder

class MainActivity : AppCompatActivity() {

    private lateinit var prefs: SharedPreferences
    private lateinit var store: BrowserStore
    private lateinit var browserContainer: View
    private lateinit var webViewContainer: FrameLayout
    private lateinit var surface: GeckoView
    private lateinit var refresh: SwipeRefreshLayout
    private lateinit var runtime: GeckoRuntime
    private var fullscreen = false
    private var inPip = false
    private var allowPullRefresh = false
    private var touchDown = false
    private var touchGen = 0
    private lateinit var address: AddressBar
    private lateinit var siteIdentity: ImageView
    private val urlInput get() = address.urlInput
    private lateinit var goButton: View
    private lateinit var backButton: View
    private lateinit var forwardButton: View
    private lateinit var refreshButton: View
    private lateinit var tabButton: View
    private lateinit var tabCountView: TextView
    private lateinit var menuButton: View
    private lateinit var progressBar: ProgressBar
    private lateinit var findBar: View
    private lateinit var findBox: View
    private lateinit var findInput: EditText
    private lateinit var findCount: TextView
    private lateinit var findPrevButton: View
    private lateinit var findNextButton: View
    private lateinit var findCloseButton: View
    private lateinit var startTitleView: TextView
    private lateinit var startSubtitleView: TextView
    private lateinit var startSearchView: TextView
    private lateinit var overviewTitleView: TextView
    private lateinit var webPrompts: WebPrompts
    private lateinit var externalDownloads: ExternalDownloadHelper
    private lateinit var mediaDownloader: MediaDownloader
    private lateinit var sheets: BrowserSheets
    private val touchLoc = IntArray(2)
    private fun isChromeHidden() = fullscreen || inPip
    private var pendingFileCallback: ((Intent?) -> Unit)? = null
    private val filePickerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { res ->
        val cb = pendingFileCallback
        pendingFileCallback = null
        cb?.invoke(if (res.resultCode == RESULT_OK) res.data else null)
    }

    private val tabManager = TabManager(this, ::newSession, ::bind)
    private val tabs get() = tabManager.tabs
    private val activeTabIndex get() = tabManager.activeIndex

    private var priorOrientation: Int? = null
    private var isDialogShowing = false
    private var filterReady = false
    private lateinit var settings: BrowserSettings
    private lateinit var startPage: View
    private lateinit var overview: View
    private lateinit var openTabs: ListView
    private val tabRows = TabRows()

    private lateinit var gestures: BrowserGestures

    private val activeTab: BrowserTab?
        get() = tabManager.active

    override fun onCreate(savedInstanceState: Bundle?) {
        prefs = ProtectedPrefs(applicationContext, getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE))
        store = BrowserStore(prefs)
        settings = BrowserSettings(this, prefs, ::secureDialog, ::notice)
        HttpsBypassController.loadPrefs(prefs)

        AppCompatDelegate.setDefaultNightMode(
            if (settings.darkModeEnabled) AppCompatDelegate.MODE_NIGHT_YES
            else AppCompatDelegate.MODE_NIGHT_NO
        )

        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 31) window.setHideOverlayWindows(true)
        setContentView(R.layout.activity_main)

        browserContainer = findViewById(R.id.browserContainer)
        applySystemBarsAppearance()
        if (Build.VERSION.SDK_INT >= 35) {
            val root = browserContainer.parent as View
            root.setOnApplyWindowInsetsListener { v, insets ->
                val edges = insets.getInsets(WindowInsets.Type.systemBars() or
                    WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
                if (isChromeHidden()) v.setPadding(0, 0, 0, 0)
                else v.setPadding(edges.left, edges.top, edges.right, edges.bottom)
                insets
            }
            root.requestApplyInsets()
        }
        webViewContainer = findViewById(R.id.webViewContainer)
        address = AddressBar(this, ::themedContext, { activeTab }, ::updateIdentity)
        siteIdentity = findViewById(R.id.siteIdentity)
        urlInput.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        goButton = findViewById(R.id.goButton)
        backButton = findViewById(R.id.backButton)
        forwardButton = findViewById(R.id.forwardButton)
        refreshButton = findViewById(R.id.refreshButton)
        tabButton = findViewById(R.id.tabButton)
        tabCountView = findViewById(R.id.tabCount)
        menuButton = findViewById(R.id.menuButton)
        progressBar = findViewById(R.id.progressBar)
        findBar = findViewById(R.id.findBar)
        findBox = findViewById(R.id.findBox)
        findInput = findViewById(R.id.findInput)
        findCount = findViewById(R.id.findCount)
        findPrevButton = findViewById(R.id.findPrevButton)
        findNextButton = findViewById(R.id.findNextButton)
        findCloseButton = findViewById(R.id.findCloseButton)
        startTitleView = findViewById(R.id.startTitle)
        startSubtitleView = findViewById(R.id.startSubtitle)
        startSearchView = findViewById(R.id.startSearch)
        overviewTitleView = findViewById(R.id.overviewTitle)
        sheets = BrowserSheets(this, ::themedContext) { tabs.any { it.isIncognito } }
        webPrompts = WebPrompts(
            activity = this,
            dialogBuilder = ::secureDialog,
            launchFilePicker = { pickerIntent, callback ->
                pendingFileCallback?.invoke(null)
                pendingFileCallback = callback
                try {
                    filePickerLauncher.launch(pickerIntent)
                } catch (_: Exception) {
                    pendingFileCallback = null
                    callback(null)
                    notice(getString(R.string.notice_file_picker_failed))
                }
            },
            shareContent = ::shareContent
        )
        externalDownloads = ExternalDownloadHelper(
            activity = this,
            dialogBuilder = ::secureDialog,
            requestLegacyStorage = ::requestLegacyStoragePermission,
            onFallbackUrlDownload = { url, fileName, isPrivate ->
                mediaDownloader.downloadFile(url, activeTab?.url.orEmpty(), fileName, isPrivate)
            },
            onStreamDownloadSaved = ::recordSavedFile
        )

        runtime = sharedRuntime ?: run {
            val isolation = ContentBlocking.CookieBehavior.ACCEPT_FIRST_PARTY_AND_ISOLATE_OTHERS
            val blocking = ContentBlocking.Settings.Builder()
                .antiTracking(ContentBlocking.AntiTracking.DEFAULT)
                .safeBrowsing(ContentBlocking.SafeBrowsing.DEFAULT)
                .cookieBehavior(isolation).cookieBehaviorPrivateMode(isolation).build()
            val settings = GeckoRuntimeSettings.Builder().contentBlocking(blocking)
                .allowInsecureConnections(GeckoRuntimeSettings.HTTPS_ONLY)
                .remoteDebuggingEnabled(false).consoleOutput(false).debugLogging(false)
                .configFilePath("").aboutConfigEnabled(false).loginAutofillEnabled(false).build()
            GeckoRuntime.create(applicationContext, settings).also { sharedRuntime = it }
        }
        mediaDownloader = MediaDownloader(
            activity = this,
            runtime = runtime,
            externalDownloads = externalDownloads,
            dialogBuilder = ::secureDialog,
            requestLegacyStorage = ::requestLegacyStoragePermission,
            onSaved = ::recordSavedFile
        )
        onMediaDetected = { item, pageUrl, isPrivate ->
            runOnUiThread { recordDetectedMedia(item, pageUrl, isPrivate) }
        }
        applyColorScheme()
        syncFilters()
        syncMediaSniffer()
        if (sharedReadingExtension == null) {
            runtime.webExtensionController.ensureBuiltIn("resource://android/assets/reading/", "reading@gecklip.local")
                .accept({ extension ->
                    if (extension != null) {
                        sharedReadingExtension = extension
                        if (!isDestroyed) tabs.forEach { ReadingImages.bind(it, extension) }
                    }
                }, { /* Pixel restoration remains available without image measurements. */ })
        }
        surface = object : GeckoView(this) {
            override fun onTouchEvent(event: MotionEvent): Boolean {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        activeTab?.reading?.cancel()
                        if (urlInput.hasFocus()) address.endEditing()
                        if (session == null) return super.onTouchEvent(event)
                        val gen = ++touchGen
                        touchDown = true
                        allowPullRefresh = false
                        // Hold SwipeRefreshLayout until Gecko APZ confirms vertical top overscroll is allowed.
                        parent?.requestDisallowInterceptTouchEvent(true)
                        onTouchEventForDetailResult(event).accept({ detail ->
                            if (gen != touchGen || !touchDown) return@accept
                            // INPUT_RESULT_UNHANDLED is returned for touch-action: none (e.g. YouTube Shorts);
                            // only allow pull-to-refresh when Gecko explicitly permits top vertical overscroll.
                            val canPull = activeTab?.loadError != null || (detail != null &&
                                detail.handledResult() == PanZoomController.INPUT_RESULT_HANDLED &&
                                (detail.scrollableDirections() and PanZoomController.SCROLLABLE_FLAG_TOP) == 0 &&
                                (detail.overscrollDirections() and PanZoomController.OVERSCROLL_FLAG_VERTICAL) != 0)
                            allowPullRefresh = canPull
                            if (canPull) parent?.requestDisallowInterceptTouchEvent(false)
                        }, {
                            if (gen == touchGen) allowPullRefresh = false
                        })
                        return true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        touchGen++
                        touchDown = false
                        allowPullRefresh = false
                    }
                }
                return super.onTouchEvent(event)
            }
        }.apply {
            isSaveEnabled = false
            isNestedScrollingEnabled = true
        }
        refresh = object : SwipeRefreshLayout(this) {
            override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
                if (ev.actionMasked != MotionEvent.ACTION_DOWN && !allowPullRefresh) return false
                return super.onInterceptTouchEvent(ev)
            }
        }.apply {
            addView(surface, ViewGroup.LayoutParams(-1, -1))
            setDistanceToTriggerSync((120 * resources.displayMetrics.density).toInt())
            setOnChildScrollUpCallback { _, _ ->
                isChromeHidden() || activeTab?.showHome == true ||
                    (activeTab?.scrollY ?: 0) > 0 || (touchDown && !allowPullRefresh)
            }
            setOnRefreshListener { reloadPage() }
        }
        webViewContainer.addView(refresh, FrameLayout.LayoutParams(-1, -1))
        gestures = BrowserGestures(
            this, browserContainer, ::enabled,
            playback = { activeTab?.playback },
            fullscreen = { fullscreen && !inPip },
            dialogShowing = { isDialogShowing },
            canSwipe = { ev ->
                !isChromeHidden() && !overview.isShown && !urlInput.hasFocus() && !toolbar.barsHidden &&
                        tabs.size > 1 && enabled("swipe") &&
                        (isTouchInside(address.container, ev) || isTouchInside(footer, ev))
            },
            switchTab = { step ->
                val next = activeTabIndex + step
                if (next in tabs.indices) switchToTab(next)
                else notice(getString(if (step < 0) R.string.notice_first_tab else R.string.notice_last_tab))
            },
            dispatchCancel = { super.dispatchTouchEvent(it) },
            download = ::detectAndPromptVideoDownload
        )

        startPage = findViewById(R.id.startPage)
        setupOverview()
        header = findViewById(R.id.toolbar)
        footer = findViewById(R.id.footer)
        toolbar = ScrollingToolbar(
            header, footer, findViewById(R.id.pageLayer), browserContainer, startPage, surface,
            ::isChromeHidden, settings.autoHideBars
        )
        setupToolbar()
        setupFindBar()
        setupBackNavigation()

        if (prefs.getBoolean("wipePending", false)) {
            applyHttpsBypass()
            clearSites()
        } else {
            val deferLoad = HttpsBypassController.mode == HttpsBypassMode.SNI
            restoreOrCreateInitialTabs(deferLoad = deferLoad)
            if (deferLoad) {
                applyHttpsBypass {
                    loadPendingActiveTab()
                    handleIncomingIntent(intent)
                }
            } else {
                applyHttpsBypass()
                handleIncomingIntent(intent)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (!clearing) handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(incoming: Intent?) {
        if (incoming?.action != Intent.ACTION_VIEW) return
        val raw = incoming.dataString?.trim().orEmpty()
        if (raw.isEmpty()) return
        val upgraded = when {
            raw.startsWith("http://", true) -> {
                notice(getString(R.string.notice_external_http_upgraded))
                "https://" + raw.substring(7)
            }
            raw.startsWith("https://", true) -> raw
            else -> return
        }
        if (!isPage(upgraded)) {
            notice(getString(R.string.notice_external_invalid))
            return
        }
        hideOverview()
        hideFindBar()
        val current = activeTab
        if (current != null && current.showHome && !current.isIncognito) {
            openAddress(upgraded, external = true)
        } else {
            createTab(upgraded, isIncognito = false, switchToIt = true)
        }
    }

    private var cachedThemedContext: Context? = null
    private var appliedNightMode: Boolean? = null

    private fun themedContext(): Context {
        cachedThemedContext?.let { return it }
        val cfg = Configuration(resources.configuration)
        cfg.uiMode = (cfg.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
            if (settings.darkModeEnabled) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
        return androidx.appcompat.view.ContextThemeWrapper(
            createConfigurationContext(cfg),
            R.style.BrowserTheme
        ).also { cachedThemedContext = it }
    }

    private fun applySystemBarsAppearance() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val controls = window.insetsController ?: return
            val appearance = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            controls.setSystemBarsAppearance(if (settings.darkModeEnabled) 0 else appearance, appearance)
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        cachedThemedContext = null
        if (appliedNightMode != settings.darkModeEnabled) applyThemeToViews()
    }

    private fun applyThemeToViews() {
        cachedThemedContext = null
        appliedNightMode = settings.darkModeEnabled
        val tc = themedContext()
        val toolbarBg = ContextCompat.getColor(tc, R.color.toolbar_bg)
        val overviewBg = ContextCompat.getColor(tc, R.color.overview_bg)
        val dividerColor = ContextCompat.getColor(tc, R.color.divider)
        val inputText = ContextCompat.getColor(tc, R.color.input_text)
        val inputHint = ContextCompat.getColor(tc, R.color.input_hint)
        val accent = ContextCompat.getColor(tc, R.color.accent)
        val addressInk = ContextCompat.getColor(tc, R.color.address_ink)
        val secondary = ContextCompat.getColor(tc, R.color.secondary)
        val selection = ContextCompat.getColor(tc, R.color.selection)
        val privateInk = ContextCompat.getColor(tc, R.color.private_ink)
        val actionText = ContextCompat.getColor(tc, R.color.action_text)

        applySystemBarsAppearance()
        window.decorView.setBackgroundColor(toolbarBg)
        header.setBackgroundColor(toolbarBg)
        findBar.setBackgroundColor(toolbarBg)
        findViewById<View>(R.id.bottomBar).setBackgroundColor(toolbarBg)
        findViewById<View>(R.id.topDivider).setBackgroundColor(dividerColor)
        findViewById<View>(R.id.findDivider).setBackgroundColor(dividerColor)
        findViewById<View>(R.id.barDivider).setBackgroundColor(dividerColor)
        findViewById<View>(R.id.overviewDivider).setBackgroundColor(dividerColor)
        startPage.setBackgroundColor(toolbarBg)
        overview.setBackgroundColor(overviewBg)
        findViewById<View>(R.id.overviewBottomBar).setBackgroundColor(toolbarBg)

        startTitleView.setTextColor(inputText)
        startSubtitleView.setTextColor(inputHint)
        startSearchView.apply {
            background = ContextCompat.getDrawable(tc, R.drawable.bar)
            setTextColor(secondary)
            TextViewCompat.setCompoundDrawableTintList(this, ColorStateList.valueOf(secondary))
        }
        for (id in intArrayOf(R.id.starShortcut, R.id.historyShortcut, R.id.downloadShortcut)) {
            findViewById<TextView>(id).apply {
                background = ContextCompat.getDrawable(tc, R.drawable.card_surface)
                setTextColor(inputText)
                TextViewCompat.setCompoundDrawableTintList(this, ColorStateList.valueOf(accent))
            }
        }
        tabCountView.setTextColor(inputText)
        overviewTitleView.setTextColor(inputText)
        findViewById<TextView>(R.id.privateTab).apply {
            background = ContextCompat.getDrawable(tc, R.drawable.incognito)
            setTextColor(privateInk)
        }
        findViewById<TextView>(R.id.normalTab).apply {
            background = ContextCompat.getDrawable(tc, R.drawable.action_fill)
            setTextColor(actionText)
        }
        findBox.background = ContextCompat.getDrawable(tc, R.drawable.bar)
        findInput.setTextColor(addressInk)
        findInput.setHintTextColor(secondary)
        findInput.highlightColor = selection
        findCount.setTextColor(secondary)
        progressBar.progressTintList = ColorStateList.valueOf(accent)

        val inkTint = ColorStateList.valueOf(inputText)
        val accentTint = ColorStateList.valueOf(accent)
        for (id in intArrayOf(
            R.id.clearUrlButton, R.id.refreshButton, R.id.backButton, R.id.forwardButton,
            R.id.menuButton, R.id.leaveTabs, R.id.findPrevButton, R.id.findNextButton, R.id.findCloseButton
        )) {
            ImageViewCompat.setImageTintList(findViewById<ImageButton>(id), inkTint)
        }
        ImageViewCompat.setImageTintList(findViewById<ImageView>(R.id.tabIcon), inkTint)
        ImageViewCompat.setImageTintList(siteIdentity, ColorStateList.valueOf(inputHint))
        ImageViewCompat.setImageTintList(goButton as ImageButton, accentTint)
        findViewById<ImageButton>(R.id.scrollToTop).apply {
            background = ContextCompat.getDrawable(tc, R.drawable.selected)
            ImageViewCompat.setImageTintList(this, accentTint)
        }
        findViewById<ImageButton>(R.id.newTabButton).apply {
            background = ContextCompat.getDrawable(tc, R.drawable.selected)
            ImageViewCompat.setImageTintList(this, accentTint)
        }
        address.style()
        if (!urlInput.hasFocus()) address.display(activeTab?.url.orEmpty())
        tabRows.notifyDataSetChanged()
    }

    private fun restoreOrCreateInitialTabs(deferLoad: Boolean) {
        val restored = tabManager.restore(store)
        if (restored == null) createTab() else switchToTab(restored, deferLoad)
    }

    private fun persistTabs() {
        if (!clearing) tabManager.persist(store)
    }

    override fun onResume() {
        super.onResume()
        tabLifecycle.resume()
        if (!clearing) pip.update()
    }

    override fun onPause() {
        tabLifecycle.pause()
        super.onPause()
        persistTabs()
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPip = isInPictureInPictureMode
        if (inPip) {
            address.endEditing()
            hideFindBar()
            if (overview.isShown) hideOverview()
            startPage.visibility = View.GONE
            progressBar.visibility = View.GONE
            gestures.hideFeedback()
            activeTab?.session?.setActive(true)
        }
        applyChromeVisibility()
        if (!inPip) {
            if (!fullscreen) restoreOrientation()
            updateStartPage()
            pip.update()
        }
    }

    private var clearing = false
    private var pendingStorageAction: (() -> Unit)? = null
    private val screenFlag = android.view.WindowManager.LayoutParams.FLAG_SECURE

    private fun updatePrivacy() {
        if (tabs.any { it.isIncognito })
            window.addFlags(screenFlag)
        else window.clearFlags(screenFlag)
    }

    private fun secureDialog() = object : AlertDialog.Builder(this) {
        override fun create(): AlertDialog = super.create().also { dialog ->
            if (tabs.any { it.isIncognito }) dialog.window?.addFlags(screenFlag)
            if (Build.VERSION.SDK_INT >= 31) dialog.window?.setHideOverlayWindows(true)
        }
    }

    private fun verified(tab: BrowserTab): Boolean {
        val info = tab.identity ?: return false
        return !tab.showHome && tab.loadError == null && isPage(tab.url) && info.isSecure &&
            !info.isException && info.certificate != null &&
            info.host.equals(Uri.parse(tab.url).host, true) &&
            info.mixedModeActive != GeckoSession.ProgressDelegate.SecurityInformation.CONTENT_LOADED &&
            info.mixedModePassive != GeckoSession.ProgressDelegate.SecurityInformation.CONTENT_LOADED
    }

    private fun updateIdentity() {
        val tab = activeTab
        val page = tab != null && !tab.showHome && !urlInput.hasFocus()
        val ok = page && verified(tab)
        siteIdentity.setImageResource(when { !page -> R.drawable.ic_search; ok -> R.drawable.ic_lock; else -> R.drawable.ic_info })
        siteIdentity.contentDescription = getString(
            if (ok) R.string.cd_cert_info else if (page) R.string.cd_connection_check else R.string.cd_enter_address
        )
        siteIdentity.setOnClickListener {
            if (page) showConnectionInfo() else {
                urlInput.requestFocus()
                (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(urlInput, 0)
            }
        }
    }

    private fun clearSites() {
        if (clearing) return
        clearing = true
        val wait = secureDialog().setMessage(R.string.clear_in_progress).setCancelable(false).show()
        tabLifecycle.cancelCallbacks()
        surface.removeCallbacks(pipSync)
        mediaDownloader.cancelAll()
        pendingStorageAction = null
        HttpsBypassController.clearDnsCache()
        val old = tabManager.clear()
        surface.releaseSession()
        old.forEach { if (it.session.isOpen) it.session.close() }
        urlInput.setText("")

        fun finishClear(saved: Boolean, success: Boolean) {
            if (isDestroyed || isFinishing) return
            wait.dismiss()
            if (saved && success && prefs.edit().remove("wipePending").commit()) {
                clearing = false
                createTab(openerId = 0L)
                notice(getString(R.string.clear_done))
            } else {
                secureDialog().setTitle(R.string.clear_failed_title)
                    .setMessage(R.string.clear_failed_msg)
                    .setCancelable(false)
                    .setPositiveButton(R.string.action_retry) { _, _ -> clearing = false; clearSites() }
                    .setNegativeButton(R.string.action_exit) { _, _ -> finish() }.show()
            }
        }

        store.clearSiteDataAsync { saved ->
            runOnUiThread {
                if (isDestroyed || isFinishing) return@runOnUiThread
                if (!saved) {
                    finishClear(false, false)
                    return@runOnUiThread
                }
                try {
                    runtime.storageController.clearData(StorageController.ClearFlags.SITE_DATA or
                        StorageController.ClearFlags.AUTH_SESSIONS)
                        .accept({ runOnUiThread { finishClear(true, true) } },
                            { runOnUiThread { finishClear(true, false) } })
                } catch (_: Exception) {
                    finishClear(true, false)
                }
            }
        }
    }

    private fun syncFilters() {
        filterReady = false
        val controller = runtime.webExtensionController
        val source = WebExtensionController.EnableSource.USER
        controller.ensureBuiltIn("resource://android/assets/blocker/", "filters@gecklip.local")
            .then { ext ->
                if (ext == null) return@then null
                if (ext.metaData.allowedInPrivateBrowsing) GeckoResult.fromValue(ext)
                else controller.setAllowedInPrivateBrowsing(ext, true)
            }.then { ext ->
                if (ext == null) return@then null
                if (settings.adBlockEnabled) controller.enable(ext, source) else controller.disable(ext, source)
            }.accept({ ext ->
                filterReady = ext != null && ext.metaData.enabled == settings.adBlockEnabled
            }, {
                // Gecko tracking protection is independent of the local list.
                filterReady = false
            })
    }

    private fun syncMediaSniffer() {
        val controller = runtime.webExtensionController
        val source = WebExtensionController.EnableSource.USER
        controller.ensureBuiltIn("resource://android/assets/media_sniffer/", MEDIA_SNIFFER_EXT_ID)
            .then { ext ->
                if (ext == null) return@then null
                ext.setMessageDelegate(mediaSnifferDelegate, MEDIA_SNIFFER_NATIVE_APP)
                if (ext.metaData.allowedInPrivateBrowsing) GeckoResult.fromValue(ext)
                else controller.setAllowedInPrivateBrowsing(ext, true)
            }.then { ext ->
                if (ext == null) return@then null
                if (ext.metaData.enabled) GeckoResult.fromValue(ext)
                else controller.enable(ext, source)
            }.accept({ }, { })
    }

    private fun applyHttpsBypass(onReady: (() -> Unit)? = null) {
        HttpsBypassController.apply(
            context = this,
            runtime = runtime,
            isAlive = { !isDestroyed && !isFinishing },
            runOnUi = { block -> runOnUiThread(block) },
            postDelayed = { r, ms -> surface.postDelayed(r, ms) },
            onError = ::notice,
            onReady = onReady
        )
    }

    private fun applyColorScheme() {
        runtime.settings.setPreferredColorScheme(if (settings.darkModeEnabled)
            GeckoRuntimeSettings.COLOR_SCHEME_DARK else GeckoRuntimeSettings.COLOR_SCHEME_LIGHT)
    }

    private fun configureDesktop(session: GeckoSession) {
        session.settings.setUserAgentMode(if (settings.desktopModeEnabled)
            GeckoSessionSettings.USER_AGENT_MODE_DESKTOP else GeckoSessionSettings.USER_AGENT_MODE_MOBILE)
        session.settings.setViewportMode(if (settings.desktopModeEnabled)
            GeckoSessionSettings.VIEWPORT_MODE_DESKTOP else GeckoSessionSettings.VIEWPORT_MODE_MOBILE)
    }

    private fun isPage(url: String?) = UrlPolicy.https(url)

    private fun bind(tab: BrowserTab) {
        sharedReadingExtension?.let { ReadingImages.bind(tab, it) }
        val engine = tab.session
        fun current() = !clearing && activeTab === tab && !isDestroyed && !isFinishing
        engine.promptDelegate = webPrompts.createPromptDelegate(
            isCurrent = ::current,
            canPopup = { !overview.isShown && FeatureRules.popup(popupMode(tab), false) },
            pageHost = { Uri.parse(tab.url).host.orEmpty() }
        )
        engine.permissionDelegate = webPrompts.createPermissionDelegate(isCurrent = ::current)
        val events = GeckoTabEvents(
            tab, tabManager, surface, tabLifecycle, toolbar, pip, ::current,
            { clearing }, { isDestroyed }, { overview.isShown }, ::isChromeHidden, ::savePosition
        )
        events.bindNavigation(
            popupMode = { popupMode(tab) },
            openPopup = { openPopup(tab, ::current) },
            confirmExternalScheme = ::confirmExternalScheme,
            notice = ::notice,
            display = address::display,
            updateStartPage = ::updateStartPage,
            updateNavButtons = ::updateNavButtons,
            updateIdentity = ::updateIdentity,
            stopLoading = {
                refresh.isRefreshing = false
                progressBar.visibility = View.GONE
            },
            hideFindBar = ::hideFindBar,
            showProgress = { progress ->
                progressBar.progress = progress
                progressBar.visibility = if (progress in 1..99 && !isChromeHidden() && !tab.showHome)
                    View.VISIBLE else View.GONE
            },
            addHistory = ::addHistory,
            persistTabs = ::persistTabs
        )
        events.bindContent(
            editing = { urlInput.hasFocus() || findBar.visibility == View.VISIBLE },
            touchDown = { touchDown },
            refreshTitles = { tabRows.notifyDataSetChanged() },
            closeTab = ::closeTab,
            setFullscreen = ::setFullscreen,
            download = { response, privateTab -> externalDownloads.handleExternalResponse(response, privateTab) },
            dialogShowing = { isDialogShowing },
            videoMenu = { source ->
                if (source != null) showDownloadDialog(source) else detectAndPromptVideoDownload()
            },
            showLinkLongPressMenu = ::showLinkLongPressMenu
        )
        events.bindMedia(::enabled, ::resumeVideo, pipSync, { inPip }) { landscape ->
            if (landscape) {
                if (priorOrientation == null) priorOrientation = requestedOrientation
                requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            } else restoreOrientation()
        }
    }

    private fun openPopup(tab: BrowserTab, current: () -> Boolean): BrowserTab {
        // Gecko opens the returned session itself, after this callback resolves.
        val child = createTab(HOME_URL, tab.isIncognito, false, tab.id, true)
        fun attach(attempt: Int) {
            val index = tabs.indexOf(child)
            if (index < 0 || isDestroyed) return
            if (child.session.isOpen) {
                if (current()) switchToTab(index) else updateTabBadge()
            } else if (attempt < 40) {
                surface.postDelayed({ attach(attempt + 1) }, 50L)
            } else closeTab(index)
        }
        surface.post { attach(0) }
        return child
    }

    private fun openAddress(url: String, external: Boolean = false, recordFallback: Boolean = true) {
        val tab = activeTab ?: return
        if (!isPage(url)) {
            address.display(tab.url)
            Toast.makeText(this, R.string.notice_check_address, Toast.LENGTH_SHORT).show()
            return
        }
        if (recordFallback && !tab.showHome && isPage(tab.url) && tab.url != url &&
            tab.fallbackBackUrl == null &&
            (tab.pendingLoad || tab.sleeping || tab.progress < 100 || !tab.session.isOpen)
        ) {
            tab.fallbackBackUrl = tab.url
        }
        tab.fallbackForwardUrl = null
        tab.identity = null
        if (tab.url != url) {
            tab.media.clearDetections()
            tab.media.playingUrl = null
        }
        tab.reading.reset()
        if (tab.showHome) tab.canReturnHome = !external
        tab.navigateTo(url)
        tab.loadError = null
        tab.showHome = false
        tab.sleeping = false
        tab.pendingLoad = false
        if (!tab.session.isOpen || surface.session !== tab.session) {
            if (surface.session === tab.session) surface.releaseSession()
            else surface.releaseSession()?.setActive(false)
            if (!tab.session.isOpen) tab.session.open(runtime)
            surface.setSession(tab.session)
            tab.session.setActive(true)
        }
        updateStartPage()
        address.display(url)
        updateNavButtons()
        tab.session.loadUri(url)
    }

    private fun reloadPage() {
        val tab = activeTab ?: return
        if (tab.showHome) refresh.isRefreshing = false
        else if (!tab.session.isOpen || tab.sleeping) tabLifecycle.recoverTab(tab, fromCrash = true)
        else if (tab.loadError != null) openAddress(tab.url)
        else tab.session.reload()
    }

    private fun showLinkLongPressMenu(linkUrl: String?, imageUrl: String?) {
        val options = mutableListOf<Pair<String, () -> Unit>>()
        if (!linkUrl.isNullOrBlank()) {
            options.add(getString(R.string.ctx_open_new_tab) to { createTab(linkUrl, isIncognito = activeTab?.isIncognito == true, switchToIt = true) })
            options.add(getString(R.string.ctx_open_private_tab) to { createTab(linkUrl, isIncognito = true, switchToIt = true) })
            options.add(getString(R.string.ctx_copy_link) to { copyToClipboard(getString(R.string.clip_link), linkUrl) })
            if (isLikelyDirectVideoUrl(linkUrl)) {
                options.add(getString(R.string.ctx_save_video) to { showDownloadDialog(linkUrl) })
            }
        }
        if (!imageUrl.isNullOrBlank()) {
            val tab = activeTab
            options.add(getString(if (tab?.isIncognito == true) R.string.ctx_save_image_private else R.string.ctx_save_image) to {
                mediaDownloader.downloadImage(
                    url = imageUrl,
                    referer = tab?.url.orEmpty(),
                    rawFileName = guessImageFileName(imageUrl),
                    isPrivate = tab?.isIncognito == true
                )
            })
            options.add(getString(R.string.ctx_copy_image_url) to { copyToClipboard(getString(R.string.clip_image_url), imageUrl) })
            options.add(getString(R.string.ctx_open_image_new_tab) to { createTab(imageUrl, isIncognito = tab?.isIncognito == true, switchToIt = true) })
        }
        if (options.isEmpty()) return

        secureDialog()
            .setTitle(linkUrl ?: imageUrl)
            .setItems(options.map { it.first }.toTypedArray()) { _, which ->
                options[which].second.invoke()
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun copyToClipboard(label: String, text: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = ClipData.newPlainText(label, text)
        clip.description.extras = android.os.PersistableBundle().apply {
            putBoolean("android.content.extra.IS_SENSITIVE", true)
        }
        cm.setPrimaryClip(clip)
        Toast.makeText(this, R.string.notice_copied, Toast.LENGTH_SHORT).show()
    }

    private fun guessImageFileName(url: String): String {
        val guessed = URLUtil.guessFileName(url, null, "image/jpeg")
        return if (guessed.isNullOrBlank()) "image_${System.currentTimeMillis()}.jpg" else guessed
    }

    private fun newSession(isIncognito: Boolean): GeckoSession {
        val sessionSettings = GeckoSessionSettings.Builder().usePrivateMode(isIncognito)
            .useTrackingProtection(settings.adBlockEnabled).build()
        val session = GeckoSession(sessionSettings)
        configureDesktop(session)
        return session
    }

    private fun createTab(
        url: String = HOME_URL,
        isIncognito: Boolean = false,
        switchToIt: Boolean = true,
        openerId: Long = activeTab?.id ?: 0L,
        popup: Boolean = false
    ): BrowserTab {
        val tab = tabManager.create(url, isIncognito, openerId, popup)
        updatePrivacy()
        if (switchToIt) switchToTab(tabs.lastIndex)
        return tab
    }

    private val tabLifecycle by lazy {
        TabLifecycle(
            this, runtime, surface, tabManager,
            clearing = { clearing },
            idleEnabled = { enabled("idle") },
            savePosition = { savePosition(it) },
            onDetached = { refresh.isRefreshing = false },
            onProcessGone = {
                if (fullscreen) setFullscreen(false)
                refresh.isRefreshing = false
                progressBar.visibility = View.GONE
                pip.update()
            },
            onRecovered = { tab ->
                address.display(tab.url)
                updateStartPage()
                updateNavButtons()
                pip.update()
            },
            onBackgroundChanged = { if (overview.isShown) refreshOverview() },
            notice = ::notice
        )
    }

    private fun switchToTab(index: Int, deferLoad: Boolean = false) {
        if (index !in tabs.indices) return
        if (fullscreen) exitFullscreen()
        hideFindBar()
        toolbar.reveal()
        tabLifecycle.attach(index)
        val current = tabManager.select(index)
        updatePrivacy()
        current.scrollInitialized = false
        address.endEditing()
        tabLifecycle.wake(current, deferLoad)
        resumeVideo(current)
        if (current.progress == 100) tabLifecycle.resumeReading(current, live = true)
        address.display(current.url)
        updateStartPage()
        val p = current.progress
        progressBar.progress = p
        progressBar.visibility = if (p in 1..99 && !isChromeHidden()) View.VISIBLE else View.GONE
        updateTabBadge()
        updateNavButtons()
        pip.update()
        persistTabs()
    }

    private fun loadPendingActiveTab() {
        val current = activeTab ?: return
        if (!clearing && current.pendingLoad && current.session.isOpen) {
            current.pendingLoad = false
            current.session.loadUri(current.url)
        }
    }

    private fun closeTab(index: Int) {
        if (index !in tabs.indices) return
        if (fullscreen && index == activeTabIndex) exitFullscreen()

        val removed = tabs[index]
        val next = tabManager.remove(index, enabled("undo"))
        savePosition(removed)
        if (surface.session === removed.session) surface.releaseSession()
        if (removed.session.isOpen) removed.session.close()

        if (next == null) createTab() else switchToTab(next)
    }

    private fun updateTabBadge() {
        val secret = activeTab?.isIncognito == true
        tabCountView.text = if (tabs.size > 99) "99+" else tabs.size.toString()
        tabCountView.textSize = if (tabs.size > 99) 10f else 13f
        tabButton.contentDescription = getString(
            if (secret) R.string.cd_open_tabs_private else R.string.cd_open_tabs,
            tabs.size
        )
        address.style()
        refreshOverview()
    }

    private fun setupOverview() {
        overview = findViewById(R.id.tabOverview)
        openTabs = findViewById(R.id.openTabs)
        openTabs.adapter = tabRows
        findViewById<View>(R.id.leaveTabs).setOnClickListener { hideOverview() }
        findViewById<View>(R.id.normalTab).setOnClickListener {
            hideOverview()
            createTab()
        }
        findViewById<View>(R.id.privateTab).setOnClickListener {
            hideOverview()
            createTab(isIncognito = true)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            for (id in intArrayOf(R.id.toolbar, R.id.findBar, R.id.bottomBar, R.id.startPage, R.id.tabOverview)) {
                findViewById<View>(id).isForceDarkAllowed = false
            }
        }
    }

    private fun refreshOverview() {
        overviewTitleView.text = getString(R.string.overview_title, tabs.size)
        tabRows.notifyDataSetChanged()
    }

    private fun showOverview() {
        address.endEditing()
        hideFindBar()
        browserContainer.visibility = View.INVISIBLE
        updatePrivacy()
        overview.visibility = View.VISIBLE
        overview.requestFocus()
        refreshOverview()
        openTabs.setSelection(activeTabIndex)
        pip.update()
    }

    private fun hideOverview() {
        browserContainer.visibility = View.VISIBLE
        overview.visibility = View.GONE
        updatePrivacy()
        pip.update()
    }

    private fun closeOverviewTab(tabId: Long) {
        val index = tabs.indexOfFirst { it.id == tabId }
        if (index < 0) return
        val last = tabs.size == 1
        closeTab(index)
        if (last) hideOverview()
    }

    private class TabRowHolder(
        val index: TextView,
        val title: TextView,
        val domain: TextView,
        val close: View,
        var tabId: Long = 0L,
        var dismissing: Boolean = false
    )

    private inner class TabRows : BaseAdapter() {
        private val touchSlop by lazy { android.view.ViewConfiguration.get(this@MainActivity).scaledTouchSlop }

        override fun getCount() = tabs.size
        override fun getItem(position: Int) = tabs[position]
        override fun getItemId(position: Int) = getItem(position).id
        override fun hasStableIds() = true

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row: View
            val holder: TabRowHolder
            if (convertView == null) {
                row = layoutInflater.inflate(R.layout.tab_row, parent, false)
                holder = TabRowHolder(
                    index = row.findViewById(R.id.tabIndex),
                    title = row.findViewById(R.id.pageTitle),
                    domain = row.findViewById(R.id.pageDomain),
                    close = row.findViewById(R.id.closeButton)
                )
                row.tag = holder
                var downX = 0f
                var downY = 0f
                var swiping = false
                row.setOnTouchListener { v, ev ->
                    if (holder.dismissing) return@setOnTouchListener true
                    when (ev.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            downX = ev.rawX
                            downY = ev.rawY
                            swiping = false
                            false
                        }
                        MotionEvent.ACTION_MOVE -> {
                            val dx = ev.rawX - downX
                            val dy = ev.rawY - downY
                            if (!swiping) {
                                if (kotlin.math.abs(dx) > touchSlop && kotlin.math.abs(dx) > kotlin.math.abs(dy) * 1.2f) {
                                    swiping = true
                                    v.parent?.requestDisallowInterceptTouchEvent(true)
                                    v.isPressed = false
                                } else {
                                    return@setOnTouchListener false
                                }
                            }
                            val width = v.width.coerceAtLeast(1).toFloat()
                            v.translationX = dx
                            v.alpha = (1f - kotlin.math.abs(dx) / width).coerceIn(0.15f, 1f)
                            true
                        }
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                            if (!swiping) return@setOnTouchListener false
                            v.parent?.requestDisallowInterceptTouchEvent(false)
                            swiping = false
                            val dx = v.translationX
                            val width = v.width.coerceAtLeast(1).toFloat()
                            if (ev.actionMasked == MotionEvent.ACTION_UP && FeatureRules.dismissTab(dx, width)) {
                                holder.dismissing = true
                                val idToClose = holder.tabId
                                val targetX = if (dx >= 0f) width else -width
                                v.animate().translationX(targetX).alpha(0f).setDuration(140L).withEndAction {
                                    holder.dismissing = false
                                    v.translationX = 0f
                                    v.alpha = 1f
                                    if (!isDestroyed && !isFinishing) closeOverviewTab(idToClose)
                                }.start()
                            } else {
                                v.animate().translationX(0f).alpha(1f).setDuration(140L).start()
                            }
                            true
                        }
                        else -> false
                    }
                }
            } else {
                row = convertView
                holder = convertView.tag as TabRowHolder
            }
            row.animate().cancel()
            row.translationX = 0f
            row.alpha = 1f
            holder.dismissing = false

            val tc = themedContext()
            val tab = getItem(position)
            holder.tabId = tab.id
            val current = activeTab?.id == tab.id
            row.background = ContextCompat.getDrawable(tc, if (current) R.drawable.tab_current else R.drawable.tab_card)
            holder.index.apply {
                text = if (current) "✓" else (position + 1).toString()
                background = ContextCompat.getDrawable(tc, if (tab.isIncognito) R.drawable.incognito else R.drawable.bar)
                setTextColor(ContextCompat.getColor(tc,
                    if (tab.isIncognito) R.color.private_ink else R.color.accent))
            }
            val host = Uri.parse(tab.url).host
            val title = when {
                tab.showHome -> getString(if (tab.isIncognito) R.string.tab_private else R.string.tab_new)
                tab.title == tab.url || tab.title.isBlank() -> host ?: tab.title
                else -> tab.title
            }
            holder.title.apply {
                text = title
                setTextColor(ContextCompat.getColor(tc, R.color.input_text))
            }
            holder.domain.apply {
                text = listOfNotNull(
                    if (current) getString(R.string.tab_current) else if (tab.sleeping) getString(R.string.tab_sleeping) else null,
                    if (tab.isIncognito) getString(R.string.tab_private_short) else null,
                    host ?: getString(if (tab.showHome) R.string.tab_start_screen else R.string.tab_webpage)
                ).joinToString("  ·  ")
                setTextColor(ContextCompat.getColor(tc, R.color.secondary))
            }
            row.setOnClickListener {
                val index = tabs.indexOfFirst { it.id == tab.id }
                if (index >= 0) {
                    switchToTab(index)
                    hideOverview()
                }
            }
            holder.close.apply {
                contentDescription = getString(R.string.cd_close_tab_named, title)
                setOnClickListener { closeOverviewTab(tab.id) }
            }
            return row
        }
    }

    private fun enabled(key: String) = settings.enabled(key)

    private fun reopen() {
        val (url, opener) = tabManager.takeClosed() ?: return
        createTab(url, openerId = opener)
    }

    private val popupChoices by lazy {
        arrayOf(
            getString(R.string.popup_block_auto),
            getString(R.string.popup_block_all),
            getString(R.string.popup_allow_all)
        )
    }
    private fun origin(tab: BrowserTab): String {
        val uri = Uri.parse(tab.url)
        return "${uri.scheme}://${uri.host?.lowercase()}" + if (uri.port >= 0) ":${uri.port}" else ""
    }
    private fun popupMode(tab: BrowserTab): Int {
        if (!enabled("popupRules") || !isPage(tab.url)) return 0
        val key = origin(tab)
        return if (tab.isIncognito) tabManager.privateRules[key] ?: 0 else store.getPopupRule(key)
    }
    private fun choosePopup(tab: BrowserTab) {
        val key = origin(tab)
        secureDialog().setTitle(if (tab.isIncognito) getString(R.string.popup_title_private, key) else key)
            .setSingleChoiceItems(popupChoices, popupMode(tab)) { dialog, i ->
                if (tab.isIncognito) tabManager.privateRules[key] = i
                else store.setPopupRule(key, i)
                dialog.dismiss()
            }.setNegativeButton(R.string.action_cancel, null).show()
    }

    private fun savePosition(tab: BrowserTab, force: Boolean = true) {
        if (!clearing && !tab.isIncognito && enabled("resume")) tab.playback.save(store, force)
    }
    private fun resumeVideo(tab: BrowserTab) {
        if (tab.isIncognito || tab !== activeTab || !enabled("resume")) return
        val seconds = tab.playback.resume(store)
        if (seconds > 0) notice(getString(R.string.notice_resume_video, seconds / 60, seconds % 60))
    }

    private val pip by lazy {
        PipController(this, surface, { activeTab }, { enabled("pip") && !overview.isShown }, { fullscreen })
    }
    private val pipSync = Runnable { pip.update() }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        pip.enter()
    }

    private fun notice(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
    private fun isTouchInside(view: View, ev: MotionEvent): Boolean {
        if (view.visibility != View.VISIBLE || view.width <= 0 || view.height <= 0) return false
        view.getLocationOnScreen(touchLoc)
        val x = ev.rawX
        val y = ev.rawY
        return x >= touchLoc[0] && x <= touchLoc[0] + view.width &&
            y >= touchLoc[1] && y <= touchLoc[1] + view.height
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) {
            if (touchDown) toolbar.onRelease()
            touchDown = false
            allowPullRefresh = false
        }
        return gestures.onTouch(ev) || super.dispatchTouchEvent(ev)
    }

    private fun updateNavButtons() {
        val action = backAction()
        val canBack = action != TabNavigation.Action.EXIT
        backButton.contentDescription = getString(
            when (action) {
                TabNavigation.Action.EDIT -> R.string.cd_back_cancel_edit
                TabNavigation.Action.HOME -> R.string.cd_back_home
                TabNavigation.Action.CLOSE -> R.string.cd_back_close_tab
                else -> R.string.cd_back
            }
        )
        val canForward = activeTab?.let { it.canForward || it.fallbackForwardUrl != null } == true
        backButton.isEnabled = canBack
        backButton.alpha = if (canBack) 1.0f else 0.35f
        forwardButton.isEnabled = canForward
        forwardButton.alpha = if (canForward) 1.0f else 0.35f
    }

    private fun updateStartPage() {
        val home = activeTab?.showHome == true
        toolbar.updateTopButton(if (home) 0f else activeTab?.scrollDp ?: 0f)
        startPage.visibility = if (home && !inPip) View.VISIBLE else View.GONE
        webViewContainer.importantForAccessibility = if (home)
            View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS else View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        refreshButton.visibility = if (home || urlInput.hasFocus()) View.GONE else View.VISIBLE
        if (!home) return
        toolbar.reveal()
        val secret = activeTab?.isIncognito == true
        startTitleView.text = getString(if (secret) R.string.tab_private else R.string.app_name)
        startSubtitleView.text = if (secret) {
            getString(R.string.start_private_subtitle)
        } else {
            getString(R.string.start_search_subtitle, settings.searchEngine.label)
        }
    }

    private lateinit var header: View
    private lateinit var footer: View
    private lateinit var toolbar: ScrollingToolbar

    private fun setupToolbar() {
        findViewById<View>(R.id.scrollToTop).setOnClickListener {
            address.endEditing()
            activeTab?.reading?.cancel()
            activeTab?.session?.panZoomController?.scrollToTop()
        }
        address.bind(
            revealBars = toolbar::reveal,
            onFocusChanged = { updateStartPage(); updateNavButtons() },
            submit = ::loadFromInput
        )
        findViewById<View>(R.id.starShortcut).setOnClickListener { address.endEditing(); library.showBookmarksDialog() }
        findViewById<View>(R.id.historyShortcut).setOnClickListener { address.endEditing(); library.showHistoryDialog() }
        findViewById<View>(R.id.downloadShortcut).setOnClickListener { address.endEditing(); showDownloadsDialog() }
        findViewById<View>(R.id.newTabButton).apply {
            setOnClickListener { createTab(isIncognito = activeTab?.isIncognito == true) }
            setOnLongClickListener { createTab(isIncognito = true); true }
        }
        backButton.setOnClickListener { navigateBack() }
        forwardButton.setOnClickListener {
            address.endEditing()
            val tab = activeTab
            if (tab?.canForward == true) {
                tab.session.goForward()
            } else {
                val next = tab?.fallbackForwardUrl
                if (next != null) {
                    tab.fallbackForwardUrl = null
                    openAddress(next)
                }
            }
            updateNavButtons()
        }
        refreshButton.setOnClickListener { reloadPage() }
        tabButton.setOnClickListener { showOverview() }
        menuButton.setOnClickListener { address.endEditing(); showMenuDialog() }
    }

    private fun setupFindBar() {
        findInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (findBar.visibility == View.VISIBLE) runFind(forward = true)
            }
        })
        findInput.setOnEditorActionListener { _, actionId, event ->
            val enter = event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE || enter) {
                runFind(forward = true)
                true
            } else {
                false
            }
        }
        findPrevButton.setOnClickListener { runFind(forward = false) }
        findNextButton.setOnClickListener { runFind(forward = true) }
        findCloseButton.setOnClickListener { hideFindBar() }
    }

    private fun showFindBar() {
        val tab = activeTab ?: return
        if (tab.showHome || !isPage(tab.url)) return
        address.endEditing()
        toolbar.reveal()
        findBar.visibility = View.VISIBLE
        findCount.text = ""
        findInput.requestFocus()
        findInput.selectAll()
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager)
            .showSoftInput(findInput, 0)
        if (findInput.text.isNotEmpty()) runFind(forward = true)
    }

    private fun hideFindBar() {
        if (!::findBar.isInitialized || findBar.visibility != View.VISIBLE) return
        findBar.visibility = View.GONE
        findCount.text = ""
        activeTab?.session?.finder?.clear()
        if (findInput.hasFocus()) {
            (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager)
                .hideSoftInputFromWindow(findInput.windowToken, 0)
            findInput.clearFocus()
        }
    }

    private fun runFind(forward: Boolean) {
        val tab = activeTab ?: return
        val query = findInput.text.toString()
        val finder = tab.session.finder
        if (query.isEmpty()) {
            finder.clear()
            findCount.text = ""
            return
        }
        finder.displayFlags = GeckoSession.FINDER_DISPLAY_HIGHLIGHT_ALL
        val flags = if (forward) GeckoSession.FINDER_FIND_FORWARD else GeckoSession.FINDER_FIND_BACKWARDS
        finder.find(query, flags).accept({ res ->
            if (isDestroyed || findBar.visibility != View.VISIBLE) return@accept
            findCount.text = when {
                res == null -> ""
                !res.found || res.total == 0 -> "0/0"
                res.total > 0 -> "${res.current}/${res.total}"
                else -> "${res.current}"
            }
        }, {
            if (!isDestroyed) findCount.text = ""
        })
    }

    private fun shareContent(title: String?, text: String?, uri: String?): Boolean {
        val payload = listOfNotNull(
            text?.takeIf { it.isNotBlank() },
            uri?.takeIf { it.isNotBlank() }
        ).distinct().joinToString("\n")
        if (payload.isEmpty()) return false
        return try {
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, payload)
                if (!title.isNullOrBlank()) putExtra(Intent.EXTRA_SUBJECT, title)
            }
            startActivity(Intent.createChooser(send, getString(R.string.action_share)))
            true
        } catch (_: Exception) {
            notice(getString(R.string.notice_no_share_app))
            false
        }
    }

    private fun confirmExternalScheme(rawUri: String) {
        if (isDialogShowing || isFinishing || isDestroyed) return
        val targetIntent = try {
            if (rawUri.startsWith("intent://", true)) {
                val parsed = Intent.parseUri(rawUri, Intent.URI_INTENT_SCHEME)
                if (parsed.action != null && parsed.action != Intent.ACTION_VIEW) {
                    notice(getString(R.string.notice_ext_action_blocked))
                    return
                }
                if (parsed.`package` == packageName) {
                    notice(getString(R.string.notice_ext_self_blocked))
                    return
                }
                if (!UrlPolicy.safeExternalDataScheme(parsed.data?.scheme)) {
                    notice(getString(R.string.notice_ext_scheme_blocked))
                    return
                }
                parsed.apply {
                    action = Intent.ACTION_VIEW
                    addCategory(Intent.CATEGORY_BROWSABLE)
                    component = null
                    selector = null
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                }
            } else {
                Intent(Intent.ACTION_VIEW, Uri.parse(rawUri)).apply {
                    addCategory(Intent.CATEGORY_BROWSABLE)
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                }
            }
        } catch (_: Exception) {
            notice(getString(R.string.notice_ext_parse_failed))
            return
        }

        val fallbackUrl = targetIntent.getStringExtra("browser_fallback_url")
            ?.takeIf { isPage(it) }
        val preview = rawUri.take(180)
        isDialogShowing = true
        secureDialog()
            .setTitle(R.string.ext_open_title)
            .setMessage(getString(R.string.ext_open_msg, preview))
            .setPositiveButton(R.string.action_open) { _, _ ->
                try {
                    startActivity(targetIntent)
                } catch (_: Exception) {
                    if (fallbackUrl != null) openAddress(fallbackUrl)
                    else notice(getString(R.string.notice_no_ext_app))
                }
            }
            .setNegativeButton(R.string.action_cancel, null)
            .setOnDismissListener { isDialogShowing = false }
            .show()
    }

    private fun showMenuDialog() {
        val tab = activeTab
        val page = tab?.takeIf { !it.showHome && isPage(it.url) }
        val url = page?.url.orEmpty()
        sheets.showBrowserMenu(
            isWebPage = page != null,
            bookmarked = page != null && store.isBookmarked(url),
            mediaCount = page?.media?.items(url)?.size ?: 0,
            imageCount = page?.media?.images()?.size ?: 0,
            closedCount = tabManager.closedCount,
            popupLabel = if (page != null && enabled("popupRules")) popupChoices[popupMode(page)] else null,
            verified = page != null && verified(page),
            bookmarkCount = store.getBookmarks().size
        ) { action ->
            when (action) {
                MenuAction.BOOKMARK -> library.toggleBookmark()
                MenuAction.FIND -> showFindBar()
                MenuAction.SHARE -> shareContent(tab?.title, null, url)
                MenuAction.COPY -> copyToClipboard(getString(R.string.clip_url), url)
                MenuAction.MEDIA -> showDetectedMediaDialog()
                MenuAction.IMAGES -> showDetectedImagesDialog()
                MenuAction.REOPEN -> reopen()
                MenuAction.POPUP -> tab?.let(::choosePopup)
                MenuAction.CONNECTION -> showConnectionInfo()
                MenuAction.BOOKMARKS -> library.showBookmarksDialog()
                MenuAction.HISTORY -> library.showHistoryDialog()
                MenuAction.DOWNLOADS -> showDownloadsDialog()
                MenuAction.PRIVATE_TAB -> createTab(isIncognito = true)
                MenuAction.SETTINGS -> showSettings()
                MenuAction.CLOSE -> closeTab(activeTabIndex)
            }
        }
    }

    private fun showConnectionInfo() {
        val tab = activeTab ?: return
        val status = tab.loadError?.let { getString(R.string.conn_gecko_error, it) }
            ?: getString(if (tab.progress == 100) R.string.conn_loaded else R.string.conn_loading)
        val cert = tab.identity?.certificate
        val details = if (verified(tab) && cert != null) {
            getString(
                R.string.conn_cert_verified,
                origin(tab),
                cert.issuerX500Principal.name,
                java.text.DateFormat.getDateInstance().format(cert.notAfter)
            )
        } else {
            getString(R.string.conn_cert_unverified)
        }
        val engineVer = org.mozilla.geckoview.BuildConfig.MOZ_APP_VERSION
        val bypassStatus = HttpsBypassController.statusSummary(this)
        val trackingStatus = getString(if (settings.adBlockEnabled) R.string.status_on else R.string.status_off)
        val summary = getString(
            R.string.conn_summary,
            engineVer,
            Build.VERSION.RELEASE,
            status,
            tab.elapsed,
            trackingStatus,
            bypassStatus
        )
        val filter = getString(
            if (!settings.adBlockEnabled) R.string.status_off
            else if (filterReady) R.string.status_active
            else R.string.status_unavailable
        )
        secureDialog().setTitle(R.string.menu_connection_info)
            .setMessage(getString(R.string.conn_message, details, summary, filter))
            .setNeutralButton(R.string.action_copy) { _, _ ->
                copyToClipboard(getString(R.string.menu_connection_info), summary)
            }
            .setPositiveButton(R.string.action_close, null).show()
    }

    private fun showSettings() {
        settings.show(
            sheets = sheets,
            onDarkMode = ::applyDarkMode,
            onDesktop = ::applyDesktopMode,
            onAdBlock = ::applyAdBlock,
            onAutoHide = { toolbar.autoHide = it },
            onFeature = ::onFeatureChanged,
            onSearchChanged = ::updateStartPage,
            onClear = ::clearSites,
            onBypassChanged = { reload ->
                applyHttpsBypass {
                    if (reload && !isDestroyed && !isFinishing && activeTab?.showHome == false) reloadPage()
                }
            }
        )
    }

    private fun onFeatureChanged(key: String, on: Boolean) {
        when (key) {
            "undo" -> if (!on) tabManager.clearClosed()
            "resume" -> if (!on) store.clearPositions()
            "idle" -> tabLifecycle.planSleep()
            "pip" -> pip.update()
        }
    }

    private fun applyDesktopMode() {
        tabs.forEach { tab -> configureDesktop(tab.session) }
        reloadPage()
    }

    private fun addHistory(title: String, url: String) {
        if (clearing || !UrlPolicy.retain(url)) return
        store.addHistory(title, url)
    }

    private val library by lazy {
        BrowsingLibrary(this, store, tabManager, sheets, ::secureDialog, { openAddress(it) }, ::notice)
    }

    private fun applyAdBlock() {
        tabs.forEach { it.session.settings.setUseTrackingProtection(settings.adBlockEnabled) }
        syncFilters()
        reloadPage()
    }

    private fun applyDarkMode() {
        applyColorScheme()
        AppCompatDelegate.setDefaultNightMode(
            if (settings.darkModeEnabled) AppCompatDelegate.MODE_NIGHT_YES
            else AppCompatDelegate.MODE_NIGHT_NO
        )
        cachedThemedContext = null
        applyThemeToViews()
    }

    private fun loadFromInput() {
        val raw = urlInput.text.toString().trim()
        if (raw.isEmpty()) { address.endEditing(); return }

        if (raw.any { it.isISOControl() }) {
            notice(getString(R.string.notice_invalid_chars))
            return
        }
        val url = when {
            raw.startsWith("http://", true) -> {
                notice(getString(R.string.notice_http_upgraded))
                "https://" + raw.substring(7)
            }
            raw.startsWith("https://", true) -> "https://" + raw.substring(8)
            raw.contains("://") || raw.matches(Regex("^[A-Za-z][A-Za-z0-9+.-]*:(?![0-9]+(?:/.*)?$).*")) -> {
                notice(getString(R.string.notice_https_only))
                return
            }
            raw.contains(".") && !raw.contains(" ") -> "https://$raw"
            else -> settings.searchEngine.prefix + URLEncoder.encode(raw, "UTF-8")
        }

        address.endEditing()
        openAddress(url)
    }

    private fun backAction() = TabNavigation.back(
        fullscreen, urlInput.hasFocus(), activeTab?.let { it.canBack || it.fallbackBackUrl != null } == true,
        activeTab?.canReturnHome == true, tabs.size
    )

    private fun returnToHome() {
        val previous = activeTab ?: return
        val forward = previous.url.takeIf { !previous.showHome && isPage(it) }
        savePosition(previous)
        tabManager.resetToHome()
        activeTab?.fallbackForwardUrl = forward
        switchToTab(activeTabIndex)
        if (previous.session.isOpen) previous.session.close()
    }

    private fun navigateBack() {
        if (overview.visibility == View.VISIBLE) {
            hideOverview()
            return
        }
        if (findBar.visibility == View.VISIBLE) {
            hideFindBar()
            return
        }
        when (backAction()) {
            TabNavigation.Action.FULLSCREEN -> exitFullscreen()
            TabNavigation.Action.EDIT -> address.endEditing()
            TabNavigation.Action.HISTORY -> {
                val tab = activeTab
                if (tab?.canBack == true) {
                    tab.session.goBack()
                } else {
                    val prev = tab?.fallbackBackUrl
                    if (prev != null) {
                        val cur = tab.url.takeIf { !tab.showHome && isPage(it) && it != prev }
                        tab.fallbackBackUrl = null
                        openAddress(prev, recordFallback = false)
                        tab.fallbackForwardUrl = cur
                        updateNavButtons()
                    }
                }
            }
            TabNavigation.Action.HOME -> returnToHome()
            TabNavigation.Action.CLOSE -> closeTab(activeTabIndex)
            TabNavigation.Action.EXIT -> finish()
        }
    }

    private fun setupBackNavigation() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = navigateBack()
        })
    }

    private fun restoreOrientation() {
        priorOrientation?.let { requestedOrientation = it }
        priorOrientation = null
    }

    private fun applyChromeVisibility() {
        val hidden = isChromeHidden()
        refresh.isEnabled = !hidden
        header.visibility = if (hidden) View.GONE else View.VISIBLE
        footer.visibility = header.visibility
        if (hidden) progressBar.visibility = View.GONE
        toolbar.reveal()
        setSystemBarsHidden(fullscreen && !inPip)
        (browserContainer.parent as View).requestApplyInsets()
    }

    private fun setFullscreen(enabled: Boolean) {
        fullscreen = enabled
        pip.update()
        if (!enabled) {
            gestures.leaveFullscreen()
            if (!inPip) {
                restoreOrientation()
                activeTab?.media?.playingUrl = null
            }
        }
        applyChromeVisibility()
    }

    private fun exitFullscreen() {
        activeTab?.session?.exitFullScreen()
        setFullscreen(false)
    }

    @Suppress("DEPRECATION")
    private fun setSystemBarsHidden(hidden: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val controller = window.insetsController ?: return
            if (hidden) {
                controller.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                controller.systemBarsBehavior =
                    WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            } else {
                controller.show(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
            }
        } else {
            window.decorView.systemUiVisibility = if (hidden) {
                (View.SYSTEM_UI_FLAG_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY)
            } else {
                View.SYSTEM_UI_FLAG_VISIBLE
            }
        }
    }

    private fun recordDetectedMedia(item: DetectedMedia, pageUrl: String, isPrivate: Boolean) {
        if (clearing || isDestroyed || isFinishing) return
        tabs.mediaTarget(activeTab, pageUrl, isPrivate)?.let { tab ->
            tab.media.record(item, tab.url)
        }
    }

    private fun showDetectedMediaDialog() {
        val tab = activeTab ?: return
        val items = tab.media.items(tab.url)
        if (items.isEmpty()) {
            notice(getString(R.string.media_no_videos))
            return
        }
        val entries = items.map { item ->
            val kind = if (item.isHlsStream) {
                "HLS"
            } else {
                MediaRules.guessExtension(item.url, item.mime).uppercase()
            }
            val sizeText = if (item.size > 0) " · ${formatDownloadSize(item.size)}" else ""
            val host = Uri.parse(item.url).host.orEmpty()
            SheetListEntry(
                title = getString(R.string.media_video_item, kind, sizeText),
                subtitle = host.ifBlank { item.url.removePrefix("https://") },
                onClick = { showDownloadDialog(item) }
            )
        }
        sheets.showListSheet(
            title = getString(R.string.menu_detected_videos),
            emptyMessage = getString(R.string.media_videos_empty),
            entries = entries
        )
    }

    private fun showDetectedImagesDialog() {
        val tab = activeTab ?: return
        val items = tab.media.images()
        if (items.isEmpty()) {
            notice(getString(R.string.media_no_images))
            return
        }
        val thumbs = mediaDownloader.newThumbnailLoader(tab.isIncognito)
        val entries = items.mapIndexed { idx, item ->
            val fileName = MediaRules.guessImageFileName(item.url, item.mime, idx + 1)
            val sizeText = if (item.size > 0) " · ${formatDownloadSize(item.size)}" else ""
            val uri = Uri.parse(item.url)
            val host = uri.host.orEmpty()
            val pathTail = uri.path.orEmpty().takeLast(36)
            val sub = buildString {
                append(host.ifBlank { item.url.removePrefix("https://") })
                if (pathTail.isNotBlank() && pathTail != "/") append(pathTail)
                if (tab.isIncognito) append(getString(R.string.media_saved_on_device_suffix))
            }
            val referer = item.referer.ifBlank { tab.url }
            SheetListEntry(
                title = "$fileName$sizeText",
                subtitle = sub,
                bindThumbnail = { view -> thumbs.bind(item.url, referer, view) },
                onClick = {
                    if (tab.isIncognito) {
                        secureDialog()
                            .setTitle(R.string.ctx_save_image)
                            .setMessage(getString(R.string.media_image_private_msg, fileName))
                            .setPositiveButton(R.string.action_save) { _, _ ->
                                mediaDownloader.downloadImage(item.url, referer, fileName, true)
                            }
                            .setNegativeButton(R.string.action_cancel, null)
                            .show()
                    } else {
                        mediaDownloader.downloadImage(item.url, referer, fileName, false)
                    }
                }
            )
        }
        sheets.showListSheet(
            title = getString(R.string.menu_detected_images),
            emptyMessage = getString(R.string.media_images_empty),
            entries = entries,
            headerActionLabel = if (items.size > 1) getString(R.string.media_save_all) else null,
            onHeaderAction = if (items.size > 1) {
                { sheet ->
                    sheet.dismiss()
                    val privacy = if (tab.isIncognito) getString(R.string.media_private_hint) else ""
                    secureDialog()
                        .setTitle(R.string.media_batch_image_title)
                        .setMessage(getString(R.string.media_batch_image_msg, items.size, privacy))
                        .setPositiveButton(R.string.media_save_all) { _, _ ->
                            mediaDownloader.downloadImages(items.asReversed(), tab.isIncognito)
                        }
                        .setNegativeButton(R.string.action_cancel, null)
                        .show()
                }
            } else null,
            onDismiss = { thumbs.close() }
        )
    }

    private fun detectAndPromptVideoDownload() {
        val tab = activeTab ?: return
        val items = tab.media.items(tab.url)
        when {
            items.isEmpty() -> Toast.makeText(this, R.string.media_no_videos, Toast.LENGTH_SHORT).show()
            items.size == 1 -> showDownloadDialog(items[0])
            else -> showDetectedMediaDialog()
        }
    }

    private fun isLikelyDirectVideoUrl(url: String): Boolean =
        MediaRules.isDirectVideoPath(url) || MediaRules.isHlsUrl(url)

    private fun showDownloadDialog(videoUrl: String) {
        val tab = activeTab ?: return
        showDownloadDialog(DetectedMedia.fromUrl(videoUrl, tab.url))
    }

    private fun showDownloadDialog(item: DetectedMedia) {
        val tab = activeTab ?: return
        if (!isPage(item.url)) {
            Toast.makeText(this, R.string.media_video_https_only, Toast.LENGTH_SHORT).show()
            return
        }
        if (MediaRules.isDashUrl(item.url)) {
            Toast.makeText(this, R.string.media_dash_unsupported, Toast.LENGTH_SHORT).show()
            return
        }
        if (isDialogShowing || isFinishing) return
        val isHls = item.isHlsStream
        val ext = if (isHls) "ts" else MediaRules.guessExtension(item.url, item.mime)
        val fileName = MediaRules.buildFileName(tab.title, item.url, ext)
        val host = Uri.parse(item.url).host.orEmpty()
        isDialogShowing = true

        val hint = if (isHls) getString(R.string.media_hls_hint) else ""
        val privacy = if (tab.isIncognito) getString(R.string.media_private_hint) else ""
        secureDialog()
            .setTitle(R.string.ctx_save_video)
            .setMessage(getString(R.string.media_video_confirm_msg, fileName, host, hint, privacy))
            .setPositiveButton(R.string.action_save) { _, _ ->
                mediaDownloader.start(item, tab.title, tab.isIncognito)
            }
            .setNegativeButton(R.string.action_cancel, null)
            .setOnDismissListener { isDialogShowing = false }
            .show()
    }

    private fun requestLegacyStoragePermission(onGranted: () -> Unit): Boolean {
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE)
            != PackageManager.PERMISSION_GRANTED
        ) {
            pendingStorageAction = onGranted
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE),
                REQ_STORAGE
            )
            return false
        }
        return true
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_STORAGE) {
            val action = pendingStorageAction
            pendingStorageAction = null
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                action?.invoke()
            } else {
                Toast.makeText(this, R.string.notice_storage_permission, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun recordSavedFile(fileName: String, isPrivate: Boolean) {
        if (!clearing && !isPrivate) store.addDownload(DownloadRecord(0L, fileName))
    }

    private fun showDownloadsDialog() {
        val active = mediaDownloader.activeDownloadsFor(activeTab?.isIncognito == true)
        DownloadHistory(this, store, sheets, ::secureDialog).show(active)
    }

    override fun onDestroy() {
        HttpsBypassController.clearCallback()
        onMediaDetected = null
        pendingFileCallback?.invoke(null)
        pendingFileCallback = null
        pendingStorageAction = null
        mediaDownloader.shutdown()
        externalDownloads.shutdown()
        tabLifecycle.cancelCallbacks()
        surface.removeCallbacks(pipSync)
        if (::toolbar.isInitialized) toolbar.cancelAnimation()
        persistTabs()
        store.shutdown()
        surface.releaseSession()
        tabManager.clear().forEach { if (it.session.isOpen) it.session.close() }
        super.onDestroy()
    }

    companion object {
        private var sharedRuntime: GeckoRuntime? = null
        private var sharedReadingExtension: WebExtension? = null
        private var onMediaDetected: ((DetectedMedia, String, Boolean) -> Unit)? = null

        private val mediaSnifferDelegate = object : WebExtension.MessageDelegate {
            override fun onConnect(port: WebExtension.Port) {
                port.setDelegate(object : WebExtension.PortDelegate {
                    override fun onPortMessage(message: Any, port: WebExtension.Port) {
                        val obj = message as? JSONObject ?: return
                        val url = obj.optString("url")
                        if (!UrlPolicy.https(url)) return
                        val item = DetectedMedia(
                            url = url,
                            mime = obj.optString("mime"),
                            size = obj.optLong("size", -1L),
                            isHls = obj.optBoolean("isHls", false),
                            referer = obj.optString("pageUrl"),
                            isImage = obj.optBoolean("isImage", false)
                        )
                        onMediaDetected?.invoke(item, obj.optString("pageUrl"), obj.optBoolean("incognito", false))
                    }
                    override fun onDisconnect(port: WebExtension.Port) {}
                })
            }
        }

        private const val REQ_STORAGE = 1001
        private const val PREFS_NAME = "gecklip_prefs"
        private const val MEDIA_SNIFFER_EXT_ID = "media-sniffer@gecklip.local"
        private const val MEDIA_SNIFFER_NATIVE_APP = "gecklip_media_sniffer"
    }
}
