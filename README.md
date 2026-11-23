# QuickText（基础可运行版本）

## 1.1.1 迷你面板重新设计

悬浮窗采用紧凑标题栏、圆形矢量关闭图标、轻阴影圆角卡片、独立词条触摸卡片与插入箭头；“全部/收藏”筛选直接更新内容，不重新捕获原输入框。列表高度随内容变化，最多显示四行，其余内部滚动。常规提示移入底栏，错误提示仅在需要时出现。

展开动画为 220ms 淡入、从边缘平移和缩放；退出为 160ms 反向收起。动画完成前暂不暴露词条可访问性节点，防止自动化或快速点击命中尚在移动的行。关闭按钮从窗口创建起可用。退出动画与下一次打开、旋转及服务销毁互斥清理，保持 FLAG_NOT_FOCUSABLE，不增加全屏遮罩。

## 1.1.0 界面与边缘手势

- Material 3 双导航、状态卡片、常用语卡片、搜索及空状态；页面淡入滑动约 160ms，面板展开约 150ms。
- 跟随系统浅色/深色；Android 12+ 动态取色，旧系统使用固定蓝色配色，避免旧版本调用动态主题 API。
- 主程序显示未激活、等待连接、已启用无障碍，连接与授权变化实时刷新。Root 尚未开发，设置页如实标注。
- 白条单击展开/收起；向内和向外横滑均可唤出。向外的可滑空间较短，需从白条触摸区域中间向屏幕外侧滑动。
- 长按约半秒后拖动，松手自动吸附最近左右边缘，位置记忆并适应旋转。仅白条自身小区域排除系统返回手势，不设置全屏触摸层。
- 设置页有白条开关、无障碍设置入口、独立填充测试页和 Shell 命令复制。
- 编辑草稿支持旋转/主题切换恢复；数据库操作异常不会直接导致闪退，保存成功后才退出编辑页。

新增设备测试：`HandleGestureTest` 验证真实拖动/吸附/向内外横滑、位置恢复、服务状态实时变化；`UiLifecycleTest` 验证真实点击新增、编辑内容旋转恢复、暗色背景。现有填充回归同时保留。Android 10/11 的主题 API 分支已适配，但未在对应旧版本设备上实测。

## 1.0.3 网页输入兼容

网页虚拟节点需要在当前应用的无障碍子树内定位真正的输入焦点，不能仅依赖 `findFocus` 返回的 WebView 容器。Android 13+ 在用户明确授权后使用无障碍输入连接提交文字，以保留富文本 DOM 的真实光标；不注册或替换现有输入法。仅在用户点词条、验证当前非密码输入目标、核对连接包名和文本后读取选区并写入；结果不确定时不会以其他方式重复写入。Android 10–12 仍用 ACTION_SET_TEXT，复杂富文本能力有限。

网页测试：先运行 `node web-test-server.cjs`，再执行 `adb reverse tcp:8881 tcp:8881`。构建安装主 APK 与 androidTest APK 后，用以下命令测试真实 Chrome 页面：

```sh
adb shell am instrument -w -e debug false -e web 0 -e class com.quicktext.RealAppsTest com.quicktext.test/androidx.test.runner.AndroidJUnitRunner
```

`web 0` 为 input，`web 1` 为 textarea，`web 2` 为 contenteditable（包括多行后连续插入）。测试覆盖空框、光标中间插入和选区替换；富文本光标使用当前输入连接验证，另核对浏览器无障碍节点全文。测试页面只在主机回环地址提供，不依赖互联网。

官方接口说明：https://developer.android.com/reference/android/accessibilityservice/InputMethod.AccessibilityInputConnection

该版本实现了第一阶段核心闭环：Material 3 常用语管理、Room 本地保存、无障碍定位/插入、非焦点悬浮面板、边缘白条和 Shell 唤出。Root 辅助填充、导入导出、批量/排序与完整面板搜索等高级功能尚未开始，符合当前优先级。

## 运行

1. 使用 JDK 21 打开项目；本机可用目录为 `D:\Runtime\Java\jdk-21.0.3`。
2. 执行 `gradlew.bat :app:assembleDebug`，或直接从 Android Studio 运行。
3. 打开 App，新增一条常用语；在系统设置中启用 **QuickText 自动填充** 无障碍服务。
4. 在任一普通文本输入框取得焦点后，点击右侧白条；点击面板标题会将内容插入该输入框。

## Shell / Xposed Edge Pro

服务运行时，使用：

```sh
am broadcast -n com.quicktext/.receiver.CommandReceiver -a com.quicktext.COMMAND --es action show
```

可用 action：`show`、`hide`、`toggle`、`favorites`、`category`、`handle_show`、`handle_hide`。服务未启用时，命令会安全地不执行。

## 验证清单

- 在应用内先新增“产品报价”，填入中文、Emoji、多行内容。
- 在浏览器文本框输入 `甲乙`，把光标移到中间，通过白条打开面板、选择“产品报价”；确认原文本不被覆盖、键盘未收起。
- 点击密码输入框后执行相同操作；应拒绝填充。
- 用 adb 或 Xposed Edge Pro 发送 show/hide，确认面板状态改变。

未在当前开发环境连接真机，因此微信、WhatsApp、HyperOS 和 Xposed Edge Pro 兼容性仍需按上面清单实测。
