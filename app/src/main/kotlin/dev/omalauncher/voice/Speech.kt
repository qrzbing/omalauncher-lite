package dev.omalauncher.voice

import android.content.ComponentName
import android.content.Context
import android.content.res.Resources
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import androidx.annotation.MainThread
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.omalauncher.R
import dev.omalauncher.SpeakNowActivity
import java.util.Locale
@MainThread
class Speech(
    private val context: Context,
    private val wanted: () -> Locale = { Locale.getDefault() },
) {
    var listening by mutableStateOf(false)
        private set

    private val textState = mutableStateOf("")

    var text: String
        get() = textState.value
        private set(value) {
            val changed = value != textState.value
            textState.value = value
            if (changed) heard()
        }
    var level by mutableFloatStateOf(0f)
        private set

    var error by mutableStateOf<String?>(null)

    private var recognizer: SpeechRecognizer? = null

    private var onDevice = onDeviceAvailable(context) && !pickedOther(context)
    private var finished = ""

    private var partial = ""
    private var onDone: ((String) -> Unit)? = null

    private var held = false

    private var quietStop: Long? = null

    private var waitStop: Long? = null

    private val quiet = Runnable { if (listening) stop() }

    private fun heard() {
        main.removeCallbacks(quiet)
        val after = if (text.isBlank()) waitStop else quietStop
        after?.let { if (listening) main.postDelayed(quiet, it) }
    }

    private var retried = false

    private val main = Handler(Looper.getMainLooper())

    private val onDeviceAvailable get() = onDeviceAvailable(context)

    val available get() = available(context)

    fun start(
        hold: Boolean,
        quietStop: Long? = null,
        waitStop: Long? = quietStop,
        onDone: (String) -> Unit,
    ) {
        cancel()
        active?.takeIf { it !== this }?.cancel()
        active = this
        error = null
        if (!available) {
            error = context.getString(R.string.prompt_speech_no_recognizer)
            return
        }
        held = hold
        this.quietStop = quietStop
        this.waitStop = waitStop
        this.onDone = onDone
        finished = ""
        partial = ""
        text = ""
        listening = true
        retried = false
        heard()
        when {
            !onDeviceAvailable && regularService(context) == null -> speakNow()
            else -> listen()
        }
    }
    private fun speakNow() {
        Log.i(TAG, "no recognizer service, opening the speak-now screen")
        val me = this
        speakingNow = { heard ->
            if (active === me && listening) {
                text = heard.orEmpty()
                finish()
            }
        }
        val open =
            Intent(context, SpeakNowActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, mainRegion())
        runCatching { context.startActivity(open) }.onFailure {
            speakingNow = null
            error = context.getString(R.string.prompt_speech_no_recognizer)
            finish()
        }
    }

    fun stop() {
        held = false
        if (listening && recognizer == null && pending == null && speakingNow != null) return
        val r = recognizer?.takeIf { pending == null } ?: return finish()
        r.stopListening()
    }
    fun erase() {
        if (!listening) return
        finished = ""
        partial = ""
        text = ""
        val r = recognizer?.takeIf { pending == null } ?: return
        guarded {
            r.cancel()
            r.startListening(intent())
        }
    }

    fun cancel() {
        held = false
        onDone = null
        finished = ""
        partial = ""
        text = ""
        main.removeCallbacks(quiet)
        recognizer?.destroy()
        recognizer = null
        pending = null
        listening = false
        level = 0f
    }
    private var language: String?
        get() = languages[key]
        set(value) {
            languages[key] = value
        }

    private val key get() = onDevice to wanted().toLanguageTag()

    private var pending: SpeechRecognizer? = null

    private fun listen() {
        recognizer?.destroy()
        val r =
            if (Build.VERSION.SDK_INT >= 31 && onDevice && onDeviceAvailable) {
                SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            } else {
                SpeechRecognizer.createSpeechRecognizer(context, regularService(context))
            }
        recognizer = r
        r.setRecognitionListener(Listener(r))
        Log.i(TAG, "listening with the ${if (onDevice && onDeviceAvailable) "on-device" else "regular"} recognizer")
        if (key in languages || Build.VERSION.SDK_INT < 33) return begin(r)
        pending = r
        main.postDelayed({
            if (pending !== r) return@postDelayed
            pending = null
            language = mainRegion()
            Log.i(TAG, "no languages after ${SUPPORT_WAIT_MS}ms, recognizing $language")
            begin(r)
        }, SUPPORT_WAIT_MS)
        guarded {
            r.checkRecognitionSupport(
                intent(),
                context.mainExecutor,
                object : RecognitionSupportCallback {
                    override fun onSupportResult(support: RecognitionSupport) {
                        if (pending !== r) return
                        pending = null
                        val closest = closestLanguage(support)
                        if (closest == null && onDevice && knowsAny(support) && regularService(context) != null) {
                            Log.i(TAG, "no on-device model for ${mainRegion()}, using the regular recognizer")
                            onDevice = false
                            return listen()
                        }
                        language = closest ?: mainRegion()
                        Log.i(TAG, "recognizing $language")
                        begin(r)
                    }
                    override fun onError(error: Int) {
                        if (pending !== r) return
                        pending = null
                        language = mainRegion()
                        Log.i(TAG, "no languages ($error), recognizing $language")
                        begin(r)
                    }
                },
            )
        }
    }
    private fun next() = recognizer?.let(::begin) ?: listen()

    private fun begin(r: SpeechRecognizer) = guarded { r.startListening(intent()) }
    private fun guarded(call: () -> Unit) {
        try {
            call()
        } catch (e: SecurityException) {
            Log.w(TAG, "the speech recognizer refused", e)
            if (onDevice && regularService(context) != null) {
                onDevice = false
                return listen()
            }
            if (text.isBlank()) error = context.getString(R.string.prompt_speech_refused)
            finish()
        }
    }

    private fun intent() =
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, key !in online)
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            .putExtra(MUTE_BEEPS, true)
            .apply { language?.let { putExtra(RecognizerIntent.EXTRA_LANGUAGE, it) } }
            .apply {
                if (Build.VERSION.SDK_INT >= 33) putStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS, BIASING)
                if (held && Build.VERSION.SDK_INT >= 33) {
                    putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS)
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, SESSION_MS)
                }
            }

    @androidx.annotation.RequiresApi(33)
    private fun knowsAny(support: RecognitionSupport) =
        listOf(support.installedOnDeviceLanguages, support.supportedOnDeviceLanguages, support.onlineLanguages).any { it.isNotEmpty() }

    @androidx.annotation.RequiresApi(33)
    private fun closestLanguage(support: RecognitionSupport): String? {
        val locale = wanted()
        val tag = Locale(locale.language, locale.country).toLanguageTag()
        val pools =
            if (onDevice) {
                listOf(support.installedOnDeviceLanguages, support.supportedOnDeviceLanguages, support.onlineLanguages)
            } else {
                listOf(support.onlineLanguages, support.installedOnDeviceLanguages, support.supportedOnDeviceLanguages)
            }
        pools.flatten().firstOrNull { it.equals(tag, ignoreCase = true) }?.let { return it }
        val home = "${locale.language}-${locale.language}"
        for (pool in pools) {
            val same = pool.filter { it.substringBefore('-').equals(locale.language, ignoreCase = true) }
            same
                .minByOrNull {
                    when {
                        it.equals(home, ignoreCase = true) -> 0
                        it.endsWith("-US", ignoreCase = true) -> 1
                        else -> 2
                    }
                }?.let { return it }
        }
        return null
    }

    private fun mainRegion(): String {
        val l = wanted().language
        return if (l == "en") "en-US" else "$l-${l.uppercase(Locale.ROOT)}"
    }

    private fun finish() {
        main.removeCallbacks(quiet)
        recognizer?.destroy()
        recognizer = null
        pending = null
        listening = false
        level = 0f
        val done = onDone
        onDone = null
        done?.invoke(text.trim().takeIf { it.any(Char::isLetterOrDigit) }.orEmpty())
    }

    private fun join(
        a: String,
        b: String,
    ) = listOf(a, b).filter { it.isNotBlank() }.joinToString(" ") { it.trim() }

    private fun Bundle.best() = getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()

    private inner class Listener(
        private val r: SpeechRecognizer,
    ) : RecognitionListener {
        private val current get() = r === recognizer

        override fun onPartialResults(partial: Bundle) {
            if (!current) return
            this@Speech.partial = partial.best()
            text = join(finished, this@Speech.partial)
        }

        override fun onResults(results: Bundle) {
            if (!current) return
            finished = join(finished, results.best().ifEmpty { partial })
            partial = ""
            text = finished
            retried = false
            if (held) next() else finish()
        }

        override fun onError(code: Int) {
            if (!current) return
            when (code) {
                ERROR_SERVER_DISCONNECTED ->
                    if (!retried) {
                        retried = true
                        main.postDelayed({ if (r === recognizer) listen() }, RETRY_MS)
                    } else {
                        fail(code, R.string.prompt_speech_failed)
                    }
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> {
                    finished = join(finished, partial)
                    partial = ""
                    text = finished
                    if (held) next() else finish()
                }
                SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> {
                    val main = mainRegion()
                    val unavailable = code == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE
                    when {
                        language != main -> {
                            Log.i(TAG, "${language ?: "the default language"} isn't known, recognizing $main")
                            language = main
                            next()
                        }
                        unavailable && !onDevice && key !in online -> {
                            Log.i(TAG, "no offline model for $main, recognizing online")
                            online += key
                            next()
                        }
                        onDevice && regularService(context) != null -> {
                            Log.i(TAG, "no on-device model for $main, using the regular recognizer")
                            onDevice = false
                            listen()
                        }
                        unavailable -> fail(code, R.string.prompt_speech_not_downloaded)
                        else -> fail(code, R.string.prompt_speech_language)
                    }
                }
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> fail(code, R.string.prompt_speech_mic_permission)
                SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> fail(code, R.string.prompt_speech_network)
                else -> fail(code, R.string.prompt_speech_failed)
            }
        }

        private fun fail(
            code: Int,
            @StringRes message: Int,
        ) {
            Log.w(TAG, "speech recognition failed ($code)")
            if (text.isBlank()) error = context.getString(message, code)
            finish()
        }

        override fun onRmsChanged(rmsdB: Float) {
            if (current) level = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
        }

        override fun onSegmentResults(segmentResults: Bundle) {
            if (!current) return
            finished = join(finished, segmentResults.best().ifEmpty { partial })
            partial = ""
            text = finished
            retried = false
        }

        override fun onEndOfSegmentedSession() {
            if (!current) return
            finished = join(finished, partial)
            partial = ""
            text = finished
            if (held) next() else finish()
        }

        override fun onReadyForSpeech(params: Bundle?) {}

        override fun onBeginningOfSpeech() {}

        override fun onBufferReceived(buffer: ByteArray?) {}

        override fun onEndOfSpeech() {}

        override fun onEvent(
            eventType: Int,
            params: Bundle?,
        ) {}
    }

    companion object {
        private const val TAG = "speech"
        fun available(context: Context) = onDeviceAvailable(context) || regularService(context) != null || canSpeakNow(context)
        private fun regularService(context: Context): ComponentName? {
            val real =
                runCatching { context.packageManager.queryIntentServices(Intent(RecognitionService.SERVICE_INTERFACE), PackageManager.GET_META_DATA) }
                    .getOrDefault(emptyList())
                    .mapNotNull { it.serviceInfo }
                    .filter { it.metaData?.containsKey(RecognitionService.SERVICE_META_DATA) == true }
                    .map { ComponentName(it.packageName, it.name) }
            return picked(context)?.takeIf { it in real } ?: real.firstOrNull()
        }

        private fun picked(context: Context) =
            runCatching { Settings.Secure.getString(context.contentResolver, "voice_recognition_service") }
                .getOrNull()
                ?.let(ComponentName::unflattenFromString)

        private fun canSpeakNow(context: Context) =
            Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).resolveActivity(context.packageManager) != null

        fun spoken(heard: String?) {
            val deliver = speakingNow ?: return
            speakingNow = null
            deliver(heard)
        }

        private var speakingNow: ((String?) -> Unit)? = null
        private fun onDeviceAvailable(context: Context): Boolean {
            if (Build.VERSION.SDK_INT < 31 || !SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) return false
            val res = Resources.getSystem()
            val id = res.getIdentifier("config_defaultOnDeviceSpeechRecognitionService", "string", "android")
            if (id == 0) return true
            val component = ComponentName.unflattenFromString(res.getString(id)) ?: return false
            return runCatching { context.packageManager.getServiceInfo(component, 0).isEnabled && context.packageManager.getApplicationInfo(component.packageName, 0).enabled }.getOrDefault(false)
        }

        private fun pickedOther(context: Context): Boolean {
            val app = regularService(context)?.packageName ?: return false
            return !app.startsWith("com.google.")
        }
        private const val ERROR_SERVER_DISCONNECTED = 11

        private const val RETRY_MS = 300L
        private const val SESSION_MS = 5 * 60 * 1000

        private val BIASING = arrayListOf("omalauncher", "Omarchy", "owl")
        private const val MUTE_BEEPS = "com.google.recognition.extra.MUTE_AUDIO_BEEPS"

        private const val SUPPORT_WAIT_MS = 2000L

        private val languages = HashMap<Pair<Boolean, String>, String?>()

        private val online = HashSet<Pair<Boolean, String>>()
        private var active: Speech? = null
    }
}
