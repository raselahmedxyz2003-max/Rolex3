package com.rolex.app

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Path
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.ContactsContract
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.telecom.TelecomManager
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.LinearLayout
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import java.util.Locale

// =====================================================================
//  ROLEX - sob kichu ek file e
//  1) MainActivity   - permission + start button
//  2) RolexService   - sob somoy shune, command bujhe kaj kore
//  3) RolexAccess    - screen e tap / scroll / click kore (Accessibility)
// =====================================================================

// ---------------- Command er shobdo (Bangla + English) ----------------
private val WAKE = listOf("rolex", "rollex", "rolax", "রোলেক্স", "রলেক্স", "রোলেক্‌স")
private val STOP = listOf("thamo", "thamun", "stop", "bondho", "থামো", "থামুন", "বন্ধ")
private val OPEN = listOf("kholo", "khol", "open", "খোল", "খুলো", "খুল", "খোলো", "ওপেন", "চালু")
private val ANSWER = listOf("dhoro", "dhor", "receive", "answer", "ধর", "রিসিভ")
private val REJECT = listOf("kato", "kat", "cut", "reject", "কাট", "কেটে", "কাটো")
private val BACK = listOf("back", "ferot", "পিছনে", "পেছনে", "ফিরে", "ব্যাক")
private val HOME = listOf("home", "হোম")
private val SCROLL = listOf("scroll", "স্ক্রল", "স্ক্রোল")
private val FB = listOf("facebook", "ফেসবুক", "fb")
private val WHATSAPP = listOf("whatsapp", "হোয়াটসঅ্যাপ", "হোয়াটসাপ", "হোয়াটস অ্যাপ")
private val WRITE = listOf("likho", "likh", "লিখ", "message", "মেসেজ", "sms", "এসএমএস", "pathao", "পাঠাও")
private val MUSIC = listOf("gan", "gaan", "গান", "music", "মিউজিক", "song", "songs")
private val YOUTUBE = listOf("youtube", "ইউটিউব")
private val PLAY = listOf("play", "chalao", "chalau", "shonao", "khuj", "search", "বাজাও", "চালাও", "শোনাও", "খোঁজ", "প্লে")
private val YES = listOf("ha", "hya", "hyan", "yes", "ok", "okay", "pathao", "হ্যাঁ", "হ্যা", "হা", "পাঠাও", "জি", "ঠিক")
private val FILLER = listOf(
    "e", "te", "ta", "ekta", "koro", "kor", "korun", "dao", "din", "jonno", "lagao",
    "এ", "তে", "একটা", "করো", "করুন", "দাও", "দিন", "জন্য", "লাগাও", "অ্যাপ", "app", "ta"
)
private val APP_ALIASES = mapOf(
    "ফেসবুক" to "facebook", "ইউটিউব" to "youtube", "হোয়াটসঅ্যাপ" to "whatsapp",
    "ক্যামেরা" to "camera", "সেটিংস" to "settings", "গ্যালারি" to "gallery",
    "মেসেঞ্জার" to "messenger", "ক্রোম" to "chrome", "গুগল" to "google",
    "ইমো" to "imo", "ফোন" to "phone", "ক্যালকুলেটর" to "calculator", "ঘড়ি" to "clock"
)

private fun has(t: String, words: List<String>) = words.any { t.contains(it) }
private fun hasWord(t: String, words: List<String>) = t.split(" ").any { it in words }
private fun strip(t: String, drop: List<String>) =
    t.split(" ").filter { it.isNotBlank() && it !in drop }.joinToString(" ")

// =====================================================================
//  1) MainActivity
// =====================================================================
class MainActivity : AppCompatActivity() {

    private val permLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        if (result[Manifest.permission.RECORD_AUDIO] == true) {
            ContextCompat.startForegroundService(this, Intent(this, RolexService::class.java))
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 48, 48, 48)
        }
        layout.addView(Button(this).apply {
            text = "1. Accessibility chalu koro (Rolex)"
            setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        })
        layout.addView(Button(this).apply {
            text = "2. Display over other apps allow koro"
            setOnClickListener {
                startActivity(
                    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
                )
            }
        })
        layout.addView(Button(this).apply {
            text = "3. Rolex Start"
            setOnClickListener {
                permLauncher.launch(
                    arrayOf(
                        Manifest.permission.RECORD_AUDIO,
                        Manifest.permission.POST_NOTIFICATIONS,
                        Manifest.permission.ANSWER_PHONE_CALLS,
                        Manifest.permission.READ_CONTACTS,
                        Manifest.permission.READ_PHONE_STATE
                    )
                )
            }
        })
        setContentView(layout)
    }
}

// =====================================================================
//  2) RolexService - ear + brain
// =====================================================================
class RolexService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var speaking = false
    private var scrolling = false
    private var pending: ((String) -> Unit)? = null
    private val clearPending = Runnable { pending = null }

    private val scrollTask = object : Runnable {
        override fun run() {
            if (!scrolling) return
            RolexAccess.instance?.swipe(up = true)
            handler.postDelayed(this, 4000)
        }
    }

    override fun onCreate() {
        super.onCreate()
        showNotification()
        tts = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts?.setLanguage(Locale("bn", "BD"))
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(id: String?) {}
                    override fun onDone(id: String?) { endSpeaking() }
                    @Deprecated("Deprecated in Java")
                    override fun onError(id: String?) { endSpeaking() }
                })
            }
        }
        startListening()
    }

    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int) = START_STICKY

    override fun onDestroy() {
        scrolling = false
        handler.removeCallbacksAndMessages(null)
        recognizer?.destroy()
        tts?.shutdown()
        super.onDestroy()
    }

    // ---------- notification ----------
    private fun showNotification() {
        val channelId = "rolex"
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(channelId, "Rolex", NotificationManager.IMPORTANCE_LOW)
        )
        val notif = NotificationCompat.Builder(this, channelId)
            .setContentTitle("Rolex shunche")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setOngoing(true)
            .build()
        val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
        ServiceCompat.startForeground(this, 1, notif, type)
    }

    // ---------- shona ----------
    private fun startListening() {
        handler.post {
            recognizer?.destroy()
            recognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
                setRecognitionListener(listener)
            }
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "bn-BD")
            }
            recognizer?.startListening(intent)
        }
    }

    private fun restart(delayMs: Long = 400) {
        handler.postDelayed({ startListening() }, delayMs)
    }

    private val listener = object : RecognitionListener {
        override fun onResults(results: Bundle?) {
            results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()?.let { onHeard(it) }
            restart()
        }

        override fun onError(error: Int) {
            restart(if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) 1500 else 600)
        }

        override fun onReadyForSpeech(params: Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onPartialResults(partialResults: Bundle?) {}
        override fun onEvent(eventType: Int, params: Bundle?) {}
    }

    // ---------- bola ----------
    private fun speak(msg: String) {
        speaking = true
        tts?.speak(msg, TextToSpeech.QUEUE_FLUSH, null, "rolex")
    }

    private fun endSpeaking() {
        handler.postDelayed({ speaking = false }, 700)
    }

    // Prosno kore, porer kotha ta "pending" hishebe nibe (wake word lagbe na)
    private fun ask(question: String, cb: (String) -> Unit) {
        speak(question)
        pending = cb
        handler.removeCallbacks(clearPending)
        handler.postDelayed(clearPending, 25000)
    }

    // ---------- voice verification (shesh step) ----------
    // Ekhane pore speaker verification model boshabe. Ekhon sobar voice e kaj korbe.
    private fun isOwner(): Boolean = true

    // ---------- ja shunlo ----------
    private fun onHeard(text: String) {
        if (speaking) return
        val t = text.lowercase(Locale.ROOT).trim()
        Log.d("Rolex", "Heard: $t")
        if (!isOwner()) return

        pending?.let { cb ->
            pending = null
            handler.removeCallbacks(clearPending)
            cb(t)
            return
        }

        val wake = WAKE.firstOrNull { t.contains(it) } ?: return
        val command = t.substringAfter(wake).trim()
        if (command.isEmpty()) ask("জি বলুন") { handleCommand(it) } else handleCommand(command)
    }

    private fun handleCommand(c: String) {
        Log.d("Rolex", "Command: $c")
        when {
            has(c, STOP) -> { scrolling = false; speak("থামলাম") }
            has(c, WHATSAPP) && has(c, WRITE) -> whatsappFlow()
            has(c, MUSIC) || (has(c, YOUTUBE) && has(c, PLAY)) -> musicFlow(c)
            has(c, SCROLL) -> startScroll(c)
            has(c, ANSWER) -> answerCall()
            has(c, REJECT) -> endCall()
            has(c, BACK) -> RolexAccess.instance?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            has(c, HOME) -> RolexAccess.instance?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
            has(c, OPEN) -> openAppFlow(c)
            else -> speak("বুঝতে পারিনি")
        }
    }

    // ---------- activity chalu kora ----------
    private fun launch(i: Intent): Boolean {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            startActivity(i)
            true
        } catch (e: Exception) {
            Log.e("Rolex", "launch fail", e)
            false
        }
    }

    // ---------- je kono app khola ----------
    private fun openAppFlow(c: String) {
        val name = strip(c, OPEN + FILLER)
        if (name.isBlank()) {
            ask("কোন অ্যাপ খুলবো?") { openAppByName(it) }
        } else {
            openAppByName(name)
        }
    }

    private fun openAppByName(raw: String): Boolean {
        var q = raw.trim()
        APP_ALIASES.forEach { (k, v) -> q = q.replace(k, v) }
        q = q.trim()
        val pm = packageManager
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val match = pm.queryIntentActivities(main, 0)
            .firstOrNull { it.loadLabel(pm).toString().lowercase().contains(q) }
        val intent = match?.let { pm.getLaunchIntentForPackage(it.activityInfo.packageName) }
        return if (intent != null && launch(intent)) {
            speak("$q খুলছি")
            true
        } else {
            speak("$q নামে কোনো অ্যাপ পেলাম না")
            false
        }
    }

    // ---------- call dhora / kata ----------
    private fun answerCall() {
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                getSystemService(TelecomManager::class.java).acceptRingingCall()
                speak("কল ধরলাম")
            }
        } catch (e: SecurityException) {
            speak("কল ধরার পারমিশন নেই")
        }
    }

    @Suppress("DEPRECATION")
    private fun endCall() {
        try {
            if (Build.VERSION.SDK_INT >= 28) {
                getSystemService(TelecomManager::class.java).endCall()
                speak("কল কাটলাম")
            }
        } catch (e: SecurityException) {
            speak("কল কাটার পারমিশন নেই")
        }
    }

    // ---------- WhatsApp message ----------
    private fun whatsappFlow() {
        ask("কাকে পাঠাবো?") { name ->
            val number = findNumber(name)
            if (number == null) {
                speak("$name নামে কোনো কন্টাক্ট পেলাম না")
            } else {
                ask("কী লিখবো?") { msg ->
                    ask("$name কে পাঠাবো: $msg। পাঠাই?") { answer ->
                        if (hasWord(answer, YES)) sendWhatsApp(number, msg) else speak("বাতিল করলাম")
                    }
                }
            }
        }
    }

    private fun findNumber(name: String): String? {
        return try {
            contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER),
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?",
                arrayOf("%${name.trim()}%"),
                null
            )?.use { cur ->
                if (cur.moveToFirst()) normalizeNumber(cur.getString(0)) else null
            }
        } catch (e: SecurityException) {
            null
        }
    }

    // Bangladesh er number: 01XXXXXXXXX -> 8801XXXXXXXXX. Onno desh hole eta bodlaw.
    private fun normalizeNumber(raw: String): String {
        val d = raw.replace(Regex("[^0-9]"), "")
        return if (d.startsWith("0")) "88$d" else d
    }

    private fun sendWhatsApp(number: String, msg: String) {
        val uri = Uri.parse("https://wa.me/$number?text=${Uri.encode(msg)}")
        launch(Intent(Intent.ACTION_VIEW, uri).setPackage("com.whatsapp"))
        handler.postDelayed({
            val ok = RolexAccess.instance?.click("Send", "পাঠান") == true
            speak(if (ok) "পাঠিয়েছি" else "সেন্ড বাটন পাইনি")
        }, 3500)
    }

    // ---------- YouTube e gan ----------
    private fun musicFlow(c: String) {
        val q = strip(c, MUSIC + PLAY + YOUTUBE + FILLER)
        if (q.isBlank()) {
            ask("কোন ধরনের গান শুনতে চান? স্যাড, রোমান্টিক, পার্টি, নাকি অন্য কিছু?") { mood ->
                playYoutube("$mood song")
            }
        } else {
            playYoutube(q)
        }
    }

    private fun playYoutube(q: String) {
        val yt = Intent(Intent.ACTION_SEARCH)
            .setPackage("com.google.android.youtube")
            .putExtra("query", q)
        if (!launch(yt)) {
            launch(
                Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse("https://www.youtube.com/results?search_query=${Uri.encode(q)}")
                )
            )
        }
        speak("$q চালাচ্ছি")
        handler.postDelayed({
            val a = RolexAccess.instance ?: return@postDelayed
            // prothom video te click; na pele screen er upor dike tap
            if (!a.click("play video", "Play video")) a.tapScreen(0.5f, 0.28f)
        }, 4500)
    }

    // ---------- Facebook / je kono app scroll ----------
    private fun startScroll(c: String) {
        if (RolexAccess.instance == null) {
            speak("আগে অ্যাক্সেসিবিলিটি চালু করুন")
            return
        }
        scrolling = false
        handler.removeCallbacks(scrollTask)
        val delay = if (has(c, FB)) {
            openAppByName("facebook")
            4500L
        } else {
            500L
        }
        scrolling = true
        handler.postDelayed(scrollTask, delay)
    }
}

// =====================================================================
//  3) RolexAccess - screen e hat er kaj
// =====================================================================
class RolexAccess : AccessibilityService() {

    companion object {
        var instance: RolexAccess? = null
    }

    override fun onServiceConnected() {
        instance = this
    }

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        return super.onUnbind(intent)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    // up = true hole feed niche jabe (angul niche theke upore tane)
    fun swipe(up: Boolean) {
        val dm = resources.displayMetrics
        val x = dm.widthPixels / 2f
        val y1 = dm.heightPixels * if (up) 0.75f else 0.25f
        val y2 = dm.heightPixels * if (up) 0.25f else 0.75f
        val path = Path().apply { moveTo(x, y1); lineTo(x, y2) }
        dispatchGesture(
            GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, 350))
                .build(),
            null, null
        )
    }

    fun tapScreen(xFraction: Float, yFraction: Float) {
        val dm = resources.displayMetrics
        val path = Path().apply { moveTo(dm.widthPixels * xFraction, dm.heightPixels * yFraction) }
        dispatchGesture(
            GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, 60))
                .build(),
            null, null
        )
    }

    // Screen e ei likha (text ba content description) wala button e click kore
    fun click(vararg labels: String): Boolean {
        val root = rootInActiveWindow ?: return false
        for (label in labels) {
            for (n in root.findAccessibilityNodeInfosByText(label)) {
                var node: AccessibilityNodeInfo? = n
                while (node != null && !node.isClickable) node = node.parent
                if (node != null && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            }
        }
        return false
    }
}
