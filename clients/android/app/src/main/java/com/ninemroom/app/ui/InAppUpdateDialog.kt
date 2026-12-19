package com.ninemroom.app.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.ninemroom.app.data.UpdateChecker
import com.ninemroom.app.data.UpdateInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun InAppUpdateDialog(
    currentVersion: String,
    info: UpdateInfo,
    onDismiss: () -> Unit,
    onNever: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var downloading by remember { mutableStateOf(false) }
    var progress by remember { mutableIntStateOf(0) }
    var statusText by remember { mutableStateOf("") }
    var downloadedApk by remember { mutableStateOf<File?>(null) }

    fun triggerInstall(apk: File) {
        val launched = runCatching { UpdateChecker.installApk(context, apk) }.getOrDefault(false)
        if (!launched) {
            statusText = "请先在系统设置中允许 9mRoom「安装未知应用」，返回后再点下方「立即安装」。"
        } else {
            statusText = "已拉起系统安装器。"
        }
    }

    AlertDialog(
        onDismissRequest = { if (!downloading) onDismiss() },
        title = { Text("发现新版本 v${info.latestVersion}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "当前版本：$currentVersion → 最新版本：${info.latestVersion}\n支持应用内下载安装包并校验后直接安装。",
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (downloading) {
                    LinearProgressIndicator(
                        progress = { (progress / 100f).coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp)),
                    )
                    Text("正在下载安装包… $progress%", style = MaterialTheme.typography.bodySmall)
                }
                if (statusText.isNotBlank()) {
                    Text(
                        statusText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        },
        confirmButton = {
            if (downloadedApk != null) {
                Button(onClick = { triggerInstall(downloadedApk!!) }) {
                    Text("立即安装")
                }
            } else {
                Button(
                    enabled = !downloading,
                    onClick = {
                        if (info.downloadUrl.isBlank()) {
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(info.releaseUrl)))
                            }
                            onDismiss()
                            return@Button
                        }
                        scope.launch {
                            downloading = true
                            progress = 0
                            statusText = ""
                            try {
                                val file = UpdateChecker.downloadApk(context, info) { pct ->
                                    scope.launch(Dispatchers.Main) { progress = pct }
                                }
                                downloadedApk = file
                                downloading = false
                                withContext(Dispatchers.Main) { triggerInstall(file) }
                            } catch (e: Exception) {
                                downloading = false
                                statusText = "应用内下载失败：${e.message ?: "网络异常"}，可改点「浏览器下载」。"
                            }
                        }
                    },
                ) { Text(if (downloading) "下载中…" else "应用内更新") }
            }
        },
        dismissButton = {
            if (!downloading) {
                Column {
                    TextButton(
                        onClick = {
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(info.releaseUrl)))
                            }
                            onDismiss()
                        },
                    ) { Text("浏览器下载") }
                    if (onNever != null) {
                        TextButton(onClick = onNever) { Text("忽略此版本") }
                    }
                    TextButton(onClick = onDismiss) { Text("稍后") }
                }
            }
        },
    )
}
