package com.quicktext

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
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
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.quicktext.accessibility.QuickTextAccessibilityService
import com.quicktext.data.Phrase

class MainActivity : ComponentActivity() {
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
                QuickTextApp()
            }
        }
    }
    private fun accessibilitySettings() { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }

    @Composable private fun QuickTextApp(vm: PhraseViewModel = viewModel()) {
        var tab by rememberSaveable { mutableIntStateOf(0) }
        val phraseSaver = remember { listSaver<Phrase?, Any>(save = { p ->
            if (p == null) emptyList() else listOf(p.id,p.title,p.content,p.category,p.favorite,p.useCount,p.updatedAt)
        }, restore = { values -> if (values.isEmpty()) null else Phrase(values[0] as Long,values[1] as String,values[2] as String,values[3] as String,values[4] as Boolean,values[5] as Int,values[6] as Long) }) }
        var editing by rememberSaveable(stateSaver = phraseSaver) { mutableStateOf<Phrase?>(null) }
        var testing by rememberSaveable { mutableStateOf(false) }
        val service by ServiceRuntime.state.collectAsStateWithLifecycle()
        val snackbar = remember { SnackbarHostState() }
        val error by vm.error.collectAsStateWithLifecycle()
        LaunchedEffect(error) { error?.let { snackbar.showSnackbar(it); vm.error.value = null } }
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
        val status = when { service.connected -> "已启用无障碍"; authorized -> "等待服务连接"; else -> "未激活" }
        BackHandler(enabled = editing != null || testing) { editing = null; testing = false }
        Scaffold(
            snackbarHost = { SnackbarHost(snackbar) },
            bottomBar = {
                if (editing == null && !testing) NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                    NavigationBarItem(selected = tab == 0, onClick = { tab = 0 }, icon = { Icon(Icons.AutoMirrored.Filled.List, null) }, label = { Text("常用语") })
                    NavigationBarItem(selected = tab == 1, onClick = { tab = 1 }, icon = { Icon(Icons.Default.Settings, null) }, label = { Text("设置") })
                }
            },
            floatingActionButton = {
                if (tab == 0 && editing == null && !testing) ExtendedFloatingActionButton(onClick = { editing = Phrase("", "", "全部", false) }, icon = { Icon(Icons.Default.Add, null) }, text = { Text("新增常用语") }, modifier = Modifier.zIndex(2f).clearAndSetSemantics {
                    contentDescription = "新增常用语"; role = Role.Button
                    onClick { editing = Phrase("", "", "全部", false); true }
                })
            }
        ) { padding ->
            val route = if (editing != null) 2 else if (testing) 3 else tab
            AnimatedContent(targetState = route, transitionSpec = {
                (fadeIn(tween(160)) + slideInHorizontally(tween(160)) { it / 24 }) togetherWith fadeOut(tween(120))
            }, label = "页面切换", modifier = Modifier.padding(padding).fillMaxSize()) { page ->
                when (page) {
                    2 -> editing?.let { p -> Editor(p, onBack = { editing = null }, onSave = { title, content, favorite ->
                        vm.save(p.id, title, content, p.category, favorite) { editing = null }
                    }) }
                    3 -> TestPage(onBack = { testing = false })
                    1 -> SettingsPage(status, service, onTest = { testing = true })
                    else -> Phrases(vm, status, service.connected, onEdit = { editing = it })
                }
            }
        }
    }

    @Composable private fun Phrases(vm: PhraseViewModel, status: String, connected: Boolean, onEdit: (Phrase) -> Unit) {
        val phrases by vm.phrases.collectAsStateWithLifecycle()
        val query by vm.query.collectAsStateWithLifecycle()
        val category by vm.category.collectAsStateWithLifecycle()
        Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
            Spacer(Modifier.height(20.dp))
            Text("QuickText", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
            Text("常用表达，随手填入", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(20.dp))
            StatusCard(status, connected)
            Spacer(Modifier.height(20.dp))
            OutlinedTextField(query, { vm.query.value = it }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                placeholder = { Text("搜索标题或内容") }, leadingIcon = { Icon(Icons.Default.Search, null) },
                trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { vm.query.value = "" }) { Icon(Icons.Default.Close, "清空搜索") } }, shape = RoundedCornerShape(18.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 8.dp)) {
                listOf("全部", "收藏").forEach { item -> FilterChip(selected = category == item, onClick = { vm.category.value = item }, label = { Text(item) }) }
                Spacer(Modifier.weight(1f))
                Text("${phrases.size} 条", Modifier.align(Alignment.CenterVertically), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (phrases.isEmpty()) Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.AutoMirrored.Filled.List, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.height(12.dp))
                    Text(if (query.isBlank()) "从第一条常用语开始" else "没有找到匹配的常用语", style = MaterialTheme.typography.titleMedium)
                    Text(if (query.isBlank()) "点击下方按钮，保存经常使用的文字" else "试试其他关键词", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 100.dp)) {
                items(phrases, key = { it.id }) { phrase ->
                    Card(onClick = { onEdit(phrase) }, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow), modifier = Modifier.fillMaxWidth().animateItem()) {
                        Row(Modifier.padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(phrase.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Spacer(Modifier.height(4.dp))
                                Text(phrase.content, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                            IconToggleButton(checked = phrase.favorite, onCheckedChange = { vm.toggleFavorite(phrase) }) {
                                Icon(Icons.Default.Star, if (phrase.favorite) "取消收藏" else "收藏", tint = if (phrase.favorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline)
                            }
                        }
                    }
                }
            }
        }
    }
    @Composable private fun StatusCard(status: String, connected: Boolean) {
        Card(onClick = { accessibilitySettings() }, colors = CardDefaults.cardColors(containerColor = if (connected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh), modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(if (connected) Icons.Default.CheckCircle else Icons.Default.Info, null, tint = MaterialTheme.colorScheme.primary)
                Column(Modifier.weight(1f)) {
                    Text(status, style = MaterialTheme.typography.titleMedium)
                    Text(if (connected) "无障碍模式 · 点击白条或横滑唤出" else "开启无障碍，即可在其他应用中填充", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
    @Composable private fun SettingsPage(status: String, state: ServiceState, onTest: () -> Unit) {
        LazyColumn(contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            item { Text("设置", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold) }
            item { StatusCard(status, state.connected) }
            item { Text("运行与唤出", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary) }
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                    ListItem(headlineContent = { Text("边缘白条") }, supportingContent = { Text("长按后拖动，松开吸附最近的左右边缘") }, trailingContent = {
                        Switch(state.handleVisible, onCheckedChange = { enabled -> QuickTextAccessibilityService.overlay?.let { if (enabled) it.showHandle() else it.hideHandle() } }, enabled = state.connected)
                    })
                    ListItem(headlineContent = { Text("无障碍服务") }, supportingContent = { Text(status) }, modifier = Modifier.clickable { accessibilitySettings() }, trailingContent = { Text("管理", color = MaterialTheme.colorScheme.primary) })
                    ListItem(headlineContent = { Text("Root 模式") }, supportingContent = { Text("尚未实现 · 当前使用无障碍填充") })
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
                Text(command, style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = {
                    (getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("QuickText Shell", command))
                }) { Text("复制命令") }
            }
            item { Text("QuickText ${packageManager.getPackageInfo(packageName, 0).versionName} · 本地保存，无需联网", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
    @Composable private fun Editor(phrase: Phrase, onBack: () -> Unit, onSave: (String, String, Boolean) -> Unit) {
        var title by rememberSaveable(phrase.id) { mutableStateOf(phrase.title) }
        var content by rememberSaveable(phrase.id) { mutableStateOf(phrase.content) }
        var favorite by rememberSaveable(phrase.id) { mutableStateOf(phrase.favorite) }
        Column(Modifier.fillMaxSize().imePadding().padding(horizontal = 20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
                Text(if (phrase.id == 0L) "新增常用语" else "编辑常用语", style = MaterialTheme.typography.titleLarge)
            }
            Spacer(Modifier.height(16.dp))
            OutlinedTextField(title, { title = it }, label = { Text("标题") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp))
            Spacer(Modifier.height(16.dp))
            OutlinedTextField(content, { content = it }, label = { Text("填充内容") }, placeholder = { Text("输入要快速填入的文字…") }, modifier = Modifier.fillMaxWidth().weight(1f), shape = RoundedCornerShape(16.dp))
            Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Checkbox(favorite, { favorite = it }); Text("加入收藏")
                Spacer(Modifier.weight(1f))
                Button(enabled = content.isNotBlank(), onClick = { onSave(title, content, favorite) }) { Text("保存") }
            }
        }
    }
    @Composable private fun TestPage(onBack: () -> Unit) {
        var text by rememberSaveable { mutableStateOf("甲乙丙") }
        Column(Modifier.fillMaxSize().imePadding().padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }; Text("测试文字填充", style = MaterialTheme.typography.titleLarge) }
            Text("点击下方输入框定位光标，再点击或横滑白条，选择常用语。也可以先选中一段文字测试替换。", style = MaterialTheme.typography.bodyMedium)
            OutlinedTextField(text, { text = it }, label = { Text("测试输入框") }, modifier = Modifier.fillMaxWidth(), minLines = 5, shape = RoundedCornerShape(16.dp))
            TextButton(onClick = { text = "甲乙丙" }) { Text("重置测试文字") }
        }
    }
}
