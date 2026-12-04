package org.offlinetranslator

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

class ModelFiles(private val context: Context) {
    private val directory: File
        get() = (context.getExternalFilesDir("models") ?: File(context.filesDir, "models")).apply { mkdirs() }

    fun file(model: ModelCatalog) = File(directory, model.fileName)

    fun partial(model: ModelCatalog) = File(directory, "${model.fileName}.part")

    fun isInstalled(model: ModelCatalog) = file(model).let { it.isFile && it.length() == model.sizeBytes }

    fun hasPartial(model: ModelCatalog) = partial(model).let { it.isFile && it.length() > 0 }

    fun delete(model: ModelCatalog) {
        file(model).delete()
        partial(model).delete()
    }

    fun cleanup(): Long {
        val known = ModelCatalog.entries.map { it.fileName }.toSet()
        var freed = 0L
        directory.listFiles()?.forEach { candidate ->
            if (candidate.isFile && (candidate.name.endsWith(".part") || candidate.name !in known)) {
                freed += candidate.length()
                candidate.delete()
            }
        }
        return freed
    }

    fun usableSpace() = directory.usableSpace.coerceAtLeast(0L)

    suspend fun download(model: ModelCatalog, progress: (Long) -> Unit) = withContext(Dispatchers.IO) {
        val destination = file(model)
        if (isInstalled(model)) return@withContext
        val partial = File(directory, "${model.fileName}.part")
        var downloaded = partial.takeIf { it.exists() }?.length() ?: 0L
        if (downloaded >= model.sizeBytes) {
            partial.delete()
            downloaded = 0L
        }

        val connection = (URL(model.downloadUrl()).openConnection() as HttpURLConnection).apply {
            connectTimeout = 30_000
            readTimeout = 60_000
            instanceFollowRedirects = true
            if (downloaded > 0) setRequestProperty("Range", "bytes=$downloaded-")
        }
        try {
            connection.connect()
            check(connection.responseCode in 200..299) { "下載失敗：HTTP ${connection.responseCode}" }
            val append = downloaded > 0 && connection.responseCode == HttpURLConnection.HTTP_PARTIAL
            if (!append) {
                downloaded = 0L
                partial.delete()
            }
            connection.inputStream.use { input ->
                FileOutputStream(partial, append).use { output ->
                    val buffer = ByteArray(1024 * 1024)
                    while (true) {
                        coroutineContext.ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        downloaded += count
                        progress(downloaded)
                    }
                }
            }
        } finally {
            connection.disconnect()
        }
        validateAndInstall(model, partial, destination)
    }

    suspend fun import(model: ModelCatalog, uri: Uri, progress: (Long) -> Unit) = withContext(Dispatchers.IO) {
        val partial = File(directory, "${model.fileName}.part")
        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(partial).use { output ->
                val buffer = ByteArray(1024 * 1024)
                var copied = 0L
                while (true) {
                    coroutineContext.ensureActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    output.write(buffer, 0, count)
                    copied += count
                    progress(copied)
                }
            }
        } ?: error("无法读取所选文件")
        validateAndInstall(model, partial, file(model))
    }

    private fun validateAndInstall(model: ModelCatalog, partial: File, destination: File) {
        check(partial.length() == model.sizeBytes) {
            "文件大小不符：${partial.length() / 1024 / 1024} MiB，预期 ${model.sizeBytes / 1024 / 1024} MiB。下载可重试续传。"
        }
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(partial).use { input ->
            val buffer = ByteArray(1024 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        check(actual.equals(model.sha256, ignoreCase = true)) { "SHA-256 校验失败，文件已拒绝安装。" }
        if (destination.exists()) destination.delete()
        check(partial.renameTo(destination)) { "模型校验通过，但无法移动到模型目录。" }
    }
}

fun ModelCatalog.downloadUrl() = "https://www.modelscope.cn/models/$repository/resolve/master/$fileName"

fun ModelCatalog.expectedSizeLabel() = "%.2f GB".format(sizeBytes / 1_000_000_000.0)
