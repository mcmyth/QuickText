package com.quicktext

import com.quicktext.fill.SystemFillEngine.ModuleStatus

import com.quicktext.overlay.IndependentOverlayService
import android.content.Context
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
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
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

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguage.localizedContext(newBase))
    }

    private fun selectLanguage(language: AppLanguage) {
        if (language == AppLanguage.selected(this)) return
        AppLanguage.select(this, language)
        if (Build.VERSION.SDK_INT < 33) {
            QuickTextAccessibilityService.overlay?.onConfigurationChanged()
            IndependentOverlayService.controller?.onConfigurationChanged()
            recreate()
        }
    }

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
        val listCategory by vm.category.collectAsStateWithLifecycle()
        var mode by remember { mutableStateOf(ServiceRuntime.selectedMode(this@MainActivity)) }
        val independent by com.quicktext.overlay.IndependentOverlayService.running.collectAsStateWithLifecycle()
        val overlayService = remember { Intent(this@MainActivity, com.quicktext.overlay.IndependentOverlayService::class.java) }
        var moduleStatus by remember { mutableStateOf<ModuleStatus?>(null) }
        val moduleActive = moduleStatus?.let { it == ModuleStatus.READY || it == ModuleStatus.WAITING_INPUT }
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        val monitorModule = mode == "LSPosed" || tab == 1
        LaunchedEffect(monitorModule, lifecycle) {
            if (monitorModule) {
                lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                    var misses = 0
                    while (true) {
                        val detected = com.quicktext.fill.SystemFillEngine.moduleStatus(this@MainActivity)
                        if (detected != ModuleStatus.UNAVAILABLE) {
                            misses = 0
                            moduleStatus = detected
                        } else {
                            misses++
                            if (misses >= 2) moduleStatus = detected
                        }
                        kotlinx.coroutines.delay(3_000)
                    }
                }
            }
        }
        fun selectMode(next: String) {
            if (mode == next) return
            com.quicktext.overlay.IndependentOverlayService.clearPanel()
            stopService(overlayService)
            if (next != "LSPosed" && vm.category.value == PhraseDao.CLIPBOARD) {
                vm.category.value = "全部"
            }
            ServiceRuntime.selectMode(this@MainActivity, next)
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
        val active = when (mode) {
            "无障碍" -> service.connected
            "LSPosed" -> moduleActive == true
            else -> false
        }
        val status = when (mode) {
            "无障碍" -> when {
                active -> getString(R.string.accessibility_active)
                authorized -> getString(R.string.accessibility_connecting)
                else -> getString(R.string.accessibility_inactive)
            }
            "LSPosed" -> when (moduleStatus) {
                null -> getString(R.string.lsposed_checking)
                ModuleStatus.UNAVAILABLE -> getString(R.string.lsposed_offline)
                ModuleStatus.RESTART_REQUIRED -> getString(R.string.lsposed_restart)
                ModuleStatus.WAITING_INPUT -> getString(R.string.lsposed_focus)
                ModuleStatus.READY -> getString(R.string.lsposed_ready)
            }
            else -> getString(R.string.no_fill_mode)
        }
        LaunchedEffect(mode, service.connected, lifecycle) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                BackgroundSettings.applyRecents(this@MainActivity)
                BackgroundSettings.syncService(this@MainActivity)
            }
        }
        val modeState = when {
            mode == "LSPosed" && active -> ModeState.Ready
            active -> ModeState.Active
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
                AnimatedVisibility(
                    visible = editing == null && !testing && !managingCategories,
                    enter = expandVertically(tween(180)) + fadeIn(tween(160)),
                    exit = shrinkVertically(tween(150)) + fadeOut(tween(90))
                ) {
                    NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                        NavigationBarItem(selected = tab == 0, onClick = { tab = 0 }, icon = { Icon(Icons.AutoMirrored.Filled.List, null) }, label = { Text(getString(R.string.phrases)) })
                        NavigationBarItem(selected = tab == 1, onClick = { tab = 1 }, icon = { Icon(Icons.Default.Settings, null) }, label = { Text(getString(R.string.settings)) })
                    }
                }
            },
            floatingActionButton = {
                if (tab == 0 && listCategory != PhraseDao.CLIPBOARD && editing == null && !testing && !managingCategories) ExtendedFloatingActionButton(onClick = { editing = Phrase("", "", "全部", false) }, icon = { Icon(Icons.Default.Add, null) }, text = { Text(getString(R.string.add_phrase)) }, modifier = Modifier.zIndex(2f).clearAndSetSemantics {
                    contentDescription = getString(R.string.add_phrase); role = Role.Button
                    onClick { editing = Phrase("", "", "全部", false); true }
                })
            }
        ) { padding ->
            val route = if (editing != null) 2 else if (testing) 3 else if (managingCategories) 4 else tab
            AnimatedContent(targetState = route to editing, contentKey = { it.first }, transitionSpec = {
                if (initialState.first == 2 || targetState.first == 2) {
                    // Let the outgoing text disappear before the next page becomes readable.
                    (fadeIn(tween(155, delayMillis = 75)) togetherWith fadeOut(tween(75))).using(null)
                } else if (initialState.first == 4 || targetState.first == 4) {
                    (fadeIn(tween(150)) togetherWith ExitTransition.None).using(null)
                } else {
                    (fadeIn(tween(160)) + slideInHorizontally(tween(160)) { it / 24 }) togetherWith fadeOut(tween(120))
                }
            }, label = getString(R.string.page_transition), modifier = Modifier.padding(padding).fillMaxSize()) { (page, pagePhrase) ->
                when (page) {
                    2 -> pagePhrase?.let { p -> Editor(p, editorCategories, onBack = { editing = null }, onDelete = { vm.delete(p) { editing = null } }, onSave = { title, content, category ->
                        val saveId = if (p.category == PhraseDao.CLIPBOARD) 0L else p.id
                        vm.save(saveId, title, content, category, p.favorite) { editing = null }
                    }) }
                    3 -> TestPage(onBack = { testing = false })
                    1 -> SettingsPage(status, modeState, service, vm, mode, ::selectMode,
                        independent, moduleActive, moduleStatus, overlayService, onTest = { testing = true })
                    else -> Phrases(vm, status, modeState, clipboardAvailable = mode == "LSPosed", managingCategories = page == 4,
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
        clipboardAvailable: Boolean,
        managingCategories: Boolean,
        onManageCategories: (Boolean) -> Unit,
        onSetup: () -> Unit,
        onEdit: (Phrase) -> Unit
    ) {
        val phraseList by vm.phraseList.collectAsStateWithLifecycle()
        val query by vm.query.collectAsStateWithLifecycle()
        val category by vm.category.collectAsStateWithLifecycle()
        val displayList = if (!clipboardAvailable && category == PhraseDao.CLIPBOARD) {
            PhraseViewModel.PhraseList(PhraseDao.CLIPBOARD, emptyList())
        } else phraseList
        val phrases = displayList.items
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
        val history = category == PhraseDao.CLIPBOARD
        val selectionMode = selectedIds.isNotEmpty()
        val canReorder = category == "全部" && query.isEmpty() && !selectionMode
        val haptics = LocalHapticFeedback.current
        fun toggleSelection(id: Long) {
            selectedIds = if (id in selectedIds) selectedIds - id else selectedIds + id
        }
        BackHandler(selectionMode) { selectedIds = emptySet() }
        if (moving) CategoryOptions(getString(R.string.move_phrases, selectedIds.size), listOf("全部") + categories, { moving = false }) { name ->
            moving = false
            vm.moveMany(selectedIds.toList(), name) { selectedIds = emptySet() }
        }
        movingPhraseId?.let { id ->
            CategoryOptions(getString(R.string.change_category), listOf("全部") + categories, { movingPhraseId = null }) { name ->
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
                title = { Text(getString(R.string.delete_category_question)) },
                text = { Text(getString(R.string.remove_category_explanation)) },
                confirmButton = {
                    TextButton(
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                        onClick = {
                            removingCategory = null
                            vm.removeCategory(name) {}
                        }
                    ) { Text(getString(R.string.delete_category)) }
                },
                dismissButton = { TextButton(onClick = { removingCategory = null }) { Text(getString(R.string.cancel)) } }
            )
        }
        renaming?.let { oldName ->
            val name = newCategoryName.trim()
            val validation = when {
                name in listOf("全部", "收藏", "未分类", PhraseDao.CLIPBOARD) -> getString(R.string.reserved_category)
                categories.any { it != oldName && it.equals(name, ignoreCase = true) } -> getString(R.string.duplicate_category)
                else -> null
            }
            AlertDialog(
                onDismissRequest = { renaming = null },
                title = { Text(getString(R.string.rename_category)) },
                text = {
                    OutlinedTextField(newCategoryName, { newCategoryName = it }, label = { Text(getString(R.string.category_name)) },
                        singleLine = true, isError = validation != null,
                        supportingText = { Text(validation ?: getString(R.string.rename_category_description)) })
                },
                confirmButton = {
                    TextButton(enabled = name.isNotEmpty() && name != oldName && validation == null,
                        onClick = { vm.renameCategory(oldName, name) { renaming = null } }) { Text(getString(R.string.save)) }
                },
                dismissButton = { TextButton(onClick = { renaming = null }) { Text(getString(R.string.cancel)) } }
            )
        }
        if (managingCategories) return
        if (confirming) AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text(if (history) getString(R.string.delete_selected_clips, selectedIds.size) else getString(R.string.delete_selected_phrases, selectedIds.size)) },
            text = { Text(getString(R.string.permanent_delete)) },
            confirmButton = { TextButton(onClick = {
                confirming = false
                vm.deleteMany(selectedIds.toList()) { selectedIds = emptySet() }
            }) { Text(getString(R.string.delete)) } },
            dismissButton = { TextButton(onClick = { confirming = false }) { Text(getString(R.string.cancel)) } }
        )
        var ordered by remember { mutableStateOf<List<Phrase>>(emptyList()) }
        var dragging by remember { mutableStateOf<Long?>(null) }
        var settling by remember { mutableStateOf<Long?>(null) }
        var awaitingOrder by remember(category, query) { mutableStateOf<List<Long>?>(null) }
        var dragDistance by remember { mutableFloatStateOf(0f) }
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
            Spacer(Modifier.height(20.dp))
            StatusCard(status, modeState, onSetup)
            Spacer(Modifier.height(20.dp))
            OutlinedTextField(query, { vm.query.value = it }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                placeholder = { Text(getString(R.string.search_title_or_content)) }, leadingIcon = { Icon(Icons.Default.Search, null) },
                trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { vm.query.value = "" }) { Icon(Icons.Default.Close, getString(R.string.clear_search)) } }, shape = RoundedCornerShape(18.dp))
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    visibleCategories.forEach { item ->
                        FilterChip(selected = category == item, onClick = { vm.category.value = item },
                            label = { Text(CategoryDisplay.label(this@MainActivity, item)) })
                    }
                }
                IconButton(onClick = { onManageCategories(true) }) { Icon(Icons.Default.Settings, getString(R.string.manage_categories)) }
            }
            if (selectionMode) Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { selectedIds = emptySet() }) { Icon(Icons.Default.Close, getString(R.string.exit_selection)) }
                Text(getString(R.string.selected_count, selectedIds.size), Modifier.weight(1f))
                TextButton(onClick = { selectedIds = phrases.map { it.id }.toSet() }) { Text(getString(R.string.select_all)) }
                if (!history) TextButton(onClick = { moving = true }) { Text(getString(R.string.move_category)) }
                IconButton(onClick = { confirming = true }) { Icon(Icons.Default.Delete, getString(R.string.delete_selected), tint = MaterialTheme.colorScheme.error) }
            } else if (history && phrases.isNotEmpty()) Text(getString(R.string.clipboard_selection_hint), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            else if (canReorder && phrases.size > 1) Text(getString(R.string.drag_phrase_hint), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            AnimatedContent(
                targetState = displayList,
                contentKey = { it.category },
                modifier = Modifier.fillMaxWidth().weight(1f),
                transitionSpec = {
                    (fadeIn(tween(200)) + slideInVertically(tween(200)) { height -> height / 32 })
                        .togetherWith(fadeOut(tween(120))).using(null)
                },
                label = getString(R.string.category_transition)
            ) { shown ->
                if (shown.category == PhraseDao.CLIPBOARD && !clipboardAvailable) {
                    Box(Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) {
                        Text(
                            getString(R.string.clipboard_unavailable_in_accessibility),
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )
                    }
                    return@AnimatedContent
                }
                val phrases = shown.items
                val listState = rememberLazyListState()
                if (phrases.isEmpty()) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.AutoMirrored.Filled.List, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.height(12.dp))
                        Text(if (shown.category == PhraseDao.CLIPBOARD && query.isBlank()) getString(R.string.no_clipboard_items) else if (query.isBlank()) getString(R.string.no_phrases) else getString(R.string.no_matching_phrases), style = MaterialTheme.typography.titleMedium)
                        Text(if (shown.category == PhraseDao.CLIPBOARD && query.isBlank()) getString(R.string.clipboard_empty_hint) else if (query.isBlank()) getString(R.string.add_phrase_hint) else getString(R.string.search_empty_hint), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else LazyColumn(state = listState, verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 100.dp)) {
                    items(if (dragging != null || awaitingOrder != null) ordered else phrases, key = { it.id }) { phrase ->
                        val lifted = dragging == phrase.id
                        val moving = lifted || settling == phrase.id
                        val translation by animateFloatAsState(
                            if (lifted) dragDistance else 0f,
                            if (lifted) snap() else tween(160),
                            label = getString(R.string.drag_reset),
                            finishedListener = { if (!lifted && settling == phrase.id) settling = null }
                        )
                        val scale by animateFloatAsState(if (lifted) 1.045f else 1f, tween(150), label = getString(R.string.lift_scale))
                        val shadow by animateDpAsState(if (lifted) 16.dp else 0.dp, tween(150), label = getString(R.string.lift_shadow))
                        val checked = phrase.id in selectedIds
                        val press = remember { MutableInteractionSource() }
                        val pressed by press.collectIsPressedAsState()
                        val color by animateColorAsState(when {
                            checked -> MaterialTheme.colorScheme.primaryContainer
                            pressed -> MaterialTheme.colorScheme.surfaceContainerHighest
                            else -> MaterialTheme.colorScheme.surfaceContainerLow
                        }, tween(100), label = getString(R.string.phrase_press))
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
                                        onLongClickLabel = if (history) getString(R.string.select_clipboard_item) else getString(R.string.select_phrases),
                                        onLongClick = { toggleSelection(phrase.id) }
                                    )) {
                                    Text(phrase.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Spacer(Modifier.height(4.dp))
                                    Text(phrase.content, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                                if (selectionMode) Checkbox(checked, { toggleSelection(phrase.id) })
                                else if (phrase.category != PhraseDao.CLIPBOARD) IconButton(onClick = { movingPhraseId = phrase.id }) {
                                    Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_phrase_category),
                                        getString(R.string.change_category), tint = MaterialTheme.colorScheme.primary)
                                }
                                if (canReorder) Icon(Icons.AutoMirrored.Filled.List, getString(R.string.reorder_phrase), modifier = Modifier.size(44.dp).pointerInput(phrase.id, canReorder, phrases, awaitingOrder) {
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
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, getString(R.string.back_to_phrases))
                            }
                            Text(getString(R.string.manage_categories), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                        }
                    }
                    Text(
                        getString(R.string.manage_categories_hint),
                        Modifier.padding(start = 24.dp, end = 24.dp, top = 16.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (categories.isEmpty()) {
                        Text(getString(R.string.no_custom_categories),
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
                                    tween(100), label = getString(R.string.category_press)
                                )
                                val scale by animateFloatAsState(if (lifted) 1.015f else 1f, tween(150), label = getString(R.string.category_lift))
                                val shadow by animateDpAsState(if (lifted) 12.dp else 0.dp, tween(150), label = getString(R.string.category_shadow))
                                val translation by animateFloatAsState(if (lifted) offset else 0f,
                                    if (lifted) snap() else tween(160), label = getString(R.string.category_reset))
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
                                        .clickable(enabled = canRename, onClickLabel = getString(R.string.rename)) { onRename(name) }
                                        .padding(horizontal = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically) {
                                        if (categories.size > 1) Icon(Icons.AutoMirrored.Filled.List, getString(R.string.reorder_named_category, CategoryDisplay.label(this@MainActivity, name)),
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
                                        val label = CategoryDisplay.label(this@MainActivity, name)
                                        val visible = name in visibleCategories
                                        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                                            color = if (visible) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        if (canRename) {
                                            IconButton(onClick = { onRename(name) }) {
                                                Icon(Icons.Default.Edit, getString(R.string.rename_named_category, label), Modifier.size(20.dp))
                                            }
                                            IconButton(onClick = { onRemove(name) }) {
                                                Icon(Icons.Default.Delete, getString(R.string.delete_named_category, label), Modifier.size(20.dp),
                                                    tint = MaterialTheme.colorScheme.error)
                                            }
                                        }
                                        IconToggleButton(
                                            checked = visible,
                                            onCheckedChange = { onVisibility(name, it) },
                                            enabled = !visible || visibleCategories.size > 1,
                                            modifier = Modifier.semantics {
                                                contentDescription = if (visible) getString(R.string.hide_named_category, label) else getString(R.string.show_named_category, label)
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
                        Text(getString(R.string.no_custom_categories))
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
                                        Text(CategoryDisplay.label(this@MainActivity, name), style = MaterialTheme.typography.bodyLarge)
                                    }
                                }
                            }
                        }
                    }
                    if ("全部" in options) {
                        if (categories.isNotEmpty()) HorizontalDivider()
                        OutlinedButton(onClick = { onSelect("全部") }, modifier = Modifier.fillMaxWidth()) {
                            Text(getString(R.string.remove_from_category))
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = onDismiss) { Text(getString(R.string.cancel)) } }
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
        val animatedBackground by animateColorAsState(background, tween(240), label = getString(R.string.status_background))
        val animatedForeground by animateColorAsState(foreground, tween(240), label = getString(R.string.status_foreground))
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
        val animatedDot by animateColorAsState(dotColor, tween(240), label = getString(R.string.status_dot))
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
                        ModeState.Ready -> getString(R.string.overlay_settings)
                        ModeState.Active -> getString(R.string.tap_handle_hint)
                        else -> getString(R.string.setup_hint)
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
        moduleActive: Boolean?,
        moduleStatus: ModuleStatus?,
        overlayService: Intent,
        onTest: () -> Unit
    ) {
        var edgeHandle by remember {
            mutableStateOf(com.quicktext.overlay.IndependentOverlayService.edgeHandleEnabled(this@MainActivity))
        }
        var keyboardOnly by remember {
            mutableStateOf(com.quicktext.overlay.IndependentOverlayService.keyboardOnly(this@MainActivity))
        }
        val command = "am broadcast -n com.quicktext/.receiver.CommandReceiver -a com.quicktext.COMMAND --es action show"
        fun copyShellCommand() {
            clipboard.setPrimaryClip(android.content.ClipData.newPlainText("QuickText Shell", command))
            if (Build.VERSION.SDK_INT < 33) {
                android.widget.Toast.makeText(this@MainActivity, getString(R.string.command_copied), android.widget.Toast.LENGTH_SHORT).show()
            }
        }
        val backgroundContext = this@MainActivity
        var hideRecents by remember { mutableStateOf(BackgroundSettings.enabled(backgroundContext, BackgroundSettings.Option.HideRecents)) }
        var keepAlive by remember { mutableStateOf(BackgroundSettings.enabled(backgroundContext, BackgroundSettings.Option.KeepAlive)) }
        var startOnBoot by remember { mutableStateOf(BackgroundSettings.enabled(backgroundContext, BackgroundSettings.Option.StartOnBoot)) }
        fun setKeepAlive(enabled: Boolean) {
            keepAlive = enabled
            BackgroundSettings.set(backgroundContext, BackgroundSettings.Option.KeepAlive, enabled)
            BackgroundSettings.syncService(backgroundContext)
        }
        val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
            setKeepAlive(it)
        }
        fun refreshEdgeHandle() {
            QuickTextAccessibilityService.overlay?.refreshHandleVisibility()
            com.quicktext.overlay.IndependentOverlayService.controller?.refreshHandleVisibility()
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
        val language = AppLanguage.selected(this)
        var choosingLanguage by remember { mutableStateOf(false) }
        if (choosingLanguage) {
            AlertDialog(
                onDismissRequest = { choosingLanguage = false },
                title = { Text(getString(R.string.app_language)) },
                text = {
                    Column(Modifier.selectableGroup()) {
                        AppLanguage.entries.forEach { option ->
                            Row(
                                Modifier.fillMaxWidth().selectable(
                                    selected = option == language,
                                    role = Role.RadioButton,
                                    onClick = {
                                        choosingLanguage = false
                                        selectLanguage(option)
                                    }
                                ).padding(vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(selected = option == language, onClick = null)
                                Spacer(Modifier.width(12.dp))
                                Text(getString(option.label))
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { choosingLanguage = false }) { Text(getString(R.string.cancel)) }
                }
            )
        }
        val clipLimit by vm.clipboardLimit.collectAsStateWithLifecycle()
        var limitEditor by rememberSaveable { mutableStateOf<String?>(null) }
        limitEditor?.takeIf { mode == "LSPosed" }?.let { draft ->
            val valid = draft.toIntOrNull()?.takeIf { it in 1..1000 }
            AlertDialog(onDismissRequest = { limitEditor = null }, title = { Text(getString(R.string.clipboard_limit)) },
                text = {
                    OutlinedTextField(draft, { limitEditor = it.filter(Char::isDigit).take(4) },
                        label = { Text(getString(R.string.items_to_keep)) }, singleLine = true,
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number),
                        supportingText = { Text(getString(R.string.clipboard_limit_hint)) })
                },
                confirmButton = { TextButton(enabled = valid != null, onClick = {
                    valid?.let(vm::updateClipboardLimit)
                    limitEditor = null
                }) { Text(getString(R.string.save)) } },
                dismissButton = { TextButton(onClick = { limitEditor = null }) { Text(getString(R.string.cancel)) } })
        }
        LazyColumn(contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            item { Text(getString(R.string.settings), style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold) }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    val activeMode = when {
                        modeState == ModeState.Active || modeState == ModeState.Ready -> mode
                        else -> null
                    }
                    val modeHeading = when {
                        mode == "LSPosed" -> getString(R.string.current_status, status.substringAfter(" · "))
                        activeMode == null -> getString(R.string.current_inactive)
                        else -> getString(R.string.current_active, if (activeMode == "无障碍") getString(R.string.accessibility_mode) else activeMode)
                    }
                    Text(modeHeading,
                        style = MaterialTheme.typography.titleMedium)
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (option in listOf("无障碍", "LSPosed")) {
                            val available = when (option) {
                                "无障碍" -> state.connected
                                "LSPosed" -> moduleActive == true
                                else -> false
                            }
                            FilterChip(
                                selected = mode == option,
                                onClick = { onModeChange(option) },
                                label = { Text(if (option == "无障碍") getString(R.string.accessibility_mode) else option) },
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
                                    Text(if (state.connected) getString(R.string.tap_handle_instruction)
                                        else getString(R.string.enable_accessibility_hint))
                                    TextButton(onClick = { accessibilitySettings() }) { Text(getString(R.string.open_accessibility_settings)) }
                                }
                                "LSPosed" -> when {
                                    moduleStatus == ModuleStatus.RESTART_REQUIRED ->
                                        Text(getString(R.string.restart_lsposed_hint))
                                    moduleActive == false ->
                                        Text(getString(R.string.enable_lsposed_hint))
                                    moduleActive == true && !canOverlay -> TextButton(onClick = {
                                        startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                            android.net.Uri.parse("package:$packageName")))
                                    }) { Text(getString(R.string.grant_overlay_permission)) }
                                    independent && moduleActive == true -> {
                                        Text(if (edgeHandle) getString(R.string.open_panel_hint) else getString(R.string.open_panel_shell_hint))
                                        TextButton(onClick = ::copyShellCommand) { Text(getString(R.string.copy_shell_command)) }
                                    }
                                    retryPanel -> TextButton(onClick = {
                                        retryAttempt++
                                        try {
                                            startForegroundService(overlayService)
                                        } catch (_: IllegalStateException) {
                                            // Let the retry timer restore the action.
                                        }
                                    }) { Text(getString(R.string.retry_start)) }
                                }
                                else -> Text(getString(R.string.choose_fill_mode))
                            }
                        }
                    }
                }
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(getString(R.string.backup), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                        ListItem(
                            headlineContent = { Text(getString(R.string.export_backup)) },
                            supportingContent = { Text(getString(R.string.backup_contents)) },
                            modifier = Modifier.clickable(enabled = !backupBusy) {
                                exportBackup.launch("QuickText-${java.time.LocalDate.now()}.json")
                            }
                        )
                        HorizontalDivider()
                        ListItem(
                            headlineContent = { Text(getString(R.string.import_backup)) },
                            supportingContent = { Text(getString(R.string.import_description)) },
                            modifier = Modifier.clickable(enabled = !backupBusy) {
                                importBackup.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
                            }
                        )
                        if (backupBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                }
            }
            item {
                when (mode) {
                    "LSPosed" -> Card(onClick = { limitEditor = clipLimit.toString() }, modifier = Modifier.fillMaxWidth()) {
                        ListItem(headlineContent = { Text(getString(R.string.clipboard_limit)) },
                            trailingContent = { Text(getString(R.string.clipboard_limit_value, clipLimit)) })
                    }
                    "无障碍" -> Card(Modifier.fillMaxWidth()) {
                        ListItem(
                            headlineContent = { Text(getString(R.string.clipboard)) },
                            supportingContent = { Text(getString(R.string.clipboard_unavailable_in_accessibility)) }
                        )
                    }
                }
            }
            item { Text(getString(R.string.launch_settings), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary) }
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                    ListItem(headlineContent = { Text(getString(R.string.edge_handle)) }, supportingContent = { Text(getString(R.string.edge_handle_hint)) }, trailingContent = {
                        Switch(edgeHandle, onCheckedChange = { enabled ->
                            edgeHandle = enabled
                            com.quicktext.overlay.IndependentOverlayService.setEdgeHandleEnabled(this@MainActivity, enabled)
                            refreshEdgeHandle()
                        })
                    })
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                    ListItem(
                        headlineContent = { Text(getString(R.string.keyboard_only_handle)) },
                        supportingContent = { Text(getString(R.string.hidden_handle_hint)) },
                        trailingContent = {
                            Switch(keyboardOnly, enabled = edgeHandle, onCheckedChange = { enabled ->
                                keyboardOnly = enabled
                                com.quicktext.overlay.IndependentOverlayService.setKeyboardOnly(this@MainActivity, enabled)
                                refreshEdgeHandle()
                            })
                        }
                    )
                }
            }
            item { Text(getString(R.string.background_settings), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary) }
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                    ListItem(
                        headlineContent = { Text(getString(R.string.hide_from_recents)) },
                        trailingContent = {
                            Switch(hideRecents, onCheckedChange = {
                                hideRecents = it
                                BackgroundSettings.set(backgroundContext, BackgroundSettings.Option.HideRecents, it)
                                BackgroundSettings.applyRecents(backgroundContext)
                            })
                        }
                    )
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                    ListItem(
                        headlineContent = { Text(getString(R.string.persistent_notification)) },
                        supportingContent = { Text(getString(R.string.persistent_notification_hint)) },
                        trailingContent = {
                            Switch(keepAlive, onCheckedChange = { enabled ->
                                if (enabled && Build.VERSION.SDK_INT >= 33 &&
                                    checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                                    notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                                } else setKeepAlive(enabled)
                            })
                        }
                    )
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                    ListItem(
                        headlineContent = { Text(getString(R.string.start_on_boot)) },
                        trailingContent = {
                            Switch(startOnBoot, onCheckedChange = {
                                startOnBoot = it
                                BackgroundSettings.set(backgroundContext, BackgroundSettings.Option.StartOnBoot, it)
                            })
                        }
                    )
                }
            }
            item { Card(onClick = onTest, modifier = Modifier.fillMaxWidth()) { ListItem(headlineContent = { Text(getString(R.string.test_fill)) }, leadingContent = { Icon(Icons.Default.Edit, null) }) } }
            item {
                Text(getString(R.string.shell_launch), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.height(8.dp))
                Card(
                    onClick = ::copyShellCommand,
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(command, style = MaterialTheme.typography.bodySmall,
                            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
                        Text(getString(R.string.copy_command), style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
            item {
                Card(onClick = { choosingLanguage = true }, modifier = Modifier.fillMaxWidth()) {
                    ListItem(
                        headlineContent = { Text(getString(R.string.app_language)) },
                        supportingContent = { Text(getString(language.label)) }
                    )
                }
            }
            item { Text("QuickText ${packageManager.getPackageInfo(packageName, 0).versionName}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable private fun Editor(phrase: Phrase, categories: List<String>, onBack: () -> Unit, onDelete: () -> Unit, onSave: (String, String, String) -> Unit) {
        val fromClipboard = phrase.category == PhraseDao.CLIPBOARD
        var title by rememberSaveable(phrase.id) { mutableStateOf(phrase.title) }
        var content by rememberSaveable(phrase.id) { mutableStateOf(phrase.content) }
        var category by rememberSaveable(phrase.id) { mutableStateOf(if (phrase.category in listOf("全部", PhraseDao.CLIPBOARD)) "" else phrase.category) }
        var confirmingDelete by rememberSaveable { mutableStateOf(false) }
        if (confirmingDelete) AlertDialog(onDismissRequest = { confirmingDelete = false }, title = { Text(getString(R.string.delete_phrase_question)) }, text = { Text(getString(R.string.permanent_delete)) }, confirmButton = { TextButton(onClick = { confirmingDelete = false; onDelete() }) { Text(getString(R.string.delete)) } }, dismissButton = { TextButton(onClick = { confirmingDelete = false }) { Text(getString(R.string.cancel)) } })
        Column(Modifier.fillMaxSize().imePadding().padding(horizontal = 20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, getString(R.string.back)) }
                Text(if (fromClipboard) getString(R.string.save_as_phrase) else if (phrase.id == 0L) getString(R.string.add_phrase) else getString(R.string.edit_phrase), style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.weight(1f))
                if (!fromClipboard && phrase.id != 0L) IconButton(onClick = { confirmingDelete = true }) { Icon(Icons.Default.Delete, getString(R.string.delete_phrase)) }
            }
            Spacer(Modifier.height(16.dp))
            OutlinedTextField(title, { title = it }, label = { Text(getString(R.string.optional_title)) }, singleLine = true,
                placeholder = { Text(getString(R.string.title_hint)) }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp))
            Spacer(Modifier.height(16.dp))
            var categoryMenu by remember { mutableStateOf(false) }
            ExposedDropdownMenuBox(categoryMenu, onExpandedChange = { categoryMenu = it }) {
                OutlinedTextField(
                    category, { category = it },
                    label = { Text(getString(R.string.optional_category)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryEditable),
                    trailingIcon = {
                        ExposedDropdownMenuDefaults.TrailingIcon(
                            expanded = categoryMenu,
                            modifier = Modifier.menuAnchor(ExposedDropdownMenuAnchorType.SecondaryEditable)
                                .semantics { contentDescription = getString(R.string.choose_category) }
                        )
                    },
                    shape = RoundedCornerShape(16.dp),
                    isError = category.trim() in setOf("收藏", "剪贴板", PhraseDao.CLIPBOARD),
                    supportingText = { if (category.trim() in setOf("收藏", "剪贴板", PhraseDao.CLIPBOARD)) Text(getString(R.string.reserved_category)) }
                )
                ExposedDropdownMenu(expanded = categoryMenu, onDismissRequest = { categoryMenu = false }) {
                    DropdownMenuItem(text = { Text(getString(R.string.uncategorized)) }, onClick = { category = ""; categoryMenu = false })
                    categories.forEach { name ->
                        DropdownMenuItem(text = { Text(CategoryDisplay.label(this@MainActivity, name)) }, onClick = { category = name; categoryMenu = false })
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            OutlinedTextField(content, { content = it }, label = { Text(getString(R.string.phrase_content)) }, modifier = Modifier.fillMaxWidth().weight(1f), shape = RoundedCornerShape(16.dp))
            Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.weight(1f))
                Button(enabled = content.isNotBlank() && category.trim() !in setOf("收藏", "剪贴板", PhraseDao.CLIPBOARD), onClick = { onSave(title, content, category.trim().ifEmpty { "全部" }) }) { Text(if (fromClipboard) getString(R.string.save_as_phrase) else getString(R.string.save)) }
            }
        }
    }
    @Composable private fun TestPage(onBack: () -> Unit) {
        var text by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(getString(R.string.test_sample))) }
        Column(Modifier.fillMaxSize().imePadding().padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, getString(R.string.back)) }; Text(getString(R.string.test_fill), style = MaterialTheme.typography.titleLarge) }
            Text(getString(R.string.test_fill_hint), style = MaterialTheme.typography.bodyMedium)
            OutlinedTextField(text, { text = it }, label = { Text(getString(R.string.test_input)) },
                modifier = Modifier.fillMaxWidth(),
                minLines = 3, shape = RoundedCornerShape(16.dp))
            TextButton(onClick = { text = TextFieldValue(getString(R.string.test_sample)) }) { Text(getString(R.string.reset_test_input)) }

        }
    }
}
