package com.shakhov.hub

import android.annotation.SuppressLint
import android.app.NotificationManager
import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import com.shakhov.familysteps.ui.StepsHost
import com.shakhov.salary.SalaryApi
import com.shakhov.salary.ShareProvider
import java.io.FileOutputStream

/**
 * Вкладка «Зарплата»: сайт калькулятора (для Алексея — всегда бета) + мост window.Android,
 * тот же, что был в APK «Зарплата»: будильники, виджет, сохранение и отправка файлов.
 * WebView создаётся один раз на всё время жизни экрана, чтобы при переключении вкладок страница не перезагружалась.
 */
class SalaryWeb(private val a: ComponentActivity) {
    companion object {
        const val SITE = "https://shakhovalexey.github.io/salary/"
        const val URL = SITE + "beta/"
    }

    private var fileCb: ValueCallback<Array<Uri>>? = null
    private var pageReady = false
    private val pending = mutableListOf<String>()
    private val picker = a.registerForActivityResult(ActivityResultContracts.GetContent()) { u ->
        fileCb?.onReceiveValue(u?.let { arrayOf(it) })
        fileCb = null
    }

    @SuppressLint("SetJavaScriptEnabled")
    val view: WebView = WebView(a).apply {
        setBackgroundColor(0xFF0B1120.toInt())
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.databaseEnabled = true
        settings.cacheMode = WebSettings.LOAD_DEFAULT
        settings.mediaPlaybackRequiresUserGesture = false
        addJavascriptInterface(Bridge(), "Android")
        webViewClient = object : WebViewClient() {
            override fun onPageFinished(v: WebView, url: String) {
                if (!url.startsWith(SITE)) return
                pageReady = true
                pending.forEach { v.evaluateJavascript(it, null) }
                pending.clear()
            }
            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                val url = r.url.toString()
                if (url.startsWith(SITE)) return false
                runCatching { a.startActivity(Intent(Intent.ACTION_VIEW, r.url)) }
                return true
            }
        }
        webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(v: WebView, cb: ValueCallback<Array<Uri>>, p: FileChooserParams): Boolean {
                fileCb?.onReceiveValue(null)
                fileCb = cb
                return runCatching { picker.launch("*/*"); true }.getOrElse { fileCb = null; false }
            }
        }
        // Грузим страницу только когда WebView уже на экране и знает свой размер.
        // Если грузить раньше (размер 0×0), окна страницы с высотой в vh — например мастер настройки —
        // получаются сплющенными, а затемнение под ними блокирует нажатия.
        addOnLayoutChangeListener(object : android.view.View.OnLayoutChangeListener {
            override fun onLayoutChange(v: android.view.View, l: Int, t: Int, r: Int, b: Int, ol: Int, ot: Int, or: Int, ob: Int) {
                if (b - t <= 0 || r - l <= 0) return
                v.removeOnLayoutChangeListener(this)
                loadUrl(URL)
            }
        })
    }

    /**
     * PDF, присланные через «Поделиться» (табель rper6, листок PaySlip): отдаём их странице
     * так же, как если бы их выбрали кнопкой «Выбрать PDF». Имя файла неважно — даже скрытое «.PaySlip…».
     */
    fun importPdfs(uris: List<Uri>) {
        Thread {
            val parts = uris.mapIndexedNotNull { i, u ->
                val bytes = runCatching { a.contentResolver.openInputStream(u)!!.use { it.readBytes() } }.getOrNull()
                if (bytes == null || bytes.size < 5 || String(bytes, 0, 5) != "%PDF-") null
                else {
                    val b64 = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
                    "f(\"$b64\",\"shared$i.pdf\")"
                }
            }
            a.runOnUiThread {
                if (parts.isEmpty()) { Toast.makeText(a, "Это не PDF", Toast.LENGTH_LONG).show(); return@runOnUiThread }
                val js = "(function(){function f(b,n){var s=atob(b),u=new Uint8Array(s.length);for(var i=0;i<s.length;i++)u[i]=s.charCodeAt(i);" +
                    "return new File([u],n,{type:'application/pdf'});}" +
                    "if(typeof importTimesheetFile!=='function'){alert('Эта версия страницы не умеет принимать PDF');return;}" +
                    "importTimesheetFile([" + parts.joinToString(",") + "]);})()"
                Toast.makeText(a, "Загружаю PDF в «Зарплату»…", Toast.LENGTH_SHORT).show()
                if (pageReady) view.evaluateJavascript(js, null) else pending += js
            }
        }.start()
    }

    /**
     * То, что вставляется во вкладку. WebView кладём в рамку с размером «во весь родитель»:
     * если отдать его Compose напрямую, он получает размер WRAP_CONTENT, и тогда страница
     * неправильно считает высоту экрана (vh) — нижние окна (смена, мастер) сплющиваются и уезжают.
     */
    val container: android.widget.FrameLayout = android.widget.FrameLayout(a).apply {
        addView(view, android.widget.FrameLayout.LayoutParams(
            android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT))
    }

    /** Назад внутри страницы; false — страница уже в начале. */
    fun back(): Boolean = if (view.canGoBack()) { view.goBack(); true } else false

    /** Вызывается из JS: window.Android.* */
    inner class Bridge {
        @JavascriptInterface fun isApp(): Boolean = true

        /** {on, alarms:[{at,title}], shifts:[{start,end,label,alarm}], net} */
        @JavascriptInterface fun sync(json: String) = SalaryApi.sync(a, json)

        @JavascriptInterface fun scheduledCount(): Int = SalaryApi.scheduledCount(a)

        @JavascriptInterface fun testAlarm() {
            SalaryApi.testAlarm(a)
            toast("Будильник прозвонит через 1 минуту")
        }

        @JavascriptInterface fun saveFile(name: String, text: String): String {
            if (Build.VERSION.SDK_INT < 29) { shareText(name, text); return "shared" }
            return try {
                val v = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, name)
                    put(MediaStore.Downloads.MIME_TYPE, "text/plain")
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                }
                val u = a.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v)!!
                a.contentResolver.openOutputStream(u)!!.use { it.write(text.toByteArray()) }
                toast("Сохранено в «Загрузки»: $name"); "ok"
            } catch (e: Exception) { toast("Не удалось сохранить: ${e.message}"); "error" }
        }

        /** Картинка графика: target "wa:972..." — сразу в чат WhatsApp, "tg" — в Telegram, "" — выбор приложения. */
        @JavascriptInterface fun shareImage(b64: String, text: String?, target: String?) {
            try {
                val data = android.util.Base64.decode(b64, android.util.Base64.DEFAULT)
                FileOutputStream(ShareProvider.file(a)).use { it.write(data) }
                val u = Uri.parse("content://" + ShareProvider.AUTH + "/grafik.png?t=" + System.currentTimeMillis())
                val i = Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, u)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                if (!text.isNullOrEmpty()) i.putExtra(Intent.EXTRA_TEXT, text)
                if (target != null && target.startsWith("wa:")) { i.setPackage("com.whatsapp"); i.putExtra("jid", target.substring(3) + "@s.whatsapp.net") }
                else if (target == "tg") i.setPackage("org.telegram.messenger")
                a.runOnUiThread {
                    try { a.startActivity(i) } catch (e: Exception) {
                        i.setPackage(null); i.removeExtra("jid"); a.startActivity(Intent.createChooser(i, "Отправить график"))
                    }
                }
            } catch (e: Exception) { toast("Не удалось отправить картинку: ${e.message}") }
        }

        /**
         * «Поделиться» текстом. График смен для «Шагов» теперь не нужно никуда отправлять —
         * «Шаги» в этом же приложении, принимаем его сразу.
         */
        @JavascriptInterface fun shareText(title: String, text: String) {
            val n = runCatching { StepsHost.importPlan(a, text) }.getOrDefault(-1)
            if (n >= 0) { toast("График передан в «Шаги»: $n смен"); return }
            val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text).putExtra(Intent.EXTRA_SUBJECT, title)
            a.startActivity(Intent.createChooser(i, title))
        }

        /** Права для будильника на Xiaomi: уведомления, полноэкранные окна. */
        @JavascriptInterface fun permState(): String {
            val nm = a.getSystemService(NotificationManager::class.java)
            val fsi = Build.VERSION.SDK_INT < 34 || nm.canUseFullScreenIntent()
            return "{\"notif\":${nm.areNotificationsEnabled()},\"fsi\":$fsi}"
        }

        @JavascriptInterface fun openAppSettings() = a.runOnUiThread {
            try {
                val nm = a.getSystemService(NotificationManager::class.java)
                if (Build.VERSION.SDK_INT >= 34 && !nm.canUseFullScreenIntent()) {
                    a.startActivity(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:" + a.packageName)))
                } else {
                    a.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + a.packageName)))
                }
            } catch (e: Exception) { toast("Открой: Настройки → Приложения → Мой центр") }
        }

        private fun toast(t: String) = a.runOnUiThread { Toast.makeText(a, t, Toast.LENGTH_LONG).show() }
    }
}
