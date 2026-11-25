# QuickText

QuickText 是一款安卓常用语快捷填充工具。把经常输入的回复、地址或模板存起来，在短信、浏览器等应用里通过屏幕边缘的小白条唤出面板，点选后直接填入当前输入框。可以继续使用原来的键盘，也不用来回复制粘贴。

当前版本：`1.6.6`

## 填充模式

- **LSPosed 模式**：只勾选系统框架，通过系统输入连接直接提交文本。不修改剪贴板，不逐个 Hook 第三方应用。
- **无障碍模式**：通过 QuickText 无障碍服务读取焦点、选区和输入框类型，兼容性高，可识别密码框。
- **Root 模式**：作为独立面板的兼容路径使用，依赖 Root 授权和系统粘贴，可能短暂替换剪贴板。

日常全局填充优先使用 LSPosed 模式；需要严格识别密码框或 LSPosed 不可用时，使用无障碍模式。

## LSPosed 直接填充

### 安装

1. 安装 QuickText 单 APK。
2. 打开 LSPosed，启用 QuickText。
3. 作用域只勾选“系统框架（system）”，**不需要勾选目标第三方应用**。
4. 重启设备，让系统桥在 `system_server` 启动阶段完成注入。
5. 打开 QuickText 的「设置」，选择「LSPosed 模式」。
6. 授予悬浮窗权限并启动独立面板。

### 使用

1. 在任意应用中点进普通文本框，把光标放到要插入的位置。
2. 点击屏幕边缘白条，或从白条横滑打开面板。
3. 搜索或选择常用语，文本会直接提交到当前输入连接。

目标应用不需要加入 LSPosed 作用域。已验证 Android 17/API 37 环境下，未加入作用域的外部编辑器也能从 `甲乙` 填充为 `甲ry乙`。

## 剪贴板历史（LSPosed）

启用并激活 QuickText 的 LSPosed 模块后，系统桥会在 `ClipboardService` 层记录其他应用复制的文本。默认保留最新 100 条，可在「设置 → 剪贴板记录上限」中调整为 1～1000 条；调小上限时会立即清理最旧的记录。

在边缘面板中选择「剪贴板」分类，点选任意历史项即可像常用语一样直接填入当前输入框。连续写入相同内容或 Hook 对同一次复制产生多次回调时会去重。

为避免明显误采集，以下内容不会写入历史：

- `ClipData` 已标记为敏感内容的文本。
- QuickText 自己写入的剪贴板内容，包括 Root 模式临时暂存和 Shell 命令。
- 非文本内容、空文本，以及超过 100000 个字符的单条文本。

剪贴板历史保存在本机 Room 数据库的保留分类 `quicktext:clipboard-history` 中，不进入 JSON 备份。复制前请自行判断内容是否敏感；未标记敏感标志的密码或验证码仍可能被系统识别为普通文本。

### 实现原理

主 APK 内置 LSPosed 模块入口：

```text
com.quicktext.system.SystemBridgeModule
```

系统桥主要执行以下步骤：

1. Hook `InputMethodManagerService` 构造函数和 `startInputUncheckedLocked`。
2. 保存当前输入连接 `IInputContext` 或 `IRemoteInputConnection`。
3. Android 13/API 33 以上创建 `InputConnectionCommandHeader`。
4. 调用 `finishComposingText` 结束当前组合文本。
5. 调用 `commitText(text, 1)` 把内容提交到当前输入框。

通过输入连接填充时不调用 `ClipboardManager`，不修改用户剪贴板，也不注入 `KEYCODE_PASTE`。

剪贴板历史使用独立的系统 Hook：

1. Hook `ClipboardService` 中带 `ClipData` 参数的 `setPrimaryClip` 方法。
2. 在原方法完成后读取文本并过滤敏感、内部暂存和超长内容。
3. 通过受系统权限保护的定向广播把文本交给 QuickText。
4. 接收器写入 Room，删除超过上限的最旧记录；悬浮面板从同一分类读取并直接提交选中文本。

核心代码位于：

```text
app/src/main/java/com/quicktext/system/SystemBridgeModule.java
app/src/main/java/com/quicktext/fill/SystemFillEngine.kt
app/src/main/java/com/quicktext/receiver/ClipboardCaptureReceiver.kt
app/src/main/java/com/quicktext/data/PhraseDao.java
```

### 限制

- LSPosed 模式必须存在当前可用的输入连接；请先手动点进文本框。
- 系统桥无法像无障碍服务一样可靠读取第三方应用控件树，因此不能可靠识别密码框。
- 请勿在密码、验证码、银行等敏感输入框中使用 LSPosed 模式。
- 调用的是 Android 私有输入法接口，不同 Android 版本或厂商 ROM 可能需要适配。
- 完全拒绝 `InputConnection.commitText` 的自绘输入组件可能无法填充。
- 单次填充上限为 32768 个字符，请求超过 5 秒会失效。

## 更新与缓存

当前版本已经把系统桥合并进主 APK，不再需要单独安装「QuickText 系统桥」。

如果此前安装过拆分版本：

1. 先在 QuickText 中导出 JSON 备份。
2. 卸载旧版主 APK、旧系统桥和测试模块。
3. 安装当前单 APK。
4. 在 LSPosed 中重新启用 QuickText，并只勾选“系统框架”。
5. 重启设备。

清理旧包并重新安装可以解决 LSPosed 持续加载旧模块 dex 的问题。当前模块启用了 `autoHotReload`；后续更新若没有立即生效，可关闭再启用模块，或重启设备。

## 无障碍模式

1. 打开 QuickText，在「设置」中选择「无障碍模式」。
2. 打开系统无障碍设置，启用「QuickText 自动填充」。
3. 回到 QuickText，确认首页显示「已启用无障碍」。
4. 在其他应用中点进普通输入框，再通过白条打开面板并选择常用语。

无障碍模式可以检查密码属性和焦点状态，也支持部分网页输入框与自定义输入组件。需要更严格的安全控制时使用此模式。

## Root 模式

Root 模式需要 Root 管理器授权 QuickText，并开启悬浮窗权限。当前实现通过独立悬浮面板工作，不需要开启 QuickText 无障碍服务。

Root 模式会临时使用系统剪贴板和粘贴动作，可能短暂覆盖用户剪贴板后再恢复；无法可靠识别密码框。不要将 Root 模式用于敏感输入。

## 小白条与悬浮面板

- 长按白条可以拖动，松手后会吸附到最近的屏幕边缘，并记住位置。
- 分类较多时，在面板的分类栏左右滑动可以查看更多。
- 点面板外，或把面板滑回屏幕边缘，即可收起。
- 可以在「设置」里关闭白条。使用 Shell 快捷动作的人，可从设置页复制唤出命令。

## 管理常用语

- 点击词条可编辑，点分类按钮可快速移动词条。也可以在顶部搜索标题或正文。
- 在「全部」且未搜索时，直接拖动词条右侧的手柄可以调整顺序。
- 长按词条正文进入多选，可以批量移动分类或删除。
- 点击分类栏右侧的齿轮，可以重命名、删除或拖动排序。重命名会同步到该分类下的词条；删除分类会把词条移到未分类。

## 备份与换机

在「设置 → 数据备份」导出 JSON 文件，可备份常用语、分类、收藏及顺序。在另一台设备上选择「导入备份」并打开该文件即可恢复。导入会保留现有数据，跳过标题、正文和分类都相同的词条。剪贴板历史属于临时隐私数据，不包含在 JSON 备份中。

常用语保存在本机，不需要账号或网络。密码框不应使用 LSPosed 或 Root 的直接注入/粘贴模式。

## 故障排查

### LSPosed 模式提示“系统填充未执行”

- 确认 LSPosed 已启用 QuickText。
- 确认作用域只有“系统框架（system）”。
- 确认没有继续启用旧版 QuickText 模块。
- 确认设备在更新模块后重启过，或关闭再启用模块。
- 在填充前点进目标输入框，确保当前输入连接有效。

### 无障碍模式无法填充

- 确认系统无障碍设置中的「QuickText 自动填充」已开启。
- 在「设置 → 测试文字填充」中先验证中文、Emoji 和光标选择。
- 部分自定义输入框不暴露标准无障碍文本接口时，可尝试 LSPosed 模式。

### 剪贴板历史没有新增记录

- 确认 QuickText 的 LSPosed 模块已启用，作用域包含“系统框架”，并且更新后重启过设备。
- 确认复制的是普通文本；图片、文件 URI、已标记敏感的内容会被跳过。
- 检查「设置 → 剪贴板记录上限」是否有效，调小上限会删除较旧记录。
- 若日志中没有 `ClipboardService hooks=`，关闭再启用模块并重启系统框架或设备。

## 开发

- 最低 Android 版本：Android 9/API 28。
- LSPosed 模块接口：libxposed API 102。
- 主 App 与 LSPosed 模块打包在同一个 APK 中。
- Windows 构建：`gradlew.bat assembleDebug`
- Debug APK：`app/build/outputs/apk/debug/app-debug.apk`
