package io.github.windowslpg.oplus_toolkit.data.root

import android.content.Context
import android.content.Intent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class LocalInstallUnlockResult(
    val success: Boolean,
    val message: String
)

object LocalInstallHelper {

    private const val OTA_PACKAGE = "com.oplus.ota"

    /**
     * 通过 Root 尝试解锁 ColorOS「软件更新」的本地安装入口：
     * 1. 确保开发者选项已开启
     * 2. 临时开启飞行模式（绕过在线检查）
     * 3. 确保 com.oplus.ota 未被禁用并重启该进程
     * 4. 尝试跳转至系统软件更新页面
     */
    suspend fun unlockLocalInstall(context: Context): LocalInstallUnlockResult = withContext(Dispatchers.IO) {
        val command = buildString {
            append("settings put global development_settings_enabled 1; ")
            append("settings put global airplane_mode_on 1; ")
            append("am broadcast -a android.intent.action.AIRPLANE_MODE --ez state true >/dev/null 2>&1; ")
            append("pm enable $OTA_PACKAGE >/dev/null 2>&1; ")
            append("am force-stop $OTA_PACKAGE >/dev/null 2>&1; ")
            append("echo DONE")
        }

        val output = RootShellExecutor.executeCommand(command)
        if (!output.contains("DONE")) {
            return@withContext LocalInstallUnlockResult(
                success = false,
                message = "执行失败：请确认 Root 权限已正常授权"
            )
        }

        val launched = withContext(Dispatchers.Main) {
            launchOtaApp(context)
        }

        val message = if (launched) {
            "已开启飞行模式并打开软件更新，请点击右上角查看「本地安装」（完成后记得关闭飞行模式）"
        } else {
            "已开启飞行模式并重启软件更新，请前往设置 -> 关于本机 -> 软件更新（完成后记得关闭飞行模式）"
        }

        LocalInstallUnlockResult(success = true, message = message)
    }

    private fun launchOtaApp(context: Context): Boolean {
        return try {
            val intent = context.packageManager.getLaunchIntentForPackage(OTA_PACKAGE)
            if (intent != null) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
                true
            } else {
                false
            }
        } catch (_: Exception) {
            false
        }
    }
}
