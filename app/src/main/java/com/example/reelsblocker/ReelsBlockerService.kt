package com.example.reelsblocker

import android.accessibilityservice.AccessibilityService
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.io.File

/**
 * - Tapa o botao "Reels" da barra inferior com a cor da barra.
 * - Se o separador Reels ficar visivel e selecionado, volta ao Inicio.
 * - (opcional) Num reel aberto fora do separador Reels (ex.: vindo de uma
 *   mensagem) memoriza esse reel; se o visualizador passar para outro,
 *   volta atras com uma acao de scroll. Nao tapa o ecra.
 * - Guarda um registo dos ids de ecra do Instagram (sem textos).
 */
class ReelsBlockerService : AccessibilityService() {

    private val pkg = "com.instagram.android"
    private val handler = Handler(Looper.getMainLooper())
    private var pending = false
    private val overlays = HashMap<String, View>()
    private val overlayRects = HashMap<String, Rect>()
    private var anchor: String? = null
    private var viewerSeenAt = 0L
    private var fails = 0
    private var sampled: Int? = null
    private var lastSample = 0L
    private var onDirectTab = false
    private var lastAction = 0L
    private var lastKey = ""

    private class Scan {
        val ids = HashSet<String>()
        val selected = HashSet<String>()
        var reelsTab: Rect? = null
        var searchTab: Rect? = null
        var feedTab: AccessibilityNodeInfo? = null
        var viewer: Rect? = null
        var viewerNode: AccessibilityNodeInfo? = null
        var author = ""
        var caption = ""
        fun identity(): String = if (author.isEmpty()) "" else author + "|" + caption
    }

    private val scanRunnable = Runnable {
        pending = false
        try { scan() } catch (_: Exception) {}
    }

    override fun onAccessibilityEvent(e: AccessibilityEvent) {
        val p = e.packageName?.toString() ?: return
        if (p == pkg) {
            val urgent = e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
                e.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED
            // ao tocar numa conversa (estando no separador de mensagens), tirar as tampas já
            if (e.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED && onDirectTab) removeAllOverlays()
            if (urgent) {
                handler.removeCallbacks(scanRunnable)
                pending = true
                handler.postDelayed(scanRunnable, 40)
            } else if (!pending) {
                pending = true
                handler.postDelayed(scanRunnable, 150)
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
        onDirectTab = "direct_tab" in s.selected

        // 1) tapar o botão Reels
        val r = s.reelsTab
        val sane = r != null && !r.isEmpty &&
            r.height() < dm.heightPixels / 4 && r.width() < dm.widthPixels / 2
        if (sane && Build.VERSION.SDK_INT >= 30 && now - lastSample > 60000) {
            lastSample = now
            sampleColor(6, r!!.centerY())
        }
        if (sane) showOverlay("tab", r!!, barColor(), false) else removeOverlay("tab")

        // 1b) tapar tambem o botao Explorar (lupa)
        val sr = s.searchTab
        val saneS = sr != null && !sr.isEmpty &&
            sr.height() < dm.heightPixels / 4 && sr.width() < dm.widthPixels / 2
        if (saneS) showOverlay("search", sr!!, barColor(), false) else removeOverlay("search")

        // 2) separador Reels selecionado -> Início
        if (("clips_tab" in s.selected || "search_tab" in s.selected) && now - lastAction > 1000) {
            lastAction = now
            goHome(s)
        }

        // 3) reel aberto fora do separador Reels: nao deixar passar para o seguinte
        val v = s.viewer
        val inViewer = v != null && "clips_tab" !in s.selected &&
            v.left <= 8 && v.right >= dm.widthPixels - 8 && v.height() > dm.heightPixels / 2
        if (prefs.getBoolean("lock", false) && inViewer) {
            if (now - viewerSeenAt > 1500) { anchor = null; fails = 0 }
            viewerSeenAt = now
            val id = s.identity()
            val node = s.viewerNode
            if (id.isNotEmpty()) {
                val a0 = anchor
                if (a0 == null) {
                    anchor = id
                } else if (id == a0) {
                    fails = 0
                } else if (now - lastAction > 700) {
                    lastAction = now
                    if (fails < 3 && node != null && scrollBack(node)) fails++ else anchor = id
                }
            }
        }
    }

    private fun scrollBack(pager: AccessibilityNodeInfo): Boolean {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(pager)
        var count = 0
        while (queue.isNotEmpty() && count++ < 300) {
            val c = queue.removeFirst()
            if (c.actionList.any { it.id == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD } &&
                c.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
            ) return true
            for (i in 0 until c.childCount) c.getChild(i)?.let { queue.add(it) }
        }
        return false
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
                    "search_tab" -> s.searchTab = bounds(n)
                    "clips_viewer_view_pager" -> { s.viewer = bounds(n); s.viewerNode = n }
                    "clips_author_username" -> s.author = n.text?.toString() ?: ""
                    "clips_caption_component" ->
                        s.caption = (n.text ?: n.contentDescription)?.toString()?.take(20) ?: ""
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
        sampled?.let { return it }
        val prefs = getSharedPreferences("p", MODE_PRIVATE)
        if (prefs.contains("px")) return prefs.getInt("px", Color.BLACK)
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        return if (prefs.getBoolean("dark", night)) Color.BLACK else Color.WHITE
    }

    /** Lê a cor real da barra do Instagram a partir de uma captura de ecrã (Android 11+). */
    private fun sampleColor(x: Int, y: Int) {
        if (Build.VERSION.SDK_INT < 30) return
        try {
            takeScreenshot(
                Display.DEFAULT_DISPLAY, mainExecutor,
                object : AccessibilityService.TakeScreenshotCallback {
                    override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                        try {
                            val hb = result.hardwareBuffer
                            val hw = Bitmap.wrapHardwareBuffer(hb, result.colorSpace)
                            if (hw != null) {
                                val sw = hw.copy(Bitmap.Config.ARGB_8888, false)
                                if (sw != null && x < sw.width && y < sw.height) {
                                    val c = sw.getPixel(x, y) or (0xFF shl 24)
                                    sampled = c
                                    getSharedPreferences("p", MODE_PRIVATE).edit().putInt("px", c).apply()
                                    for (v in overlays.values) v.setBackgroundColor(c)
                                }
                                sw?.recycle()
                                hw.recycle()
                            }
                            hb.close()
                        } catch (_: Exception) {}
                    }

                    override fun onFailure(errorCode: Int) {}
                }
            )
        } catch (_: Exception) {}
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
        val key = sorted.joinToString(",") + s.viewer
        if (key == lastKey) return
        lastKey = key
        val line = "[" + (now / 1000) + "s] viewer=" + s.viewer + " | " +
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
