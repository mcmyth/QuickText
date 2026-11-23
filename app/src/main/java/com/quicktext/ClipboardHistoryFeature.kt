package com.quicktext

internal object ClipboardHistoryFeature {
    // Android 10+ 普通应用只能在获得焦点时读取剪贴板，无法完整记录跨应用复制。
    // 暂停入口、读取和容量设置，保留已有历史与存储逻辑。
    // 后续验证新的采集方案后，再开启此开关并检查主界面、面板和设置。
    const val enabled = false
}
