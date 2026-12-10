package com.nabil.translate

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.view.View
import android.widget.*
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.Locale

class MainActivity : Activity() {
    private var arToFr = true
    private var translator: Translator? = null
    private var tts: TextToSpeech? = null
    private lateinit var direction: TextView
    private lateinit var input: EditText
    private lateinit var output: TextView
    private lateinit var status: TextView
    private lateinit var downloadButton: Button
    private lateinit var history: History
    private var ready = false
    private var translatedSource = ""
    private val handler = Handler(Looper.getMainLooper())
    private val autoTranslate = Runnable { translate() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (16 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            fitsSystemWindows = true
        }
        direction = TextView(this).apply { textSize = 22f; textAlignment = View.TEXT_ALIGNMENT_CENTER }
        input = EditText(this).apply { textSize = 20f; minLines = 4; textDirection = View.TEXT_DIRECTION_FIRST_STRONG }
        output = TextView(this).apply {
            textSize = 22f
            setTextIsSelectable(true)
            textDirection = View.TEXT_DIRECTION_FIRST_STRONG
            setPadding(0, pad, 0, pad)
        }
        history = History(this)
        status = TextView(this).apply { textAlignment = View.TEXT_ALIGNMENT_CENTER }
        downloadButton = button("⬇ تنزيل اللغتين / Télécharger") { download() }
        root.addView(status)
        root.addView(downloadButton)
        root.addView(button("✨ كتابة احترافية بالذكاء الاصطناعي") {
            startActivity(Intent(this, AiActivity::class.java))
        })
        root.addView(direction)
        root.addView(button("⇄ عكس / Inverser") {
            arToFr = !arToFr
            val previous = if (translatedSource.isEmpty()) input.text.toString() else output.text.toString()
            setup()
            input.setText(previous)
        })
        root.addView(input)
        root.addView(button("✕ مسح / Effacer") { input.setText("") })
        root.addView(button("🎤 تحدث / Parler") { listen() })
        root.addView(button("📷 نص فرنسي من صورة / Texte d'une image") { pickImage() })
        root.addView(output)
        root.addView(button("🔊 استمع / Écouter") { speak() })
        root.addView(button("نسخ / Copier") {
            val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("translation", output.text))
        })
        root.addView(button("⭐ حفظ في المفضلة / Favori") {
            if (translatedSource.isNotEmpty()) {
                history.add(translatedSource, output.text.toString(), favorite = true)
                toast("تم الحفظ")
            }
        })
        root.addView(button("🕘 السجل / Historique") { showHistory(false) })
        root.addView(button("★ المفضلة / Favoris") { showHistory(true) })
        setContentView(ScrollView(this).apply { addView(root) })
        tts = TextToSpeech(this) {}
        setup()
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                translatedSource = ""
                output.text = ""
                handler.removeCallbacks(autoTranslate)
                handler.postDelayed(autoTranslate, 500)
            }
        })
        checkModels()
        val shared = intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)
            ?: intent.getCharSequenceExtra(Intent.EXTRA_TEXT)
        if (savedInstanceState == null && shared != null) fill(shared.toString())
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    /** Picks the direction from the script of the text, then shows it. */
    private fun fill(text: String) {
        val arabic = text.count { it in '\u0600'..'\u06FF' }
        val latin = text.count { it.isLetter() && it < '\u0250' }
        if (arabic != latin && (arabic > latin) != arToFr) {
            arToFr = arabic > latin
            setup()
        }
        input.setText(text)
    }

    private fun checkModels() {
        val manager = RemoteModelManager.getInstance()
        manager.getDownloadedModels(TranslateRemoteModel::class.java).addOnSuccessListener { models ->
            val codes = models.map { it.language }
            ready = TranslateLanguage.ARABIC in codes && TranslateLanguage.FRENCH in codes
            status.text = if (ready) "✅ جاهز للعمل دون إنترنت / Prêt hors ligne"
                else "⚠ نزّل اللغتين مرة واحدة (يلزم الإنترنت)"
            downloadButton.visibility = if (ready) View.GONE else View.VISIBLE
            if (ready) translate()
        }
    }

    private fun download() {
        status.text = "… جاري التنزيل / Téléchargement"
        downloadButton.isEnabled = false
        translator?.downloadModelIfNeeded(DownloadConditions.Builder().build())
            ?.addOnSuccessListener { checkModels() }
            ?.addOnFailureListener { status.text = "فشل التنزيل: ${it.localizedMessage}" }
            ?.addOnCompleteListener { downloadButton.isEnabled = true }
    }

    private fun pickImage() {
        val intent = Intent(Intent.ACTION_GET_CONTENT).setType("image/*")
        try {
            startActivityForResult(intent, 2)
        } catch (e: ActivityNotFoundException) {
            toast("لا يوجد تطبيق لاختيار الصور")
        }
    }

    private fun readImage(data: Intent) {
        val uri = data.data ?: return
        val image = try {
            InputImage.fromFilePath(this, uri)
        } catch (e: java.io.IOException) {
            toast("تعذر فتح الصورة")
            return
        }
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        recognizer.process(image)
            .addOnSuccessListener { if (it.text.isBlank()) toast("لم يتم العثور على نص") else fill(it.text) }
            .addOnFailureListener { toast("تعذرت قراءة الصورة") }
            .addOnCompleteListener { recognizer.close() }
    }

    private fun showHistory(favoritesOnly: Boolean) {
        val entries = history.all().filter { !favoritesOnly || it.favorite }
        val labels = entries.map { (if (it.favorite) "★ " else "") + it.source + "\n" + it.result }
        val builder = AlertDialog.Builder(this)
            .setTitle(if (favoritesOnly) "المفضلة (ضغطة مطولة للإزالة)" else "السجل (ضغطة مطولة للمفضلة)")
            .setItems(labels.toTypedArray()) { _, i -> fill(entries[i].source) }
            .setPositiveButton("إغلاق", null)
        if (!favoritesOnly) builder.setNegativeButton("مسح السجل") { _, _ -> history.clear() }
        val dialog = builder.show()
        dialog.listView.setOnItemLongClickListener { _, _, i, _ ->
            history.toggle(entries[i])
            dialog.dismiss()
            showHistory(favoritesOnly)
            true
        }
    }

    // Keeps only finished sentences in the history, not every keystroke.
    override fun onPause() {
        if (translatedSource.isNotEmpty()) history.add(translatedSource, output.text.toString())
        super.onPause()
    }

    private fun button(label: String, action: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        setOnClickListener { action() }
    }

    private fun setup() {
        translator?.close()
        val source = if (arToFr) TranslateLanguage.ARABIC else TranslateLanguage.FRENCH
        val target = if (arToFr) TranslateLanguage.FRENCH else TranslateLanguage.ARABIC
        translator = Translation.getClient(
            TranslatorOptions.Builder().setSourceLanguage(source).setTargetLanguage(target).build()
        )
        translatedSource = ""
        output.text = ""
        direction.text = if (arToFr) "العربية ← Français" else "Français → العربية"
        input.hint = if (arToFr) "اكتب هنا" else "Écrivez ici"
    }

    private fun translate() {
        val text = input.text.toString().trim()
        val current = translator ?: return
        if (!ready || text.isEmpty()) return
        current.translate(text)
            .addOnSuccessListener {
                if (current === translator && text == input.text.toString().trim()) {
                    output.text = it
                    translatedSource = text
                }
            }
            .addOnFailureListener {
                if (current === translator) output.text = "تعذرت الترجمة: ${it.localizedMessage}"
            }
    }

    private fun listen() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, if (arToFr) "ar-MA" else "fr-FR")
        try {
            startActivityForResult(intent, 1)
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, "التعرف على الصوت غير متوفر", Toast.LENGTH_SHORT).show()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        if (requestCode == 2 && data != null) readImage(data)
        if (requestCode != 1) return
        val spoken = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull() ?: return
        input.setText(spoken)
    }

    private fun speak() {
        val engine = tts ?: return
        if (engine.setLanguage(Locale(if (arToFr) "fr" else "ar")) < TextToSpeech.LANG_AVAILABLE) {
            Toast.makeText(this, "صوت هذه اللغة غير مثبت", Toast.LENGTH_SHORT).show()
            return
        }
        engine.speak(output.text, TextToSpeech.QUEUE_FLUSH, null, "out")
    }

    override fun onDestroy() {
        handler.removeCallbacks(autoTranslate)
        translator?.close()
        tts?.shutdown()
        super.onDestroy()
    }
}
