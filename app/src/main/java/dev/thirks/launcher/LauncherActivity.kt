package dev.thirks.launcher

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.StateListDrawable
import android.media.tv.TvContract
import android.media.tv.TvInputManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.TextUtils
import android.util.LruCache
import android.view.accessibility.AccessibilityManager
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewTreeObserver
import android.widget.*
import org.json.JSONArray
import java.text.Collator
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.Executors
import kotlin.math.roundToInt

class LauncherActivity : Activity() {
    companion object {
        @Volatile internal var visible = false
        internal var lastPausedAt = -1000L
        private const val PICK_WALLPAPER = 1
        private const val ALLOW_UPDATE_INSTALL = 2
        private const val UPDATE_INTERVAL = 24 * 60 * 60 * 1000L
        private val updateLoader = Executors.newSingleThreadExecutor()
        private val loader = Executors.newSingleThreadExecutor()
        private val artLoader = Executors.newFixedThreadPool(2)
        private val backdropLoader = Executors.newSingleThreadExecutor()
        private val wallpaperLoader = Executors.newSingleThreadExecutor()
        private val discoveryLoader = Executors.newSingleThreadExecutor()
        private val icons = LruCache<String, Drawable.ConstantState>(48)
        private var cachedApps = emptyList<App>()
    }

    private data class App(val id: String, val label: String)
    private val prefs by lazy { options() }
    private val versionLabel by lazy { packageManager.getPackageInfo(packageName, 0).versionName.orEmpty() }
    private var apps = emptyList<App>()
    private var page = "dock"
    private var focused = ""
    private var generation = 0
    private var discoveryGeneration = 0
    private var selectedRow = "new"
    private var selectedService: String? = null
    private var carousel: Runnable? = null
    private var lastNavigation = 0L
    private var checkingUpdate = false
    private var pendingRelease: LauncherRelease? = null
    private var pendingInstall: java.io.File? = null
    private var downloadedUpdate: java.io.File? = null
    private var updateDialog: AlertDialog? = null
    private val automaticUpdateCheck = Runnable { checkForUpdate(manual = false) }

    override fun onUserInteraction() {
        super.onUserInteraction()
        lastNavigation = SystemClock.uptimeMillis()
    }
    @Volatile private var featuredCardKey = ""
    @Volatile private var artGeneration = 0
    private var discovery = emptyList<DiscoveryShelf.Card>()
    private var companions = emptyList<CompanionCard>()
    private var observingDiscovery = false
    private var appsReady = false
    private var discoveryReady = false
    private var wallpaperReady = false
    private var initialFrame = false
    private var wallpaperGeneration = 0
    private val reveal = Runnable { revealHome() }
    private val reportDraw = object : ViewTreeObserver.OnPreDrawListener {
        override fun onPreDraw(): Boolean {
            if (!initialFrame) return false
            if (visible) {
                host.viewTreeObserver.removeOnPreDrawListener(this)
                host.post { if (visible && !isDestroyed) HomeService.onLauncherDrawn?.invoke() }
            }
            return true
        }
    }
    private val discoveryObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) = refreshDiscovery()
    }
    private lateinit var host: FrameLayout
    private lateinit var wallpaper: ImageView
    private lateinit var clock: TextView
    private val changes = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action?.startsWith("android.intent.action.PACKAGE_") == true) {
                icons.evictAll()
                refresh()
            } else {
                if (initialFrame) updateClock()
                if (observingDiscovery && page == "dock") refreshDiscovery()
            }
        }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        apps = cachedApps
        page = state?.getString("page") ?: "dock"
        focused = state?.getString("focus") ?: ""
        host = FrameLayout(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xff24394c.toInt(), 0xff111b28.toInt(), 0xff080f19.toInt()))
        }
        wallpaper = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        host.addView(wallpaper, FrameLayout.LayoutParams(-1, -1))
        setContentView(host)
        loadWallpaper()
        host.postDelayed(reveal, 1200)
        registerReceiver(changes, IntentFilter().apply {
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        })
        registerReceiver(changes, IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addDataScheme("package")
        })
    }

    override fun onResume() {
        super.onResume()
        val redirectTime = intent.getLongExtra(REDIRECT_TIME, -1L)
        intent.removeExtra(REDIRECT_TIME)
        if (redirectTime >= 0 && redirectTime <= HomeService.lastEscape) {
            moveTaskToBack(true)
            return
        }
        visible = true
        carousel?.let { host.postDelayed(it, 5000) }
        host.viewTreeObserver.addOnPreDrawListener(reportDraw)
        host.invalidate()
        observeDiscovery()
        refreshDiscovery()
        if (initialFrame) updateClock()
        refresh()
        showAvailableUpdate()
        downloadedUpdate?.let { apk ->
            downloadedUpdate = null
            host.post { if (visible && !isDestroyed) installUpdate(apk) }
        }
        host.postDelayed(automaticUpdateCheck, 2000)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (page != "dock") go("dock")
    }

    override fun onPause() {
        host.removeCallbacks(automaticUpdateCheck)
        if (observingDiscovery) {
            contentResolver.unregisterContentObserver(discoveryObserver)
            observingDiscovery = false
        }
        carousel?.let { host.removeCallbacks(it) }
        host.viewTreeObserver.removeOnPreDrawListener(reportDraw)
        discoveryGeneration++
        visible = false
        lastPausedAt = SystemClock.uptimeMillis()
        super.onPause()
    }

    override fun onSaveInstanceState(out: Bundle) {
        out.putString("page", page)
        out.putString("focus", focused)
        super.onSaveInstanceState(out)
    }

    override fun onDestroy() {
        updateDialog?.dismiss()
        host.removeCallbacks(reveal)
        carousel?.let { host.removeCallbacks(it) }
        artGeneration++
        unregisterReceiver(changes)
        super.onDestroy()
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()
    private fun text(value: String, size: Float, color: Int = Color.WHITE) =
        TextView(this).apply { text = value; textSize = size; setTextColor(color) }

    private fun list(key: String): MutableList<String> {
        val json = JSONArray(prefs.getString(key, "[]") ?: "[]")
        return MutableList(json.length()) { json.getString(it) }
    }

    private fun save(key: String, items: List<String>) {
        prefs.edit().putString(key, JSONArray(items).toString()).apply()
    }

    private fun observeDiscovery() {
        if (observingDiscovery || !prefs.getBoolean("discovery", true)) return
        observingDiscovery = runCatching {
            contentResolver.registerContentObserver(DiscoveryShelf.uri, false, discoveryObserver)
        }.isSuccess
    }

    private fun revealHome() {
        if (initialFrame) return
        initialFrame = true
        host.removeCallbacks(reveal)
        render()
    }

    private fun maybeRevealHome() {
        if (appsReady && discoveryReady && wallpaperReady) revealHome()
    }

    private fun refreshDiscovery() {
        val ticket = ++discoveryGeneration
        val enabled = prefs.getBoolean("discovery", true)
        discoveryLoader.execute {
            val result = if (enabled) DiscoveryShelf.read(applicationContext) else emptyList()
            val rows = if (enabled) CompanionCard.read(applicationContext) else emptyList()
            runOnUiThread {
                if (isDestroyed || ticket != discoveryGeneration) return@runOnUiThread
                val changed = discovery != result || companions != rows
                companions = rows
                discovery = result
                discoveryReady = true
                if (initialFrame && changed && page == "dock") render()
                else maybeRevealHome()
            }
        }
    }

    private fun refresh() {
        val ticket = ++generation
        loader.execute {
            val discovered = linkedMapOf<String, App>()
            val collator = Collator.getInstance()
            for (category in listOf(Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER)) {
                val intent = Intent(Intent.ACTION_MAIN).addCategory(category)
                for (result in packageManager.queryIntentActivities(intent, 0)) {
                    val activity = result.activityInfo
                    if (activity.packageName == packageName || activity.packageName == AMAZON ||
                        !activity.exported || !activity.enabled || !activity.applicationInfo.enabled) continue
                    val id = ComponentName(activity.packageName, activity.name).flattenToShortString()
                    discovered.putIfAbsent(id, App(id, result.loadLabel(packageManager).toString()))
                }
            }
            val updated = discovered.values.sortedWith { a, b ->
                collator.compare(a.label, b.label).takeIf { it != 0 } ?: a.id.compareTo(b.id)
            }
            runOnUiThread {
                if (isDestroyed || ticket != generation) return@runOnUiThread
                cachedApps = updated
                val changed = apps != updated
                apps = updated
                appsReady = true
                if (initialFrame && changed) render() else maybeRevealHome()
            }
        }
    }

    private fun loadWallpaper() {
        val ticket = ++wallpaperGeneration
        val selected = prefs.getString("wallpaper", null)
        if (selected == null) {
            wallpaper.setImageDrawable(null)
            wallpaperReady = true
            maybeRevealHome()
            return
        }
        val metrics = resources.displayMetrics
        val maxWidth = metrics.widthPixels.coerceIn(1, 3840)
        val maxHeight = metrics.heightPixels.coerceIn(1, 2160)
        wallpaperLoader.execute {
            val bitmap = runCatching {
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, Uri.parse(selected))) { decoder, info, _ ->
                    val crop = wallpaperCrop(info.size.width, info.size.height, maxWidth, maxHeight)
                    decoder.setTargetSize(crop.width, crop.height)
                    val left = (crop.width - crop.cropWidth) / 2
                    val top = (crop.height - crop.cropHeight) / 2
                    decoder.setCrop(Rect(left, top, left + crop.cropWidth, top + crop.cropHeight))
                }
            }.getOrNull()
            runOnUiThread {
                if (!isDestroyed && ticket == wallpaperGeneration) {
                    wallpaper.scaleType = if (bitmap != null &&
                        (bitmap.width < maxWidth || bitmap.height < maxHeight)) ImageView.ScaleType.CENTER_INSIDE
                    else ImageView.ScaleType.CENTER_CROP
                    wallpaper.setImageBitmap(bitmap)
                    wallpaperReady = true
                    maybeRevealHome()
                }
            }
        }
    }

    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        super.onActivityResult(request, result, data)
        if (request == ALLOW_UPDATE_INSTALL) {
            val apk = pendingInstall
            pendingInstall = null
            if (apk != null && packageManager.canRequestPackageInstalls()) installUpdate(apk)
            else if (apk != null) toast("App installation permission was not enabled")
            return
        }
        if (request != PICK_WALLPAPER || result != RESULT_OK) return
        val uri = data?.data ?: return
        val previous = prefs.getString("wallpaper", null)
        try {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            prefs.edit().putString("wallpaper", uri.toString()).apply()
            if (previous != uri.toString()) releaseWallpaper(previous)
            loadWallpaper()
        } catch (_: SecurityException) {
            toast("The selected file could not be kept")
        }
    }

    private fun releaseWallpaper(previous: String?) {
        if (previous != null) runCatching {
            contentResolver.releasePersistableUriPermission(Uri.parse(previous), Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    private fun updateClock() {
        if (!::clock.isInitialized) return
        val now = Date()
        clock.text = android.text.format.DateFormat.getTimeFormat(this).format(now) +
            "  ·  " + DateFormat.getDateInstance(DateFormat.MEDIUM).format(now)
    }

    private fun rounded(fill: Int, stroke: Int): GradientDrawable = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(12).toFloat()
        setStroke(dp(2), stroke)
    }

    private fun focusBackground() = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_focused), rounded(0xff2f4b5c.toInt(), 0xffa8f0ff.toInt()))
        addState(intArrayOf(), rounded(0xc5243447.toInt(), 0x355f819d))
    }

    private fun launch(intent: Intent): Boolean = try {
        startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        toast("This shortcut is unavailable")
        false
    } catch (_: SecurityException) {
        toast("Fire OS restricted this shortcut")
        false
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    private fun go(destination: String) {
        page = destination
        focused = ""
        render()
    }

    private fun render() {
        if (!initialFrame) return
        carousel?.let { host.removeCallbacks(it) }
        carousel = null
        while (host.childCount > 1) host.removeViewAt(1)
        artGeneration++
        val cinematic = page == "dock" && discovery.any { it.expires > System.currentTimeMillis() }
        val compact = resources.displayMetrics.heightPixels / resources.displayMetrics.density < 420
        val focusKey = focused
        val focus = linkedMapOf<String, View>()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            if (cinematic) setPadding(dp(25), dp(10), dp(25), dp(6))
            else setPadding(dp(40), dp(26), dp(40), dp(24))
            setBackgroundColor(if (prefs.contains("wallpaper")) 0x78060d16 else Color.TRANSPARENT)
        }
        host.addView(root, FrameLayout.LayoutParams(-1, -1))
        fun action(label: String, key: String, click: () -> Unit): TextView = text(label, 15f).apply {
            id = View.generateViewId()
            gravity = Gravity.CENTER
            setPadding(dp(14), 0, dp(14), 0)
            isFocusable = true
            background = focusBackground()
            setOnClickListener { click() }
            setOnFocusChangeListener { _, hasFocus -> if (hasFocus) focused = key }
            focus[key] = this
        }
        val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val controls = LinearLayout(this).apply { gravity = Gravity.END }
        val title = when (page) {
            "apps" -> "All apps"
            "hidden" -> "Hidden apps"
            "dock" -> "ThirksLauncher"
            else -> page.removePrefix("folder:")
        }
        header.addView(text(title, if (cinematic) 18f else 30f).apply {
            setTypeface(typeface, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(0, -2, 1f))
        clock = text("", 14f, 0xffb6c7d5.toInt())
        header.addView(clock)
        updateClock()
        fun headerAction(label: String, key: String, click: () -> Unit) {
            val button = action(label, key, click)
            if (cinematic) {
                button.textSize = 12f
                button.setPadding(dp(9), 0, dp(9), 0)
            }
            controls.addView(button, LinearLayout.LayoutParams(-2, dp(if (cinematic) 32 else 38)).apply {
                marginStart = dp(8)
            })
        }
        headerAction("Home Controls", "home_controls", ::showHomeControls)
        headerAction("Settings", "settings", ::showSettings)
        headerAction("Amazon Home", "amazon", ::escape)
        root.addView(header, LinearLayout.LayoutParams(-1, -2))
        if (cinematic) header.addView(controls)
        else root.addView(controls, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        val defaultApp = featuredApp()
        val hidden = list("hidden").toSet()
        val shown = list("shown").toSet()
        val available = apps.filter { it.id !in hidden && (it == defaultApp || it.id in shown) }
        val featured = defaultApp?.takeIf { it in available }
        val availableIds = available.mapTo(hashSetOf()) { it.id }
        val ordered = dockOrder(available, featured)
        val folders = list("folders")
        if (cinematic) {
            renderCinema(root, focus, focusKey, compact)
        } else if (page == "dock") {
            val screen = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            companionRow(screen, focus, "resume")
            companionRow(screen, focus, "watchlist")
            companionRow(screen, focus, "sport")
            root.addView(ScrollView(this).apply {
                isFocusable = false
                addView(screen)
            }, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        val dock = page == "dock"
        val grid = LinearLayout(this).apply {
            orientation = if (dock) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        }
        if (dock) {
            val glass = HorizontalScrollView(this).apply {
                isFocusable = false
                isHorizontalScrollBarEnabled = false
                setPadding(dp(4), dp(3), dp(4), dp(3))
                background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(0x35485f76, 0x58202f43)).apply {
                    cornerRadius = dp(21).toFloat()
                    setStroke(dp(1), 0x55ffffff)
                }
                addView(grid)
            }
            root.addView(glass, LinearLayout.LayoutParams(-2, -2).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(6)
            })
        } else {
            val scroll = ScrollView(this).apply {
                isFocusable = false
                addView(grid)
            }
            root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(18) })
        }
        var row: LinearLayout = grid
        var index = 0
        val columns = if (resources.displayMetrics.widthPixels / resources.displayMetrics.density >= 820) 6 else 4
        val dockLabel = text("", 11f, 0xffd6f4ff.toInt()).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        var firstTile: View? = null
        fun tile(label: String, key: String, app: App? = null, long: (() -> Unit)? = null, wide: Boolean = false, click: () -> Unit) {
            if (!dock && index % columns == 0) {
                row = LinearLayout(this)
                grid.addView(row)
            }
            index += if (wide) 2 else 1
            val card = LinearLayout(this).apply {
                id = View.generateViewId()
                orientation = if (dock) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                if (dock) setPadding(dp(4), dp(3), dp(4), dp(3))
                else setPadding(dp(6), dp(5), dp(6), dp(5))
                isFocusable = true
                contentDescription = label
                background = if (dock) StateListDrawable().apply {
                    addState(intArrayOf(android.R.attr.state_focused), rounded(0x505c9fbd, 0xffb8f2ff.toInt()))
                    addState(intArrayOf(android.R.attr.state_pressed), rounded(0x609acbe1, Color.TRANSPARENT))
                    addState(intArrayOf(), rounded(Color.TRANSPARENT, Color.TRANSPARENT))
                } else focusBackground()
                setOnClickListener { click() }
                if (long != null) setOnLongClickListener { long(); true }
                setOnFocusChangeListener { _, hasFocus ->
                    if (hasFocus) focused = key
                    if (dock) dockLabel.text = if (hasFocus) label else ""
                }
            }
            if (app != null) {
                val icon = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
                card.addView(icon, if (dock) LinearLayout.LayoutParams(-1, -1)
                    else LinearLayout.LayoutParams(-1, dp(if (wide) 62 else 42)))
                bindIcon(app, icon)
            } else {
                if (!dock) card.addView(text(if (key.startsWith("folder:")) "▰" else "▦", 23f, 0xffa8f0ff.toInt()))
            }
            if (!dock || app == null) card.addView(text(label, if (dock) 12f else 13f).apply {
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }, if (dock) LinearLayout.LayoutParams(0, -2, 1f) else LinearLayout.LayoutParams(-1, -2))
            val width = ((resources.displayMetrics.widthPixels - dp(80)) / columns - dp(8)).coerceAtLeast(dp(80))
            val itemWidth = when {
                !dock -> width
                wide -> dp(78)
                app != null -> dp(64)
                else -> dp(82)
            }
            val itemHeight = if (dock) dp(if (compact) 38 else 42) else dp(78)
            row.addView(card, LinearLayout.LayoutParams(itemWidth, itemHeight).apply {
                if (dock) {
                    if (index > 1 && !wide) marginStart = dp(3)
                } else {
                    marginEnd = dp(8)
                    bottomMargin = dp(8)
                }
            })
            if (firstTile == null) firstTile = card
            focus[key] = card
        }
        fun appTile(app: App) = tile(app.label, app.id, app, { appActions(app) }) {
            if (page == "hidden") appActions(app) else open(app)
        }
        when (page) {
            "dock" -> {
                featured?.let { app ->
                    tile("ThirksIPTV", app.id, app, { appActions(app) }, wide = true) { open(app) }
                }
                ordered.forEach { appTile(it) }
                folders.forEach { name ->
                    val key = "folder:$name"
                    tile(name, key, long = { folderActions(name) }) { go(key) }
                }
                tile("All apps", "all") { go("apps") }
                if (available.isEmpty()) tile("Hidden apps", "manage") { go("hidden") }
            }
            "apps" -> available.forEach { appTile(it) }
            "hidden" -> apps.filterNot { it.id in availableIds }.forEach { appTile(it) }
            else -> list(page).mapNotNull { id -> available.find { it.id == id } }.forEach { appTile(it) }
        }
        if (index == 0) grid.addView(text(if (page == "hidden") "No hidden apps" else "No apps here", 16f))
        if (page != "dock") root.addView(action("Back to dock", "back") { go("dock") },
            LinearLayout.LayoutParams(-2, dp(38)))
        if (dock) root.addView(FrameLayout(this).apply {
            addView(dockLabel, FrameLayout.LayoutParams(-1, -2).apply {
                marginStart = dp(56)
                marginEnd = dp(56)
            })
            addView(text("v$versionLabel", 10f, 0xffa8bcca.toInt()),
                FrameLayout.LayoutParams(-2, -2, Gravity.END))
        }, LinearLayout.LayoutParams(-1, -2))
        (focus[focusKey] ?: firstTile ?: focus["settings"])?.requestFocus()
    }

    private fun companionRow(screen: LinearLayout, focus: MutableMap<String, View>, kind: String) {
        val items = companions.filter { it.kind == kind }
        if (items.isEmpty()) return
        val heading = when (kind) {
            "resume" -> "Continue Watching"
            "watchlist" -> "My Watchlist"
            else -> "Sports Today"
        }
        screen.addView(text(heading, 15f).apply { setTypeface(typeface, Typeface.BOLD) })
        val strip = LinearLayout(this)
        for (item in items) {
            val resume = item.progress != null
            val watchlist = kind == "watchlist"
            val card = FrameLayout(this).apply {
                isFocusable = true
                background = focusBackground()
                setPadding(dp(3), dp(3), dp(3), dp(3))
            }
            val surface = FrameLayout(this).apply {
                background = rounded(0xff192839.toInt(), Color.TRANSPARENT)
                clipToOutline = true
            }
            card.addView(surface, FrameLayout.LayoutParams(-1, -1))
            if (resume || watchlist) {
                val image = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
                surface.addView(image, FrameLayout.LayoutParams(-1, -1))
                surface.addView(View(this).apply {
                    background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                        intArrayOf(0x00000000, 0x72040b13, 0xfa040b13.toInt()))
                }, FrameLayout.LayoutParams(-1, -1))
                val ticket = artGeneration
                artLoader.execute {
                    if (ticket != artGeneration) return@execute
                    val bitmap = DiscoveryShelf.companionImage(applicationContext, kind, item.token) ?: return@execute
                    runOnUiThread {
                        if (ticket == artGeneration && !isDestroyed) image.setImageBitmap(bitmap)
                    }
                }
            }
            val caption = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = if (resume || watchlist) Gravity.BOTTOM else Gravity.CENTER_VERTICAL
                setPadding(dp(9), dp(4), dp(9), dp(5))
                addView(text(item.title, 14f).apply {
                    maxLines = if (resume) 1 else 2
                    setTypeface(typeface, Typeface.BOLD)
                    setShadowLayer(3f, 0f, 1f, Color.BLACK)
                    ellipsize = TextUtils.TruncateAt.END
                })
                addView(text(item.detail, 12f, 0xff96e7ff.toInt()).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
                if (item.extraDetail.isNotBlank()) {
                    addView(text(item.extraDetail, 11f, 0xffd3dce6.toInt()).apply {
                        maxLines = 2
                        ellipsize = TextUtils.TruncateAt.END
                    })
                }
                item.progress?.let { percent ->
                    addView(ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
                        max = 100
                        progress = percent
                        progressTintList = android.content.res.ColorStateList.valueOf(0xff68dcff.toInt())
                    }, LinearLayout.LayoutParams(-1, dp(10)))
                }
            }
            surface.addView(caption, FrameLayout.LayoutParams(-1, -1))
            card.apply {
                setOnFocusChangeListener { view, active ->
                    if (active) focused = item.key
                    if (resume) {
                        val scale = if (active) 1.035f else 1f
                        view.animate().scaleX(scale).scaleY(scale).setDuration(100).start()
                    }
                }
                setOnClickListener {
                    if (item.end > System.currentTimeMillis()) launch(item.intent()) else refreshDiscovery()
                }
            }
            focus[item.key] = card
            val width = if (resume || watchlist) 176 else 216
            val height = if (resume || watchlist || item.extraDetail.isNotBlank()) 108 else 82
            strip.addView(card, LinearLayout.LayoutParams(dp(width), dp(height)).apply {
                marginEnd = dp(8)
                if (resume) {
                    if (strip.childCount == 0) marginStart = dp(4)
                    topMargin = dp(2)
                    bottomMargin = dp(2)
                }
            })
        }
        screen.addView(HorizontalScrollView(this).apply {
            isFocusable = false
            isHorizontalScrollBarEnabled = false
            addView(strip)
        }, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(5)
            bottomMargin = dp(10)
        })
    }

    private fun renderCinema(root: LinearLayout, focus: MutableMap<String, View>, focusKey: String, compact: Boolean) {
        val ticket = artGeneration
        val now = System.currentTimeMillis()
        val liveCards = discovery.filter { it.expires > now }
        val serviceCards = liveCards.distinctBy { it.service }
        if (serviceCards.none { it.service == selectedService }) selectedService = null
        val groups = liveCards.filter { selectedService == null || it.service == selectedService }
            .groupBy { it.row }
        val labels = linkedMapOf("new" to "New releases", "trending" to "Trending", "popular" to "Popular")
            .filterKeys { it in groups }
        fun mixed(kind: String): List<DiscoveryShelf.Card> {
            val sources = groups[kind].orEmpty().groupBy { it.service }.values
            return (0 until (sources.maxOfOrNull { it.size } ?: 0)).flatMap { i ->
                sources.mapNotNull { it.getOrNull(i) }
            }.distinctBy { it.id }
        }
        val featured = mixed("featured")
        if (selectedRow !in labels) selectedRow = labels.keys.firstOrNull() ?: "featured"
        val cards = mixed(selectedRow)
        if (cards.isEmpty()) return
        val slides = featured.ifEmpty { cards }
        val nextKind = labels.keys.firstOrNull { it != selectedRow && mixed(it).any { candidate ->
            cards.none { it.id == candidate.id }
        } }
        val second = nextKind?.let { mixed(it).filter { candidate -> cards.none { it.id == candidate.id } } }.orEmpty()
        val screen = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val viewport = ScrollView(this).apply {
            isFocusable = false
            isVerticalScrollBarEnabled = false
            addView(screen)
        }
        root.addView(viewport, LinearLayout.LayoutParams(-1, 0, 1f))
        root.background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(0x84050a12.toInt(), 0x14050a12, 0xbb050a12.toInt(), 0xb0050a12.toInt()))
        val hero = LinearLayout(this).apply {
            isFocusable = true
            setOnFocusChangeListener { _, active ->
                if (active) focused = "hero"
                background = if (active) rounded(0x28000000, 0xffa8f0ff.toInt()) else null
            }
            setOnClickListener {
                discovery.firstOrNull { it.focusKey == featuredCardKey }?.let {
                    if (it.expires > System.currentTimeMillis()) launch(it.intent()) else refreshDiscovery()
                }
            }
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val metadata = text("", 12f, 0xff9ce8fb.toInt()).apply { letterSpacing = .08f }
        val name = text("", if (compact) 24f else 32f).apply {
            setTypeface(typeface, Typeface.BOLD)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        val synopsis = text("", 13f, 0xffd3dce6.toInt()).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        hero.addView(metadata)
        hero.addView(name)
        if (!compact) hero.addView(synopsis)
        focus["hero"] = hero
        val backdrop = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_INSIDE }
        screen.addView(LinearLayout(this).apply {
            addView(hero, LinearLayout.LayoutParams(0, -1, 0.62f))
            addView(backdrop, LinearLayout.LayoutParams(0, -1, 0.38f).apply { marginStart = dp(12) })
        }, LinearLayout.LayoutParams(-1, dp(if (compact) 88 else 132)))
        val services = LinearLayout(this)
        val serviceResources = runCatching {
            packageManager.getResourcesForApplication("com.thirks.iptv")
        }.getOrNull()
        val icons = mapOf("Netflix" to "netflix", "Disney+" to "disney", "Apple TV" to "apple",
            "HBO Max" to "hbo", "Paramount+" to "paramount")
        fun serviceButton(card: DiscoveryShelf.Card?) {
            val service = card?.service
            val key = "hub:${service ?: "all"}"
            val label = service ?: "All"
            val selected = selectedService == service
            val logo = runCatching {
                val res = serviceResources ?: return@runCatching null
                val suffix = icons[service] ?: return@runCatching null
                val resource = card?.hubIcon?.takeIf { it != 0 }
                    ?: res.getIdentifier("service_$suffix", "drawable", "com.thirks.iptv")
                if (resource == 0) null else res.getDrawable(resource, null)
            }.getOrNull()
            val button = if (logo == null) text(label, 12f).apply {
                gravity = Gravity.CENTER
            } else ImageView(this).apply {
                setImageDrawable(logo)
                scaleType = ImageView.ScaleType.FIT_CENTER
            }
            button.apply {
                isFocusable = true
                isSelected = selected
                background = StateListDrawable().apply {
                    addState(intArrayOf(android.R.attr.state_focused), rounded(0x90477387.toInt(), 0xffb8f2ff.toInt()))
                    addState(intArrayOf(android.R.attr.state_selected), rounded(0x66346779, 0x9871c9e5.toInt()))
                    addState(intArrayOf(), rounded(0x550b1725, 0x32ffffff))
                }
                setPadding(dp(8), dp(5), dp(8), dp(5))
                contentDescription = label
                setOnFocusChangeListener { _, active -> if (active) focused = key }
                setOnClickListener {
                    if (card != null && card.expires <= System.currentTimeMillis()) {
                        refreshDiscovery()
                    } else if (selected && card != null && card.hubIcon != 0) {
                        launch(card.hubIntent())
                    } else {
                        selectedService = if (selected) null else service
                        focused = key
                        render()
                    }
                }
                if (card != null) setOnLongClickListener {
                    if (card.expires <= System.currentTimeMillis()) {
                        refreshDiscovery()
                        toast("Refresh this Hub in ThirksIPTV")
                    } else {
                        launch(card.hubIntent())
                    }
                    true
                }
            }
            focus[key] = button
            services.addView(button, LinearLayout.LayoutParams(dp(if (card == null) 56 else 82), dp(40)).apply {
                marginEnd = dp(7)
            })
        }
        serviceButton(null)
        serviceCards.forEach { serviceButton(it) }
        screen.addView(HorizontalScrollView(this).apply {
            isFocusable = false
            isHorizontalScrollBarEnabled = false
            addView(services)
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })

        companionRow(screen, focus, "resume")
        companionRow(screen, focus, "watchlist")

        fun preview(card: DiscoveryShelf.Card) {
            featuredCardKey = card.focusKey
            name.text = card.title
            metadata.text = listOf(card.service, if (card.id.startsWith("tv/")) "TV series" else "Movie",
                card.year).filter { it.isNotBlank() }.joinToString("   ·   ")
            synopsis.text = card.overview
            backdrop.setImageDrawable(null)
            backdropLoader.execute {
                if (ticket != artGeneration || featuredCardKey != card.focusKey) return@execute
                val image = DiscoveryShelf.artwork(applicationContext, card, "backdrop")
                    ?: DiscoveryShelf.artwork(applicationContext, card, "poster")
                runOnUiThread {
                    if (!isDestroyed && ticket == artGeneration && featuredCardKey == card.focusKey) {
                        backdrop.setImageBitmap(image)
                        backdrop.alpha = 0f
                        backdrop.animate().alpha(1f).setDuration(160).start()
                    }
                }
            }
        }
        preview((cards + second).find { it.focusKey == focusKey }
            ?: slides.find { it.focusKey == featuredCardKey } ?: slides.first())
        if (slides.size > 1 && prefs.getBoolean("rotate_featured", true)) {
            val rotate = object : Runnable {
                override fun run() {
                    if (!visible || ticket != artGeneration || isDestroyed) return
                    if (hasWindowFocus() && !focused.startsWith("discovery:") && !hero.hasFocus() &&
                        SystemClock.uptimeMillis() - lastNavigation >= 5000) {
                        val index = slides.indexOfFirst { it.focusKey == featuredCardKey }
                        val next = slides[(index + 1) % slides.size]
                        if (next.expires > System.currentTimeMillis()) preview(next) else refreshDiscovery()
                    }
                    host.postDelayed(this, 5000)
                }
            }
            carousel = rotate
            if (visible) host.postDelayed(rotate, 5000)
        }
        val tabs = LinearLayout(this)
        for ((kind, label) in labels) {
            val key = "tab:$kind"
            val tab = text(label, 13f, if (selectedRow == kind) 0xffa8f0ff.toInt() else Color.WHITE).apply {
                isFocusable = true
                gravity = Gravity.CENTER
                setPadding(dp(11), 0, dp(11), 0)
                background = focusBackground()
                if (selectedRow == kind) setTypeface(typeface, Typeface.BOLD)
                setOnFocusChangeListener { _, active -> if (active) focused = key }
                setOnClickListener {
                    selectedRow = kind
                    focused = key
                    render()
                }
            }
            tabs.addView(tab, LinearLayout.LayoutParams(-2, dp(30)).apply { marginEnd = dp(6) })
            focus[key] = tab
        }
        if (tabs.childCount > 0) screen.addView(tabs)
        fun addRail(cards: List<DiscoveryShelf.Card>) {
            val strip = LinearLayout(this)
            val rail = HorizontalScrollView(this).apply {
                isFocusable = false
                isHorizontalScrollBarEnabled = false
                addView(strip)
            }
            val height = dp(if (compact) 96 else 122)
            screen.addView(rail, LinearLayout.LayoutParams(-1, height).apply {
                topMargin = dp(6)
                bottomMargin = dp(9)
            })
            rail.setOnScrollChangeListener { _, x, _, _, _ ->
                if (rail.isInTouchMode && ticket == artGeneration) {
                    val index = (x / (height * 2 / 3 + dp(8))).coerceIn(cards.indices)
                    val next = cards[index]
                    if (next.focusKey != featuredCardKey) preview(next)
                }
            }
            for (card in cards) {
                val frame = FrameLayout(this).apply {
                    isFocusable = true
                    background = focusBackground()
                    setPadding(dp(3), dp(3), dp(3), dp(3))
                    contentDescription = "${card.title}, ${card.service}"
                    setOnFocusChangeListener { _, active ->
                        if (active) {
                            focused = card.focusKey
                            preview(card)
                        }
                    }
                    setOnClickListener {
                        if (card.expires > System.currentTimeMillis()) launch(card.intent()) else refreshDiscovery()
                    }
                }
                val fallback = text(card.title, 12f).apply {
                    gravity = Gravity.CENTER
                    setPadding(dp(4), 0, dp(4), 0)
                    maxLines = 5
                    ellipsize = TextUtils.TruncateAt.END
                }
                frame.addView(fallback, FrameLayout.LayoutParams(-1, -1))
                val poster = ImageView(this).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    background = rounded(Color.TRANSPARENT, Color.TRANSPARENT)
                    clipToOutline = true
                }
                frame.addView(poster, FrameLayout.LayoutParams(-1, -1))
                strip.addView(frame, LinearLayout.LayoutParams(height * 2 / 3, height).apply { marginEnd = dp(8) })
                focus[card.focusKey] = frame
                artLoader.execute {
                    if (ticket != artGeneration) return@execute
                    val image = DiscoveryShelf.artwork(applicationContext, card, "poster") ?: return@execute
                    runOnUiThread {
                        if (!isDestroyed && ticket == artGeneration) {
                            fallback.visibility = View.GONE
                            poster.setImageBitmap(image)
                        }
                    }
                }
            }
        }
        addRail(cards)
        if (nextKind != null && second.isNotEmpty()) {
            screen.addView(text(labels.getValue(nextKind), 15f).apply { setTypeface(typeface, Typeface.BOLD) })
            addRail(second)
        }
        companionRow(screen, focus, "sport")
    }

    private fun bindIcon(app: App, view: ImageView) {
        val cached = icons.get(app.id)
        if (cached != null) {
            view.setImageDrawable(cached.newDrawable(resources))
            return
        }
        loader.execute {
            val component = ComponentName.unflattenFromString(app.id) ?: return@execute
            val icon = runCatching {
                val activity = packageManager.getActivityInfo(component, 0)
                activity.loadBanner(packageManager) ?: activity.loadIcon(packageManager)
            }.getOrNull()
            icon?.constantState?.let { icons.put(app.id, it) }
            runOnUiThread { if (!isDestroyed) view.setImageDrawable(icon) }
        }
    }

    private fun open(app: App) {
        val component = ComponentName.unflattenFromString(app.id) ?: return
        launch(Intent(Intent.ACTION_MAIN).setComponent(component)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED))
    }

    private fun choices(title: String, actions: List<Pair<String, () -> Unit>>, compact: Boolean = false) {
        val dialog = AlertDialog.Builder(this).setTitle(title).setNegativeButton("Cancel", null)
        val labels = actions.map { it.first }
        val select = android.content.DialogInterface.OnClickListener { _, index -> actions[index].second.invoke() }
        if (compact) {
            val adapter = object : ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, labels) {
                override fun getView(position: Int, convertView: View?, parent: android.view.ViewGroup): View {
                    return (super.getView(position, convertView, parent) as TextView).apply {
                        textSize = 16f
                        minHeight = dp(44)
                        gravity = Gravity.CENTER_VERTICAL
                    }
                }
            }
            dialog.setAdapter(adapter, select)
        } else {
            dialog.setItems(labels.toTypedArray(), select)
        }
        dialog.show()
    }

    private fun featuredApp(): App? {
        val preferred = listOf("com.thirks.iptv", "com.thirks.iptv.shortcut")
        return preferred.firstNotNullOfOrNull { packageName ->
            apps.firstOrNull { it.id.substringBefore('/') == packageName }
        }
    }

    private fun isShown(app: App): Boolean {
        if (app.id in list("hidden")) return false
        return app.id == featuredApp()?.id || app.id in list("shown")
    }

    private fun showApp(app: App) {
        save("hidden", list("hidden").filterNot { it == app.id })
        save("shown", (list("shown") + app.id).distinct())
        render()
    }

    private fun dockOrder(visible: List<App>, featured: App?): List<App> {
        val saved = list("dock").withIndex().associate { it.value to it.index }
        return visible.filter { it != featured }.sortedBy { saved[it.id] ?: Int.MAX_VALUE }
    }

    private fun appActions(app: App) {
        val hidden = list("hidden")
        val actions = mutableListOf<Pair<String, () -> Unit>>()
        if (!isShown(app)) {
            actions += "Unhide app" to { showApp(app) }
        } else {
            val orderKey = if (page.startsWith("folder:")) page else "dock"
            val order = if (orderKey == "dock") {
                dockOrder(apps.filter(::isShown), featuredApp()).map { it.id }.toMutableList()
            } else list(orderKey)
            val index = order.indexOf(app.id)
            if (index > 0) actions += "Move earlier" to {
                order.removeAt(index); order.add(index - 1, app.id); save(orderKey, order); render()
            }
            if (index >= 0 && index < order.lastIndex) actions += "Move later" to {
                order.removeAt(index); order.add(index + 1, app.id); save(orderKey, order); render()
            }
            if (orderKey != "dock") actions += "Remove from this folder" to {
                order.remove(app.id); save(orderKey, order); render()
            }
            list("folders").forEach { name ->
                if (app.id !in list("folder:$name")) actions += "Add to $name" to { addToFolder(name, app) }
            }
            actions += "Create folder" to { createFolder(app) }
            actions += "Hide app" to { hidden.add(app.id); save("hidden", hidden); render() }
        }
        choices(app.label, actions)
    }

    private fun addToFolder(name: String, app: App) {
        val key = "folder:$name"
        val members = list(key)
        if (app.id !in members) save(key, members + app.id)
        render()
    }

    private fun createFolder(app: App) {
        val input = EditText(this).apply { hint = "Folder name"; isSingleLine = true }
        AlertDialog.Builder(this).setTitle("Create folder").setView(input)
            .setNegativeButton("Cancel", null).setPositiveButton("Create") { _, _ ->
                val name = input.text.toString().trim().take(32)
                val folders = list("folders")
                if (name.isBlank() || name in folders) toast("Choose a new folder name")
                else { save("folders", folders + name); addToFolder(name, app) }
            }.show()
    }

    private fun folderActions(name: String) {
        val folders = list("folders")
        val index = folders.indexOf(name)
        val actions = mutableListOf<Pair<String, () -> Unit>>()
        if (index > 0) actions += "Move earlier" to {
            folders.removeAt(index); folders.add(index - 1, name); save("folders", folders); render()
        }
        if (index in 0 until folders.lastIndex) actions += "Move later" to {
            folders.removeAt(index); folders.add(index + 1, name); save("folders", folders); render()
        }
        actions += "Remove folder" to {
            folders.remove(name)
            prefs.edit().putString("folders", JSONArray(folders).toString()).remove("folder:$name").apply()
            render()
        }
        choices(name, actions)
    }

    private fun escape() {
        val intent = amazonHome()
        prefs.edit().putBoolean(HOME_ENABLED, false).apply()
        if (intent == null) {
            toast("Home redirection paused. Press Home on your remote.")
            return
        }
        if (!launch(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))) toast("Press Home on your remote")
    }

    private fun showHomeControls() {
        val enabled = prefs.getBoolean(HOME_ENABLED, false)
        val doubleEscape = prefs.getBoolean(DOUBLE_ESCAPE, true)
        val holdEscape = prefs.getBoolean(HOLD_ESCAPE, false)
        val actions = mutableListOf<Pair<String, () -> Unit>>(
            (if (enabled) "Pause physical Home redirection" else "Enable physical Home redirection") to {
                prefs.edit().putBoolean(HOME_ENABLED, !enabled).apply()
                if (!enabled && !HomeService.connected) showHomeStatus()
                else toast(if (enabled) "Physical Home redirection paused" else "Physical Home redirection enabled")
            },
            "Home redirection status" to ::showHomeStatus,
            (if (doubleEscape) "Disable double-press escape" else "Enable double-press escape") to {
                prefs.edit().putBoolean(DOUBLE_ESCAPE, !doubleEscape).apply()
            },
            (if (holdEscape) "Disable hold escape" else "Enable hold escape") to {
                if (holdEscape) prefs.edit().putBoolean(HOLD_ESCAPE, false).apply()
                else AlertDialog.Builder(this).setTitle("Hold Home to escape")
                    .setMessage("On Fire OS, the Settings key can open the same panel as holding Home. With this enabled, either gesture may send you to Amazon Home while ThirksLauncher is visible.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Enable") { _, _ -> prefs.edit().putBoolean(HOLD_ESCAPE, true).apply() }
                    .show()
            },
            (if (prefs.getBoolean(HOME_COVER, false)) "Turn off handoff cover" else "Turn on handoff cover") to {
                prefs.edit().putBoolean(HOME_COVER, !prefs.getBoolean(HOME_COVER, false)).apply()
            },
            "Accessibility settings" to { launch(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        )
        choices("Home Controls", actions, compact = true)
    }

    private fun showUpdateSettings() {
        val automatic = prefs.getBoolean("automatic_updates", true)
        choices("Software update", listOf(
            "Check for updates" to { checkForUpdate(manual = true) },
            (if (automatic) "Turn off automatic checks" else "Turn on automatic checks") to {
                prefs.edit().putBoolean("automatic_updates", !automatic).apply()
                if (!automatic) checkForUpdate(manual = false)
            }
        ), compact = true)
    }

    private fun checkForUpdate(manual: Boolean) {
        if (checkingUpdate) {
            if (manual) toast("An update check is already running")
            return
        }
        val now = System.currentTimeMillis()
        val last = prefs.getLong("last_update_check", 0L)
        if (!manual && (!prefs.getBoolean("automatic_updates", true) || now - last in 0 until UPDATE_INTERVAL)) return
        val installed = versionLabel
        checkingUpdate = true
        prefs.edit().putLong("last_update_check", now).apply()
        updateLoader.execute {
            val result = runCatching { LauncherUpdates.check(installed) }
            runOnUiThread {
                checkingUpdate = false
                if (isDestroyed) return@runOnUiThread
                result.onSuccess { update ->
                    if (update == null) {
                        if (manual && visible) toast("No newer GitHub release is available")
                    } else {
                        pendingRelease = update
                        showAvailableUpdate()
                    }
                }.onFailure {
                    if (manual && visible) toast("Could not check GitHub for updates")
                }
            }
        }
    }

    private fun showAvailableUpdate() {
        val update = pendingRelease ?: return
        if (!visible || isFinishing || updateDialog?.isShowing == true) return
        pendingRelease = null
        updateDialog = AlertDialog.Builder(this)
            .setTitle("ThirksLauncher ${update.version} is available")
            .setMessage("Download the update from GitHub and open the Android installer?")
            .setNegativeButton("Later", null)
            .setPositiveButton("Download") { _, _ -> downloadUpdate(update) }
            .show()
    }

    private fun downloadUpdate(update: LauncherRelease) {
        if (checkingUpdate) return
        checkingUpdate = true
        toast("Downloading ThirksLauncher ${update.version}")
        updateLoader.execute {
            val result = runCatching { LauncherUpdates.download(applicationContext, update) }
            runOnUiThread {
                checkingUpdate = false
                if (isDestroyed || isFinishing) return@runOnUiThread
                result.onSuccess { apk ->
                    if (visible) installUpdate(apk)
                    else downloadedUpdate = apk
                }.onFailure { error ->
                    if (visible) toast(if (error is IllegalStateException) error.message.orEmpty() else "Could not download the update")
                }
            }
        }
    }

    private fun installUpdate(apk: java.io.File) {
        if (packageManager.canRequestPackageInstalls()) {
            launch(LauncherUpdates.installIntent(this, apk))
        } else {
            pendingInstall = apk
            try {
                startActivityForResult(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.fromParts("package", packageName, null)), ALLOW_UPDATE_INSTALL)
            } catch (_: ActivityNotFoundException) {
                pendingInstall = null
                toast("Allow app installation for ThirksLauncher in system settings")
            } catch (_: SecurityException) {
                pendingInstall = null
                toast("The system restricted installation from ThirksLauncher")
            }
        }
    }

    private fun showSettings() {
        val actions = mutableListOf<Pair<String, () -> Unit>>(
            "Fire TV Settings" to { launch(Intent(Settings.ACTION_SETTINGS)) },
            "Home Controls" to ::showHomeControls,
            "Software update" to ::showUpdateSettings,
            (if (prefs.getBoolean("rotate_featured", true)) "Pause carousel" else "Resume carousel") to {
                prefs.edit().putBoolean("rotate_featured", !prefs.getBoolean("rotate_featured", true)).apply()
                render()
            },
            (if (prefs.getBoolean("discovery", true)) "Hide Discovery shelf" else "Show Discovery shelf") to {
                val show = !prefs.getBoolean("discovery", true)
                prefs.edit().putBoolean("discovery", show).apply()
                if (show) observeDiscovery()
                refreshDiscovery()
            },
            "Set a remote shortcut" to ::learnShortcut,
            "Clear remote shortcut" to { prefs.edit().remove(SHORTCUT).apply() },
            "Hidden apps" to { go("hidden") },
            "Choose local wallpaper" to {
                try {
                    startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*")
                        .addCategory(Intent.CATEGORY_OPENABLE), PICK_WALLPAPER)
                } catch (_: ActivityNotFoundException) { toast("No document picker is available") }
            },
            "Clear wallpaper" to {
                val previous = prefs.getString("wallpaper", null)
                prefs.edit().remove("wallpaper").apply()
                releaseWallpaper(previous)
                loadWallpaper()
                render()
            }
        )
        val inputs = getSystemService(TvInputManager::class.java)?.tvInputList.orEmpty()
        val hdmi = inputs.filter { it.isPassthroughInput }.mapNotNull { input ->
            val intent = Intent(Intent.ACTION_VIEW, TvContract.buildChannelUriForPassthroughInput(input.id))
            if (intent.resolveActivity(packageManager) == null) null
            else input.loadLabel(this).toString() to { launch(intent); Unit }
        }
        if (hdmi.isNotEmpty()) actions.add(1, "TV inputs" to { choices("TV inputs", hdmi) })
        choices("Launcher settings", actions, compact = true)
    }

    private fun showHomeStatus() {
        val enabled = prefs.getBoolean(HOME_ENABLED, false)
        val listed = getSystemService(AccessibilityManager::class.java)
            .getEnabledAccessibilityServiceList(-1)
            .any { it.resolveInfo.serviceInfo.packageName == packageName }
        val state = when {
            HomeService.connected -> "Accessibility service is connected."
            listed -> "Fire OS lists the service as enabled, but it has not connected."
            else -> "The ThirksLauncher accessibility service is not enabled in Fire OS."
        }
        AlertDialog.Builder(this).setTitle("Home redirection")
            .setMessage(state + if (enabled) "\nPhysical Home redirection is switched on." else "\nPhysical Home redirection is paused.")
            .setPositiveButton("OK", null)
            .show()
    }

    private fun learnShortcut() {
        val dialog = AlertDialog.Builder(this).setTitle("Remote shortcut")
            .setMessage("Press an exposed spare media, number or colour key. Back cancels.")
            .setNegativeButton("Cancel", null).create()
        dialog.setOnKeyListener { _, code, event ->
            val eligible = code in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 ||
                code in KeyEvent.KEYCODE_PROG_RED..KeyEvent.KEYCODE_PROG_BLUE ||
                code in setOf(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY,
                    KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD)
            if (!eligible) false else {
                if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) {
                    prefs.edit().putInt(SHORTCUT, code).apply()
                    toast("Shortcut saved")
                    dialog.dismiss()
                }
                true
            }
        }
        dialog.show()
    }

    @Deprecated("Fire OS 7 uses the legacy Back callback")
    override fun onBackPressed() {
        when {
            page != "dock" -> go("dock")
            selectedService != null -> {
                selectedService = null
                focused = "hub:all"
                render()
            }
            else -> super.onBackPressed()
        }
    }
}
