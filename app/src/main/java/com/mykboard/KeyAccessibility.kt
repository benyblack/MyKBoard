package com.mykboard

import android.graphics.Rect
import android.os.Bundle
import android.view.MotionEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeProvider

/** Tells TalkBack about the keys, which are drawn by one view and so invisible to it otherwise. */
class KeyAccessibility(private val view: KeyboardView) : AccessibilityNodeProvider() {
    private val manager = view.context.getSystemService(AccessibilityManager::class.java)
    private var hovered = NONE
    private var focused = NONE

    override fun createAccessibilityNodeInfo(id: Int): AccessibilityNodeInfo? {
        if (id == HOST_VIEW_ID) {
            val info = AccessibilityNodeInfo(view)
            view.onInitializeAccessibilityNodeInfo(info)
            for (e in view.elements()) info.addChild(view, e.id)
            return info
        }
        val e = view.elements().firstOrNull { it.id == id } ?: return null
        val bounds = Rect().also(e.rect::roundOut)
        return AccessibilityNodeInfo(view, id).apply {
            packageName = view.context.packageName
            className = "android.widget.Button"
            setParent(view)
            contentDescription = e.label
            isTextEntryKey = e.isKey
            isEnabled = true
            isClickable = true
            isFocusable = true
            isImportantForAccessibility = true
            isVisibleToUser = view.isShown
            isAccessibilityFocused = focused == id
            @Suppress("DEPRECATION") setBoundsInParent(bounds)
            val at = IntArray(2).also(view::getLocationOnScreen)
            setBoundsInScreen(Rect(bounds).apply { offset(at[0], at[1]) })
            addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK)
            if (e.longClick != null) addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_LONG_CLICK)
            addAction(
                if (focused == id) AccessibilityNodeInfo.AccessibilityAction.ACTION_CLEAR_ACCESSIBILITY_FOCUS
                else AccessibilityNodeInfo.AccessibilityAction.ACTION_ACCESSIBILITY_FOCUS
            )
        }
    }

    override fun performAction(id: Int, action: Int, arguments: Bundle?): Boolean {
        if (id == HOST_VIEW_ID) return view.performAccessibilityAction(action, arguments)
        val e = view.elements().firstOrNull { it.id == id } ?: return false
        when (action) {
            AccessibilityNodeInfo.ACTION_CLICK -> {
                e.click()
                send(id, AccessibilityEvent.TYPE_VIEW_CLICKED)
            }
            AccessibilityNodeInfo.ACTION_LONG_CLICK -> (e.longClick ?: return false)()
            AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS -> {
                focused = id
                view.invalidate()
                send(id, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED)
            }
            AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS -> {
                if (focused == id) focused = NONE
                send(id, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED)
            }
            else -> return false
        }
        return true
    }

    /** With TalkBack on, a finger moving over the keys arrives as hovering. */
    fun onHover(event: MotionEvent): Boolean {
        if (!manager.isTouchExplorationEnabled) return false
        val target = if (event.actionMasked == MotionEvent.ACTION_HOVER_EXIT) NONE
        else view.elements().firstOrNull { it.rect.contains(event.x, event.y) }?.id ?: NONE
        if (target != hovered) {
            if (hovered != NONE) send(hovered, AccessibilityEvent.TYPE_VIEW_HOVER_EXIT)
            if (target != NONE) send(target, AccessibilityEvent.TYPE_VIEW_HOVER_ENTER)
            hovered = target
        }
        return true
    }

    fun contentChanged() {
        if (!manager.isEnabled || !view.isAttachedToWindow) return
        val event = AccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
        event.contentChangeTypes = AccessibilityEvent.CONTENT_CHANGE_TYPE_SUBTREE
        event.packageName = view.context.packageName
        event.setSource(view)
        view.parent?.requestSendAccessibilityEvent(view, event)
    }

    private fun send(id: Int, type: Int) {
        if (!manager.isEnabled) return
        val event = AccessibilityEvent(type)
        event.packageName = view.context.packageName
        event.className = "android.widget.Button"
        event.contentDescription = view.elements().firstOrNull { it.id == id }?.label
        event.setSource(view, id)
        view.parent?.requestSendAccessibilityEvent(view, event)
    }

    private companion object {
        const val NONE = Int.MIN_VALUE
    }
}
