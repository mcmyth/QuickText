package com.quicktext

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.animation.animateColorAsState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.focus.onFocusChanged
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.Role
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.quicktext.accessibility.QuickTextAccessibilityService
import com.quicktext.data.Phrase
import com.quicktext.data.PhraseDao
import android.content.ClipboardManager
import androidx.lifecycle.ViewModelProvider

class MainActivity : ComponentActivity() {
    private val phraseModel by lazy { ViewModelProvider(this)[PhraseViewModel::class.java] }
    private val clipboard by lazy { getSystemService(ClipboardManager::class.java) }
    private var lastSeenClip: String? = null
    private val clipboardListener = ClipboardManager.OnPrimaryClipChangedListener { readClipboard() }

    override fun onStart() {
        super.onStart()
        clipboard.addPrimaryClipChangedListener(clipboardListener)
    }

    override fun onStop() {
        clipboard.removePrimaryClipChangedListener(clipboardListener)
        super.onStop()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) readClipboard()
    }

    private fun readClipboard() {
        if (!hasWindowFocus()) return
        val clip = clipboard.primaryClip ?: return
        val label = clip.description.label?.toString().orEmpty()
        if (clip.itemCount == 0 || label.startsWith("QuickText") ||
            clip.description.extras?.getBoolean("android.content.extra.IS_SENSITIVE") == true) return
        val text = clip.getItemAt(0).text?.toString() ?: return
        if (text == lastSeenClip) return
        lastSeenClip = text
        phraseModel.recordClipboard(text)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val dark = isSystemInDarkTheme()
            val colors = when {
                Build.VERSION.SDK_INT >= 31 && dark -> dynamicDarkColorScheme(this)
                Build.VERSION.SDK_INT >= 31 -> dynamicLightColorScheme(this)
                dark -> darkColorScheme(primary = Color(0xFFB3C5FF), secondary = Color(0xFFBFC6DC))
                else -> lightColorScheme(primary = Color(0xFF4262C5), secondary = Color(0xFF59617A), background = Color(0xFFF8F9FF), surface = Color(0xFFF8F9FF))
            }
            MaterialTheme(colorScheme = colors, shapes = Shapes(medium = RoundedCornerShape(16.dp), large = RoundedCornerShape(24.dp))) {
                QuickTextApp(phraseModel)
            }
        }
    }
    private fun accessibilitySettings() { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }

    @Composable private fun QuickTextApp(vm: PhraseViewModel) {
        var tab by rememberSaveable { mutableIntStateOf(0) }
        val phraseSaver = remember { listSaver<Phrase?, Any>(save = { p ->
            if (p == null) emptyList() else listOf(p.id,p.title,p.content,p.category,p.favorite,p.useCount,p.updatedAt)
        }, restore = { values -> if (values.isEmpty()) null else Phrase(values[0] as Long,values[1] as String,values[2] as String,values[3] as String,values[4] as Boolean,values[5] as Int,values[6] as Long) }) }
        var editing by rememberSaveable(stateSaver = phraseSaver) { mutableStateOf<Phrase?>(null) }
        var testing by rememberSaveable { mutableStateOf(false) }
        var managingCategories by rememberSaveable { mutableStateOf(false) }
        val service by ServiceRuntime.state.collectAsStateWithLifecycle()
        val modePrefs = remember { getSharedPreferences("fill_mode", MODE_PRIVATE) }
        var mode by remember { mutableStateOf(ServiceRuntime.selectedMode(this@MainActivity)) }
        val independent by com.quicktext.overlay.IndependentOverlayService.running.collectAsStateWithLifecycle()
        val rootStatus by vm.rootStatus.collectAsStateWithLifecycle()
        val overlayService = remember { Intent(this@MainActivity, com.quicktext.overlay.IndependentOverlayService::class.java) }
        var moduleActive by remember { mutableStateOf<Boolean?>(null) }
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        val monitorModule = mode == "LSPosed" || tab == 1
        LaunchedEffect(monitorModule, lifecycle) {
            if (monitorModule) {
                lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                    var misses = 0
                    while (true) {
                        if (com.quicktext.fill.SystemFillEngine.isModuleActive(this@MainActivity)) {
                            misses = 0
                            moduleActive = true
                        } else {
                            misses++
                            if (misses >= 2) moduleActive = false
                        }
                        kotlinx.coroutines.delay(3_000)
                    }
                }
            }
        }
        LaunchedEffect(mode, rootStatus) {
            when {
                mode != "Root" -> RootAccess.setEnabled(this@MainActivity, false)
                rootStatus == RootStatus.GRANTED -> RootAccess.setEnabled(this@MainActivity, true)
                rootStatus != RootStatus.UNCHECKED && rootStatus != RootStatus.CHECKING ->
                    RootAccess.setEnabled(this@MainActivity, false)
            }
        }
        fun selectMode(next: String) {
            if (mode == next) return
            com.quicktext.overlay.IndependentOverlayService.clearPanel()
            stopService(overlayService)
            RootAccess.setEnabled(this@MainActivity, next == "Root" && rootStatus == RootStatus.GRANTED)
            RootAccess.select(this@MainActivity, next == "Root")
            com.quicktext.fill.SystemFillEngine.select(this@MainActivity, next == "LSPosed")
            modePrefs.edit().putString("mode", next).apply()
            QuickTextAccessibilityService.instance?.updatePanelMode()
            mode = next
        }
        val editorCategories by vm.categories.collectAsStateWithLifecycle()
        val snackbar = remember { SnackbarHostState() }
        val error by vm.error.collectAsStateWithLifecycle()
        LaunchedEffect(error) { error?.let { snackbar.showSnackbar(it); vm.error.value = null } }
        val backupFeedback by vm.backupFeedback.collectAsStateWithLifecycle()
        LaunchedEffect(backupFeedback) {
            backupFeedback?.let {
                snackbar.showSnackbar(it)
                if (vm.backupFeedback.value == it) vm.backupFeedback.value = null
            }
        }
        var authorized by remember { mutableStateOf(false) }
        val owner = LocalLifecycleOwner.current
        DisposableEffect(owner) {
            fun refresh() {
                authorized = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
                    .orEmpty().split(':').any { it == "$packageName/${QuickTextAccessibilityService::class.java.name}" || it == "$packageName/.accessibility.QuickTextAccessibilityService" }
            }
            refresh()
            val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) refresh() }
            owner.lifecycle.addObserver(observer)
            val settingsObserver = object : android.database.ContentObserver(android.os.Handler(android.os.Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) { refresh() }
            }
            contentResolver.registerContentObserver(Settings.Secure.getUriFor(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES), false, settingsObserver)
            onDispose { owner.lifecycle.removeObserver(observer); contentResolver.unregisterContentObserver(settingsObserver) }
        }
        val rootReady = rootStatus == RootStatus.GRANTED ||
            (rootStatus == RootStatus.UNCHECKED && RootAccess.enabled(this@MainActivity))
        val active = when (mode) {
            "无障碍" -> service.connected
            "Root" -> rootReady && independent
            "LSPosed" -> moduleActive == true
            else -> false
        }
        val status = when (mode) {
            "无障碍" -> when {
                active -> "无障碍 · 已激活"
                authorized -> "无障碍 · 等待连接"
                else -> "无障碍 · 未启用"
            }
            "Root" -> when {
                active -> "Root · 已激活"
                !rootReady -> "Root · ${rootStatus.label}"
                else -> "Root · 面板未就绪"
            }
            "LSPosed" -> when {
                moduleActive == null -> "LSPosed · 正在检测模块"
                moduleActive == false -> "LSPosed · 模块未响应"
                else -> "LSPosed · 模块已激活"
            }
            else -> "尚未选择填充模式"
        }
        LaunchedEffect(mode, lifecycle) {
            if (mode == "LSPosed") {
                lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                    if (!com.quicktext.overlay.IndependentOverlayService.running.value &&
                        Settings.canDrawOverlays(this@MainActivity)) {
                        try {
                            startForegroundService(overlayService)
                        } catch (_: IllegalStateException) {
                            // The activity may no longer be eligible to start a foreground service.
                        }
                    }
                }
            }
        }
        val modeState = when {
            mode == "LSPosed" && active -> ModeState.Ready
            active -> ModeState.Active
            mode == "Root" && (rootReady || rootStatus == RootStatus.CHECKING) -> ModeState.Pending
            mode == "无障碍" && authorized -> ModeState.Pending
            else -> ModeState.Inactive
        }
        BackHandler(enabled = editing != null || testing || managingCategories) {
            editing = null
            testing = false
            managingCategories = false
        }
        Scaffold(
            snackbarHost = { SnackbarHost(snackbar) },
            bottomBar = {
                if (editing == null && !testing && !managingCategories) NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                    NavigationBarItem(selected = tab == 0, onClick = { tab = 0 }, icon = { Icon(Icons.AutoMirrored.Filled.List, null) }, label = { Text("常用语") })
                    NavigationBarItem(selected = tab == 1, onClick = { tab = 1 }, icon = { Icon(Icons.Default.Settings, null) }, label = { Text("设置") })
                }
            },
            floatingActionButton = {
                if (tab == 0 && editing == null && !testing && !managingCategories) ExtendedFloatingActionButton(onClick = { editing = Phrase("", "", "全部", false) }, icon = { Icon(Icons.Default.Add, null) }, text = { Text("新增常用语") }, modifier = Modifier.zIndex(2f).clearAndSetSemantics {
                    contentDescription = "新增常用语"; role = Role.Button
                    onClick { editing = Phrase("", "", "全部", false); true }
                })
            }
        ) { padding ->
            val route = if (editing != null) 2 else if (testing) 3 else if (managingCategories) 4 else tab
            AnimatedContent(targetState = route, transitionSpec = {
                if (initialState == 4 || targetState == 4) {
                    (fadeIn(tween(150)) togetherWith ExitTransition.None).using(null)
                } else {
                    (fadeIn(tween(160)) + slideInHorizontally(tween(160)) { it / 24 }) togetherWith fadeOut(tween(120))
                }
            }, label = "页面切换", modifier = Modifier.padding(padding).fillMaxSize()) { page ->
                when (page) {
                    2 -> editing?.let { p -> Editor(p, editorCategories, onBack = { editing = null }, onDelete = { vm.delete(p) { editing = null } }, onSave = { title, content, category ->
                        vm.save(p.id, title, content, category, p.favorite) { editing = null }
                    }) }
                    3 -> TestPage(vm, onBack = { testing = false })
                    1 -> SettingsPage(status, modeState, service, vm, mode, ::selectMode,
                        independent, rootReady, moduleActive, overlayService, onTest = { testing = true })
                    else -> Phrases(vm, status, modeState, managingCategories = page == 4,
                        onManageCategories = { managingCategories = it },
                        onSetup = { tab = 1 }, onEdit = { editing = it })
                }
            }
        }
    }

    @Composable private fun Phrases(
        vm: PhraseViewModel,
        status: String,
        modeState: ModeState,
        managingCategories: Boolean,
        onManageCategories: (Boolean) -> Unit,
        onSetup: () -> Unit,
        onEdit: (Phrase) -> Unit
    ) {
        val phrases by vm.phrases.collectAsStateWithLifecycle()
        val query by vm.query.collectAsStateWithLifecycle()
        val category by vm.category.collectAsStateWithLifecycle()
        val categories by vm.categories.collectAsStateWithLifecycle()
        val layout by vm.categoryDisplay.state.collectAsStateWithLifecycle()
        val sortedCategories = layout.sorted(categories)
        val visibleCategories = layout.visible(sortedCategories)
        LaunchedEffect(category, visibleCategories) {
            if (category !in visibleCategories) visibleCategories.firstOrNull()?.let { vm.category.value = it }
        }
        var selectedIds by remember(category, query) { mutableStateOf(setOf<Long>()) }
        var confirming by remember(category, query) { mutableStateOf(false) }
        var moving by remember(category, query) { mutableStateOf(false) }
        var movingPhraseId by rememberSaveable { mutableStateOf<Long?>(null) }
        var renaming by rememberSaveable { mutableStateOf<String?>(null) }
        var removingCategory by rememberSaveable { mutableStateOf<String?>(null) }
        var newCategoryName by rememberSaveable { mutableStateOf("") }
        val selectionMode = selectedIds.isNotEmpty()
        val canReorder = category == "全部" && query.isEmpty() && !selectionMode
        val haptics = LocalHapticFeedback.current
        fun toggleSelection(id: Long) {
            selectedIds = if (id in selectedIds) selectedIds - id else selectedIds + id
        }
        BackHandler(selectionMode) { selectedIds = emptySet() }
        if (moving) CategoryOptions("移动 ${selectedIds.size} 条常用语", listOf("全部") + categories, { moving = false }) { name ->
            moving = false
            vm.moveMany(selectedIds.toList(), name) { selectedIds = emptySet() }
        }
        movingPhraseId?.let { id ->
            CategoryOptions("调整分类", listOf("全部") + categories, { movingPhraseId = null }) { name ->
                vm.moveMany(listOf(id), name) { movingPhraseId = null }
            }
        }
        if (managingCategories) {
            CategoryManager(sortedCategories, visibleCategories.toSet(),
                onVisibility = { name, visible -> vm.categoryDisplay.setVisible(name, visible, sortedCategories) },
                onDismiss = { onManageCategories(false) }, onRename = { name ->
                newCategoryName = name
                renaming = name
            }, onRemove = { removingCategory = it }, onReorder = vm::reorderCategories)
        }
        removingCategory?.let { name ->
            AlertDialog(
                onDismissRequest = { removingCategory = null },
                title = { Text("删除分类？") },
                text = { Text("「$name」下的常用语会移到未分类，内容仍会保留。") },
                confirmButton = {
                    TextButton(
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                        onClick = {
                            removingCategory = null
                            vm.removeCategory(name) {}
                        }
                    ) { Text("删除分类") }
                },
                dismissButton = { TextButton(onClick = { removingCategory = null }) { Text("取消") } }
            )
        }
        renaming?.let { oldName ->
            val name = newCategoryName.trim()
            val validation = when {
                name in listOf("全部", "收藏", "未分类", PhraseDao.CLIPBOARD) -> "此名称由系统保留"
                categories.any { it != oldName && it.equals(name, ignoreCase = true) } -> "已有同名分类"
                else -> null
            }
            AlertDialog(
                onDismissRequest = { renaming = null },
                title = { Text("重命名分类") },
                text = {
                    OutlinedTextField(newCategoryName, { newCategoryName = it }, label = { Text("分类名称") },
                        singleLine = true, isError = validation != null,
                        supportingText = { Text(validation ?: "该分类下的所有词条都会同步更新") })
                },
                confirmButton = {
                    TextButton(enabled = name.isNotEmpty() && name != oldName && validation == null,
                        onClick = { vm.renameCategory(oldName, name) { renaming = null } }) { Text("保存") }
                },
                dismissButton = { TextButton(onClick = { renaming = null }) { Text("取消") } }
            )
        }
        if (managingCategories) return
        if (confirming) AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text("删除 ${selectedIds.size} 条常用语？") },
            text = { Text("删除后无法恢复。") },
            confirmButton = { TextButton(onClick = {
                confirming = false
                vm.deleteMany(selectedIds.toList()) { selectedIds = emptySet() }
            }) { Text("删除") } },
            dismissButton = { TextButton(onClick = { confirming = false }) { Text("取消") } }
        )
        var ordered by remember { mutableStateOf<List<Phrase>>(emptyList()) }
        var dragging by remember { mutableStateOf<Long?>(null) }
        var settling by remember { mutableStateOf<Long?>(null) }
        var awaitingOrder by remember(category, query) { mutableStateOf<List<Long>?>(null) }
        var dragDistance by remember { mutableFloatStateOf(0f) }
        val listState = rememberLazyListState()
        LaunchedEffect(phrases, awaitingOrder) {
            val pending = awaitingOrder ?: return@LaunchedEffect
            val actual = phrases.map { it.id }
            val actualIds = actual.toHashSet()
            val pendingIds = pending.toHashSet()
            if (pending.filter { it in actualIds } == actual.filter { it in pendingIds }) awaitingOrder = null
        }
        Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
            Spacer(Modifier.height(20.dp))
            Text("QuickText", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
            Text("常用表达，随手填入", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(20.dp))
            StatusCard(status, modeState, onSetup)
            Spacer(Modifier.height(20.dp))
            OutlinedTextField(query, { vm.query.value = it }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                placeholder = { Text("搜索标题或内容") }, leadingIcon = { Icon(Icons.Default.Search, null) },
                trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { vm.query.value = "" }) { Icon(Icons.Default.Close, "清空搜索") } }, shape = RoundedCornerShape(18.dp))
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    visibleCategories.forEach { item ->
                        FilterChip(selected = category == item, onClick = { vm.category.value = item },
                            label = { Text(CategoryDisplay.label(item)) })
                    }
                }
                IconButton(onClick = { onManageCategories(true) }) { Icon(Icons.Default.Settings, "分类管理") }
            }
            if (selectionMode) Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { selectedIds = emptySet() }) { Icon(Icons.Default.Close, "退出多选") }
                Text("已选 ${selectedIds.size} 条", Modifier.weight(1f))
                TextButton(onClick = { selectedIds = phrases.map { it.id }.toSet() }) { Text("全选") }
                TextButton(onClick = { moving = true }) { Text("移动分类") }
                IconButton(onClick = { confirming = true }) { Icon(Icons.Default.Delete, "删除所选", tint = MaterialTheme.colorScheme.error) }
            } else if (canReorder && phrases.size > 1) Text("拖动右侧手柄排序", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (phrases.isEmpty()) Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.AutoMirrored.Filled.List, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.height(12.dp))
                    Text(if (category == PhraseDao.CLIPBOARD && query.isBlank()) "暂无剪贴板记录" else if (query.isBlank()) "从第一条常用语开始" else "没有找到匹配的常用语", style = MaterialTheme.typography.titleMedium)
                    Text(if (category == PhraseDao.CLIPBOARD && query.isBlank()) "复制文字后打开 QuickText，即可记录" else if (query.isBlank()) "点击下方按钮，保存经常使用的文字" else "试试其他关键词", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else LazyColumn(state = listState, verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 100.dp)) {
                items(if (dragging != null || awaitingOrder != null) ordered else phrases, key = { it.id }) { phrase ->
                    val lifted = dragging == phrase.id
                    val moving = lifted || settling == phrase.id
                    val translation by animateFloatAsState(
                        if (lifted) dragDistance else 0f,
                        if (lifted) snap() else tween(160),
                        label = "拖动归位",
                        finishedListener = { if (!lifted && settling == phrase.id) settling = null }
                    )
                    val scale by animateFloatAsState(if (lifted) 1.045f else 1f, tween(150), label = "抬起缩放")
                    val shadow by animateDpAsState(if (lifted) 16.dp else 0.dp, tween(150), label = "抬起阴影")
                    val checked = phrase.id in selectedIds
                    val press = remember { MutableInteractionSource() }
                    val pressed by press.collectIsPressedAsState()
                    val color by animateColorAsState(when {
                        checked -> MaterialTheme.colorScheme.primaryContainer
                        pressed -> MaterialTheme.colorScheme.surfaceContainerHighest
                        else -> MaterialTheme.colorScheme.surfaceContainerLow
                    }, tween(100), label = "词条按压")
                    val shape = MaterialTheme.shapes.medium
                    Card(shape = shape, colors = CardDefaults.cardColors(containerColor = color),
                        modifier = Modifier.fillMaxWidth().zIndex(if (moving) 1f else 0f)
                            .animateItem(placementSpec = if (moving) null else androidx.compose.animation.core.spring())
                            .graphicsLayer {
                                scaleX = scale
                                scaleY = scale
                                shadowElevation = shadow.toPx()
                                this.shape = shape
                                translationY = if (lifted) dragDistance else translation
                            }) {
                        Row(Modifier.padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)
                                .semantics { if (selectionMode) selected = checked }
                                .combinedClickable(
                                    interactionSource = press,
                                    indication = null,
                                    onClick = { if (selectionMode) toggleSelection(phrase.id) else onEdit(phrase) },
                                    onLongClickLabel = "多选常用语",
                                    onLongClick = { toggleSelection(phrase.id) }
                                )) {
                                Text(phrase.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Spacer(Modifier.height(4.dp))
                                Text(phrase.content, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                            if (selectionMode) Checkbox(checked, { toggleSelection(phrase.id) })
                            else if (phrase.category != PhraseDao.CLIPBOARD) IconButton(onClick = { movingPhraseId = phrase.id }) {
                                Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_phrase_category),
                                    "调整分类", tint = MaterialTheme.colorScheme.primary)
                            }
                            if (canReorder) Icon(Icons.AutoMirrored.Filled.List, "拖动词条排序", modifier = Modifier.size(44.dp).pointerInput(phrase.id, canReorder, phrases, awaitingOrder) {
                                detectDragGestures(onDragStart = {
                                    if (awaitingOrder != null) return@detectDragGestures
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    ordered = phrases
                                    dragging = phrase.id
                                    dragDistance = 0f
                                }, onDragCancel = { dragging = null; dragDistance = 0f }, onDragEnd = {
                                    if (dragging != phrase.id) return@detectDragGestures
                                    val ids = ordered.map { it.id }
                                    settling = phrase.id.takeIf { dragDistance != 0f }
                                    if (ids != phrases.map { it.id }) {
                                        awaitingOrder = ids
                                        vm.reorder(ids) { awaitingOrder = null }
                                    }
                                    dragging = null
                                    dragDistance = 0f
                                }, onDrag = { change, amount ->
                                    if (dragging != phrase.id) return@detectDragGestures
                                    change.consume(); dragDistance += amount.y
                                    val from = ordered.indexOfFirst { it.id == phrase.id }
                                    val info = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == phrase.id }
                                    if (from >= 0 && info != null && info.index == from) {
                                        val center = info.offset + info.size / 2f + dragDistance
                                        val target = listState.layoutInfo.visibleItemsInfo.firstOrNull {
                                            it.key != phrase.id && center in it.offset.toFloat()..(it.offset + it.size).toFloat() &&
                                                if (it.index > from) center >= it.offset + it.size / 2f else center <= it.offset + it.size / 2f
                                        }
                                        val to = target?.index ?: -1
                                        if (target != null && to in ordered.indices && to != from) {
                                            val newOffset = if (to > from) target.offset + target.size - info.size else target.offset
                                            ordered = ordered.toMutableList().apply { add(to, removeAt(from)) }
                                            dragDistance -= newOffset - info.offset
                                        }
                                    }
                                })
                            }.padding(10.dp), tint = MaterialTheme.colorScheme.outline)
                        }
                    }
                }
            }
        }
    }
    @Composable private fun CategoryManager(
        categories: List<String>,
        visibleCategories: Set<String>,
        onVisibility: (String, Boolean) -> Unit,
        onDismiss: () -> Unit,
        onRename: (String) -> Unit,
        onRemove: (String) -> Unit,
        onReorder: (List<String>, () -> Unit) -> Unit
    ) {
        val listState = rememberLazyListState()
        val haptics = LocalHapticFeedback.current
        var reordered by remember { mutableStateOf<List<String>?>(null) }
        var dragging by remember { mutableStateOf<String?>(null) }
        var savingOrder by remember { mutableStateOf(false) }
        var offset by remember { mutableFloatStateOf(0f) }
        LaunchedEffect(categories, savingOrder) {
            if (savingOrder && reordered?.filter { it in categories } == categories.filter { it in reordered.orEmpty() }) {
                reordered = null
                savingOrder = false
            }
        }
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Surface(
                modifier = Modifier.widthIn(max = 640.dp).fillMaxSize(),
                color = MaterialTheme.colorScheme.background
            ) {
                Column(Modifier.fillMaxSize()) {
                    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
                        Row(
                            Modifier.fillMaxWidth().padding(start = 12.dp, end = 20.dp, top = 8.dp, bottom = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            FilledTonalIconButton(onClick = onDismiss) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回常用语")
                            }
                            Text("分类管理", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                        }
                    }
                    Text(
                        "拖动左侧手柄排序，点眼睛切换显示",
                        Modifier.padding(start = 24.dp, end = 24.dp, top = 16.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (categories.isEmpty()) {
                        Text("暂无自定义分类，可在编辑词条时添加。",
                            Modifier.padding(horizontal = 8.dp, vertical = 16.dp),
                            style = MaterialTheme.typography.bodyMedium)
                    } else {
                        LazyColumn(Modifier.weight(1f), state = listState,
                            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 24.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            val rows = reordered ?: categories
                            items(rows.size, key = { rows[it] }) { index ->
                                val name = rows[index]
                                val lifted = dragging == name
                                var pressed by remember { mutableStateOf(false) }
                                val rowColor by animateColorAsState(
                                    if (pressed || lifted) MaterialTheme.colorScheme.primaryContainer
                                    else MaterialTheme.colorScheme.surfaceContainer,
                                    tween(100), label = "分类按压"
                                )
                                val scale by animateFloatAsState(if (lifted) 1.015f else 1f, tween(150), label = "分类抬起")
                                val shadow by animateDpAsState(if (lifted) 12.dp else 0.dp, tween(150), label = "分类阴影")
                                val translation by animateFloatAsState(if (lifted) offset else 0f,
                                    if (lifted) snap() else tween(160), label = "分类归位")
                                val shape = MaterialTheme.shapes.medium
                                val canRename = name !in CategoryDisplay.builtIn
                                Surface(shape = shape, color = rowColor,
                                    modifier = Modifier.zIndex(if (lifted) 1f else 0f)
                                        .animateItem(placementSpec = if (lifted) null else androidx.compose.animation.core.spring())
                                        .graphicsLayer {
                                            this.shape = shape
                                            shadowElevation = shadow.toPx()
                                            scaleX = scale
                                            scaleY = scale
                                            translationY = if (lifted) offset else translation
                                        }) {
                                    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp)
                                        .clickable(enabled = canRename, onClickLabel = "重命名") { onRename(name) }
                                        .padding(horizontal = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically) {
                                        if (categories.size > 1) Icon(Icons.AutoMirrored.Filled.List, "拖动排序 ${CategoryDisplay.label(name)}",
                                            modifier = Modifier.size(44.dp).pointerInput(name) {
                                                awaitEachGesture {
                                                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                                    pressed = true
                                                    try {
                                                        do {
                                                            val event = awaitPointerEvent(PointerEventPass.Initial)
                                                        } while (event.changes.any { it.pressed })
                                                    } finally {
                                                        pressed = false
                                                    }
                                                }
                                            }.pointerInput(name, categories) {
                                                detectDragGestures(
                                                    onDragStart = {
                                                        if (!savingOrder) {
                                                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                            reordered = categories
                                                            dragging = name
                                                            offset = 0f
                                                        }
                                                    },
                                                    onDragCancel = {
                                                        if (dragging == name) {
                                                            dragging = null
                                                            reordered = null
                                                        }
                                                    },
                                                    onDragEnd = {
                                                        if (dragging == name) {
                                                            dragging = null
                                                            val order = reordered.orEmpty()
                                                            if (order == categories) reordered = null else {
                                                                savingOrder = true
                                                                onReorder(order) {
                                                                    reordered = null
                                                                    savingOrder = false
                                                                }
                                                            }
                                                        }
                                                    },
                                                    onDrag = { change, amount ->
                                                        if (dragging == name) {
                                                            change.consume()
                                                            offset += amount.y
                                                            val names = reordered.orEmpty()
                                                            val from = names.indexOf(name)
                                                            val visible = listState.layoutInfo.visibleItemsInfo
                                                            val current = visible.firstOrNull { it.key == name && it.index == from }
                                                            if (current != null) {
                                                                val center = current.offset + current.size / 2f + offset
                                                                val target = visible.firstOrNull {
                                                                    it.key != name && center >= it.offset && center <= it.offset + it.size &&
                                                                        if (it.index > current.index) center >= it.offset + it.size / 2f else center <= it.offset + it.size / 2f
                                                                }
                                                                if (target != null) {
                                                                    val newTop = if (target.index > current.index) target.offset + target.size - current.size else target.offset
                                                                    reordered = names.toMutableList().apply { add(target.index, removeAt(from)) }
                                                                    offset -= newTop - current.offset
                                                                }
                                                            }
                                                        }
                                                    }
                                                )
                                            }.padding(10.dp), tint = MaterialTheme.colorScheme.outline)
                                        else Spacer(Modifier.width(12.dp))
                                        val label = CategoryDisplay.label(name)
                                        val visible = name in visibleCategories
                                        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                                            color = if (visible) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        if (canRename) {
                                            IconButton(onClick = { onRename(name) }) {
                                                Icon(Icons.Default.Edit, "重命名 $label", Modifier.size(20.dp))
                                            }
                                            IconButton(onClick = { onRemove(name) }) {
                                                Icon(Icons.Default.Delete, "删除 $label", Modifier.size(20.dp),
                                                    tint = MaterialTheme.colorScheme.error)
                                            }
                                        }
                                        IconToggleButton(
                                            checked = visible,
                                            onCheckedChange = { onVisibility(name, it) },
                                            enabled = !visible || visibleCategories.size > 1,
                                            modifier = Modifier.semantics {
                                                contentDescription = if (visible) "隐藏 $label" else "显示 $label"
                                            }
                                        ) {
                                            val tint = LocalContentColor.current
                                            androidx.compose.foundation.Canvas(Modifier.size(20.dp)) {
                                                val w = size.width
                                                val h = size.height
                                                val outline = androidx.compose.ui.graphics.Path().apply {
                                                    moveTo(w * .08f, h * .5f)
                                                    cubicTo(w * .3f, h * .13f, w * .7f, h * .13f, w * .92f, h * .5f)
                                                    cubicTo(w * .7f, h * .87f, w * .3f, h * .87f, w * .08f, h * .5f)
                                                    close()
                                                }
                                                val stroke = 1.6.dp.toPx()
                                                drawPath(outline, tint, style = androidx.compose.ui.graphics.drawscope.Stroke(stroke))
                                                drawCircle(tint, radius = w * .115f)
                                                if (!visible) drawLine(
                                                    tint,
                                                    androidx.compose.ui.geometry.Offset(w * .13f, h * .13f),
                                                    androidx.compose.ui.geometry.Offset(w * .87f, h * .87f),
                                                    stroke, androidx.compose.ui.graphics.StrokeCap.Round
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable private fun CategoryOptions(title: String, options: List<String>, onDismiss: () -> Unit, onSelect: (String) -> Unit) {
        val categories = options.filterNot { it == "全部" }
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (categories.isEmpty()) {
                        Text("暂无自定义分类，可在编辑词条时添加。")
                    } else {
                        Column(
                            Modifier.heightIn(max = 248.dp).verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            categories.forEach { name ->
                                Surface(
                                    onClick = { onSelect(name) },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = MaterialTheme.shapes.medium,
                                    color = MaterialTheme.colorScheme.surfaceContainerHighest
                                ) {
                                    Row(
                                        Modifier.heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 8.dp),
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_phrase_category),
                                            null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                                        Text(name, style = MaterialTheme.typography.bodyLarge)
                                    }
                                }
                            }
                        }
                    }
                    if ("全部" in options) {
                        if (categories.isNotEmpty()) HorizontalDivider()
                        OutlinedButton(onClick = { onSelect("全部") }, modifier = Modifier.fillMaxWidth()) {
                            Text("移出分类（设为未分类）")
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = onDismiss) { Text("取消") } }
        )
    }

    private enum class ModeState {
        Active, Ready, Pending, Inactive
    }

    @Composable private fun modeCardColors(state: ModeState): CardColors {
        val colors = MaterialTheme.colorScheme
        val dark = isSystemInDarkTheme()
        val (background, foreground) = when (state) {
            ModeState.Active, ModeState.Ready ->
                if (dark) Color(0xFF123723) to Color(0xFFDDF8E5)
                else Color(0xFFDAF8E3) to Color(0xFF12331E)
            ModeState.Pending -> colors.tertiaryContainer to colors.onTertiaryContainer
            ModeState.Inactive -> colors.surfaceContainerLow to colors.onSurface
        }
        val animatedBackground by animateColorAsState(background, tween(240), label = "状态卡背景")
        val animatedForeground by animateColorAsState(foreground, tween(240), label = "状态卡文字")
        return CardDefaults.cardColors(containerColor = animatedBackground, contentColor = animatedForeground)
    }

    @Composable private fun ModeTitle(title: String, state: ModeState) {
        val colors = MaterialTheme.colorScheme
        val dotColor = when (state) {
            ModeState.Active, ModeState.Ready ->
                if (isSystemInDarkTheme()) Color(0xFF70DB91) else Color(0xFF168641)
            ModeState.Pending -> colors.onTertiaryContainer
            ModeState.Inactive -> colors.outline
        }
        val animatedDot by animateColorAsState(dotColor, tween(240), label = "状态圆点")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Surface(modifier = Modifier.size(7.dp), shape = RoundedCornerShape(50), color = animatedDot) {}
            Text(title, style = MaterialTheme.typography.titleMedium)
        }
    }

    @Composable private fun StatusCard(status: String, modeState: ModeState, onSetup: () -> Unit) {
        val active = modeState == ModeState.Active || modeState == ModeState.Ready
        Card(onClick = onSetup, colors = modeCardColors(modeState), modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(if (active) Icons.Default.CheckCircle else Icons.Default.Info, null)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ModeTitle(status, modeState)
                    Text(when (modeState) {
                        ModeState.Ready -> "点此查看面板与唤出设置"
                        ModeState.Active -> "在目标输入框中点白条选词"
                        else -> "前往设置查看启用步骤"
                    },
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }

    @Composable private fun SettingsPage(
        status: String,
        modeState: ModeState,
        state: ServiceState,
        vm: PhraseViewModel,
        mode: String,
        onModeChange: (String) -> Unit,
        independent: Boolean,
        rootReady: Boolean,
        moduleActive: Boolean?,
        overlayService: Intent,
        onTest: () -> Unit
    ) {
        val rootStatus by vm.rootStatus.collectAsStateWithLifecycle()
        var edgeHandle by remember {
            mutableStateOf(com.quicktext.overlay.IndependentOverlayService.edgeHandleEnabled(this@MainActivity))
        }
        var canOverlay by remember { mutableStateOf(Settings.canDrawOverlays(this@MainActivity)) }
        var retryPanel by remember { mutableStateOf(false) }
        var retryAttempt by remember { mutableIntStateOf(0) }
        LaunchedEffect(mode, moduleActive, independent, canOverlay, retryAttempt) {
            retryPanel = false
            if (mode == "LSPosed" && moduleActive == true && !independent && canOverlay) {
                kotlinx.coroutines.delay(1_500)
                retryPanel = true
            }
        }
        val owner = LocalLifecycleOwner.current
        DisposableEffect(owner) {
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) canOverlay = Settings.canDrawOverlays(this@MainActivity)
            }
            owner.lifecycle.addObserver(observer)
            onDispose { owner.lifecycle.removeObserver(observer) }
        }
        val backupBusy by vm.backupBusy.collectAsStateWithLifecycle()
        val exportBackup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
            uri?.let(vm::exportBackup)
        }
        val importBackup = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            uri?.let(vm::importBackup)
        }
        val clipLimit by vm.clipboardLimit.collectAsStateWithLifecycle()
        var limitEditor by rememberSaveable { mutableStateOf<String?>(null) }
        limitEditor?.let { draft ->
            val valid = draft.toIntOrNull()?.takeIf { it in 1..1000 }
            AlertDialog(onDismissRequest = { limitEditor = null }, title = { Text("剪贴板记录上限") },
                text = {
                    OutlinedTextField(draft, { limitEditor = it.filter(Char::isDigit).take(4) },
                        label = { Text("保留条数") }, singleLine = true,
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number),
                        supportingText = { Text("1–1000 条。超过上限时删除最早的记录。") })
                },
                confirmButton = { TextButton(enabled = valid != null, onClick = {
                    valid?.let(vm::updateClipboardLimit)
                    limitEditor = null
                }) { Text("保存") } },
                dismissButton = { TextButton(onClick = { limitEditor = null }) { Text("取消") } })
        }
        LazyColumn(contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            item { Text("设置", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold) }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    val activeMode = when {
                        modeState == ModeState.Active || modeState == ModeState.Ready -> mode
                        else -> null
                    }
                    val modeHeading = if (activeMode == null) "当前状态：未激活"
                        else "当前状态：$activeMode 已激活"
                    Text(modeHeading,
                        style = MaterialTheme.typography.titleMedium)
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (option in listOf("无障碍", "Root", "LSPosed")) {
                            val available = when (option) {
                                "无障碍" -> state.connected
                                "Root" -> rootReady
                                "LSPosed" -> moduleActive == true
                                else -> false
                            }
                            FilterChip(
                                selected = mode == option,
                                onClick = { onModeChange(option) },
                                label = { Text(option) },
                                leadingIcon = if (available) {
                                    {
                                        Surface(
                                            modifier = Modifier.size(7.dp),
                                            shape = RoundedCornerShape(50),
                                            color = if (isSystemInDarkTheme()) Color(0xFF70DB91) else Color(0xFF168641)
                                        ) {}
                                    }
                                } else null
                            )
                        }
                    }
                    Card(colors = modeCardColors(modeState)) {
                        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            ModeTitle(status, modeState)
                            when (mode) {
                                "无障碍" -> {
                                    Text(if (state.connected) "在目标输入框中点白条选词。"
                                        else "在系统设置中启用「QuickText 自动填充」。")
                                    TextButton(onClick = { accessibilitySettings() }) { Text("打开无障碍设置") }
                                }
                                "LSPosed" -> when {
                                    moduleActive == false ->
                                        Text("在 LSPosed 中启用 QuickText，作用域选择「系统框架」。")
                                    moduleActive == true && !canOverlay -> TextButton(onClick = {
                                        startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                            android.net.Uri.parse("package:$packageName")))
                                    }) { Text("授权悬浮窗") }
                                    independent && moduleActive == true -> Text(if (edgeHandle)
                                        "点边缘白条或用 Shell 命令唤出面板。" else "用下方 Shell 命令唤出面板。")
                                    retryPanel -> TextButton(onClick = {
                                        retryAttempt++
                                        try {
                                            startForegroundService(overlayService)
                                        } catch (_: IllegalStateException) {
                                            // Let the retry timer restore the action.
                                        }
                                    }) { Text("重试启动") }
                                }
                                "Root" -> {
                                    when {
                                        !rootReady -> {
                                            Text("在 Root 管理器中授权 QuickText。")
                                            TextButton(enabled = rootStatus != RootStatus.CHECKING, onClick = vm::requestRoot) {
                                                Text("检测并授权")
                                            }
                                        }
                                        else -> Text(if (independent) "在目标输入框中点白条选词。"
                                            else if (canOverlay) "启动独立面板。" else "允许 QuickText 显示悬浮窗。")
                                    }
                                    if (independent || rootReady) {
                                        TextButton(onClick = {
                                            when {
                                                independent -> stopService(overlayService)
                                                !canOverlay -> startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                                    android.net.Uri.parse("package:$packageName")))
                                                else -> startForegroundService(overlayService)
                                            }
                                        }) { Text(if (independent) "停止独立面板" else if (canOverlay) "启动独立面板" else "授权悬浮窗") }
                                    }
                                }
                                else -> Text("选择上方任一模式，按提示完成启用。")
                            }
                        }
                    }
                }
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("数据备份", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                        ListItem(
                            headlineContent = { Text("导出备份") },
                            supportingContent = { Text("保存常用语、分类及顺序为 JSON 文件") },
                            modifier = Modifier.clickable(enabled = !backupBusy) {
                                exportBackup.launch("QuickText-${java.time.LocalDate.now()}.json")
                            }
                        )
                        HorizontalDivider()
                        ListItem(
                            headlineContent = { Text("导入备份") },
                            supportingContent = { Text("合并 JSON 备份，跳过重复词条") },
                            modifier = Modifier.clickable(enabled = !backupBusy) {
                                importBackup.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
                            }
                        )
                        if (backupBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                }
            }
            item {
                Card(onClick = { limitEditor = clipLimit.toString() }, modifier = Modifier.fillMaxWidth()) {
                    ListItem(headlineContent = { Text("剪贴板记录上限") },
                        supportingContent = { Text("通过 LSPosed 系统框架记录复制过的文字") },
                        trailingContent = { Text("$clipLimit 条") })
                }
            }
            item { Text("运行与唤出", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary) }
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                    ListItem(headlineContent = { Text("边缘白条") }, supportingContent = { Text("长按后拖动，松开吸附最近的左右边缘") }, trailingContent = {
                        Switch(if (mode == "LSPosed") edgeHandle else state.handleVisible, onCheckedChange = { enabled ->
                            if (mode == "LSPosed") {
                                edgeHandle = enabled
                                com.quicktext.overlay.IndependentOverlayService.setEdgeHandleEnabled(this@MainActivity, enabled)
                            }
                            (if (mode == "无障碍") QuickTextAccessibilityService.overlay
                            else com.quicktext.overlay.IndependentOverlayService.controller)
                                ?.let { if (enabled) it.showHandle() else it.hideHandle() }
                        }, enabled = mode == "LSPosed" || (mode == "无障碍" && state.connected) || (mode == "Root" && independent))
                    })
                }
            }
            item { Card(onClick = onTest, modifier = Modifier.fillMaxWidth()) { ListItem(headlineContent = { Text("测试文字填充") }, supportingContent = { Text("检查中文、Emoji、光标与选区") }, leadingContent = { Icon(Icons.Default.Edit, null) }) } }
            item {
                Text("白条操作", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.height(8.dp))
                Text("单击：展开或收起面板\n横滑：向内或向外均可唤出\n长按约半秒：拖动位置，松开自动贴边\n位置自动记忆，关闭白条后仍可使用 Shell 唤出", style = MaterialTheme.typography.bodyMedium)
            }
            item {
                Text("Shell 唤出", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.height(8.dp))
                val command = "am broadcast -n com.quicktext/.receiver.CommandReceiver -a com.quicktext.COMMAND --es action show"
                Card(
                    onClick = {
                        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("QuickText Shell", command))
                        if (Build.VERSION.SDK_INT < 33) {
                            android.widget.Toast.makeText(this@MainActivity, "已复制命令", android.widget.Toast.LENGTH_SHORT).show()
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(command, style = MaterialTheme.typography.bodySmall,
                            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
                        Text("点击复制命令", style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
            item { Text("QuickText ${packageManager.getPackageInfo(packageName, 0).versionName} · 本地保存，无需联网", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable private fun Editor(phrase: Phrase, categories: List<String>, onBack: () -> Unit, onDelete: () -> Unit, onSave: (String, String, String) -> Unit) {
        var title by rememberSaveable(phrase.id) { mutableStateOf(phrase.title) }
        var content by rememberSaveable(phrase.id) { mutableStateOf(phrase.content) }
        var category by rememberSaveable(phrase.id) { mutableStateOf(if (phrase.category in listOf("全部", PhraseDao.CLIPBOARD)) "" else phrase.category) }
        var confirmingDelete by rememberSaveable { mutableStateOf(false) }
        if (confirmingDelete) AlertDialog(onDismissRequest = { confirmingDelete = false }, title = { Text("删除常用语？") }, text = { Text("删除后无法恢复。") }, confirmButton = { TextButton(onClick = { confirmingDelete = false; onDelete() }) { Text("删除") } }, dismissButton = { TextButton(onClick = { confirmingDelete = false }) { Text("取消") } })
        Column(Modifier.fillMaxSize().imePadding().padding(horizontal = 20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
                Text(if (phrase.id == 0L) "新增常用语" else "编辑常用语", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.weight(1f))
                if (phrase.id != 0L) IconButton(onClick = { confirmingDelete = true }) { Icon(Icons.Default.Delete, "删除常用语") }
            }
            Spacer(Modifier.height(16.dp))
            OutlinedTextField(title, { title = it }, label = { Text("标题（可选）") }, singleLine = true,
                placeholder = { Text("留空时从内容生成") }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp))
            Spacer(Modifier.height(16.dp))
            var categoryMenu by remember { mutableStateOf(false) }
            ExposedDropdownMenuBox(categoryMenu, onExpandedChange = { categoryMenu = it }) {
                OutlinedTextField(
                    category, { category = it },
                    label = { Text("分类（可选）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryEditable),
                    trailingIcon = {
                        ExposedDropdownMenuDefaults.TrailingIcon(
                            expanded = categoryMenu,
                            modifier = Modifier.menuAnchor(ExposedDropdownMenuAnchorType.SecondaryEditable)
                                .semantics { contentDescription = "选择已有分类" }
                        )
                    },
                    shape = RoundedCornerShape(16.dp),
                    isError = category.trim() in setOf("收藏", "剪贴板", PhraseDao.CLIPBOARD),
                    supportingText = { if (category.trim() in setOf("收藏", "剪贴板", PhraseDao.CLIPBOARD)) Text("此名称由系统保留") }
                )
                ExposedDropdownMenu(expanded = categoryMenu, onDismissRequest = { categoryMenu = false }) {
                    DropdownMenuItem(text = { Text("未分类") }, onClick = { category = ""; categoryMenu = false })
                    categories.forEach { name ->
                        DropdownMenuItem(text = { Text(name) }, onClick = { category = name; categoryMenu = false })
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            OutlinedTextField(content, { content = it }, label = { Text("填充内容") }, placeholder = { Text("输入要快速填入的文字…") }, modifier = Modifier.fillMaxWidth().weight(1f), shape = RoundedCornerShape(16.dp))
            Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.weight(1f))
                Button(enabled = content.isNotBlank() && category.trim() !in setOf("收藏", "剪贴板", PhraseDao.CLIPBOARD), onClick = { onSave(title, content, category.trim().ifEmpty { "全部" }) }) { Text("保存") }
            }
        }
    }
    @Composable private fun TestPage(vm: PhraseViewModel, onBack: () -> Unit) {
        var text by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue("甲乙丙")) }
        var editorFocused by remember { mutableStateOf(false) }
        var testingRoot by remember { mutableStateOf(false) }
        var rootResult by remember { mutableStateOf<String?>(null) }
        val rootStatus by vm.rootStatus.collectAsStateWithLifecycle()
        val scope = rememberCoroutineScope()
        Column(Modifier.fillMaxSize().imePadding().padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }; Text("测试文字填充", style = MaterialTheme.typography.titleLarge) }
            Text("点击下方输入框定位光标，再点击或横滑白条，选择常用语。也可以先选中一段文字测试替换。", style = MaterialTheme.typography.bodyMedium)
            OutlinedTextField(text, { text = it }, label = { Text("测试输入框") },
                modifier = Modifier.fillMaxWidth().onFocusChanged { editorFocused = it.isFocused },
                minLines = 3, shape = RoundedCornerShape(16.dp))
            TextButton(enabled = !testingRoot, onClick = { text = TextFieldValue("甲乙丙") }) { Text("重置测试文字") }
            if (rootStatus == RootStatus.GRANTED) {
                Button(enabled = editorFocused && !testingRoot, onClick = {
                    if (!hasWindowFocus() || !editorFocused) return@Button
                    val before = text
                    val sample = "Root 测试🙂\n第二行"
                    val expected = before.text.replaceRange(before.selection.min, before.selection.max, sample)
                    testingRoot = true
                    rootResult = null
                    scope.launch {
                        val label = "QuickText Root ${java.util.UUID.randomUUID()}"
                        var saved: android.content.ClipData? = null
                        var installed = false
                        try {
                            if (!hasWindowFocus() || !editorFocused) return@launch
                            saved = clipboard.primaryClip
                            val temporary = android.content.ClipData.newPlainText(label, sample)
                            temporary.description.extras = android.os.PersistableBundle().apply {
                                putBoolean("android.content.extra.IS_SENSITIVE", true)
                            }
                            clipboard.setPrimaryClip(temporary)
                            installed = true
                            val sent = RootAccess.paste()
                            for (attempt in 1..10) {
                                if (!sent || text.text == expected || !editorFocused) break
                                delay(35)
                            }
                            rootResult = if (sent && text.text == expected && editorFocused &&
                                text.selection.collapsed && text.selection.start == before.selection.min + sample.length)
                                "Root 粘贴通过，内容和光标位置正确"
                            else "未确认 Root 粘贴结果，请检查授权和测试输入框"
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            rootResult = "Root 粘贴测试失败"
                        } finally {
                            if (installed && hasWindowFocus() && clipboard.primaryClipDescription?.label?.toString() == label) {
                                saved?.let(clipboard::setPrimaryClip) ?: clipboard.clearPrimaryClip()
                            }
                            testingRoot = false
                        }
                    }
                }) { Text("测试 Root 辅助粘贴") }
                rootResult?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            }
        }
    }
}
