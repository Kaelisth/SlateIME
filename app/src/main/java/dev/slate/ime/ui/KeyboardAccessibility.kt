package dev.slate.ime.ui

import android.content.Context
import android.graphics.Rect
import android.os.Bundle
import android.view.MotionEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeProvider

/** Exposes the hit map as virtual buttons while the keyboard draws on a single canvas. */
@Suppress("DEPRECATION")
internal class KeyboardAccessibility(
    private val host: KeyboardView,
    private val layout: () -> KeyboardLayout,
    private val clickKey: (Int) -> Unit,
    private val longKey: (Int) -> Boolean,
    private val moveCursor: (Int) -> Unit,
    private val enterLabel: () -> String,
    private val chinese: () -> Boolean
) : AccessibilityNodeProvider() {
    var focusedKey = -1
        private set
    private var hovered = -1
    private val service = host.context.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager

    private fun description(key: KeyGeometry) = when (key.token) {
        KeyboardLayout.NUMBERS -> "数字键盘"
        KeyboardLayout.SYMBOLS -> "符号键盘"
        KeyboardLayout.LANGUAGE -> if (chinese()) "中文，切换到英文" else "英文，切换到中文"
        KeyboardLayout.SHIFT -> if (key.label == "Caps") "大写锁定" else "切换大小写"
        KeyboardLayout.PAGE -> "下一页，当前 ${key.label.substringBefore(' ')}"
        KeyboardLayout.SPACE -> "空格"
        KeyboardLayout.ENTER -> enterLabel()
        else -> key.label
    }

    override fun createAccessibilityNodeInfo(virtualViewId: Int): AccessibilityNodeInfo? {
        val keys = layout().keys
        if (virtualViewId == HOST_VIEW_ID) {
            val info = AccessibilityNodeInfo.obtain(host)
            host.onInitializeAccessibilityNodeInfo(info)
            if (host.isEnabled) for (i in keys.indices) info.addChild(host, i)
            return info
        }
        val key = keys.getOrNull(virtualViewId) ?: return null
        if (!host.isEnabled) return null
        return AccessibilityNodeInfo.obtain().apply {
            setSource(host, virtualViewId)
            setParent(host)
            packageName = host.context.packageName
            className = "android.widget.Button"
            contentDescription = description(key)
            isEnabled = true
            isVisibleToUser = host.isShown
            isFocusable = true
            isClickable = true
            isSelected = key.selected
            val alternate = key.secondary.isNotEmpty() || key.token == KeyboardLayout.SHIFT
            isLongClickable = alternate
            if (alternate) addAction(AccessibilityNodeInfo.AccessibilityAction(
                AccessibilityNodeInfo.ACTION_LONG_CLICK, if (key.secondary.isEmpty()) "大写锁定" else key.secondary
            ))
            if (key.token == KeyboardLayout.SPACE) {
                addAction(AccessibilityNodeInfo.AccessibilityAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD, "光标左移"))
                addAction(AccessibilityNodeInfo.AccessibilityAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD, "光标右移"))
            }
            isAccessibilityFocused = virtualViewId == focusedKey
            addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK)
            addAction(if (isAccessibilityFocused) AccessibilityNodeInfo.AccessibilityAction.ACTION_CLEAR_ACCESSIBILITY_FOCUS
                      else AccessibilityNodeInfo.AccessibilityAction.ACTION_ACCESSIBILITY_FOCUS)
            val bounds = key.bounds
            val rect = Rect(bounds.left.toInt(), bounds.top.toInt(), bounds.right.toInt(), bounds.bottom.toInt())
            setBoundsInParent(rect)
            val origin = IntArray(2)
            host.getLocationOnScreen(origin)
            rect.offset(origin[0], origin[1])
            setBoundsInScreen(rect)
        }
    }

    override fun findFocus(focus: Int): AccessibilityNodeInfo? =
        if (focus == AccessibilityNodeInfo.FOCUS_ACCESSIBILITY && focusedKey >= 0) createAccessibilityNodeInfo(focusedKey) else null

    override fun performAction(virtualViewId: Int, action: Int, arguments: Bundle?): Boolean {
        if (virtualViewId == HOST_VIEW_ID) return host.performAccessibilityAction(action, arguments)
        if (!host.isEnabled || virtualViewId !in layout().keys.indices) return false
        when (action) {
            AccessibilityNodeInfo.ACTION_CLICK -> {
                send(virtualViewId, AccessibilityEvent.TYPE_VIEW_CLICKED)
                clickKey(virtualViewId)
            }
            AccessibilityNodeInfo.ACTION_LONG_CLICK -> return longKey(virtualViewId)
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD, AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> {
                if (layout().keys[virtualViewId].token != KeyboardLayout.SPACE) return false
                moveCursor(if (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) 1 else -1)
            }
            AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS -> {
                if (focusedKey == virtualViewId) return false
                if (focusedKey >= 0) send(focusedKey, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED)
                focusedKey = virtualViewId
                send(virtualViewId, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED)
                host.invalidate()
            }
            AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS -> {
                if (focusedKey != virtualViewId) return false
                focusedKey = -1
                send(virtualViewId, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED)
                host.invalidate()
            }
            else -> return false
        }
        return true
    }

    fun hover(event: MotionEvent): Boolean {
        if (!host.isEnabled || !service.isEnabled || !service.isTouchExplorationEnabled) return false
        val index = when (event.actionMasked) {
            MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE -> layout().hit(event.x, event.y)
            MotionEvent.ACTION_HOVER_EXIT -> -1
            else -> return false
        }
        if (index != hovered) {
            if (index >= 0) send(index, AccessibilityEvent.TYPE_VIEW_HOVER_ENTER)
            if (hovered >= 0) send(hovered, AccessibilityEvent.TYPE_VIEW_HOVER_EXIT)
            hovered = index
        }
        return true
    }

    fun reset() {
        focusedKey = -1
        hovered = -1
        if (service.isEnabled && host.isAttachedToWindow) {
            // A layout change can reuse a virtual ID for an entirely different key.
            val event = AccessibilityEvent.obtain(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
            event.setSource(host)
            event.contentChangeTypes = AccessibilityEvent.CONTENT_CHANGE_TYPE_SUBTREE
            host.sendAccessibilityEventUnchecked(event)
        }
    }

    private fun send(index: Int, kind: Int) {
        if (!service.isEnabled) return
        val key = layout().keys.getOrNull(index) ?: return
        val event = AccessibilityEvent.obtain(kind).apply {
            setSource(host, index)
            packageName = host.context.packageName
            className = "android.widget.Button"
            contentDescription = description(key)
        }
        host.parent?.requestSendAccessibilityEvent(host, event)
    }
}
