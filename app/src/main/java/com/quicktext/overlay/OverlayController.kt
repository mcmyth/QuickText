package com.quicktext.overlay

import com.quicktext.AppLanguage
import com.quicktext.R
import android.content.Context
import android.animation.ValueAnimator
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.view.*
import android.widget.*
import android.os.Handler
import android.os.Looper
import android.content.res.Configuration
import android.graphics.Rect
import com.quicktext.ServiceRuntime
import com.quicktext.fill.SystemFillEngine
import kotlin.math.abs
import com.quicktext.accessibility.QuickTextAccessibilityService
import com.quicktext.data.QuickTextDatabase
import com.quicktext.data.PhraseDao
import com.quicktext.data.Phrase
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.catch
import androidx.core.widget.doAfterTextChanged

class OverlayController(private val context: Context, private val independent: Boolean = false) {
    private val languageContext get() = AppLanguage.localizedContext(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var panel: View? = null
    private var handle: View? = null
    private var handleHiding = false
    private var opening: Job? = null
    private var targetCapture: Job? = null
    private var focusCheck: Job? = null
    private var filling: Job? = null
    private var searchActive = false
    private var endSearch: (() -> Unit)? = null
    private var updatePanel: (() -> Unit)? = null
    private var cachedCategories = emptyList<String>()
    private var cachedPhrases = emptyList<Phrase>()
    private var cachedClips = emptyList<Phrase>()
    private val dao = QuickTextDatabase.get(context).phraseDao()
    init {
        // 服务启动后提前订阅；打开、搜索和切换分类只使用内存中的最新快照。
        scope.launch {
            combine(dao.categories(), dao.observe("", "全部"), com.quicktext.CategoryDisplay.get(context).state) {
                categories, phrases, layout -> layout.visible(layout.sorted(categories)) to phrases
            }
                .catch { if (it is CancellationException) throw it }
                .collect { (categories, phrases) ->
                    cachedCategories = categories
                    cachedPhrases = phrases
                    updatePanel?.invoke()
                }
        }
        if (independent) scope.launch {
            dao.observe("", PhraseDao.CLIPBOARD).catch { if (it is CancellationException) throw it }
                .collect { cachedClips = it; updatePanel?.invoke() }
        }
    }
    private var closing: View? = null
    private val preferences = context.getSharedPreferences("quicktext_overlay", Context.MODE_PRIVATE)
    private var leftEdge = preferences.getBoolean("left_edge", false)
    private var heightRatio = preferences.getFloat("height_ratio", .5f)
    private var handleParams: WindowManager.LayoutParams? = null
    private val handler = Handler(Looper.getMainLooper())
    private var longPress: Runnable? = null
    private class Reveal {
        var progress = 0f
        var released = false
        var render: (() -> Unit)? = null
    }
    private fun screenSize(): Pair<Int, Int> {
        val size = android.graphics.Point()
        @Suppress("DEPRECATION")
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            val bounds = wm.currentWindowMetrics.bounds
            return bounds.width() to bounds.height()
        } else wm.defaultDisplay.getSize(size)
        return size.x to size.y
    }
    private fun positionHandle() {
        val view = handle ?: return
        val p = handleParams ?: return
        placeHandle(p)
        wm.updateViewLayout(view, p)
    }
    private fun placeHandle(p: WindowManager.LayoutParams) {
        val (width, height) = screenSize()
        p.x = if (leftEdge) 0 else (width - p.width).coerceAtLeast(0)
        // 留出系统栏安全余量；相对高度使横竖屏位置可恢复。
        p.y = (heightRatio * (height - p.height)).toInt().coerceIn(dp(32), (height-p.height-dp(32)).coerceAtLeast(dp(32)))
    }
    fun onConfigurationChanged() {
        hidePanel(true)
        handle?.contentDescription = languageContext.getString(R.string.overlay_handle_description)
        positionHandle()
        refreshHandleVisibility()
    }
    private var keyboardProbe: View? = null
    private var imeVisibilityReceiver: android.content.BroadcastReceiver? = null
    private var lastImeBroadcastAt: Long? = null

    private var reconcileIme: Runnable? = null
    private var pendingKeyboardVisibilityChange: Runnable? = null

    private fun cancelKeyboardVisibilityChange() {
        pendingKeyboardVisibilityChange?.let { handler.removeCallbacks(it) }
        pendingKeyboardVisibilityChange = null
    }

    private fun updateKeyboardHandle(visible: Boolean) {
        if (visible == normalHandleVisible) {
            cancelKeyboardVisibilityChange()
            return
        }
        if (pendingKeyboardVisibilityChange != null) return

        // 输入法动画和输入框切换可能短暂报告相反的状态。
        pendingKeyboardVisibilityChange = Runnable {
            pendingKeyboardVisibilityChange = null
            if (visible) showHandle() else hideHandle()
        }.also { handler.postDelayed(it, 220) }
    }

    fun refreshHandleVisibility() {
        if (!IndependentOverlayService.edgeHandleEnabled(context)) {
            stopKeyboardProbe()
            hideHandle()
        } else if (!IndependentOverlayService.keyboardOnly(context)) {
            stopKeyboardProbe()
            showHandle()
        } else if (independent) {
            if (keyboardProbe == null) {
                hideHandle()
                startKeyboardProbe()
            }
        } else {
            updateKeyboardHandle(QuickTextAccessibilityService.instance?.isKeyboardVisible() == true)
        }
    }

    private fun startKeyboardProbe() {
        registerImeVisibilityReceiver()
        val probe = View(context).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        fun update(insets: android.view.WindowInsets?) {
            if (keyboardProbe !== probe || !probe.isAttachedToWindow) return
            val reportedAt = lastImeBroadcastAt
            if (reportedAt != null && android.os.SystemClock.elapsedRealtime() - reportedAt < 350) {
                // Insets can settle during the broadcast grace period without another layout.
                reconcileIme?.let { handler.removeCallbacks(it) }
                reconcileIme = Runnable { update(probe.rootWindowInsets) }.also {
                    handler.postDelayed(it, 350 - (android.os.SystemClock.elapsedRealtime() - reportedAt) + 1)
                }
                return
            }
            val visible = if (android.os.Build.VERSION.SDK_INT >= 30) {
                insets?.isVisible(android.view.WindowInsets.Type.ime()) == true
            } else {
                val frame = android.graphics.Rect()
                probe.getWindowVisibleDisplayFrame(frame)
                screenSize().second - frame.bottom > dp(100)
            }
            updateKeyboardHandle(visible)
        }
        probe.setOnApplyWindowInsetsListener { _, insets -> update(insets); insets }
        probe.viewTreeObserver.addOnGlobalLayoutListener { update(probe.rootWindowInsets) }
        keyboardProbe = probe
        try {
            wm.addView(probe, params(1, 1).apply {
                gravity = Gravity.TOP or Gravity.START
                flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM
                softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
            })
        } catch (_: SecurityException) {
            keyboardProbe = null
        }
    }

    private fun stopKeyboardProbe() {
        cancelKeyboardVisibilityChange()
        reconcileIme?.let { handler.removeCallbacks(it) }; reconcileIme = null
        imeVisibilityReceiver?.let(context::unregisterReceiver)
        imeVisibilityReceiver = null
        lastImeBroadcastAt = null
        val probe = keyboardProbe ?: return
        keyboardProbe = null
        remove(probe)
    }

    private fun registerImeVisibilityReceiver() {
        if (imeVisibilityReceiver != null) return
        val receiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(context: Context, intent: android.content.Intent) {
                if (imeVisibilityReceiver !== this || !intent.hasExtra("visible")) return
                lastImeBroadcastAt = android.os.SystemClock.elapsedRealtime()
                updateKeyboardHandle(intent.getBooleanExtra("visible", false))
            }
        }
        val filter = android.content.IntentFilter("com.quicktext.IME_VISIBILITY")
        val senderPermission = "android.permission.MANAGE_USERS"
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            context.registerReceiver(receiver, filter, senderPermission, null, Context.RECEIVER_EXPORTED)
        } else {
            context.registerReceiver(receiver, filter, senderPermission, null)
        }
        imeVisibilityReceiver = receiver
    }
    private fun params(w: Int, h: Int) = WindowManager.LayoutParams(w, h,
        if (independent) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
        PixelFormat.TRANSLUCENT)
    private var normalHandleVisible = false
    private var shellHandleVisible = false

    fun showHandle() {
        cancelKeyboardVisibilityChange()
        normalHandleVisible = true
        attachHandle()
    }

    private fun attachHandle() {
        handle?.let { existing ->
            if (handleHiding) {
                handleHiding = false
                val bar = (existing as FrameLayout).getChildAt(0)
                bar.animate().withEndAction(null).cancel()
                handleParams?.let { layout ->
                    layout.flags = layout.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
                    wm.updateViewLayout(existing, layout)
                }
                bar.animate().translationX(0f).setDuration(180)
                    .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
                ServiceRuntime.handle(true)
            }
            return
        }
        val view = FrameLayout(context).apply {
            contentDescription = languageContext.getString(R.string.overlay_handle_description)
            addView(View(context).apply { background = GradientDrawable().apply {
                setColor(Color.WHITE); setStroke(dp(1), Color.GRAY); cornerRadius = dp(8).toFloat()
            }; translationX = if (leftEdge) -dp(24).toFloat() else dp(24).toFloat()
            }, FrameLayout.LayoutParams(dp(5), dp(48), Gravity.CENTER))
            setOnClickListener { toggle() }
            if (android.os.Build.VERSION.SDK_INT >= 29) addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                // 仅排除实际白条的小触摸区域，不占用屏幕其余边缘返回手势。
                systemGestureExclusionRects = listOf(Rect(0,0,width,height))
            }
        }
        var downX = 0f; var downY = 0f
        var originX = 0; var originY = 0
        var dragging = false; var moved = false; var swiped = false
        var reveal: Reveal? = null
        var stateDirection = 0
        val slop = ViewConfiguration.get(context).scaledTouchSlop
        fun isSwipe(dx: Float, dy: Float): Boolean {
            val outward = if (leftEdge) dx < 0 else dx > 0
            return abs(dx) >= dp(if (outward) 8 else 24) && abs(dx) > abs(dy) * 1.2f
        }
        view.setOnTouchListener { _, event ->
            val p = handleParams ?: return@setOnTouchListener false
            val (width, height) = screenSize()
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    view.getChildAt(0).apply { animate().cancel(); translationX = 0f }
                    downX = event.rawX; downY = event.rawY; originX = p.x; originY = p.y
                    dragging = false; moved = false; swiped = false; reveal = null
                    longPress = Runnable {
                        dragging = true
                        closePanel(true, keepShellHandle = true)
                        view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                        view.animate().scaleX(1.2f).scaleY(1.08f).setDuration(120).start()
                    }.also { handler.postDelayed(it, ViewConfiguration.getLongPressTimeout().toLong()) }
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX-downX; val dy = event.rawY-downY
                    if (abs(dx)>slop || abs(dy)>slop) { moved = true; if (!dragging) longPress?.let { handler.removeCallbacks(it) } }
                    if (dragging) {
                        p.x = (originX+dx).toInt().coerceIn(0, (width-p.width).coerceAtLeast(0))
                        p.y = (originY+dy).toInt().coerceIn(dp(32), (height-p.height-dp(32)).coerceAtLeast(dp(32)))
                        wm.updateViewLayout(view, p)
                    } else if (!swiped && abs(dx) >= slop && abs(dx) > abs(dy) * 1.2f) {
                        longPress?.let { handler.removeCallbacks(it) }
                        longPress = null
                        swiped = true
                        val outward = if (leftEdge) dx < 0 else dx > 0
                        val direction = if (dx < 0) -1 else 1
                        reveal = Reveal().also { state ->
                            state.progress = revealProgress(dx, outward)
                            stateDirection = direction
                            openPanel(null, state)
                        }
                    } else if (swiped) {
                        reveal?.let { state ->
                            val outward = if (leftEdge) stateDirection < 0 else stateDirection > 0
                            state.progress = revealProgress((dx * stateDirection).coerceAtLeast(0f), outward)
                            state.render?.invoke()
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    longPress?.let { handler.removeCallbacks(it) }; longPress = null
                    view.animate().scaleX(1f).scaleY(1f).setDuration(140).start()
                    val dx = event.rawX-downX; val dy = event.rawY-downY
                    if (dragging && event.actionMasked == MotionEvent.ACTION_UP) {
                        p.x = (originX + dx).toInt().coerceIn(0, (width - p.width).coerceAtLeast(0))
                        p.y = (originY + dy).toInt().coerceIn(dp(32), (height - p.height - dp(32)).coerceAtLeast(dp(32)))
                        leftEdge = p.x + p.width/2 < width/2
                        heightRatio = (p.y.toFloat()/(height-p.height).coerceAtLeast(1)).coerceIn(0f,1f)
                        preferences.edit().putBoolean("left_edge",leftEdge).putFloat("height_ratio",heightRatio).apply()
                        positionHandle()
                    } else if (dragging) {
                        positionHandle()
                    } else if (swiped) {
                        val state = reveal
                        reveal = null
                        if (state != null && event.actionMasked == MotionEvent.ACTION_UP &&
                            dx * stateDirection > 0 && isSwipe(dx, dy)) {
                            state.released = true
                            state.render?.invoke()
                        } else hidePanel()
                    } else if (event.actionMasked == MotionEvent.ACTION_UP) {
                        if (isSwipe(dx, dy)) showPanel()
                        else if (!moved) view.performClick()
                    }
                    if (dragging) releaseShellHandle()
                    dragging = false
                    true
                }
                else -> false
            }
        }
        val layout = params(dp(24), dp(64)).apply {
            gravity = Gravity.TOP or Gravity.LEFT
            windowAnimations = 0
            placeHandle(this)
        }
        handleParams = layout
        wm.addView(view, layout)
        handle = view
        view.postOnAnimation {
            if (handle === view && view.isAttachedToWindow && !handleHiding) {
                view.getChildAt(0).animate().translationX(0f).setDuration(180)
                    .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
            }
        }
        ServiceRuntime.handle(true)
    }
    private fun remove(view: View?) { if (view != null && view.parent != null) wm.removeViewImmediate(view) }
    private fun releaseShellHandle() {
        if (!shellHandleVisible) return
        shellHandleVisible = false
        if (!normalHandleVisible) detachHandle()
    }

    fun hideHandle() {
        cancelKeyboardVisibilityChange()
        normalHandleVisible = false
        if (!shellHandleVisible) detachHandle()
    }

    private fun detachHandle(immediate: Boolean = false) {
        longPress?.let { handler.removeCallbacks(it) }; longPress = null
        val current = handle as? FrameLayout ?: return
        val bar = current.getChildAt(0)
        ServiceRuntime.handle(false)
        if (immediate || !current.isAttachedToWindow) {
            handleHiding = false
            bar.animate().withEndAction(null).cancel()
            current.animate().cancel()
            remove(current); handle = null; handleParams = null
            return
        }
        if (handleHiding) return
        handleHiding = true
        bar.animate().withEndAction(null).cancel()
        current.animate().cancel()
        // 滑出期间立即释放触摸；再次显示时复用窗口并从当前位置滑回。
        handleParams?.let { layout ->
            layout.flags = layout.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            wm.updateViewLayout(current, layout)
        }
        bar.animate().translationX(if (leftEdge) -dp(24).toFloat() else dp(24).toFloat())
            .setDuration(180).setInterpolator(android.view.animation.AccelerateInterpolator())
            .withEndAction {
                if (handle === current && handleHiding) {
                    remove(current); handle = null; handleParams = null; handleHiding = false
                }
            }.start()
    }
    private fun revealProgress(distance: Float, outward: Boolean): Float =
        (abs(distance) / dp(if (outward) 14 else 120)).coerceIn(0f, 1f)

    fun recheckFocus() {
        val current = panel ?: return
        if (current.hasWindowFocus() || searchActive || filling?.isActive == true) return
        focusCheck?.cancel()
        focusCheck = scope.launch {
            delay(130)
            targetCapture?.join()
            val service = QuickTextAccessibilityService.instance ?: return@launch
            if (panel === current && !current.hasWindowFocus() && !searchActive && filling?.isActive != true && !service.panelTargetStillFocused() && panel === current && !searchActive) hidePanel()
        }
    }

    fun showPanel(category: String? = null) = openPanel(category, null)

    private fun openPanel(category: String?, reveal: Reveal?, fromShell: Boolean = false) {
        hidePanel(true)
        opening = scope.launch {
            val service = if (independent) null else QuickTextAccessibilityService.instance ?: return@launch
            if (fromShell) {
                attachHandle()
                shellHandleVisible = true
            }
            val capture = scope.async { service?.captureTarget() }
            targetCapture = capture
            capture.await()
            val color = palette()
            val edge = if (leftEdge) -1 else 1
            val frame = DismissiblePanel(context, edge).apply {
                setPadding(dp(10), dp(10), dp(10), dp(10))
                clipChildren = false
                clipToPadding = false
                onDismiss = { hidePanel() }
                onSearchFocusLost = {
                    if (panel === this && searchActive && filling?.isActive != true && !hasWindowFocus()) {
                        hidePanel(true)
                    }
                }
                onBack = {
                    if (panel === this) {
                        // 搜索键盘的返回由 endSearch 完成，不再让原应用多退一层。
                        val wasSearching = searchActive
                        hidePanel(true)
                        if (!wasSearching) scope.launch {
                            // 移除窗口后再发送，确保接收方是原应用/输入法而不是面板。
                            val detached = withTimeoutOrNull(500) {
                                while (isAttachedToWindow) delay(16)
                                true
                            } == true
                            if (detached) {
                                // 系统返回回调和窗口焦点恢复是异步的，避免转发仍命中旧窗口。
                                delay(300)
                                if (panel != null) return@launch
                                if (independent) SystemFillEngine.pressBack(context)
                                else QuickTextAccessibilityService.instance?.performGlobalAction(
                                    android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK
                                )
                            }
                        }
                    }
                }
            }
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL; setPadding(dp(12),dp(8),dp(12),dp(8))
                background = rounded(color.surface,22,color.stroke)
                elevation = dp(6).toFloat()
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            }
            frame.addView(card,FrameLayout.LayoutParams(-1,-2))
            val search = EditText(context).apply {
                hint = languageContext.getString(R.string.search_phrases)
                contentDescription = languageContext.getString(R.string.search_field)
                setTextColor(color.text)
                setHintTextColor(color.muted)
                textSize = 14f
                setSingleLine(true)
                imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH or
                    android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI
                background = rounded(color.row, 14)
                setPadding(dp(14), 0, dp(14), 0)
                isFocusable = false
                isClickable = true
                visibility = View.GONE
            }
            val filters=LinearLayout(context).apply { gravity=Gravity.CENTER_VERTICAL }
            val categoryScroll = object : HorizontalScrollView(context) {
                override fun dispatchTouchEvent(event: MotionEvent): Boolean {
                    if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                        parent?.requestDisallowInterceptTouchEvent(true)
                    }
                    return super.dispatchTouchEvent(event)
                }
            }.apply {
                isHorizontalScrollBarEnabled = false
                addView(filters)
            }
            val searchButton = android.widget.ImageButton(context).apply {
                setImageResource(com.quicktext.R.drawable.ic_panel_search)
                imageTintList = android.content.res.ColorStateList.valueOf(color.accent)
                background = ripple(color.tint, 14, color.accent)
                contentDescription = languageContext.getString(R.string.search_phrases)
            }
            val categorySlot = FrameLayout(context).apply {
                addView(categoryScroll, FrameLayout.LayoutParams(-1, -1))
                addView(search, FrameLayout.LayoutParams(-1, -1))
            }
            val toolbar = LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(4), 0, dp(8))
                addView(categorySlot, LinearLayout.LayoutParams(0, dp(44), 1f))
                addView(searchButton, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginStart = dp(8) })
            }
            frame.categoryStrip = toolbar
            card.addView(toolbar, LinearLayout.LayoutParams(-1, -2))
            val rows=LinearLayout(context).apply { orientation=LinearLayout.VERTICAL }
            val scroll=ScrollView(context).apply { isFillViewport=false; isVerticalScrollBarEnabled=false; addView(rows) }
            card.addView(scroll,LinearLayout.LayoutParams(-1,dp(56)))
            val status=text("",12,color.muted).apply { visibility=View.GONE; setPadding(dp(4),dp(8),dp(4),dp(2)) }
            card.addView(status)
            val footer=LinearLayout(context).apply { gravity=Gravity.CENTER_VERTICAL; setPadding(dp(4),dp(10),dp(4),dp(2)) }
            val count=text("",11,color.muted)
            footer.addView(count,LinearLayout.LayoutParams(0,-2,1f))
            card.addView(footer)
            fun message(value:String,error:Boolean=false) {
                status.text=value;status.setTextColor(if(error)color.error else color.muted);status.visibility=View.VISIBLE
            }
            var activeCategory = category
            val clearHistory = ImageButton(context).apply {
                setImageResource(android.R.drawable.ic_menu_delete)
                imageTintList = android.content.res.ColorStateList.valueOf(color.muted)
                scaleType = ImageView.ScaleType.FIT_CENTER
                setPadding(dp(13), dp(13), dp(13), dp(13))
                background = ripple(Color.TRANSPARENT, 12, color.accent)
                contentDescription = languageContext.getString(R.string.clear_clipboard)
            }
            footer.addView(clearHistory, LinearLayout.LayoutParams(dp(44), dp(44)))
            fun footerAction(label: String, tint: Int) = text(label, 13, tint, true).apply {
                gravity = Gravity.CENTER
                background = ripple(Color.TRANSPARENT, 12, tint)
                footer.addView(this, LinearLayout.LayoutParams(dp(44), dp(44)))
            }
            val cancelClear = footerAction(languageContext.getString(R.string.cancel), color.muted)
            val confirmClear = footerAction(languageContext.getString(R.string.clear), color.error)
            var confirmingClear = false
            var clearing = false
            var renderedFilters: Pair<List<String>, String>? = null
            suspend fun fillWithTargetFocus(fill: suspend () -> Boolean): Boolean {
                val params = frame.layoutParams as WindowManager.LayoutParams
                params.flags = params.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                wm.updateViewLayout(frame, params)
                try {
                    val released = withTimeoutOrNull(500) {
                        while (frame.hasWindowFocus() && panel === frame) delay(16)
                        panel === frame
                    } == true
                    return released && fill()
                } finally {
                    if (panel === frame && frame.isAttachedToWindow) {
                        params.flags = params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
                        wm.updateViewLayout(frame, params)
                    }
                }
            }
            fun load(requested: String?) {
                        if (panel !== frame) return
                        val categories = cachedCategories
                        val selected = requested.takeIf { it in categories } ?: categories.firstOrNull() ?: "全部"
                        if (categories.isNotEmpty()) activeCategory = selected
                        val query = search.text.toString().trim()
                        val source = if (selected == PhraseDao.CLIPBOARD) cachedClips else cachedPhrases
                        val phrases = source.filter {
                            (selected == "全部" || selected == PhraseDao.CLIPBOARD || it.category == selected) &&
                                (query.isEmpty() || it.title.contains(query, ignoreCase = true) || it.content.contains(query, ignoreCase = true))
                        }
                        if (renderedFilters != categories to selected) {
                        renderedFilters = categories to selected
                        filters.removeAllViews()
                        var selectedChip: View? = null
                        categories.forEach { name ->
                            val label = com.quicktext.CategoryDisplay.label(context, name)
                            val chip = text(label, 14, if (name == selected) color.accent else color.muted, name == selected).apply {
                                gravity = Gravity.CENTER
                                setPadding(dp(15), 0, dp(15), 0)
                                maxWidth = dp(160)
                                maxLines = 1
                                ellipsize = android.text.TextUtils.TruncateAt.END
                                background = ripple(if (name == selected) color.tint else color.row, 14, color.accent)
                                contentDescription = languageContext.getString(R.string.filter_category, label)
                                isSelected = name == selected
                                setOnClickListener { load(name) }
                            }
                            filters.addView(chip, LinearLayout.LayoutParams(-2, dp(44)).apply { marginEnd = dp(6) })
                            if (name == selected) selectedChip = chip
                        }
                        categoryScroll.post {
                            selectedChip?.let { chip ->
                                if (chip.left < categoryScroll.scrollX || chip.right > categoryScroll.scrollX + categoryScroll.width)
                                    categoryScroll.scrollTo(chip.left, 0)
                            }
                        }
                        }
                        rows.removeAllViews();status.visibility=View.GONE
                        val history = selected == PhraseDao.CLIPBOARD
                        val clipboardUnavailable = history && !independent
                        if (!history || cachedClips.isEmpty()) confirmingClear = false
                        clearHistory.visibility = if (history && cachedClips.isNotEmpty() && !confirmingClear) View.VISIBLE else View.GONE
                        clearHistory.isEnabled = !clearing
                        confirmClear.visibility = if (confirmingClear) View.VISIBLE else View.GONE
                        cancelClear.visibility = confirmClear.visibility
                        count.visibility = if (clipboardUnavailable) View.GONE else View.VISIBLE
                        count.text = when {
                            confirmingClear -> languageContext.getString(R.string.clear_clipboard_question)
                            history -> languageContext.getString(R.string.overlay_clip_count, phrases.size)
                            else -> languageContext.getString(R.string.overlay_phrase_count, phrases.size)
                        }
                        scroll.layoutParams=scroll.layoutParams.apply { height=dp(if(phrases.isEmpty())96 else minOf(4,phrases.size)*56) }
                        if(phrases.isEmpty()) rows.addView(LinearLayout(context).apply {
                            orientation=LinearLayout.VERTICAL;gravity=Gravity.CENTER;setPadding(0,dp(16),0,dp(16))
                            val emptyMessage = when {
                                clipboardUnavailable -> R.string.clipboard_unavailable_in_accessibility
                                query.isNotEmpty() && history -> R.string.no_matching_clips
                                query.isNotEmpty() -> R.string.overlay_no_matching_phrases
                                history -> R.string.no_clipboard_items
                                else -> R.string.overlay_no_phrases
                            }
                            addView(text(languageContext.getString(emptyMessage), 14, color.text, true).apply {
                                gravity = Gravity.CENTER
                            })
                        },LinearLayout.LayoutParams(-1,dp(96)))
                        phrases.forEach { phrase ->
                            val titleLines = phrase.title.trim().lines()
                            val preview = titleLines.first()
                            val contentLines = phrase.content.trim().lines()
                            val firstContentLine = contentLines.first().trimEnd()
                            val shortened = titleLines.size > 1 || contentLines.size > 1 ||
                                (preview.isNotEmpty() && firstContentLine.length > preview.length &&
                                    firstContentLine.startsWith(preview))
                            val displayTitle = if (shortened && !preview.endsWith("…") && !preview.endsWith("..."))
                                "$preview…" else preview
                            val row=LinearLayout(context).apply {
                                gravity=Gravity.CENTER_VERTICAL;setPadding(dp(12),0,dp(10),0)
                                background=ripple(color.row,14,color.accent)
                                contentDescription=phrase.title
                            }
                            row.addView(text(displayTitle,14,color.text,true).apply {
                                maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.END
                            },LinearLayout.LayoutParams(0,-2,1f))
                            row.addView(ImageView(context).apply {
                                setImageResource(com.quicktext.R.drawable.ic_panel_insert)
                                imageTintList=android.content.res.ColorStateList.valueOf(color.accent)
                                importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
                            },LinearLayout.LayoutParams(dp(16),dp(16)).apply { marginStart=dp(8) })
                            row.setOnClickListener {
                                if(panel!==frame || filling?.isActive==true)return@setOnClickListener
                                endSearch?.invoke()
                                if (independent) {
                                    if (phrase.content.length > SystemFillEngine.MAX_TEXT_LENGTH) {
                                        message(languageContext.getString(R.string.fill_too_long, SystemFillEngine.MAX_TEXT_LENGTH), true)
                                        return@setOnClickListener
                                    }
                                    filling = scope.launch {
                                        val success = try {
                                            fillWithTargetFocus { SystemFillEngine.fill(context, phrase.content) }
                                        } catch (e: CancellationException) {
                                            throw e
                                        } catch (_: Exception) {
                                            false
                                        }
                                        if (panel !== frame) return@launch
                                        if (success) hidePanel()
                                        else if (panel === frame) message(languageContext.getString(R.string.fill_unconfirmed_restart), true)
                                    }
                                    return@setOnClickListener
                                }
                                if (service == null) return@setOnClickListener
                                message(languageContext.getString(R.string.filling))
                                filling=scope.launch {
                                    val success=try {
                                        capture.await()
                                        if (panel !== frame) return@launch
                                        fillWithTargetFocus { service.fill(phrase.content) }
                                    }
                                        catch(e:CancellationException){throw e}
                                        catch(e:Exception){if(panel===frame)message(languageContext.getString(R.string.service_unavailable),true);return@launch}
                                    if(panel!==frame)return@launch
                                    if(success)hidePanel() else message(service.lastFailure.ifBlank { languageContext.getString(R.string.fill_unconfirmed) },true)
                                }
                            }
                            rows.addView(row,LinearLayout.LayoutParams(-1,dp(50)).apply { bottomMargin=dp(6) })
                        }
            }
            clearHistory.setOnClickListener {
                confirmingClear = true
                load(activeCategory)
            }
            cancelClear.setOnClickListener {
                confirmingClear = false
                load(activeCategory)
            }
            confirmClear.setOnClickListener {
                if (!confirmingClear || clearing || panel !== frame) return@setOnClickListener
                confirmingClear = false
                clearing = true
                load(activeCategory)
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) { dao.trimClips(0) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        if (panel === frame) message(languageContext.getString(R.string.clear_failed), true)
                    } finally {
                        clearing = false
                        clearHistory.isEnabled = true
                    }
                }
            }
            panel = frame
            val (width, height) = screenSize()
            val anchor = handle?.takeIf { it.isAttachedToWindow }?.let { bar ->
                val location = IntArray(2)
                bar.getLocationOnScreen(location)
                location[1] + bar.height / 2
            } ?: (heightRatio * height).toInt()
            val layout = params(minOf(dp(280), width-dp(40)), -2).apply {
                gravity = Gravity.TOP or Gravity.LEFT
                flags = (flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()) or
                    WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
                if (android.os.Build.VERSION.SDK_INT >= 30) {
                    fitInsetsTypes = android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout()
                }
                // 起滑就确定纵向锚点。分类和词条异步加载会改变高度，但不能拉动面板。
                y = (anchor - dp(120)).coerceIn(dp(24), (height - dp(390)).coerceAtLeast(dp(24)))
            }
            val gutter = (handleParams?.width ?: dp(24)) + dp(2)
            val restX = if (leftEdge) gutter else (width - layout.width - gutter).coerceAtLeast(0)
            frame.hiddenX = if (leftEdge) -layout.width else width
            fun revealAt(progress: Float) {
                layout.x = (frame.hiddenX + (restX - frame.hiddenX) * progress).toInt()
                card.alpha = .7f + .3f * progress
            }
            revealAt(reveal?.progress ?: 0f)
            frame.onOutside = { event ->
                val bar = handle
                val location = IntArray(2)
                bar?.getLocationOnScreen(location)
                val onBar = bar != null && event.rawX >= location[0] && event.rawX < location[0] + bar.width &&
                    event.rawY >= location[1] && event.rawY < location[1] + bar.height
                if (!onBar && panel === frame) hidePanel()
            }
            fun settle() {
                frame.animateWindow(wm, restX, 160, 1f) {
                    if (panel === frame) {
                        layout.flags = (layout.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()) or
                            WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
                        wm.updateViewLayout(frame, layout)
                        card.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
                    }
                }
            }
            frame.onSlide = { distance ->
                layout.x = if (leftEdge) (restX - distance).coerceAtLeast(frame.hiddenX)
                           else (restX + distance).coerceAtMost(frame.hiddenX)
                wm.updateViewLayout(frame, layout)
            }
            frame.onRestore = { settle() }
            frame.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
                val measuredHeight = bottom - top
                if (panel !== frame || measuredHeight <= 0 || measuredHeight == oldBottom - oldTop)
                    return@addOnLayoutChangeListener
                val location = IntArray(2)
                frame.getLocationOnScreen(location)
                val windowOrigin = location[1] - layout.y
                val minTop = maxOf(dp(24), windowOrigin)
                // 输入法的无障碍窗口可以覆盖远大于实际键盘的区域。
                // 贴条展开只按屏幕安全边界限位，避免被浮动输入法拉到屏幕顶部。
                val desiredTop = location[1]
                    .coerceIn(minTop, (height - dp(24) - measuredHeight).coerceAtLeast(minTop))
                val nextY = desiredTop - windowOrigin
                if (layout.y != nextY) {
                    layout.y = nextY
                    wm.updateViewLayout(frame, layout)
                }
            }
            wm.addView(frame, layout)
            val keyboard = context.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
            endSearch = {
                if (searchActive) {
                    searchActive = false
                    keyboard.hideSoftInputFromWindow(search.windowToken, 0)
                    search.clearFocus()
                    search.isFocusable = false
                    layout.flags = layout.flags or WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM
                    if (frame.isAttachedToWindow) wm.updateViewLayout(frame, layout)
                }
            }
            fun focusSearch() {
                if (!searchActive) scope.launch {
                    capture.await()
                    if (panel !== frame || searchActive || search.visibility != View.VISIBLE) return@launch
                    focusCheck?.cancel()
                    searchActive = true
                    layout.flags = layout.flags and WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM.inv()
                    wm.updateViewLayout(frame, layout)
                    search.isFocusableInTouchMode = true
                    search.requestFocus()
                }
            }
            search.setOnClickListener { focusSearch() }
            var searchExpanded = false
            var searchReveal = 0f
            var searchAnimation: android.animation.ValueAnimator? = null
            searchButton.setOnClickListener {
                val expanding = !searchExpanded
                searchExpanded = expanding
                searchAnimation?.cancel()
                if (!expanding) endSearch?.invoke()
                categoryScroll.visibility = View.VISIBLE
                categoryScroll.importantForAccessibility = if (expanding)
                    View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS else View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
                search.visibility = View.VISIBLE
                searchButton.setImageResource(if (expanding) com.quicktext.R.drawable.ic_panel_close
                    else com.quicktext.R.drawable.ic_panel_search)
                searchButton.contentDescription = if (expanding) languageContext.getString(R.string.close_search) else languageContext.getString(R.string.search_phrases)
                fun render(progress: Float) {
                    searchReveal = progress
                    val right = categorySlot.width
                    search.clipBounds = android.graphics.Rect((right * (1f - progress)).toInt(), 0, right, categorySlot.height)
                    categoryScroll.alpha = 1f - progress
                }
                render(searchReveal)
                searchAnimation = android.animation.ValueAnimator.ofFloat(searchReveal, if (expanding) 1f else 0f).apply {
                    duration = 180
                    addUpdateListener { render(it.animatedValue as Float) }
                    addListener(object : android.animation.AnimatorListenerAdapter() {
                        private var cancelled = false
                        override fun onAnimationCancel(animation: android.animation.Animator) { cancelled = true }
                        override fun onAnimationEnd(animation: android.animation.Animator) {
                            if (cancelled || panel !== frame) return
                            search.clipBounds = null
                            if (expanding) {
                                categoryScroll.visibility = View.INVISIBLE
                                focusSearch()
                            } else {
                                search.visibility = View.GONE
                                search.text.clear()
                            }
                        }
                    })
                    start()
                }
            }
            search.onFocusChangeListener = View.OnFocusChangeListener { _, focused ->
                if (focused) search.post { if (panel === frame && searchActive) keyboard.showSoftInput(search, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT) }
            }
            search.setOnEditorActionListener { _, _, _ -> endSearch?.invoke(); true }
            search.doAfterTextChanged { load(activeCategory) }
            updatePanel = { load(activeCategory) }
            load(activeCategory)
            card.post {
                if(panel!==frame)return@post
                if (reveal == null) settle() else {
                    reveal.render = render@{
                        if (panel !== frame) return@render
                        revealAt(reveal.progress)
                        wm.updateViewLayout(frame, layout)
                        if (reveal.released) {
                            reveal.render = null
                            settle()
                        }
                    }
                    val render = reveal.render
                    // 快速滑动可能在窗口完成布局前就已松手。
                    render?.invoke()
                }
            }
        }
    }

    private class DismissiblePanel(context: Context, private val edge: Int) : FrameLayout(context) {
        var onSearchFocusLost: (() -> Unit)? = null
        private var unregisterBack: (() -> Unit)? = null

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            registerBackCallback()
        }

        override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
            super.onWindowFocusChanged(hasWindowFocus)
            // 部分系统在 attach 后才准备好窗口的返回分发器。
            if (hasWindowFocus) registerBackCallback() else post { onSearchFocusLost?.invoke() }
        }

        private fun registerBackCallback() {
            if (android.os.Build.VERSION.SDK_INT >= 33 && unregisterBack == null) {
                findOnBackInvokedDispatcher()?.let { dispatcher ->
                    val callback = android.window.OnBackInvokedCallback { onBack?.invoke() }
                    dispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_OVERLAY, callback)
                    unregisterBack = { dispatcher.unregisterOnBackInvokedCallback(callback) }
                }
            }
        }

        override fun onDetachedFromWindow() {
            unregisterBack?.invoke()
            unregisterBack = null
            super.onDetachedFromWindow()
        }

        override fun dispatchKeyEventPreIme(event: KeyEvent): Boolean {
            if (event.keyCode != KeyEvent.KEYCODE_BACK) return super.dispatchKeyEventPreIme(event)
            if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) onBack?.invoke()
            return true
        }

        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            if (event.keyCode != KeyEvent.KEYCODE_BACK) return super.dispatchKeyEvent(event)
            if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) onBack?.invoke()
            return true
        }

        var onBack: (() -> Unit)? = null
        var onDismiss: (() -> Unit)? = null
        var onOutside: ((MotionEvent) -> Unit)? = null
        var onSlide: ((Int) -> Unit)? = null
        var onRestore: (() -> Unit)? = null
        var hiddenX = 0
        private var motion: ValueAnimator? = null
        var categoryStrip: View? = null
        private val config = ViewConfiguration.get(context)
        private val density = resources.displayMetrics.density
        private var tracker: VelocityTracker? = null
        private var downX = 0f
        private var downY = 0f
        private var eligible = false
        private var dragging = false

        fun stopMotion() {
            motion?.removeAllListeners()
            motion?.cancel()
            motion = null
        }

        fun animateWindow(wm: WindowManager, targetX: Int, time: Long, targetAlpha: Float, onEnd: () -> Unit) {
            stopMotion()
            val position = layoutParams as WindowManager.LayoutParams
            val startX = position.x
            val card = getChildAt(0)
            val startAlpha = card.alpha
            motion = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = time
                interpolator = android.view.animation.PathInterpolator(.2f, 0f, 0f, 1f)
                addUpdateListener { animator ->
                    val progress = animator.animatedValue as Float
                    position.x = (startX + (targetX - startX) * progress).toInt()
                    card.alpha = startAlpha + (targetAlpha - startAlpha) * progress
                    if (isAttachedToWindow) wm.updateViewLayout(this@DismissiblePanel, position)
                }
                addListener(object : android.animation.AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: android.animation.Animator) {
                        motion = null
                        onEnd()
                    }
                })
                start()
            }
        }

        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            if (event.actionMasked == MotionEvent.ACTION_OUTSIDE) {
                onOutside?.invoke(event)
                return false
            }
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                tracker?.recycle()
                tracker = VelocityTracker.obtain()
                downX = event.rawX
                downY = event.rawY
                dragging = false
                eligible = categoryStrip?.let {
                    val location = IntArray(2)
                    it.getLocationOnScreen(location)
                    downX < location[0] || downX >= location[0] + it.width ||
                        downY < location[1] || downY >= location[1] + it.height
                } ?: true
            }
            tracker?.let { tracker ->
                val sample = MotionEvent.obtain(event)
                sample.offsetLocation(event.rawX - event.x, event.rawY - event.y)
                tracker.addMovement(sample)
                sample.recycle()
            }
            val handled = super.dispatchTouchEvent(event)
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                tracker?.recycle()
                tracker = null
            }
            return handled
        }

        private fun startDrag(event: MotionEvent): Boolean {
            val distance = (event.rawX - downX) * edge
            if (!eligible || distance <= config.scaledTouchSlop ||
                distance <= abs(event.rawY - downY) * 1.25f) return false
            dragging = true
            stopMotion()
            moveCard(distance)
            return true
        }

        private fun moveCard(distance: Float) {
            val card = getChildAt(0)
            val travel = distance.coerceAtLeast(0f)
            onSlide?.invoke(travel.toInt())
            card.alpha = 1f - .3f * (travel / card.width.coerceAtLeast(1)).coerceAtMost(1f)
        }

        override fun onInterceptTouchEvent(event: MotionEvent): Boolean =
            event.actionMasked == MotionEvent.ACTION_MOVE && (dragging || startDrag(event))

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (!eligible) return false
            val distance = (event.rawX - downX) * edge
            when (event.actionMasked) {
                MotionEvent.ACTION_MOVE -> if (dragging || startDrag(event)) moveCard(distance)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (dragging) {
                    val card = getChildAt(0)
                    tracker?.computeCurrentVelocity(1000)
                    val duration = (event.eventTime - event.downTime).coerceAtLeast(1)
                    val releaseSpeed = (tracker?.xVelocity ?: 0f) * edge
                    val shortSwipeSpeed = if (duration <= 150) distance * 1000 / duration else 0f
                    val fling = maxOf(releaseSpeed, shortSwipeSpeed) >= 650 * density
                    val enough = distance >= minOf(72 * density, card.width * .35f)
                    if (event.actionMasked == MotionEvent.ACTION_UP && (enough || fling && distance >= 12 * density)) {
                        onDismiss?.invoke()
                    } else {
                        onRestore?.invoke()
                    }
                    dragging = false
                }
            }
            return true
        }
    }

    private data class Colors(val surface:Int,val text:Int,val muted:Int,val accent:Int,val tint:Int,val row:Int,val stroke:Int,val error:Int)
    private fun palette():Colors {
        val dark=context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK==Configuration.UI_MODE_NIGHT_YES
        return if(dark)Colors(0xFF1B1E27.toInt(),0xFFE9ECF5.toInt(),0xFF9EA7BA.toInt(),0xFFB4C6FF.toInt(),0xFF2D3858.toInt(),0xFF252A37.toInt(),0xFF353B49.toInt(),0xFFFFB4AB.toInt())
        else Colors(0xFFFAFBFF.toInt(),0xFF202735.toInt(),0xFF7B8495.toInt(),0xFF4764BB.toInt(),0xFFE8EDFF.toInt(),0xFFF0F3FA.toInt(),0xFFE5E9F2.toInt(),0xFFB3261E.toInt())
    }
    private fun rounded(color:Int,radius:Int,stroke:Int?=null)=GradientDrawable().apply {
        setColor(color);cornerRadius=dp(radius).toFloat();stroke?.let{setStroke(dp(1),it)}
    }
    private fun ripple(color:Int,radius:Int,accent:Int)=android.graphics.drawable.RippleDrawable(
        android.content.res.ColorStateList.valueOf((accent and 0x00FFFFFF) or 0x22000000),rounded(color,radius),rounded(Color.WHITE,radius))
    private fun text(value:String,size:Int,color:Int,bold:Boolean=false)=TextView(context).apply {
        text=value;textSize=size.toFloat();setTextColor(color);includeFontPadding=false
        if(bold)typeface=android.graphics.Typeface.create("sans-serif-medium",android.graphics.Typeface.NORMAL)
    }
    fun hidePanel(immediate: Boolean = false) = closePanel(immediate, keepShellHandle = false)

    private fun closePanel(immediate: Boolean, keepShellHandle: Boolean) {
        if (!keepShellHandle) releaseShellHandle()
        focusCheck?.cancel(); focusCheck = null
        targetCapture?.cancel(); targetCapture = null
        if (!independent) QuickTextAccessibilityService.instance?.releasePanelNode()
        opening?.cancel();opening=null
        updatePanel = null
        endSearch?.invoke(); endSearch = null
        closing?.let { (it as? DismissiblePanel)?.stopMotion(); remove(it) }; closing=null
        val current=panel?:return;panel=null
        val card=(current as? FrameLayout)?.getChildAt(0)?:current
        val sliding = current as DismissiblePanel
        sliding.stopMotion()
        card.importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        if(immediate){remove(current);return}
        // 退场动画只负责显示，立即释放触摸给白条和底层应用。
        val layout = current.layoutParams as WindowManager.LayoutParams
        layout.flags = layout.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        wm.updateViewLayout(current, layout)
        closing=current
        sliding.animateWindow(wm, sliding.hiddenX, 160, 0f) {
            remove(current)
            if (closing === current) closing = null
        }
    }
    fun showPanelFromShell(category: String? = null) = openPanel(category, null, fromShell = true)

    fun toggle(fromShell: Boolean = false) {
        if (panel != null || opening?.isActive == true) hidePanel()
        else openPanel(null, null, fromShell)
    }
    fun removeAll() {
        stopKeyboardProbe(); hidePanel(true)
        normalHandleVisible = false; shellHandleVisible = false
        detachHandle(immediate = true)
        scope.cancel()
    }
    private fun dp(v: Int) = (v * context.resources.displayMetrics.density).toInt()
}
