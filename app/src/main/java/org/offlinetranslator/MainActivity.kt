package org.offlinetranslator

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.text.InputType
import android.text.format.Formatter
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.OvershootInterpolator
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.offlinetranslator.llama.LocalTranslator

class MainActivity : AppCompatActivity() {
    private val files by lazy { ModelFiles(this) }
    private lateinit var translator: LocalTranslator
    private lateinit var modelSpinner: Spinner
    private lateinit var languageSpinner: Spinner
    private lateinit var input: EditText
    private lateinit var output: TextView
    private lateinit var translateButton: Button
    private lateinit var cleanupButton: Button
    private lateinit var root: FrameLayout
    private lateinit var homeScroll: ScrollView
    private lateinit var scrim: View
    private lateinit var managerPanel: LinearLayout
    private val cards = mutableMapOf<ModelCatalog, ModelCard>()
    private lateinit var selectedModel: ModelCatalog
    private var selectedLanguage = "英语"
    private var modelIndex = 0
    private var translationJob: Job? = null
    private var transferJob: Job? = null
    private var preloadJob: Job? = null
    private var isTranslating = false
    private var isTransferring = false
    private var transferModel: ModelCatalog? = null
    private var transferIsImport = false
    private var lastProgressBytes = 0L
    private var lastProgressTime = 0L
    private var smoothedSpeed = 0.0
    private var managerOpen = false
    private var pendingImportModel: ModelCatalog? = null
    private val preferences by lazy { getSharedPreferences("translation-settings", MODE_PRIVATE) }

    private val openModel = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val model = pendingImportModel
        pendingImportModel = null
        if (uri != null && model != null) importModel(model, uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        translator = LocalTranslator(applicationContext)
        modelIndex = preferences.getInt("model-index", 0).coerceIn(ModelCatalog.entries.indices)
        selectedModel = ModelCatalog.entries[modelIndex]
        buildInterface()
        refreshModelStatus()
        refreshManager()
        root.post { preloadSelectedModel() }
        val anyInstalled = ModelCatalog.entries.any { files.isInstalled(it) }
        if (!anyInstalled && !preferences.getBoolean("options-opened", false)) {
            preferences.edit().putBoolean("options-opened", true).apply()
            root.post { openManager() }
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (managerOpen) {
                    closeManager()
                } else {
                    finish()
                }
            }
        })
    }

    private fun buildInterface() {
        root = FrameLayout(this).apply { setBackgroundColor(color(0xFFF5F1E8)) }
        setContentView(root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            view.setPadding(bars.left, bars.top, bars.right, maxOf(bars.bottom, ime.bottom))
            WindowInsetsCompat.CONSUMED
        }

        homeScroll = ScrollView(this).apply { isFillViewport = true }
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(16))
        }
        homeScroll.addView(page)
        root.addView(homeScroll, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        installPullToManage()

        page.addView(label("Offline\nTranslator", 38, 0xFF22231F, true).apply {
            setPadding(0, dp(2), 0, dp(2))
            typeface = Typeface.create("serif", Typeface.BOLD)
            setOnClickListener { openManager() }
        })

        val selectors = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        modelSpinner = Spinner(this).also { spinner ->
            spinner.adapter = ModelAdapter()
            spinner.setSelection(modelIndex)
            spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onNothingSelected(parent: AdapterView<*>?) = Unit
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                    modelIndex = position
                    selectedModel = ModelCatalog.entries[position]
                    preferences.edit().putInt("model-index", position).apply()
                    refreshLanguages()
                    refreshModelStatus()
                    preloadSelectedModel()
                }
            }
        }
        languageSpinner = Spinner(this)
        refreshLanguages()

        selectors.addView(selectPanel(modelSpinner), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(5) })
        selectors.addView(selectPanel(languageSpinner), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(5) })
        page.addView(selectors, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(14) })

        output = TextView(this).apply {
            text = "译文会显示在这里。"
            textSize = 17f
            setTextColor(color(0xFF313129))
            setPadding(dp(16), dp(15), dp(16), dp(15))
            background = rounded(0xFFECE7DB, 0xFFE0D9CA, 1)
            minHeight = dp(44)
            setOnLongClickListener {
                val value = text.toString()
                if (value.isNotBlank()) {
                    (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                        .setPrimaryClip(ClipData.newPlainText("translation", value))
                    toast("已复制译文")
                }
                true
            }
        }
        page.addView(output, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = dp(12) })

        input = EditText(this).apply {
            hint = "在此输入或粘贴文本..."
            gravity = Gravity.TOP or Gravity.START
            minLines = 4
            maxLines = 10
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            setTextColor(color(0xFF25251F))
            setHintTextColor(color(0xFFA8A49A))
            setPadding(dp(15), dp(14), dp(15), dp(14))
            background = rounded(0xFFFFFEFA, 0xFFE5DFD3, 1)
        }
        page.addView(input, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = dp(8) })
        translateButton = button("翻译文本", primary = true) { translate() }
        page.addView(translateButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(50)).apply { topMargin = dp(8) })

        buildManager()
    }

    private fun buildManager() {
        scrim = View(this).apply {
            setBackgroundColor(color(0x66000000))
            alpha = 0f
            visibility = View.GONE
            setOnClickListener { closeManager() }
        }
        root.addView(scrim, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        managerPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedTop(0xFFF5F1E8)
            visibility = View.GONE
            elevation = dp(18).toFloat()
        }
        root.addView(managerPanel, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT).apply {
            topMargin = dp(28)
        })

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(22), dp(16), dp(16), dp(10))
        }
        header.addView(label("选项", 26, 0xFF22231F, true).apply {
            typeface = Typeface.create("serif", Typeface.BOLD)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(button("收起", primary = false) { closeManager() }.apply {
            textSize = 13f
        }, LinearLayout.LayoutParams(dp(84), dp(40)))
        managerPanel.addView(header)

        managerPanel.addView(label("应用设置与本地模型文件管理。", 13, 0xFF69685F).apply {
            setPadding(dp(22), 0, dp(22), dp(6))
        })

        val managerScroll = ScrollView(this)
        val managerContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(10), dp(22), dp(28))
        }
        managerScroll.addView(managerContent)
        managerPanel.addView(managerScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        managerContent.addView(sectionTitle("模型").apply { setPadding(dp(2), 0, 0, dp(8)) })
        ModelCatalog.entries.forEach { model ->
            managerContent.addView(buildModelCard(model))
        }

        cleanupButton = button("清理未完成的临时文件", primary = false) { cleanupFiles() }
        managerContent.addView(cleanupButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(46)).apply { topMargin = dp(10) })
        managerContent.addView(label("", 12, 0xFF89877E).apply {
            setPadding(dp(4), dp(14), dp(4), 0)
            text = "可用空间：${Formatter.formatShortFileSize(this@MainActivity, files.usableSpace())}"
        })
    }

    private fun buildModelCard(model: ModelCatalog): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(15), dp(16), dp(14))
            background = rounded(0xFFFFFEFA, 0xFFE5DFD3, 1)
        }
        val params = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        params.bottomMargin = dp(12)
        card.layoutParams = params

        card.addView(label(model.title, 17, 0xFF25251F, true))
        val status = label("", 12, 0xFF69685F).apply { setPadding(0, dp(5), 0, dp(3)) }
        card.addView(status)
        card.addView(label(model.fileName, 11, 0xFF89877E).apply { setPadding(0, 0, 0, dp(10)) })

        val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            visibility = View.GONE
            progressTintList = android.content.res.ColorStateList.valueOf(color(0xFFB74629))
        }
        card.addView(progress, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(5)))

        val detail = label("", 12, 0xFF796A55).apply { setPadding(0, dp(7), 0, dp(9)) }
        card.addView(detail)

        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val download = button("下载", primary = true) { downloadModel(model) }
        val import = button("导入", primary = false) {
            pendingImportModel = model
            openModel.launch(arrayOf("application/octet-stream", "*/*"))
        }
        val delete = button("删除", primary = false) { confirmDelete(model) }
        actions.addView(download, weightedParams(1.15f, end = 5))
        actions.addView(import, weightedParams(0.85f, start = 5, end = 5))
        actions.addView(delete, weightedParams(0.85f, start = 5))
        card.addView(actions)

        cards[model] = ModelCard(status, detail, progress, download, import, delete)
        return card
    }

    private fun installPullToManage() {
        var startY = 0f
        var startX = 0f
        var triggered = false
        homeScroll.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startY = event.rawY
                    startX = event.rawX
                    triggered = false
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!triggered && !managerOpen && homeScroll.scrollY == 0) {
                        val dy = event.rawY - startY
                        val dx = kotlin.math.abs(event.rawX - startX)
                        if (dy > dp(64) && dy > dx * 1.4f) {
                            triggered = true
                            openManager()
                        }
                    }
                }
            }
            false
        }
    }

    private fun openManager() {
        if (managerOpen) return
        managerOpen = true
        refreshManager()
        scrim.visibility = View.VISIBLE
        scrim.animate().alpha(1f).setDuration(220).start()
        managerPanel.visibility = View.VISIBLE
        managerPanel.translationY = managerPanel.height.toFloat().coerceAtLeast(root.height.toFloat())
        managerPanel.animate()
            .translationY(0f)
            .setDuration(380)
            .setInterpolator(OvershootInterpolator(0.9f))
            .start()
    }

    private fun closeManager() {
        if (!managerOpen) return
        managerOpen = false
        managerPanel.animate()
            .translationY(managerPanel.height.toFloat().coerceAtLeast(root.height.toFloat()))
            .setDuration(240)
            .withEndAction { managerPanel.visibility = View.GONE }
            .start()
        scrim.animate().alpha(0f).setDuration(200).withEndAction { scrim.visibility = View.GONE }.start()
    }

    private fun refreshLanguages() {
        if (!::languageSpinner.isInitialized) return
        val languages = selectedModel.targetLanguages
        selectedLanguage = preferences.getString("language-${selectedModel.name}", "英语")
            ?.takeIf(languages::contains) ?: "英语"
        languageSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, languages)
        languageSpinner.setSelection(languages.indexOf(selectedLanguage).coerceAtLeast(0))
        languageSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                selectedLanguage = languages[position]
                preferences.edit().putString("language-${selectedModel.name}", selectedLanguage).apply()
            }
        }
        languageSpinner.setSelection(languages.indexOf(selectedLanguage).coerceAtLeast(0))
    }

    private fun refreshModelStatus() {
        if (!::translateButton.isInitialized) return
        styleEnabled(translateButton, files.isInstalled(selectedModel) && !isTranslating)
        if (::modelSpinner.isInitialized) {
            (modelSpinner.adapter as? ModelAdapter)?.notifyDataSetChanged()
        }
    }

    private fun preloadSelectedModel() {
        val model = selectedModel
        if (!files.isInstalled(model)) return
        preloadJob?.cancel()
        preloadJob = lifecycleScope.launch {
            try {
                translator.preload(files.file(model).absolutePath, model == ModelCatalog.INDEX_TRANSLATE)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
            }
        }
    }

    private fun refreshManager() {
        ModelCatalog.entries.forEach { model ->
            val card = cards[model] ?: return@forEach
            val installed = files.isInstalled(model)
            val partial = files.hasPartial(model)
            card.status.text = when {
                installed -> "已安装  ·  ${model.expectedSizeLabel()}  ·  ${files.file(model).absolutePath}"
                partial -> "未完成  ·  ${model.expectedSizeLabel()}  ·  可继续下载或重新导入"
                else -> "未安装  ·  ${model.expectedSizeLabel()}"
            }
            card.download.text = when {
                isTransferring && model == transferModel && !transferIsImport -> "下载中…"
                isTransferring && model == transferModel && transferIsImport -> "导入中…"
                installed -> "重新下载"
                partial -> "继续下载"
                else -> "下载"
            }
            val idle = !isTransferring
            styleEnabled(card.download, idle)
            styleEnabled(card.import, idle)
            styleEnabled(card.delete, idle && (installed || partial))
        }
        if (::cleanupButton.isInitialized) styleEnabled(cleanupButton, !isTransferring)
    }

    private fun downloadModel(model: ModelCatalog) {
        if (isTransferring) {
            toast("已有传输任务正在进行")
            return
        }
        isTransferring = true
        transferModel = model
        transferIsImport = false
        resetProgressSpeed()
        val card = cards[model]
        card?.progress?.let {
            it.visibility = View.VISIBLE
            it.progress = 0
        }
        card?.detail?.text = "正在下载，支持断点续传..."
        refreshManager()
        transferJob = lifecycleScope.launch {
            try {
                files.download(model) { received -> updateTransferProgress(model, received, "下载中") }
                card?.detail?.text = "下载完成，已通过 SHA-256 校验。"
                toast("${model.title} 已安装")
            } catch (cancelled: CancellationException) {
                card?.detail?.text = "下载已暂停，下次可继续。"
                throw cancelled
            } catch (error: Exception) {
                card?.detail?.text = error.message ?: "下载失败"
            } finally {
                isTransferring = false
                transferModel = null
                card?.progress?.visibility = View.GONE
                refreshManager()
                refreshModelStatus()
                if (model == selectedModel) preloadSelectedModel()
            }
        }
    }

    private fun importModel(model: ModelCatalog, uri: Uri) {
        if (isTransferring) {
            toast("已有传输任务正在进行")
            return
        }
        isTransferring = true
        transferModel = model
        transferIsImport = true
        resetProgressSpeed()
        val card = cards[model]
        card?.progress?.let {
            it.visibility = View.VISIBLE
            it.progress = 0
        }
        card?.detail?.text = "正在复制并校验所选 GGUF 文件..."
        refreshManager()
        transferJob = lifecycleScope.launch {
            try {
                files.import(model, uri) { copied -> updateTransferProgress(model, copied, "导入中") }
                card?.detail?.text = "导入完成，已通过 SHA-256 校验。"
                toast("${model.title} 已导入")
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                card?.detail?.text = error.message ?: "导入失败"
            } finally {
                isTransferring = false
                transferModel = null
                card?.progress?.visibility = View.GONE
                refreshManager()
                refreshModelStatus()
                if (model == selectedModel) preloadSelectedModel()
            }
        }
    }

    private fun resetProgressSpeed() {
        lastProgressBytes = 0L
        lastProgressTime = 0L
        smoothedSpeed = 0.0
    }

    private fun updateTransferProgress(model: ModelCatalog, received: Long, prefix: String) = runOnUiThread {
        val card = cards[model] ?: return@runOnUiThread
        val now = SystemClock.elapsedRealtime()
        if (lastProgressTime > 0L && now > lastProgressTime && received >= lastProgressBytes) {
            val instant = (received - lastProgressBytes) * 1000.0 / (now - lastProgressTime)
            smoothedSpeed = if (smoothedSpeed == 0.0) instant else smoothedSpeed * 0.7 + instant * 0.3
        }
        lastProgressBytes = received
        lastProgressTime = now
        val fraction = ((received * 1000L) / model.sizeBytes).toInt().coerceIn(0, 1000)
        val speed = if (smoothedSpeed > 0) "  ·  ${Formatter.formatShortFileSize(this, smoothedSpeed.toLong())}/s" else ""
        card.progress.progress = fraction
        card.detail.text = "$prefix ${Formatter.formatShortFileSize(this, received)} / ${Formatter.formatShortFileSize(this, model.sizeBytes)}  ·  ${fraction / 10}%$speed"
    }

    private fun confirmDelete(model: ModelCatalog) {
        if (isTranslating) {
            toast("翻译进行中，请稍后再删除模型")
            return
        }
        AlertDialog.Builder(this)
            .setTitle("删除模型")
            .setMessage("将从本机移除 ${model.title} 及其未完成的临时文件。")
            .setNegativeButton("取消", null)
            .setPositiveButton("删除") { _, _ ->
                files.delete(model)
                translator.closeAsync()
                cards[model]?.detail?.text = "模型文件已删除。"
                refreshManager()
                refreshModelStatus()
                toast("已删除 ${model.title}")
            }
            .show()
    }

    private fun cleanupFiles() {
        if (isTransferring) {
            toast("传输进行中，暂时无法清理")
            return
        }
        val freed = files.cleanup()
        ModelCatalog.entries.forEach { cards[it]?.detail?.text = "" }
        refreshManager()
        refreshModelStatus()
        toast(if (freed > 0) "已清理 ${Formatter.formatShortFileSize(this, freed)}" else "没有需要清理的文件")
    }

    private fun translate() {
        val text = input.text.toString().trim()
        if (text.isEmpty()) {
            toast("请先输入待翻译文本")
            return
        }
        if (isTranslating) return
        val model = selectedModel
        val target = selectedLanguage
        val modelFile = files.file(model)
        if (!files.isInstalled(model)) {
            refreshModelStatus()
            toast("请先在模型管理中安装所选模型")
            return
        }

        isTranslating = true
        output.text = "正在准备本地模型..."
        translateButton.text = "正在翻译..."
        styleEnabled(translateButton, false)
        modelSpinner.isEnabled = false
        languageSpinner.isEnabled = false
        translationJob = lifecycleScope.launch {
            try {
                output.text = translator.translate(
                    modelFile.absolutePath,
                    model == ModelCatalog.INDEX_TRANSLATE,
                    translationPrompt(model, target, text),
                )
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                output.text = "翻译失败：${error.message ?: "未知错误"}"
            } finally {
                isTranslating = false
                translateButton.text = "翻译文本"
                modelSpinner.isEnabled = true
                languageSpinner.isEnabled = true
                refreshModelStatus()
            }
        }
    }

    private fun translationPrompt(model: ModelCatalog, target: String, text: String): String = when (model.promptStyle) {
        PromptStyle.HY_MT3 -> "将以下文本翻译为 $target，注意只需要输出翻译后的结果，不要额外解释：\n\n$text"
        PromptStyle.INDEX -> "请将以下文本翻译为$target，直接输出翻译结果，不要进行任何解释。\n\n$text"
    }

    override fun onDestroy() {
        translationJob?.cancel()
        transferJob?.cancel()
        preloadJob?.cancel()
        translator.closeAsync()
        super.onDestroy()
    }

    private fun sectionTitle(title: String) = label(title, 12, 0xFFB74629, true).apply {
        setPadding(dp(2), dp(14), 0, dp(6))
    }

    private fun label(text: String, size: Int, textColor: Long, bold: Boolean = false) = TextView(this).apply {
        this.text = text
        textSize = size.toFloat()
        setTextColor(color(textColor))
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun selectPanel(content: View) = LinearLayout(this).apply {
        setPadding(dp(14), 0, dp(4), 0)
        background = GradientDrawable().apply {
            cornerRadius = dp(16).toFloat()
            setColor(color(0xFFEDE6DA))
        }
        addView(content, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(54)))
    }

    private fun panel(content: View) = LinearLayout(this).apply {
        setPadding(dp(11), dp(4), dp(11), dp(4))
        background = rounded(0xFFFFFEFA, 0xFFE5DFD3, 1)
        addView(content, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)))
    }

    private fun button(title: String, primary: Boolean, action: () -> Unit) = Button(this).apply {
        text = title
        textSize = 14f
        isAllCaps = false
        minimumHeight = 0
        minHeight = 0
        setPadding(dp(18), 0, dp(18), 0)
        stateListAnimator = null
        setTextColor(color(if (primary) 0xFFFFFFFF else 0xFF3B2F28))
        background = if (primary) {
            ripple(0xFFB74629, 0x40FFFFFF)
        } else {
            ripple(0xFFE8DED1, 0x33000000)
        }
        setOnClickListener { action() }
    }

    private fun ripple(fill: Long, rippleColor: Long) = RippleDrawable(
        ColorStateList.valueOf(color(rippleColor)),
        GradientDrawable().apply {
            cornerRadius = dp(22).toFloat()
            setColor(color(fill))
        },
        null,
    )

    private fun rounded(fill: Long, stroke: Long, width: Int) = GradientDrawable().apply {
        cornerRadius = dp(14).toFloat()
        setColor(color(fill))
        setStroke(dp(width), color(stroke))
    }

    private fun roundedTop(fill: Long) = GradientDrawable().apply {
        setColor(color(fill))
        val r = dp(20).toFloat()
        cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
    }

    private fun color(value: Long) = (value and 0xFFFFFFFF).toInt()
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    private fun weightedParams(weight: Float, start: Int = 0, end: Int = 0) = LinearLayout.LayoutParams(0, dp(44), weight).apply {
        marginStart = dp(start)
        marginEnd = dp(end)
    }

    private fun styleEnabled(view: View, enabled: Boolean) {
        view.isEnabled = enabled
        view.alpha = if (enabled) 1f else 0.4f
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    private inner class ModelAdapter : ArrayAdapter<ModelCatalog>(
        this@MainActivity,
        android.R.layout.simple_spinner_dropdown_item,
        ModelCatalog.entries,
    ) {
        override fun areAllItemsEnabled() = false

        override fun isEnabled(position: Int) = getItem(position)?.let(files::isInstalled) == true

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
            (super.getView(position, convertView, parent) as TextView).also { decorate(it, position) }

        override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup): View =
            (super.getDropDownView(position, convertView, parent) as TextView).also { decorate(it, position) }

        private fun decorate(view: TextView, position: Int) {
            val installed = getItem(position)?.let(files::isInstalled) == true
            view.setTextColor(color(if (installed) 0xFF25251F else 0xFFA8A49A))
        }
    }

    private class ModelCard(
        val status: TextView,
        val detail: TextView,
        val progress: ProgressBar,
        val download: Button,
        val import: Button,
        val delete: Button,
    )
}
