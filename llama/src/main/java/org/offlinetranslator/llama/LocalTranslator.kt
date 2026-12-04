package org.offlinetranslator.llama

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class LocalTranslator(context: Context) {
    companion object {
        private val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }

    private val nativeLibraryDirectory = context.applicationInfo.nativeLibraryDir
    private val mutex = Mutex()
    private var initialized = false
    private var loadedModelPath: String? = null

    private fun ensureInitialized() {
        if (initialized) return
        System.loadLibrary("offline-translator")
        nativeInit(nativeLibraryDirectory)
        initialized = true
    }

    suspend fun preload(modelPath: String, isIndexModel: Boolean) = mutex.withLock {
        withContext(Dispatchers.IO) { ensureLoaded(modelPath, isIndexModel) }
    }

    suspend fun translate(modelPath: String, isIndexModel: Boolean, prompt: String): String = mutex.withLock {
        withContext(Dispatchers.IO) {
            ensureLoaded(modelPath, isIndexModel)
            var result = nativeTranslate(prompt)
            if (result == "模型尚未加载") {
                loadedModelPath = null
                ensureLoaded(modelPath, isIndexModel)
                result = nativeTranslate(prompt)
            }
            result
        }
    }

    private fun ensureLoaded(modelPath: String, isIndexModel: Boolean) {
        ensureInitialized()
        if (loadedModelPath == modelPath) return
        check(nativeLoadModel(modelPath, isIndexModel) == 0) { "无法加载 GGUF 模型，请检查模型文件和设备内存。" }
        loadedModelPath = modelPath
    }

    fun closeAsync() {
        cleanupScope.launch {
            mutex.withLock {
                if (!initialized) return@withLock
                nativeRelease()
                loadedModelPath = null
            }
        }
    }

    private external fun nativeInit(nativeLibraryDirectory: String)
    private external fun nativeLoadModel(modelPath: String, isIndexModel: Boolean): Int
    private external fun nativeTranslate(prompt: String): String
    private external fun nativeRelease()
}
