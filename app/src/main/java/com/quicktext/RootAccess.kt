package com.quicktext

import android.os.Build
import android.content.Context
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal enum class RootStatus(val label: String) {
    UNCHECKED("尚未检测"),
    CHECKING("等待 Root 授权…"),
    GRANTED("已获得 Root 授权"),
    UNAVAILABLE("未找到 su，设备可能没有 Root"),
    DENIED("未获得 Root 授权，请检查 Root 管理器"),
    TIMEOUT("Root 请求超时，请确认授权弹窗"),
    ERROR("Root 请求失败，请重试")
}

internal object RootAccess {
    private const val PREFS = "root_fill"
    private const val ENABLED = "use_root_in_panel"
    private const val SELECTED = "root_mode_selected"
    fun enabled(context: Context): Boolean = context.getSharedPreferences(PREFS, 0).getBoolean(ENABLED, false)
    fun selected(context: Context): Boolean = context.getSharedPreferences(PREFS, 0).getBoolean(SELECTED, enabled(context))
    fun select(context: Context, root: Boolean) {
        context.getSharedPreferences(PREFS, 0).edit().putBoolean(SELECTED, root).apply()
    }
    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, 0).edit().putBoolean(ENABLED, enabled).apply()
    }
    private enum class Operation(val command: String) {
        CHECK("id -u"),
        PASTE("input keyevent KEYCODE_PASTE")
    }

    private data class Result(val status: RootStatus, val output: String = "")

    private fun startSu(operation: Operation): Process {
        fun start(binary: String) = ProcessBuilder(binary, "-c", operation.command)
            .redirectErrorStream(true).start()
        return try {
            start("su")
        } catch (missing: IOException) {
            // Magisk 的 AVD 补丁可把 su 放在系统默认 PATH 之外。
            if (Build.HARDWARE !in setOf("ranchu", "goldfish")) throw missing
            start("/debug_ramdisk/su")
        }
    }

    suspend fun request(): RootStatus = withContext(Dispatchers.IO) {
        val result = run(Operation.CHECK, 25)
        if (result.status == RootStatus.GRANTED && result.output.lineSequence().none { it.trim() == "0" })
            RootStatus.DENIED else result.status
    }

    suspend fun paste(): Boolean = withContext(Dispatchers.IO) {
        run(Operation.PASTE, 4).status == RootStatus.GRANTED
    }

    private fun run(operation: Operation, timeoutSeconds: Long): Result {
        // 命令来自固定枚举。词条内容只经过 Android 剪贴板，不进入 su 命令。
        val process = try {
            startSu(operation)
        } catch (_: IOException) {
            return Result(RootStatus.UNAVAILABLE)
        } catch (_: SecurityException) {
            return Result(RootStatus.DENIED)
        }
        return try {
            if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) Result(RootStatus.TIMEOUT)
            else if (process.exitValue() != 0) Result(RootStatus.DENIED)
            else {
                val buffer = ByteArray(4096)
                val size = process.inputStream.use { it.read(buffer) }.coerceAtLeast(0)
                Result(RootStatus.GRANTED, String(buffer, 0, size, Charsets.UTF_8))
            }
        } catch (_: IOException) {
            Result(RootStatus.ERROR)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            Result(RootStatus.ERROR)
        } finally {
            if (process.isAlive) process.destroyForcibly()
        }
    }
}
