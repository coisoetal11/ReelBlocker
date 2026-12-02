package com.example.reelsblocker

import android.accessibilityservice.AccessibilityService
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.io.File

/**
 * 1) Cobre o botão "Reels" da barra inferior do Instagram com uma camada
 *    opaca que absorve os toques (o botão "desaparece").
 * 2) Se o separador Reels ficar mesmo selecionado, volta ao Início.
 * 3) (experimental) Se abrir o visualizador de reels sem ter vindo de uma
 *    mensagem, sai dele.
 * 4) Guarda um registo dos ids de ecrã do Instagram (só ids, sem textos)
 *    para ajudar a afinar a deteção.
 */
class ReelsBlockerService : AccessibilityService() {

    private val pkg = "com.instagram.android"
    private val handler = Handler(Looper.getMainLooper())
    private var pending = false
    private var overlay: View? = null
    private var overlayRect = Rect()
    private var dmSeenAt = 0L
    private var reelsSeenAt = 0L
    private var reelsAllowed = false
    private var lastAction = 0L
    private var lastKey = ""

    private class Scan {
        val ids = HashSet<String>()
        val selected = HashSet<String>()
        var reelsTab: Rect? = null
        var feedTab: AccessibilityNodeInfo? = null
    }

    private val scanRunnable = Runnable {
        pending = false
        try { scan() } catch (_: Exception) {}
    }

    override fun onAccessibilityEvent(e: AccessibilityEvent) {
        val p = e.packageName?.toString() ?: return
        if (p == pkg) {
            if (!pending) {
                pending = true
                handler.postDelayed(scanRunnable, 250)
            }
        } else if (p != packageName && e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            removeOverlay()
        }
    }

    private fun scan() {
        val root = rootInActiveWindow ?: return
        if (root.packageName?.toString() != pkg) { removeOverlay(); return }
        val s = Scan()
        walk(root, s, intArrayOf(1500))
        val now = SystemClock.uptimeMillis()
        record(s, now)

        // 1) cobrir o botão Reels
        val r = s.reelsTab
        val dm = resources.displayMetrics
        val sane = r != null && !r.isEmpty &&
            r.height() < dm.heightPixels / 4 && r.width() < dm.widthPixels / 2
        if (sane) showOverlay(r!!) else removeOverlay()

        // contexto de mensagens (DM)
        if (s.ids.any { it.contains("thread_composer") || it.startsWith("direct_") || it.contains("row_thread") }) {
            dmSeenAt = now
        }

        val prefs = getSharedPreferences("p", MODE_PRIVATE)
        val tabSelected = "clips_tab" in s.selected
        val viewer = prefs.getBoolean("exp", false) && s.ids.any { it.contains("clips_viewer") }
        if (tabSelected || viewer) {
            if (now - reelsSeenAt > 1500) reelsAllowed = now - dmSeenAt < 4000
            reelsSeenAt = now
            if (!reelsAllowed && now - lastAction > 1000) {
                lastAction = now
                goHome(s, viewer && !tabSelected)
            }
        }
    }

    private fun walk(n: AccessibilityNodeInfo, s: Scan, budget: IntArray) {
        if (budget[0]-- <= 0) return
        val id = n.viewIdResourceName?.removePrefix("$pkg:id/")
        if (id != null) {
            s.ids.add(id)
            if (n.isSelected && n.isVisibleToUser) s.selected.add(id)
            if (id == "clips_tab" && n.isVisibleToUser) {
                val r = Rect()
                n.getBoundsInScreen(r)
                s.reelsTab = r
            }
            if (id == "feed_tab") s.feedTab = n
        }
        for (i in 0 until n.childCount) {
            n.getChild(i)?.let { walk(it, s, budget) }
        }
    }

    private fun goHome(s: Scan, allowBack: Boolean) {
        var n: AccessibilityNodeInfo? = s.feedTab
        while (n != null) {
            if (n.isClickable && n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return
            n = n.parent
        }
        if (allowBack) performGlobalAction(GLOBAL_ACTION_BACK)
    }

    private fun barColor(): Int {
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val dark = getSharedPreferences("p", MODE_PRIVATE).getBoolean("dark", night)
        return if (dark) Color.BLACK else Color.WHITE
    }

    private fun showOverlay(r: Rect) {
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val lp = WindowManager.LayoutParams(
            r.width(), r.height(),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.OPAQUE
        )
        lp.gravity = Gravity.TOP or Gravity.START
        lp.x = r.left
        lp.y = r.top
        val v = overlay
        if (v == null) {
            val nv = View(this)
            nv.setBackgroundColor(barColor())
            nv.setOnTouchListener { _, _ -> true }
            wm.addView(nv, lp)
            overlay = nv
        } else {
            v.setBackgroundColor(barColor())
            if (r != overlayRect) wm.updateViewLayout(v, lp)
        }
        overlayRect = Rect(r)
    }

    private fun removeOverlay() {
        val v = overlay ?: return
        try {
            (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(v)
        } catch (_: Exception) {}
        overlay = null
    }

    private fun record(s: Scan, now: Long) {
        val sorted = s.ids.sorted()
        val key = sorted.joinToString(",")
        if (key == lastKey) return
        lastKey = key
        val line = "[" + (now / 1000) + "s] " +
            sorted.joinToString(" ") { if (it in s.selected) "$it*" else it }
        try {
            val f = File(filesDir, "log.txt")
            val old = if (f.exists()) f.readText().split("\n\n") else emptyList()
            f.writeText((old + line).takeLast(25).joinToString("\n\n"))
        } catch (_: Exception) {}
    }

    override fun onInterrupt() { removeOverlay() }

    override fun onDestroy() {
        removeOverlay()
        super.onDestroy()
    }
}
