package com.quicktext.accessibility

import android.accessibilityservice.AccessibilityService
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.quicktext.overlay.OverlayController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

class QuickTextAccessibilityService : AccessibilityService() {
    private data class Target(val pkg: String, val window: Int, val id: String?, val path: List<Int>, val cls: String)
    private var target: Target? = null
    private var sessionPackage: String? = null
    private data class CursorWarning(val target: Target, val textHash: Int, val start: Int, val end: Int)
    private var cursorWarning: CursorWarning? = null
    @Volatile var lastFailure: String = ""; private set
    private fun fail(reason: String): Boolean { lastFailure = reason; return false }
    private fun appWindows() = windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
        .sortedByDescending { if (it.isFocused) 2 else if (it.isActive) 1 else 0 }
    private fun freshFocus(): AccessibilityNodeInfo? {
        if (Build.VERSION.SDK_INT >= 33) clearCache()
        val foreground = appWindows().firstOrNull { it.isFocused || it.isActive } ?: return null
        val root = foreground.root ?: return null
        root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.isFocused && it.isEditable }?.let { return it }
        // Chrome 的网页是虚拟节点树，findFocus 可能只返回 WebView 容器。
        // 遍历嵌入子树，但绝不把“无障碍朗读焦点”当作文本输入焦点。
        val queue = java.util.ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var found: AccessibilityNodeInfo? = null
        var visited = 0
        while (queue.isNotEmpty() && visited++ < 2000) {
            val node = queue.removeFirst()
            if (node.isFocused && node.isEditable) {
                if (found != null) return null
                found = node
            }
            for (index in 0 until node.childCount) node.getChild(index)?.let { queue.add(it) }
        }
        return if (queue.isEmpty()) found else null
    }
    private fun describe(node: AccessibilityNodeInfo): Target {
        val path = mutableListOf<Int>()
        var current = node
        repeat(64) {
            val parent = current.parent ?: return Target(node.packageName.toString(), node.windowId, node.viewIdResourceName, path.reversed(), node.className.toString())
            val index = (0 until parent.childCount).firstOrNull { parent.getChild(it) == current } ?: -1
            path.add(index); current = parent
        }
        return Target(node.packageName.toString(), node.windowId, node.viewIdResourceName, path.reversed(), node.className.toString())
    }
    suspend fun captureTarget() = withContext(Dispatchers.IO) {
        target = null
        sessionPackage = appWindows().firstOrNull { it.isFocused || it.isActive }?.root?.packageName?.toString()
        repeat(4) {
            val node = freshFocus()
            if (node != null) {
                sessionPackage = node.packageName?.toString()
                if (!node.isPassword) target = describe(node)
                return@withContext
            }
            delay(60)
        }
    }
    suspend fun panelTargetStillFocused(): Boolean = withContext(Dispatchers.IO) {
        val foreground = appWindows().firstOrNull { it.isFocused || it.isActive } ?: return@withContext false
        val pkg = foreground.root?.packageName?.toString() ?: return@withContext true
        if (sessionPackage != null && pkg != sessionPackage) return@withContext false
        val original = target ?: return@withContext true
        val focused = freshFocus() ?: return@withContext false
        focused.windowId == original.window && matches(focused)
    }
    private fun matches(node: AccessibilityNodeInfo): Boolean {
        if (node.isPassword || !node.isEditable || !node.isFocused) return false
        val pkg = node.packageName?.toString()
        if (sessionPackage == null || pkg != sessionPackage) return false
        val original = target ?: return true // 打开面板时尚无输入焦点：允许同一前台应用稍后取得输入焦点。
        if (pkg != original.pkg || node.className?.toString() != original.cls) return false
        // 稳定资源 ID 可跨窗口重建；无 ID 的虚拟节点只在原窗口且结构路径一致时恢复。
        if (original.id != null) return node.viewIdResourceName == original.id
        val fresh = describe(node)
        return fresh.window == original.window && fresh.path == original.path && -1 !in fresh.path
    }
    suspend fun fill(text: String): Boolean = withContext(Dispatchers.IO) {
        lastFailure = ""
        var node: AccessibilityNodeInfo? = null
        for (attempt in 0..3) {
            val fresh = freshFocus()
            if (fresh != null && matches(fresh)) { node = fresh; break }
            delay(60)
        }
        val input = node ?: return@withContext fail("请点击原应用的普通输入框，再点词条即可")
        target = describe(input)
        cursorWarning?.let { warning ->
            if (warning.target == target && warning.textHash == input.text?.toString().orEmpty().hashCode() &&
                warning.start == input.textSelectionStart && warning.end == input.textSelectionEnd)
                return@withContext fail("文字已填入，但此编辑器光标不可靠，请先在原框定位光标")
        }
        cursorWarning = null
        val old = if (input.isShowingHintText) "" else input.text?.toString().orEmpty()
        var ancestor: AccessibilityNodeInfo? = input
        var webEditor = false
        repeat(40) { if (ancestor?.className?.toString() == "android.webkit.WebView") webEditor = true; ancestor = ancestor?.parent }
        fun sameEditorText(actual: CharSequence?, expected: String) = actual?.toString() == expected ||
            (webEditor && actual?.toString() == expected + "\n") // Chromium 富文本的结尾段落标记。
        // 用户授权的 Android 13+ 无障碍输入连接：保留原输入法和富文本 DOM 光标。
        // 仅对已验证的非密码目标使用，且连接包名和实际文本必须一致。
        if (Build.VERSION.SDK_INT >= 33) {
            val method = inputMethod
            val connection = method?.currentInputConnection
            if (connection != null && method.currentInputEditorInfo?.packageName == input.packageName?.toString()) {
                val before = connection.getSurroundingText(100000,100000,0)
                if (before != null && before.offset == 0 && sameEditorText(before.text, old)) {
                    val a = minOf(before.selectionStart,before.selectionEnd)
                    val b = maxOf(before.selectionStart,before.selectionEnd)
                    if (a in 0..old.length && b in 0..old.length) {
                        val current = freshFocus()
                        if (current == null || !matches(current)) return@withContext fail("输入焦点已改变，请点击原输入框")
                        val expected = old.substring(0,a)+text+old.substring(b)
                        connection.commitText(text,1,null)
                        repeat(5) {
                            delay(80)
                            val after = connection.getSurroundingText(100000,100000,0)
                            if (after != null && after.offset == 0 && sameEditorText(after.text, expected) &&
                                after.selectionStart == a+text.length && after.selectionEnd == a+text.length)
                                return@withContext true
                        }
                        // 一旦提交，不以其他引擎重试，避免重复输入。
                        return@withContext fail("写入结果尚未确认，请先检查输入框，避免重复插入")
                    }
                }
            }
        }
        val start = if (old.isEmpty() && input.textSelectionStart < 0) 0 else input.textSelectionStart
        val end = if (old.isEmpty() && input.textSelectionEnd < 0) 0 else input.textSelectionEnd
        if (start !in 0..old.length || end !in 0..old.length) return@withContext fail("此输入框不提供光标位置，无法安全插入")
        val left = minOf(start, end); val right = maxOf(start, end)
        fun splitsPair(i: Int) = i > 0 && i < old.length && old[i - 1].isHighSurrogate() && old[i].isLowSurrogate()
        if (splitsPair(left) || splitsPair(right)) return@withContext fail("请在原输入框重新定位光标后点词条")
        val value = old.substring(0, left) + text + old.substring(right)
        if (!input.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
        })) return@withContext fail("当前应用拒绝直接修改文字")
        var confirmed = false
        repeat(4) {
            if (!confirmed) {
                delay(60)
                confirmed = input.refresh() && input.text?.toString() == value
            }
        }
        if (!confirmed) return@withContext fail("写入结果尚未确认，请先检查输入框，避免重复插入")
        input.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, Bundle().apply {
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, left + text.length)
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, left + text.length)
        })
        delay(80)
        if (input.refresh() && (input.textSelectionStart != left+text.length || input.textSelectionEnd != left+text.length)) {
            cursorWarning = CursorWarning(describe(input), value.hashCode(), input.textSelectionStart, input.textSelectionEnd)
            return@withContext fail("文字已填入，但此编辑器光标不可靠，请先在原框定位光标")
        }
        true
    }
    override fun onServiceConnected() { instance = this; overlay?.removeAll(); com.quicktext.ServiceRuntime.connected(true); overlay = OverlayController(this).also { it.showHandle() } }
    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        when (event.eventType) {
            AccessibilityEvent.TYPE_VIEW_FOCUSED,
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            AccessibilityEvent.TYPE_WINDOWS_CHANGED -> overlay?.recheckFocus()
        }
    }
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) { super.onConfigurationChanged(newConfig); overlay?.onConfigurationChanged() }
    override fun onInterrupt() { overlay?.hidePanel(); target = null; sessionPackage = null }
    override fun onDestroy() { overlay?.removeAll(); overlay = null; instance = null; com.quicktext.ServiceRuntime.connected(false); super.onDestroy() }
    companion object { var instance: QuickTextAccessibilityService? = null; var overlay: OverlayController? = null }
}
