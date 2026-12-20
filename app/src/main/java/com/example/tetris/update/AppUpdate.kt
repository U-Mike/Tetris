package com.example.tetris.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.IntentCompat
import androidx.core.content.pm.PackageInfoCompat
import com.example.tetris.MainActivity
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Updates ohne PC (seit 20.12.2026, nach dem Vorbild von MyIPTV): GitHub baut bei jeder Änderung auf `main` eine
 * signierte APK (`.github/workflows/build.yml`) und legt sie mit `version.json` als neuestes Release ab. Das Spiel
 * fragt beim Start/Zurückkehren höchstens alle [CHECK_EVERY_MS] nach (Angebot erscheint im Hauptmenü), außerdem
 * Einstellungen → „Update“. Ist die Version neuer, lädt es die APK und übergibt sie dem PackageInstaller; Android
 * zeigt dann seine Bestätigung. Gleicher Release-Schlüssel → echtes Update, Rekorde und Einstellungen bleiben.
 *
 * Alle Netz-/Dateifunktionen blockieren – nur aus einem Hintergrund-Thread aufrufen.
 */
object AppUpdate {
    private const val INFO_URL = "https://github.com/U-Mike/Tetris/releases/latest/download/version.json"
    private const val CHECK_EVERY_MS = 6L * 60 * 60 * 1000
    private const val ACTION_STATUS = "com.example.tetris.action.UPDATE_STATUS"
    private const val DIR = "update"
    private const val UA = "Blockly-Update (Android)"
    private const val MAX_REDIRECTS = 5
    /** so lange nach dem Start einer Installation gilt „App ersetzt“ als unser Update (→ wieder öffnen) */
    private const val RELAUNCH_WINDOW_MS = 15L * 60 * 1000

    class Info(val code: Long, val name: String, val apk: String, val notes: String)

    /** Antwort des System-Installers (außer „Bestätigung nötig“) – liest der Update-Bildschirm im Spiel-Thread */
    class Result(val status: Int, val message: String?)

    @Volatile var lastResult: Result? = null

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences("update", Context.MODE_PRIVATE)

    private fun packageInfo(c: Context): PackageInfo =
        if (Build.VERSION.SDK_INT >= 33) {
            c.packageManager.getPackageInfo(c.packageName, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            c.packageManager.getPackageInfo(c.packageName, 0)
        }

    fun installedCode(c: Context): Long = PackageInfoCompat.getLongVersionCode(packageInfo(c))

    fun installedName(c: Context): String = packageInfo(c).versionName ?: "?"

    /** automatische Prüfung fällig? (höchstens alle 6 Stunden) */
    fun checkDue(c: Context): Boolean =
        System.currentTimeMillis() - prefs(c).getLong("checked", 0L) > CHECK_EVERY_MS

    /** neueste Version auf GitHub; null = noch kein Release oder kein Netz */
    fun fetch(c: Context): Info? = try {
        val conn = open(INFO_URL)
        val text = try {
            conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
        val o = JSONObject(text)
        prefs(c).edit().putLong("checked", System.currentTimeMillis()).apply()
        Info(
            code = o.getLong("versionCode"),
            name = o.optString("versionName"),
            apk = o.getString("apk"),
            notes = o.optString("notes").trim(),
        )
    } catch (_: Exception) {
        null
    }

    /** APK in den Cache-Ordner laden; [progress] bekommt 0–100 (aus dem Lade-Thread), [cancelled] bricht ab */
    fun download(c: Context, info: Info, cancelled: () -> Boolean, progress: (Int) -> Unit): File {
        val dir = File(c.cacheDir, DIR).apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val target = File(dir, "Blockly-${info.code}.apk")
        val conn = open(info.apk)
        try {
            val total = conn.contentLengthLong
            var done = 0L
            var last = -1
            conn.inputStream.use { input ->
                target.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        if (cancelled()) throw InterruptedIOException("abgebrochen")
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        if (total > 0) {
                            val pct = (done * 100 / total).toInt()
                            if (pct != last) {
                                last = pct
                                progress(pct)
                            }
                        }
                    }
                }
            }
            if (total > 0 && done != total) throw IOException("Download unvollständig")
        } catch (e: Exception) {
            target.delete()
            throw e
        } finally {
            conn.disconnect()
        }
        return target
    }

    /** darf Blockly Pakete installieren? Android 8+: je App erlauben; davor gilt „Apps unbekannter Herkunft“ */
    fun canInstall(c: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O || c.packageManager.canRequestPackageInstalls()

    /** öffnet die Einstellung „Unbekannte Apps installieren“ für Blockly; false = gibt es auf dem Gerät nicht */
    fun openInstallPermission(c: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
        val tries = listOf(
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + c.packageName)),
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES),
        )
        return tries.any { intent ->
            runCatching { c.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
        }
    }

    /** Weg zur Einstellung von Hand, falls [openInstallPermission] sie nicht öffnen kann */
    fun manualPermissionPath(): String =
        if (Build.MANUFACTURER.equals("Amazon", ignoreCase = true)) {
            "Einstellungen → Mein Fire TV → Entwickleroptionen → Unbekannte Apps installieren → Blockly"
        } else {
            "Einstellungen → Apps → Spezieller App-Zugriff → Unbekannte Apps installieren → Blockly"
        }

    /** übergibt die APK dem System-Installer; Ergebnis kommt über [StatusReceiver] */
    fun install(c: Context, apk: File) {
        val installer = c.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(c.packageName)
        params.setSize(apk.length())
        // Android 12+: Selbst-Update ohne Rückfrage, wenn das System es zulässt (sonst fragt es wie gewohnt)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite("Blockly.apk", 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            val intent = Intent(c, StatusReceiver::class.java).setAction(ACTION_STATUS)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)
            val pending = PendingIntent.getBroadcast(c, id, intent, flags)
            prefs(c).edit().putLong("installing", System.currentTimeMillis()).apply()
            session.commit(pending.intentSender)
        }
    }

    /** GET-Verbindung, folgt Weiterleitungen (GitHub leitet Release-Dateien auf einen anderen Server um) */
    private fun open(start: String): HttpURLConnection {
        var url = start
        repeat(MAX_REDIRECTS + 1) {
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = 15_000
            conn.readTimeout = 30_000
            conn.instanceFollowRedirects = false
            conn.setRequestProperty("User-Agent", UA)
            val code = conn.responseCode
            if (code in 300..399) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) throw IOException("Weiterleitung ohne Ziel")
                url = URL(URL(url), location).toString()
                return@repeat
            }
            if (code !in 200..299) {
                conn.disconnect()
                throw IOException("Server antwortet mit HTTP $code")
            }
            return conn
        }
        throw IOException("Zu viele Weiterleitungen")
    }

    /** Antwort des Installers: Android-Bestätigung zeigen, sonst das Ergebnis für den Update-Bildschirm merken */
    class StatusReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
            if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                val confirm = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                if (confirm != null) {
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    if (runCatching { context.startActivity(confirm) }.isSuccess) return
                }
                lastResult = Result(PackageInstaller.STATUS_FAILURE, "Android-Bestätigung ließ sich nicht öffnen")
                return
            }
            // Erfolg: Blockly wird gerade ersetzt – ReplacedReceiver öffnet die neue Version
            if (status != PackageInstaller.STATUS_SUCCESS) prefs(context).edit().remove("installing").apply()
            lastResult = Result(status, intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE))
        }
    }

    /** nach dem eigenen Update: geladene APK löschen und Blockly wieder öffnen */
    class ReplacedReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
            File(context.cacheDir, DIR).listFiles()?.forEach { it.delete() }
            val started = prefs(context).getLong("installing", 0L)
            prefs(context).edit().remove("installing").apply()
            if (System.currentTimeMillis() - started > RELAUNCH_WINDOW_MS) return
            runCatching {
                context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
    }
}
