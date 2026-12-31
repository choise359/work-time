package app.worktime

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/**
 * Обновление с GitHub: проверяем релиз latest, скачиваем APK и открываем системную установку.
 * Подтверждает её всегда человек, а Android проверяет, что подпись у версий одна и та же.
 */
object Update {
    const val APK = "WorkTime.apk"
    private const val API = "https://api.github.com/repos/choise359/work-time/releases/tags/latest"
    private const val CHECK_EVERY = 6 * 60 * 60_000L

    data class Version(val code: Long, val name: String, val url: String, val notes: String = "")

    sealed class State {
        data object None : State()
        data class Available(val v: Version) : State()
        data class Downloading(val percent: Int) : State()
        data class Ready(val v: Version) : State()
        data class Failed(val v: Version, val message: String) : State()
    }

    var state: State = State.None
        private set
    /** Экран, который сейчас виден: ему сообщаем об изменениях */
    var listener: (() -> Unit)? = null
    private val main = Handler(Looper.getMainLooper())

    private fun prefs(c: Context) = c.getSharedPreferences("update", Context.MODE_PRIVATE)
    private fun file(c: Context) = File(c.cacheDir, "updates/$APK")
    private fun set(s: State) = main.post { state = s; listener?.invoke() }
    private fun info(c: Context) = c.packageManager.getPackageInfo(c.packageName, 0)
    fun currentName(c: Context): String = info(c).versionName ?: ""

    /** Разбор ответа GitHub. null: новее ничего нет. */
    fun parse(json: String, current: Long): Version? {
        val o = JSONObject(json)
        val body = o.optString("body")
        val code = Regex("versionCode=(\\d+)").find(body)?.groupValues?.get(1)?.toLongOrNull() ?: return null
        val name = Regex("versionName=([\\w.]+)").find(body)?.groupValues?.get(1) ?: code.toString()
        if (code <= current) return null
        val assets = o.getJSONArray("assets")
        return (0 until assets.length()).map { assets.getJSONObject(it) }
            .firstOrNull { it.getString("name") == APK }
            ?.let { Version(code, name, it.getString("browser_download_url"), body.substringAfter('\n', "").trim()) }
    }

    /** При открытии приложения: не чаще раза в шесть часов и молча. */
    fun checkQuietly(c: Context) {
        if (System.currentTimeMillis() - prefs(c).getLong("checked", 0) > CHECK_EVERY) check(c) { _, _ -> }
    }

    fun check(context: Context, done: (found: Boolean, error: String?) -> Unit) {
        val c = context.applicationContext
        thread {
            val result = runCatching {
                val h = open(API)
                try {
                    if (h.responseCode != 200) throw IOException("GitHub ${h.responseCode}")
                    parse(h.inputStream.bufferedReader().use { it.readText() }, info(c).longVersionCode)
                } finally { h.disconnect() }
            }
            main.post {
                result.onSuccess { v ->
                    prefs(c).edit().putLong("checked", System.currentTimeMillis()).apply()
                    if (v != null) found(c, v)
                    done(v != null, null)
                }.onFailure { done(false, it.message ?: it.javaClass.simpleName) }
            }
        }
    }

    private fun found(c: Context, v: Version) {
        when (val s = state) {
            is State.Downloading -> return
            is State.Ready -> if (s.v.code == v.code && file(c).exists()) return
            else -> Unit
        }
        // Храним на диске: когда разрешают установку, Android перезапускает приложение
        prefs(c).edit().putLong("code", v.code).putString("name", v.name).putString("url", v.url).putString("notes", v.notes)
            .putBoolean("ready", false).putBoolean("waiting", false).apply()
        set(State.Available(v))
    }

    /** Возвращаемся в приложение: восстанавливаем найденное и продолжаем начатую установку. */
    fun resume(a: Activity) {
        val p = prefs(a)
        if (state is State.None) {
            val code = p.getLong("code", 0)
            if (code <= info(a).longVersionCode) return
            val v = Version(code, p.getString("name", "") ?: "", p.getString("url", "") ?: "", p.getString("notes", "") ?: "")
            state = if (p.getBoolean("ready", false) && file(a).exists()) State.Ready(v) else State.Available(v)
            listener?.invoke()
        }
        if (state is State.Ready && p.getBoolean("waiting", false) && a.packageManager.canRequestPackageInstalls()) install(a)
    }

    fun tap(a: Activity) {
        when (val s = state) {
            is State.Available -> ask(a, s.v)
            is State.Failed -> download(a, s.v)
            is State.Ready -> if (file(a).exists()) install(a) else download(a, s.v)
            else -> Unit
        }
    }

    /** Сначала показываем, что изменилось, включая пропущенные версии. */
    private fun ask(a: Activity, v: Version) {
        val news = Changelog.format(v.notes, currentName(a))
        if (news.isEmpty()) return download(a, v)
        AlertDialog.Builder(a)
            .setTitle(a.getString(R.string.news_in, v.name))
            .setMessage(news)
            .setPositiveButton(R.string.news_go) { _, _ -> download(a, v) }
            .setNegativeButton(R.string.news_later, null)
            .show()
    }

    private fun changelog(c: Context) = c.assets.open("changelog.txt").bufferedReader().use { it.readText() }

    fun showNews(a: Activity) {
        AlertDialog.Builder(a).setTitle(R.string.news).setMessage(Changelog.format(changelog(a), null))
            .setPositiveButton(R.string.close, null).show()
    }

    /** Один раз после обновления. При первой установке рассказывать нечего. */
    fun showNewsOnce(a: Activity) {
        val now = currentName(a)
        val seen = prefs(a).getString("seen", null)
        if (seen == now) return
        prefs(a).edit().putString("seen", now).apply()
        val i = info(a)
        if (seen == null && i.firstInstallTime == i.lastUpdateTime) return
        val all = changelog(a)
        // Прошлая версия неизвестна (обновились с 1.8): показываем только текущую
        val since = seen ?: Changelog.parse(all).getOrNull(1)?.version
        val news = Changelog.format(all, since)
        if (news.isEmpty()) return
        AlertDialog.Builder(a).setTitle(a.getString(R.string.news_done, now)).setMessage(news)
            .setPositiveButton(R.string.close, null).show()
    }

    private fun open(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000
        readTimeout = 30_000
        setRequestProperty("User-Agent", "WorkTime-Android")
    }

    private fun download(a: Activity, v: Version) {
        val c = a.applicationContext
        state = State.Downloading(0)
        listener?.invoke()
        thread {
            val f = file(c)
            runCatching {
                f.parentFile!!.mkdirs()
                val h = open(v.url)
                try {
                    if (h.responseCode != 200) throw IOException("GitHub ${h.responseCode}")
                    val total = h.contentLengthLong
                    var done = 0L
                    var shown = 0
                    h.inputStream.use { input ->
                        f.outputStream().use { out ->
                            val buffer = ByteArray(128 * 1024)
                            while (true) {
                                val n = input.read(buffer)
                                if (n < 0) break
                                out.write(buffer, 0, n)
                                done += n
                                val percent = if (total > 0) (done * 100 / total).toInt() else 0
                                if (percent != shown) { shown = percent; set(State.Downloading(percent)) }
                            }
                        }
                    }
                    if (total > 0 && done != total) throw IOException("$done / $total")
                } finally { h.disconnect() }
            }.onSuccess {
                prefs(c).edit().putBoolean("ready", true).apply()
                set(State.Ready(v))
                main.post { if (!a.isDestroyed) install(a) }
            }.onFailure {
                f.delete()
                set(State.Failed(v, it.message ?: it.javaClass.simpleName))
            }
        }
    }

    private fun install(a: Activity) {
        val allowed = a.packageManager.canRequestPackageInstalls()
        prefs(a).edit().putBoolean("waiting", !allowed).commit()
        runCatching {
            if (!allowed) {
                Toast.makeText(a, R.string.update_allow, Toast.LENGTH_LONG).show()
                a.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${a.packageName}")))
                return
            }
            @Suppress("DEPRECATION")
            a.startActivity(
                Intent(Intent.ACTION_INSTALL_PACKAGE)
                    .setData(FileProvider.getUriForFile(a, "${a.packageName}.updates", file(a)))
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            )
        }.onFailure { Toast.makeText(a, a.getString(R.string.update_failed, it.message ?: ""), Toast.LENGTH_LONG).show() }
    }

    /** Текст для строки обновления; null: показывать нечего. */
    fun text(c: Context): String? = when (val s = state) {
        is State.None -> null
        is State.Available -> c.getString(R.string.update_available, s.v.name)
        is State.Downloading -> c.getString(R.string.update_downloading, s.percent)
        is State.Ready -> c.getString(R.string.update_ready, s.v.name)
        is State.Failed -> c.getString(R.string.update_failed, s.message)
    }
}
