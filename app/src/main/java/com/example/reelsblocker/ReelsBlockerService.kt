package com.example.reelsblocker

import android.accessibilityservice.AccessibilityService
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Se o separador "Reels" da barra inferior do Instagram ficar selecionado,
 * volta automaticamente ao separador Início.
 * Reels abertos a partir de mensagens (DM) abrem num visualizador sem barra
 * inferior, por isso não são afetados.
 */
class ReelsBlockerService : AccessibilityService() {

    private val pkg = "com.instagram.android"
    private var lastAction = 0L

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (event.packageName?.toString() != pkg) return
        val now = SystemClock.uptimeMillis()
        if (now - lastAction < 700) return
        val root = rootInActiveWindow ?: return

        val reelsTab = findReelsTab(root)
        if (reelsTab != null && reelsTab.isSelected) {
            lastAction = now
            goHome(root)
        }
    }

    private fun findReelsTab(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        // 1) pelo id (mais fiável)
        root.findAccessibilityNodeInfosByViewId("$pkg:id/clips_tab")
            .firstOrNull()?.let { return it }
        // 2) fallback: nó da barra inferior com descrição "Reels"
        return findByDesc(root, listOf("reels"))
    }

    private fun goHome(root: AccessibilityNodeInfo) {
        val home = root.findAccessibilityNodeInfosByViewId("$pkg:id/feed_tab").firstOrNull()
            ?: findByDesc(root, listOf("início", "inicio", "página inicial", "pagina inicial", "home"))
        var n: AccessibilityNodeInfo? = home
        while (n != null) {
            if (n.isClickable && n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return
            n = n.parent
        }
        performGlobalAction(GLOBAL_ACTION_BACK)
    }

    private fun findByDesc(node: AccessibilityNodeInfo, names: List<String>): AccessibilityNodeInfo? {
        val d = node.contentDescription?.toString()?.lowercase()
        if (d != null && names.any { d == it || d.startsWith("$it,") || d.startsWith("$it ") } &&
            (node.isSelected || names.first() != "reels")
        ) return node
        for (i in 0 until node.childCount) {
            val c = node.getChild(i) ?: continue
            findByDesc(c, names)?.let { return it }
        }
        return null
    }

    override fun onInterrupt() {}
}
