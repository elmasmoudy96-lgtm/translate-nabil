package com.nabil.translate

import android.app.Activity
import android.app.ActivityManager
import android.app.DownloadManager
import android.content.ClipData
import android.content.ClipboardManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.WindowManager
import android.widget.*
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import java.io.File
import java.util.concurrent.Executors

private const val MODEL_FILE = "gemma-4-E2B-it.litertlm"
private const val MODEL_URL =
    "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/main/$MODEL_FILE"

/** Turns an idea written in Arabic or Darija into a professional French paragraph, on the phone. */
class AiActivity : Activity() {
    private val worker = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private val poll = Runnable { refresh() }
    private var engine: Engine? = null // used only on the worker thread
    private var busy = false

    private lateinit var status: TextView
    private lateinit var downloadButton: Button
    private lateinit var generateButton: Button
    private lateinit var input: EditText
    private lateinit var style: Spinner
    private lateinit var output: TextView

    private val styles = listOf(
        "رسمي / إداري" to "un registre formel et administratif",
        "مهني" to "un registre professionnel, clair et courtois",
        "رسالة بسيطة" to "un registre simple et naturel",
    )

    private val model get() = File(getExternalFilesDir(null), MODEL_FILE)
    private val prefs get() = getSharedPreferences("ai", MODE_PRIVATE)
    private val downloads get() = getSystemService(DOWNLOAD_SERVICE) as DownloadManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (16 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            fitsSystemWindows = true
        }
        status = TextView(this)
        downloadButton = button("⬇ تنزيل النموذج (2.6 GB، يفضل Wi-Fi)") { download() }
        input = EditText(this).apply {
            hint = "اشرح فكرتك بالعربية أو بالدارجة"
            textSize = 20f
            minLines = 4
            textDirection = View.TEXT_DIRECTION_FIRST_STRONG
        }
        style = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@AiActivity, android.R.layout.simple_spinner_dropdown_item, styles.map { it.first }
            )
        }
        generateButton = button("✨ اكتب بالفرنسية") { generate() }
        output = TextView(this).apply {
            textSize = 20f
            setTextIsSelectable(true)
            textDirection = View.TEXT_DIRECTION_LTR
            setPadding(0, pad, 0, pad)
        }
        listOf(status, downloadButton, input, style, generateButton, output).forEach { root.addView(it) }
        root.addView(button("نسخ / Copier") {
            val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("paragraph", output.text))
        })
        setContentView(ScrollView(this).apply { addView(root) })
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    override fun onPause() {
        handler.removeCallbacks(poll)
        super.onPause()
    }

    private fun button(label: String, action: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        setOnClickListener { action() }
    }

    private fun download() {
        model.delete()
        val request = DownloadManager.Request(Uri.parse(MODEL_URL))
            .setTitle("translate Nabil: نموذج الذكاء الاصطناعي")
            .setDestinationInExternalFilesDir(this, null, MODEL_FILE)
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
        prefs.edit().putLong("download", downloads.enqueue(request)).apply()
        refresh()
    }

    /** Shows whether the model is missing, downloading or ready. */
    private fun refresh() {
        handler.removeCallbacks(poll)
        val id = prefs.getLong("download", -1)
        var running = false
        var failed = false
        var percent = 0L
        if (id != -1L) {
            val found = downloads.query(DownloadManager.Query().setFilterById(id)).use {
                if (!it.moveToFirst()) return@use false
                val state = it.getInt(it.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                val done = it.getLong(it.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                val total = it.getLong(it.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                if (total > 0) percent = done * 100 / total
                failed = state == DownloadManager.STATUS_FAILED
                running = !failed && state != DownloadManager.STATUS_SUCCESSFUL
                if (state == DownloadManager.STATUS_SUCCESSFUL) prefs.edit().remove("download").apply()
                true
            }
            // Cancelled from the notification: the file is incomplete.
            if (!found || failed) {
                prefs.edit().remove("download").apply()
                model.delete()
            }
        }
        val ready = !running && model.exists()
        status.text = when {
            running -> "… جاري تنزيل النموذج: $percent%"
            failed -> "فشل التنزيل. تحقق من الإنترنت والمساحة، ثم أعد المحاولة."
            ready -> "✅ النموذج جاهز، يعمل دون إنترنت"
            else -> "نزّل النموذج مرة واحدة للعمل دون إنترنت"
        } + memoryWarning()
        downloadButton.visibility = if (ready || running) View.GONE else View.VISIBLE
        generateButton.isEnabled = ready && !busy
        if (running) handler.postDelayed(poll, 1000)
    }

    private fun memoryWarning(): String {
        val info = ActivityManager.MemoryInfo()
        (getSystemService(ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(info)
        return if (info.totalMem < 5_000_000_000L)
            "\n⚠ ذاكرة هاتفك محدودة (4 GB تقريباً): قد يكون النموذج بطيئاً أو يغلق التطبيق."
        else ""
    }

    private fun generate() {
        val idea = input.text.toString().trim()
        if (idea.isEmpty() || busy) return
        busy = true
        generateButton.isEnabled = false
        output.text = "… قد يستغرق الأمر دقيقة أو أكثر"
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val register = styles[style.selectedItemPosition].second
        val path = model.absolutePath
        val cache = cacheDir.path
        worker.execute {
            val result = try {
                val running = engine ?: Engine(
                    EngineConfig(modelPath = path, backend = Backend.CPU(), cacheDir = cache)
                ).also {
                    it.initialize()
                    engine = it
                }
                val instruction = "Tu es un rédacteur professionnel. L'utilisateur explique son idée " +
                    "en arabe ou en darija marocaine. Comprends l'intention et rédige un seul " +
                    "paragraphe en français correct, avec $register. N'invente aucun nom, date ni " +
                    "chiffre. Réponds uniquement avec le paragraphe."
                running.createConversation(
                    ConversationConfig(systemInstruction = Contents.of(instruction))
                ).use { it.sendMessage(idea).toString().trim() }
            } catch (e: Exception) {
                "تعذر التشغيل: ${e.localizedMessage}"
            }
            runOnUiThread {
                busy = false
                output.text = result
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                refresh()
            }
        }
    }

    override fun onDestroy() {
        worker.execute { engine?.close() }
        worker.shutdown()
        super.onDestroy()
    }
}
