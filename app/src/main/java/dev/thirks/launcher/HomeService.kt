package dev.thirks.launcher

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.TextView

internal const val AMAZON = "com.amazon.tv.launcher"
internal const val REDIRECT_TIME = "redirect_time"
internal const val HOME_COVER = "home_cover"
internal const val HOME_ENABLED = "home_enabled"
internal const val DOUBLE_ESCAPE = "double_home_escape"
internal const val HOLD_ESCAPE = "hold_home_escape"
internal const val SHORTCUT = "shortcut"
internal fun Context.options(): SharedPreferences = getSharedPreferences("launcher", Context.MODE_PRIVATE)

internal fun Context.amazonHome(): Intent? {
    val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).setPackage(AMAZON)
    if (home.resolveActivity(packageManager) != null) return home
    return packageManager.getLeanbackLaunchIntentForPackage(AMAZON)
        ?: packageManager.getLaunchIntentForPackage(AMAZON)
        ?: Intent().setComponent(ComponentName(AMAZON, "$AMAZON.ui.HomeActivity_vNext"))
            .takeIf { it.resolveActivity(packageManager) != null }
}

class HomeService : AccessibilityService(), SharedPreferences.OnSharedPreferenceChangeListener {
    companion object {
        internal var onLauncherDrawn: (() -> Unit)? = null
        internal var lastEscape = -1L
            private set
        internal var connected = false
            private set
    }

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var prefs: SharedPreferences
    private var pending = false
    private var cover: View? = null
    private var ownsKey = KeyEvent.KEYCODE_UNKNOWN
    private var lastHomeArrival: Long? = null
    private var firstRedirectShown = false
    private var stayingOnAmazon = false
    private var escapeStartedAt = 0L
    private var amazonHomeClass: String? = null
    private var lastEventTime = 0L

    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            cancel()
            ownsKey = 0
            stayingOnAmazon = false
            resetGesture()
        }
    }

    override fun onServiceConnected() {
        if (!::prefs.isInitialized) {
            prefs = options()
            prefs.registerOnSharedPreferenceChangeListener(this)
            registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF))
        }
        connected = true
        onLauncherDrawn = {
            if (pending) firstRedirectShown = true
            cancel()
        }
        amazonHomeClass = amazonHome()?.resolveActivity(packageManager)?.className
        refreshKeyFilter()
    }

    override fun onSharedPreferenceChanged(prefs: SharedPreferences, key: String?) {
        if (key == HOME_ENABLED) {
            cancel()
            stayingOnAmazon = false
            resetGesture()
        }
        if (key == SHORTCUT) refreshKeyFilter()
        if (key == HOME_COVER && !prefs.getBoolean(HOME_COVER, true)) hideCover()
    }

    private fun refreshKeyFilter() {
        val info = serviceInfo ?: return
        val flag = AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS
        info.flags = if (prefs.getInt(SHORTCUT, 0) == 0) info.flags and flag.inv()
                     else info.flags or flag
        serviceInfo = info
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (!::prefs.isInitialized || event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        if (event.eventTime < lastEventTime) return
        lastEventTime = event.eventTime
        val pkg = event.packageName?.toString() ?: return
        val cls = event.className?.toString() ?: return
        if (!prefs.getBoolean(HOME_ENABLED, false)) return
        val now = SystemClock.uptimeMillis()
        val isHoldPanel = pkg == "com.amazon.tv.quicksettings.ui" ||
            (pkg == "com.amazon.tv.settings.v2" && cls.endsWith(".hud.HudActivity"))
        if (isHoldPanel) {
            cancel()
            resetGesture()
            if (prefs.getBoolean(HOLD_ESCAPE, false) &&
                (LauncherActivity.visible || now - LauncherActivity.lastPausedAt in 0..600)) {
                escapeToAmazon(now)
            }
            return
        }
        val isHome = pkg == AMAZON && (cls == amazonHomeClass || cls == "$AMAZON.ui.HomeActivity_vNext")
        if (!isHome) {
            if (pkg != packageName && cls.endsWith("Activity")) {
                cancel()
                resetGesture()
                if (now - escapeStartedAt > 1200) stayingOnAmazon = false
            }
            return
        }
        if (pending || stayingOnAmazon || !interactive()) return
        val previous = lastHomeArrival
        if (previous != null) {
            val interval = now - previous
            if (interval < 350) return
            if (firstRedirectShown && interval <= 1100 && prefs.getBoolean(DOUBLE_ESCAPE, true)) {
                escapeToAmazon(now)
                return
            }
        }
        lastHomeArrival = now
        firstRedirectShown = false
        pending = true
        if (prefs.getBoolean(HOME_COVER, false)) showCover()
        if (LauncherActivity.visible) {
            // Amazon may publish its window event before our activity is paused.
            handler.postDelayed({
                if (pending && !LauncherActivity.visible) launch()
            }, 150)
        } else {
            launch()
        }
        for (delay in longArrayOf(900, 2600, 5200)) {
            handler.postDelayed({
                if (pending && prefs.getBoolean(HOME_ENABLED, false) && interactive()) launch()
                if (delay == 5200L) cancel()
            }, delay)
        }
    }

    private fun showCover() {
        if (cover != null) return
        val view = TextView(this).apply {
            text = "ThirksLauncher"
            textSize = 22f
            gravity = Gravity.CENTER
            setTextColor(0xffb6c7d5.toInt())
            setBackgroundColor(Color.rgb(10, 17, 27))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.OPAQUE
        )
        if (runCatching { getSystemService(WindowManager::class.java).addView(view, params) }.isSuccess) {
            cover = view
        }
    }

    private fun hideCover() {
        val view = cover ?: return
        cover = null
        runCatching { getSystemService(WindowManager::class.java).removeViewImmediate(view) }
    }

    private fun resetGesture() {
        lastHomeArrival = null
        firstRedirectShown = false
    }

    private fun escapeToAmazon(now: Long) {
        cancel()
        resetGesture()
        stayingOnAmazon = true
        escapeStartedAt = now
        lastEscape = now
        // A second arrival already reaches Amazon. A HOME action also restores it
        // if an earlier redirect has been queued or the quick panel is on top.
        performGlobalAction(GLOBAL_ACTION_HOME)
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (!::prefs.isInitialized) return false
        if (ownsKey != 0 && event.keyCode == ownsKey) {
            if (event.action == KeyEvent.ACTION_UP) ownsKey = 0
            return true
        }
        if (!interactive() || event.action != KeyEvent.ACTION_DOWN || event.repeatCount != 0 ||
            event.keyCode != prefs.getInt(SHORTCUT, 0)) return false
        if (!launch()) return false
        stayingOnAmazon = false
        resetGesture()
        ownsKey = event.keyCode
        return true
    }

    private fun interactive() = getSystemService(PowerManager::class.java).isInteractive

    private fun launch(): Boolean {
        if (!interactive() || LauncherActivity.visible) return false
        return runCatching {
            startActivity(Intent(this, LauncherActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra(REDIRECT_TIME, SystemClock.uptimeMillis()))
        }.isSuccess
    }

    private fun cancel() {
        pending = false
        handler.removeCallbacksAndMessages(null)
        hideCover()
    }

    override fun onInterrupt() { cancel(); resetGesture(); ownsKey = 0 }
    override fun onDestroy() {
        connected = false
        onLauncherDrawn = null
        if (::prefs.isInitialized) {
            prefs.unregisterOnSharedPreferenceChangeListener(this)
            unregisterReceiver(screenOff)
        }
        onInterrupt()
        super.onDestroy()
    }
}
