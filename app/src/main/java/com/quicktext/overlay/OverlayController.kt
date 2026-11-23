package com.quicktext.overlay

import android.content.Context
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
import kotlin.math.abs
import com.quicktext.accessibility.QuickTextAccessibilityService
import com.quicktext.data.QuickTextDatabase
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

class OverlayController(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var panel: View? = null
    private var handle: View? = null
    private var opening: Job? = null
    private var filling: Job? = null
    private var listJob: Job? = null
    private var closing: View? = null
    private val preferences = context.getSharedPreferences("quicktext_overlay", Context.MODE_PRIVATE)
    private var leftEdge = preferences.getBoolean("left_edge", false)
    private var heightRatio = preferences.getFloat("height_ratio", .5f)
    private var handleParams: WindowManager.LayoutParams? = null
    private val handler = Handler(Looper.getMainLooper())
    private var longPress: Runnable? = null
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
        val (width, height) = screenSize()
        p.x = if (leftEdge) 0 else (width - p.width).coerceAtLeast(0)
        // 留出系统栏安全余量；相对高度使横竖屏位置可恢复。
        p.y = (heightRatio * (height - p.height)).toInt().coerceIn(dp(32), (height-p.height-dp(32)).coerceAtLeast(dp(32)))
        wm.updateViewLayout(view, p)
    }
    fun onConfigurationChanged() { hidePanel(true); positionHandle() }
    private fun params(w: Int, h: Int) = WindowManager.LayoutParams(w, h,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
        PixelFormat.TRANSLUCENT)
    fun showHandle() {
        if (handle != null) return
        val view = FrameLayout(context).apply {
            contentDescription = "QuickText 入口"
            addView(View(context).apply { background = GradientDrawable().apply {
                setColor(Color.WHITE); setStroke(dp(1), Color.GRAY); cornerRadius = dp(8).toFloat()
            } }, FrameLayout.LayoutParams(dp(5), dp(48), Gravity.CENTER))
            setOnClickListener { toggle() }
            if (android.os.Build.VERSION.SDK_INT >= 29) addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                // 仅排除实际白条的小触摸区域，不占用屏幕其余边缘返回手势。
                systemGestureExclusionRects = listOf(Rect(0,0,width,height))
            }
        }
        var downX = 0f; var downY = 0f
        var originX = 0; var originY = 0
        var dragging = false; var moved = false
        val slop = ViewConfiguration.get(context).scaledTouchSlop
        view.setOnTouchListener { _, event ->
            val p = handleParams ?: return@setOnTouchListener false
            val (width, height) = screenSize()
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX; downY = event.rawY; originX = p.x; originY = p.y
                    dragging = false; moved = false
                    longPress = Runnable {
                        hidePanel(true)
                        dragging = true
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
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    longPress?.let { handler.removeCallbacks(it) }; longPress = null
                    view.animate().scaleX(1f).scaleY(1f).setDuration(140).start()
                    val dx = event.rawX-downX; val dy = event.rawY-downY
                    if (dragging) {
                        leftEdge = p.x + p.width/2 < width/2
                        heightRatio = (p.y.toFloat()/(height-p.height).coerceAtLeast(1)).coerceIn(0f,1f)
                        preferences.edit().putBoolean("left_edge",leftEdge).putFloat("height_ratio",heightRatio).apply()
                        positionHandle()
                    } else if (event.actionMasked == MotionEvent.ACTION_UP) {
                        val outward = if (leftEdge) dx < 0 else dx > 0
                        // 向外可滑距离很短，使用较小阈值；普通向内滑动需要 24dp。
                        val threshold = if (outward) dp(8) else dp(24)
                        if (abs(dx)>=threshold && abs(dx)>abs(dy)*1.2f) showPanel()
                        else if (!moved) view.performClick()
                    }
                    dragging = false
                    true
                }
                else -> false
            }
        }
        val layout = params(dp(24), dp(64)).apply { gravity = Gravity.TOP or Gravity.LEFT }
        handleParams = layout
        wm.addView(view, layout)
        handle = view
        positionHandle()
        ServiceRuntime.handle(true)
    }
    private fun remove(view: View?) { if (view?.isAttachedToWindow == true) wm.removeView(view) }
    fun hideHandle() { longPress?.let { handler.removeCallbacks(it) }; longPress = null; remove(handle); handle = null; handleParams = null; ServiceRuntime.handle(false) }
    fun showPanel(category: String = "全部") {
        hidePanel(true)
        opening = scope.launch {
            val service = QuickTextAccessibilityService.instance ?: return@launch
            service.captureTarget()
            val color = palette()
            val frame = FrameLayout(context).apply { setPadding(dp(10),dp(10),dp(10),dp(10)); clipChildren = false; clipToPadding = false }
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL; setPadding(dp(12),dp(8),dp(12),dp(8))
                background = rounded(color.surface,22,color.stroke)
                elevation = dp(6).toFloat()
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            }
            frame.addView(card,FrameLayout.LayoutParams(-1,-2))
            val header = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
            header.addView(text("Q",17,color.accent,true).apply {
                gravity = Gravity.CENTER; background = rounded(color.tint,12)
            },LinearLayout.LayoutParams(dp(32),dp(32)).apply { marginEnd=dp(10) })
            header.addView(LinearLayout(context).apply {
                orientation=LinearLayout.VERTICAL
                addView(text("QuickText",16,color.text,true))
                addView(text("快捷填充",11,color.muted).apply { setPadding(0,dp(2),0,0) })
            },LinearLayout.LayoutParams(0,-2,1f))
            header.addView(ImageButton(context).apply {
                setImageResource(com.quicktext.R.drawable.ic_panel_close)
                imageTintList=android.content.res.ColorStateList.valueOf(color.muted)
                background=ripple(color.row,22,color.accent)
                setPadding(dp(13),dp(13),dp(13),dp(13))
                contentDescription="关闭面板"
                setOnClickListener { hidePanel() }
            },LinearLayout.LayoutParams(dp(44),dp(44)))
            card.addView(header)
            val filters=LinearLayout(context).apply { setPadding(0,dp(10),0,dp(10)); gravity=Gravity.CENTER_VERTICAL }
            card.addView(filters)
            val rows=LinearLayout(context).apply { orientation=LinearLayout.VERTICAL }
            val scroll=ScrollView(context).apply { isFillViewport=false; isVerticalScrollBarEnabled=false; addView(rows) }
            card.addView(scroll,LinearLayout.LayoutParams(-1,dp(56)))
            val status=text("",12,color.muted).apply { visibility=View.GONE; setPadding(dp(4),dp(8),dp(4),dp(2)) }
            card.addView(status)
            val footer=LinearLayout(context).apply { gravity=Gravity.CENTER_VERTICAL; setPadding(dp(4),dp(10),dp(4),dp(2)) }
            val count=text("",11,color.muted)
            footer.addView(count,LinearLayout.LayoutParams(0,-2,1f))
            footer.addView(text("点选即填入",11,color.muted))
            card.addView(footer)
            var ready=false
            fun message(value:String,error:Boolean=false) {
                status.text=value;status.setTextColor(if(error)color.error else color.muted);status.visibility=View.VISIBLE
            }
            fun load(selected:String) {
                listJob?.cancel()
                filters.removeAllViews()
                (listOf("全部","收藏")+if(selected!="全部" && selected!="收藏")listOf(selected) else emptyList()).forEach { name ->
                    filters.addView(text(name,12,if(name==selected)color.accent else color.muted,name==selected).apply {
                        gravity=Gravity.CENTER;setPadding(dp(12),0,dp(12),0)
                        background=ripple(if(name==selected)color.tint else Color.TRANSPARENT,16,color.accent)
                        contentDescription="筛选$name";setOnClickListener { load(name) }
                    },LinearLayout.LayoutParams(-2,dp(36)).apply { marginEnd=dp(6) })
                }
                listJob=scope.launch {
                    try {
                        val phrases=QuickTextDatabase.get(context).phraseDao().observe("",selected).first()
                        if(panel!==frame)return@launch
                        rows.removeAllViews();status.visibility=View.GONE
                        count.text="${phrases.size} 条常用语"
                        scroll.layoutParams=scroll.layoutParams.apply { height=dp(if(phrases.isEmpty())96 else minOf(4,phrases.size)*56) }
                        if(phrases.isEmpty()) rows.addView(LinearLayout(context).apply {
                            orientation=LinearLayout.VERTICAL;gravity=Gravity.CENTER;setPadding(0,dp(16),0,dp(16))
                            addView(text("还没有常用语",14,color.text,true))
                            addView(text("在主界面添加后，即可在这里使用",11,color.muted).apply { setPadding(0,dp(6),0,0) })
                        },LinearLayout.LayoutParams(-1,dp(96)))
                        phrases.forEach { phrase ->
                            val row=LinearLayout(context).apply {
                                gravity=Gravity.CENTER_VERTICAL;setPadding(dp(12),0,dp(10),0)
                                background=ripple(color.row,14,color.accent)
                                contentDescription=phrase.title
                            }
                            row.addView(text(phrase.title,14,color.text,true).apply {
                                maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.END
                            },LinearLayout.LayoutParams(0,-2,1f))
                            row.addView(ImageView(context).apply {
                                setImageResource(com.quicktext.R.drawable.ic_panel_insert)
                                imageTintList=android.content.res.ColorStateList.valueOf(color.accent)
                                importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
                            },LinearLayout.LayoutParams(dp(16),dp(16)).apply { marginStart=dp(8) })
                            row.setOnClickListener {
                                if(!ready || panel!==frame || filling?.isActive==true)return@setOnClickListener
                                message("正在填充…")
                                filling=scope.launch {
                                    val success=try { service.fill(phrase.content) }
                                        catch(e:CancellationException){throw e}
                                        catch(e:Exception){if(panel===frame)message("服务暂不可用，请重试",true);return@launch}
                                    if(panel!==frame)return@launch
                                    if(success)hidePanel() else message(service.lastFailure.ifBlank { "未能确认结果，请检查输入框" },true)
                                }
                            }
                            rows.addView(row,LinearLayout.LayoutParams(-1,dp(50)).apply { bottomMargin=dp(6) })
                        }
                    }catch(e:CancellationException){throw e}
                    catch(e:Exception){if(panel===frame)message("暂时无法读取常用语",true)}
                }
            }
            panel = frame
            val (width, height) = screenSize()
            wm.addView(frame, params(minOf(dp(280), width-dp(40)), -2).apply {
                gravity = Gravity.TOP or Gravity.LEFT
                x = if (leftEdge) dp(18) else (width - this.width - dp(18)).coerceAtLeast(0)
                y = ((handleParams?.y ?: (heightRatio*height).toInt()) - dp(100)).coerceIn(dp(24), (height-dp(370)).coerceAtLeast(dp(24)))
            })
            load(category)
            card.alpha=0f;card.scaleX=.88f;card.scaleY=.92f
            card.translationX=if(leftEdge)-dp(24).toFloat() else dp(24).toFloat()
            card.post {
                if(panel!==frame)return@post
                card.pivotX=if(leftEdge)0f else card.width.toFloat();card.pivotY=dp(42).toFloat()
                card.animate().alpha(1f).scaleX(1f).scaleY(1f).translationX(0f)
                    .setDuration(220).setInterpolator(android.view.animation.PathInterpolator(.2f,0f,0f,1f))
                    .withEndAction { if(panel===frame){ready=true;card.importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_AUTO} }.start()
            }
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
    fun hidePanel(immediate:Boolean=false) {
        opening?.cancel();opening=null;listJob?.cancel();listJob=null
        closing?.let{val content=(it as? FrameLayout)?.getChildAt(0)?:it;content.animate().withEndAction(null).cancel();remove(it)};closing=null
        val current=panel?:return;panel=null
        val card=(current as? FrameLayout)?.getChildAt(0)?:current
        card.animate().withEndAction(null).cancel()
        card.importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        if(immediate){remove(current);return}
        closing=current
        card.animate().alpha(0f).scaleX(.92f).scaleY(.94f)
            .translationX(if(leftEdge)-dp(16).toFloat() else dp(16).toFloat())
            .setDuration(160).setInterpolator(android.view.animation.AccelerateInterpolator())
            .withEndAction{remove(current);if(closing===current)closing=null}.start()
    }
    fun toggle() { if (panel != null || opening?.isActive == true) hidePanel() else showPanel() }
    fun removeAll() { hidePanel(true); hideHandle(); scope.cancel() }
    private fun dp(v: Int) = (v * context.resources.displayMetrics.density).toInt()
}
