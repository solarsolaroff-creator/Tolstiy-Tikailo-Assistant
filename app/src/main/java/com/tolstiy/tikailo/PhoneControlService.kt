package com.tolstiy.tikailo

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class PhoneControlService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // No-op; we query on demand.
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    companion object {
        @Volatile
        var instance: PhoneControlService? = null

        fun isEnabled(): Boolean = instance != null

        fun getScreenText(maxChars: Int = 4000): String {
            val svc = instance ?: return "(служба управления телефоном не включена)"
            val root = svc.rootInActiveWindow ?: return "(нет активного окна)"
            val sb = StringBuilder()
            val seen = HashSet<Int>()
            fun walk(node: AccessibilityNodeInfo?, depth: Int) {
                if (node == null) return
                val id = System.identityHashCode(node)
                if (!seen.add(id)) return
                val text = node.text?.toString()?.trim().orEmpty()
                val desc = node.contentDescription?.toString()?.trim().orEmpty()
                val cls = node.className?.toString()?.substringAfterLast('.') ?: ""
                val label = when {
                    text.isNotBlank() -> text
                    desc.isNotBlank() -> desc
                    else -> ""
                }
                if (label.isNotBlank()) {
                    val r = Rect()
                    node.getBoundsInScreen(r)
                    val clickable = if (node.isClickable) " [clickable]" else ""
                    val editable = if (node.isEditable) " [editable]" else ""
                    sb.append("  ".repeat(depth.coerceAtMost(8)))
                    sb.append("- ")
                    sb.append(cls)
                    if (clickable.isNotEmpty()) sb.append(clickable)
                    if (editable.isNotEmpty()) sb.append(editable)
                    sb.append(": ")
                    sb.append(label.replace("\n", " ").take(200))
                    sb.append(" @(${r.centerX()},${r.centerY()})")
                    sb.append("\n")
                }
                for (i in 0 until node.childCount) {
                    if (sb.length >= maxChars) break
                    walk(node.getChild(i), depth + 1)
                }
            }
            try {
                walk(root, 0)
            } finally {
                try { root.recycle() } catch (_: Throwable) {}
            }
            val out = sb.toString().trim()
            return if (out.isBlank()) "(экран пуст или недоступен)" else out.take(maxChars)
        }

        fun tapText(target: String): String {
            val svc = instance ?: return "Нет доступа: включи «Специальные возможности» для Толстого Тикайло"
            val root = svc.rootInActiveWindow ?: return "Нет активного окна"
            val needle = target.trim().lowercase()
            var best: AccessibilityNodeInfo? = null
            var bestClickable: AccessibilityNodeInfo? = null

            fun walk(node: AccessibilityNodeInfo?) {
                if (node == null) return
                val text = node.text?.toString()?.trim()?.lowercase().orEmpty()
                val desc = node.contentDescription?.toString()?.trim()?.lowercase().orEmpty()
                val match = text == needle || desc == needle || text.contains(needle) || desc.contains(needle)
                if (match) {
                    if (best == null) best = node
                    if (node.isClickable) {
                        bestClickable = node
                        return
                    }
                }
                for (i in 0 until node.childCount) {
                    if (bestClickable != null) return
                    walk(node.getChild(i))
                }
            }

            walk(root)
            val targetNode = bestClickable ?: best
            if (targetNode != null) {
                val clicked = performClickNode(targetNode)
                try { root.recycle() } catch (_: Throwable) {}
                return if (clicked) "Нажал на \"$target\"" else "Не удалось нажать на \"$target\""
            }
            try { root.recycle() } catch (_: Throwable) {}
            return "Не нашёл \"$target\" на экране"
        }

        private fun performClickNode(node: AccessibilityNodeInfo): Boolean {
            var cur: AccessibilityNodeInfo? = node
            while (cur != null) {
                if (cur.isClickable) {
                    val ok = cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    if (ok) return true
                }
                cur = cur.parent
            }
            // Fallback: tap center bounds
            val r = Rect()
            node.getBoundsInScreen(r)
            if (r.width() > 0 && r.height() > 0) {
                return tapPoint(r.centerX().toFloat(), r.centerY().toFloat())
            }
            return false
        }

        fun tapPoint(x: Float, y: Float): Boolean {
            val svc = instance ?: return false
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false
            val path = Path().apply { moveTo(x, y) }
            val gesture = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, 100))
                .build()
            return svc.dispatchGesture(gesture, null, null)
        }

        fun scrollDown(): String {
            val svc = instance ?: return "Нет доступа к управлению телефоном"
            val root = svc.rootInActiveWindow ?: return "Нет активного окна"
            val ok = findScrollableAndAct(root, AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
            try { root.recycle() } catch (_: Throwable) {}
            return if (ok) "Прокрутил вниз" else "Не нашёл что прокрутить"
        }

        fun scrollUp(): String {
            val svc = instance ?: return "Нет доступа к управлению телефоном"
            val root = svc.rootInActiveWindow ?: return "Нет активного окна"
            val ok = findScrollableAndAct(root, AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
            try { root.recycle() } catch (_: Throwable) {}
            return if (ok) "Прокрутил вверх" else "Не нашёл что прокрутить"
        }

        private fun findScrollableAndAct(node: AccessibilityNodeInfo?, action: Int): Boolean {
            if (node == null) return false
            if (node.isScrollable) {
                if (node.performAction(action)) return true
            }
            for (i in 0 until node.childCount) {
                if (findScrollableAndAct(node.getChild(i), action)) return true
            }
            return false
        }

        fun inputText(text: String): String {
            val svc = instance ?: return "Нет доступа к управлению телефоном"
            val root = svc.rootInActiveWindow ?: return "Нет активного окна"
            val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            if (focused != null) {
                val args = Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
                }
                val ok = focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                try { focused.recycle() } catch (_: Throwable) {}
                try { root.recycle() } catch (_: Throwable) {}
                return if (ok) "Ввёл текст" else "Не удалось ввести текст"
            }
            try { root.recycle() } catch (_: Throwable) {}
            return "Не нашёл поле ввода"
        }

        fun back(): String {
            val svc = instance ?: return "Нет доступа к управлению телефоном"
            return if (svc.performGlobalAction(GLOBAL_ACTION_BACK)) "Назад" else "Не удалось"
        }

        fun home(): String {
            val svc = instance ?: return "Нет доступа к управлению телефоном"
            return if (svc.performGlobalAction(GLOBAL_ACTION_HOME)) "Домой" else "Не удалось"
        }

        fun recents(): String {
            val svc = instance ?: return "Нет доступа к управлению телефоном"
            return if (svc.performGlobalAction(GLOBAL_ACTION_RECENTS)) "Открыл недавние" else "Не удалось"
        }

        fun notifications(): String {
            val svc = instance ?: return "Нет доступа к управлению телефоном"
            return if (svc.performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)) "Открыл шторку" else "Не удалось"
        }
    }
}
