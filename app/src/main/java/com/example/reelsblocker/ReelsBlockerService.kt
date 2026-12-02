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
 * 1) Tapa o botão "Reels" da barra inferior com a cor da barra.
 * 2) Se o separador Reels ficar visível e selecionado, volta ao Início.
 * 3) (opcional) Quando um reel está aberto fora do separador Reels (ex.: vindo
 *    de uma mensagem), põe uma camada transparente por cima do vídeo que
 *    absorve os toques, para não dar para deslizar para o reel seguinte.
 * 4) Guarda um registo dos ids de ecrã do Instagram (sem textos).
 */
class ReelsBlockerService : AccessibilityService() {

    private val pkg = "com.instagram.android"
    private val handler = Handler(Looper.getMainLooper())
    private var pending = false
    private val overlays = HashMap<String, View>()
    private val overlayRects = HashMap<String, Rect>()
    private var lastAction = 0L
    private var lastKey = ""

    private class Scan {
        val ids = HashSet<String>()
        val selected = HashSet<String>()
        var reelsTab: Rect? = null
        var feedTab: AccessibilityNodeInfo? = null
        var viewer: Rect? = null
        var viewerBar: Rect? = null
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
            removeAllOverlays()
        }
    }

    private fun scan() {
        val root = rootInActiveWindow ?: return
        if (root.packageName?.toString() != pkg) { removeAllOverlays(); return }
        val s = Scan()
        walk(root, s, intArrayOf(1500))
        val now = SystemClock.uptimeMillis()
        record(s, now)
        val dm = resources.displayMetrics
        val prefs = getSharedPreferences("p", MODE_PRIVATE)

        // 1) tapar o botão Reels
        val r = s.reelsTab
        val sane = r != null && !r.isEmpty &&
            r.height() < dm.heightPixels / 4 && r.width() < dm.widthPixels / 2
        if (sane) showOverlay("tab", r!!, barColor(), false) else removeOverlay("tab")

        // 2) separador Reels selecionado -> Início
        if ("clips_tab" in s.selected && now - lastAction > 1000) {
            lastAction = now
            goHome(s)
        }

        // 3) reel aberto fora do separador Reels -> bloquear deslizar
        val v = s.viewer
        if (prefs.getBoolean("lock", false) && v != null && "clips_tab" !in s.selected &&
            v.left <= 8 && v.right >= dm.widthPixels - 8 && v.height() > dm.heightPixels / 2
        ) {
            val top = maxOf(v.top, s.viewerBar?.bottom ?: (v.top + dm.heightPixels / 10))
            showOverlay("lock", Rect(v.left, top, v.right, v.bottom), Color.TRANSPARENT, true)
        } else {
            removeOverlay("lock")
        }
    }

    private fun walk(n: AccessibilityNodeInfo, s: Scan, budget: IntArray) {
        if (budget[0]-- <= 0) return
        val id = n.viewIdResourceName?.removePrefix("$pkg:id/")
        if (id != null) {
            s.ids.add(id)
            val visible = n.isVisibleToUser
            if (n.isSelected && visible) s.selected.add(id)
            if (visible) {
                when (id) {
                    "clips_tab" -> s.reelsTab = bounds(n)
                    "clips_viewer_view_pager" -> s.viewer = bounds(n)
                    "clips_viewer_action_bar" -> s.viewerBar = bounds(n)
                }
            }
            if (id == "feed_tab") s.feedTab = n
        }
        for (i in 0 until n.childCount) {
            n.getChild(i)?.let { walk(it, s, budget) }
        }
    }

    private fun bounds(n: AccessibilityNodeInfo): Rect {
        val r = Rect()
        n.getBoundsInScreen(r)
        return r
    }

    private fun goHome(s: Scan) {
        var n: AccessibilityNodeInfo? = s.feedTab
        while (n != null) {
            if (n.isClickable && n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return
            n = n.parent
        }
    }

    private fun barColor(): Int {
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val dark = getSharedPreferences("p", MODE_PRIVATE).getBoolean("dark", night)
        return if (dark) Color.BLACK else Color.WHITE
    }

    private fun showOverlay(key: String, r: Rect, color: Int, translucent: Boolean) {
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val lp = WindowManager.LayoutParams(
            r.width(), r.height(),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            if (translucent) PixelFormat.TRANSLUCENT else PixelFormat.OPAQUE
        )
        lp.gravity = Gravity.TOP or Gravity.START
        lp.x = r.left
        lp.y = r.top
        val v = overlays[key]
        if (v == null) {
            val nv = View(this)
            nv.setBackgroundColor(color)
            nv.setOnTouchListener { _, _ -> true }
            wm.addView(nv, lp)
            overlays[key] = nv
        } else {
            v.setBackgroundColor(color)
            if (r != overlayRects[key]) wm.updateViewLayout(v, lp)
        }
        overlayRects[key] = Rect(r)
    }

    private fun removeOverlay(key: String) {
        val v = overlays.remove(key) ?: return
        overlayRects.remove(key)
        try {
            (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(v)
        } catch (_: Exception) {}
    }

    private fun removeAllOverlays() {
        for (k in overlays.keys.toList()) removeOverlay(k)
    }

    private fun record(s: Scan, now: Long) {
        val sorted = s.ids.sorted()
        val key = sorted.joinToString(",") + s.viewer + s.viewerBar
        if (key == lastKey) return
        lastKey = key
        val line = "[" + (now / 1000) + "s] viewer=" + s.viewer + " bar=" + s.viewerBar + " | " +
            sorted.joinToString(" ") { if (it in s.selected) "$it*" else it }
        try {
            val f = File(filesDir, "log.txt")
            val old = if (f.exists()) f.readText().split("\n\n") else emptyList()
            f.writeText((old + line).takeLast(25).joinToString("\n\n"))
        } catch (_: Exception) {}
    }

    override fun onInterrupt() { removeAllOverlays() }

    override fun onDestroy() {
        removeAllOverlays()
        super.onDestroy()
    }
}
