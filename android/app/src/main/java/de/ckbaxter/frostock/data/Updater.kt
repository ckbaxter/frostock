package de.ckbaxter.frostock.data

import android.app.Application
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import de.ckbaxter.frostock.FrostockApp
import de.ckbaxter.frostock.domain.GhRelease
import de.ckbaxter.frostock.domain.UPDATE_REPO
import de.ckbaxter.frostock.domain.UpdateInfo
import de.ckbaxter.frostock.domain.compareVersions
import de.ckbaxter.frostock.domain.parseSha256File
import de.ckbaxter.frostock.domain.pickUpdate
import de.ckbaxter.frostock.domain.updateCheckDue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** Zustand der Update-Prüfung, beobachtbar für die Oberfläche. */
sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data class UpToDate(val version: String) : UpdateState
    data class CheckFailed(val message: String) : UpdateState
    data class Available(val info: UpdateInfo) : UpdateState
    /** [progress] von 0 bis 1, null wenn die Größe unbekannt ist. */
    data class Downloading(val info: UpdateInfo, val progress: Float?) : UpdateState
    /** Frostock darf noch keine Apps installieren („Unbekannte Apps installieren“). */
    data class NeedsPermission(val info: UpdateInfo) : UpdateState
    /** Android will die Installation bestätigen lassen. Die Oberfläche öffnet [intent]. */
    data class AwaitingConfirmation(val info: UpdateInfo, val intent: Intent) : UpdateState
    data class Installing(val info: UpdateInfo) : UpdateState
    data class InstallFailed(val info: UpdateInfo, val message: String) : UpdateState
}

/**
 * Prüft die GitHub-Releases auf eine neuere App-Version, lädt die APK, prüft SHA-256, Paketname,
 * Versionsnummer und Signatur und übergibt sie an den PackageInstaller. Läuft in einem eigenen Scope,
 * damit ein Download weiterläuft, wenn man den Bildschirm wechselt.
 */
class Updater(
    private val app: Application,
    private val prefs: Prefs,
    client: OkHttpClient,
) {
    private val http: OkHttpClient = client.newBuilder()
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()
    private val json = Json { ignoreUnknownKeys = true }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null
    private var startChecked = false

    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    /** Update, das beim Start als Hinweis gezeigt werden soll (null = kein Hinweis). */
    private val _prompt = MutableStateFlow<UpdateInfo?>(null)
    val prompt: StateFlow<UpdateInfo?> = _prompt.asStateFlow()

    val installedVersion: String
        get() = installedPackage()?.versionName ?: "0.0.0"

    val busy: Boolean
        get() = when (_state.value) {
            is UpdateState.Checking, is UpdateState.Downloading, is UpdateState.Installing,
            is UpdateState.AwaitingConfirmation -> true
            else -> false
        }

    /**
     * Automatische Prüfung beim Start, höchstens einmal pro Prozess. Geprüft wird einmal am Tag,
     * oder früher, wenn bei der letzten Prüfung schon ein Update gefunden wurde.
     */
    fun checkOnStart() {
        if (startChecked || !prefs.autoUpdateCheck) return
        startChecked = true
        val now = System.currentTimeMillis()
        val knownUpdate = prefs.lastFoundVersion?.let { compareVersions(it, installedVersion) > 0 } == true
        if (!knownUpdate && !updateCheckDue(prefs.lastUpdateCheck, now)) return
        check(automatic = true)
    }

    /** Prüfung von Hand („Nach Updates suchen“). */
    fun checkNow() = check(automatic = false)

    private fun check(automatic: Boolean) {
        if (busy) return
        job = scope.launch {
            _state.value = UpdateState.Checking
            try {
                val info = fetchUpdate()
                prefs.lastUpdateCheck = System.currentTimeMillis()
                prefs.lastFoundVersion = info?.version
                _state.value = if (info == null) UpdateState.UpToDate(installedVersion) else UpdateState.Available(info)
                if (automatic && info != null && shouldPrompt(info)) _prompt.value = info
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = UpdateState.CheckFailed(e.updateMessage())
            }
        }
    }

    private fun shouldPrompt(info: UpdateInfo): Boolean {
        if (prefs.skippedUpdateVersion == info.version) return false
        return updateCheckDue(prefs.lastUpdatePrompt, System.currentTimeMillis())
    }

    /** Hinweis „Später“: frühestens morgen wieder fragen. */
    fun snooze() {
        prefs.lastUpdatePrompt = System.currentTimeMillis()
        _prompt.value = null
    }

    /** Hinweis „Überspringen“: für diese Version nicht mehr von selbst fragen (unter Mehr bleibt sie sichtbar). */
    fun skip(info: UpdateInfo) {
        prefs.skippedUpdateVersion = info.version
        _prompt.value = null
    }

    /** Installation starten. Fehlt die Erlaubnis, wartet der Zustand auf [NeedsPermission]. */
    fun install(info: UpdateInfo) {
        _prompt.value = null
        if (busy) return
        if (!app.packageManager.canRequestPackageInstalls()) {
            _state.value = UpdateState.NeedsPermission(info)
            return
        }
        job = scope.launch {
            try {
                _state.value = UpdateState.Downloading(info, 0f)
                val file = download(info)
                verifyApk(file)
                _state.value = UpdateState.Installing(info)
                withContext(Dispatchers.IO) { commit(file) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = UpdateState.InstallFailed(info, e.updateMessage())
            }
        }
    }

    /** Nach der Rückkehr aus den Einstellungen: weitermachen, falls die Erlaubnis jetzt da ist. */
    fun resumeAfterPermission() {
        val s = _state.value as? UpdateState.NeedsPermission ?: return
        if (app.packageManager.canRequestPackageInstalls()) {
            _state.value = UpdateState.Available(s.info)
            install(s.info)
        }
    }

    /** Fehler oder fehlende Erlaubnis zur Kenntnis genommen: zurück auf „verfügbar“. */
    fun dismissError() {
        when (val s = _state.value) {
            is UpdateState.InstallFailed -> _state.value = UpdateState.Available(s.info)
            is UpdateState.NeedsPermission -> _state.value = UpdateState.Available(s.info)
            else -> Unit
        }
    }

    /** Die Oberfläche hat den Bestätigungsdialog von Android geöffnet. */
    fun confirmationOpened() {
        val s = _state.value as? UpdateState.AwaitingConfirmation ?: return
        _state.value = UpdateState.Installing(s.info)
    }

    // ---- Rückmeldungen des PackageInstallers (über InstallReceiver) ----

    internal fun onInstallStatus(status: Int, message: String?, confirm: Intent?) {
        val info = currentInfo() ?: return
        _state.value = when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION ->
                if (confirm != null) UpdateState.AwaitingConfirmation(info, confirm)
                else UpdateState.InstallFailed(info, "Android hat die Bestätigung nicht geöffnet.")
            // Bei Erfolg beendet Android die App meist schon vorher. Dann kommt diese Meldung nicht mehr an.
            PackageInstaller.STATUS_SUCCESS -> UpdateState.UpToDate(info.version)
            PackageInstaller.STATUS_FAILURE_ABORTED -> UpdateState.InstallFailed(info, "Installation abgebrochen.")
            PackageInstaller.STATUS_FAILURE_CONFLICT,
            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                UpdateState.InstallFailed(info, "Die neue Version passt nicht zur installierten App (Signatur oder Version).")
            PackageInstaller.STATUS_FAILURE_STORAGE -> UpdateState.InstallFailed(info, "Nicht genug Speicherplatz.")
            PackageInstaller.STATUS_FAILURE_BLOCKED -> UpdateState.InstallFailed(info, "Die Installation wurde vom System blockiert.")
            else -> UpdateState.InstallFailed(info, "Installation fehlgeschlagen" + (message?.let { ": $it" } ?: "."))
        }
    }

    private fun currentInfo(): UpdateInfo? = when (val s = _state.value) {
        is UpdateState.Available -> s.info
        is UpdateState.Downloading -> s.info
        is UpdateState.NeedsPermission -> s.info
        is UpdateState.AwaitingConfirmation -> s.info
        is UpdateState.Installing -> s.info
        is UpdateState.InstallFailed -> s.info
        else -> null
    }

    // ---- Netz ----

    private suspend fun fetchUpdate(): UpdateInfo? = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url("https://api.github.com/repos/$UPDATE_REPO/releases?per_page=100")
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .header("User-Agent", "Frostock-Android/$installedVersion")
            .build()
        http.newCall(req).execute().use { resp ->
            when {
                resp.code == 404 -> throw UpdateException("Keine Releases gefunden. Ist das Repository öffentlich?")
                resp.code == 403 || resp.code == 429 ->
                    throw UpdateException("GitHub begrenzt gerade die Anfragen. Bitte später erneut versuchen.")
                !resp.isSuccessful -> throw UpdateException("GitHub antwortet mit Fehler ${resp.code}.")
            }
            val releases = json.decodeFromString<List<GhRelease>>(resp.body!!.string())
            pickUpdate(releases, installedVersion)
        }
    }

    private suspend fun expectedSha256(info: UpdateInfo): String = withContext(Dispatchers.IO) {
        info.sha256Url?.let { url ->
            val req = Request.Builder().url(url).header("User-Agent", "Frostock-Android/$installedVersion").build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw UpdateException("Prüfsumme nicht ladbar (Fehler ${resp.code}).")
                parseSha256File(resp.body!!.string()) ?: throw UpdateException("Prüfsumme im Release ist unlesbar.")
            }
        } ?: info.digestSha256
        ?: throw UpdateException("Das Release hat keine Prüfsumme. Installation abgebrochen.")
    }

    private suspend fun download(info: UpdateInfo): File {
        val expected = expectedSha256(info)
        return withContext(Dispatchers.IO) {
            val dir = File(app.cacheDir, "updates").apply { mkdirs() }
            dir.listFiles()?.forEach { it.delete() }
            val target = File(dir, "frostock-${info.version}.apk")
            val req = Request.Builder().url(info.apkUrl).header("User-Agent", "Frostock-Android/$installedVersion").build()
            val digest = MessageDigest.getInstance("SHA-256")
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw UpdateException("Download fehlgeschlagen (Fehler ${resp.code}).")
                val body = resp.body!!
                val total = body.contentLength().takeIf { it > 0 } ?: info.apkSize.takeIf { it > 0 }
                var done = 0L
                var lastShown = -1
                body.byteStream().use { input ->
                    target.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            digest.update(buf, 0, n)
                            done += n
                            val pct = total?.let { (done * 100 / it).toInt() } ?: -1
                            if (pct != lastShown) {
                                lastShown = pct
                                _state.value = UpdateState.Downloading(info, total?.let { (done.toFloat() / it).coerceIn(0f, 1f) })
                            }
                        }
                    }
                }
            }
            val actual = digest.digest().joinToString("") { "%02x".format(it) }
            if (actual != expected) {
                target.delete()
                throw UpdateException("Die Prüfsumme stimmt nicht. Die Datei wurde verworfen.")
            }
            target
        }
    }

    // ---- Prüfung und Installation ----

    private fun installedPackage(): PackageInfo? = runCatching {
        app.packageManager.getPackageInfo(
            app.packageName,
            PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()),
        )
    }.getOrNull()

    /** Paketname, höhere Versionsnummer und gleiche Signatur, bevor Android überhaupt gefragt wird. */
    private fun verifyApk(file: File) {
        val pm = app.packageManager
        val archive = pm.getPackageArchiveInfo(
            file.path,
            PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()),
        ) ?: throw UpdateException("Die heruntergeladene Datei ist keine gültige App.")
        if (archive.packageName != app.packageName) throw UpdateException("Die Datei gehört nicht zu Frostock.")
        val installed = installedPackage() ?: throw UpdateException("Installierte Version nicht lesbar.")
        if (archive.longVersionCode <= installed.longVersionCode) {
            throw UpdateException("Die Datei ist nicht neuer als die installierte App.")
        }
        val newSigners = archive.signingInfo?.apkContentsSigners?.toSet().orEmpty()
        val oldSigners = installed.signingInfo?.apkContentsSigners?.toSet().orEmpty()
        if (newSigners.isEmpty() || newSigners != oldSigners) {
            throw UpdateException(
                "Die Signatur passt nicht zur installierten App (z. B. bei einem Debug-Build). " +
                    "Das Update muss dann einmal von Hand installiert werden.",
            )
        }
    }

    private fun commit(file: File) {
        val installer = app.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(app.packageName)
            setSize(file.length())
            setInstallReason(PackageManager.INSTALL_REASON_USER)
            // Wenn Android es zulässt, ohne Rückfrage aktualisieren. Sonst kommt STATUS_PENDING_USER_ACTION.
            setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        try {
            installer.openSession(id).use { session ->
                session.openWrite("frostock.apk", 0, file.length()).use { out ->
                    file.inputStream().use { it.copyTo(out) }
                    session.fsync(out)
                }
                val intent = Intent(app, InstallReceiver::class.java).setAction(InstallReceiver.ACTION)
                val pending = PendingIntent.getBroadcast(
                    app,
                    id,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
                )
                session.commit(pending.intentSender)
            }
        } catch (e: Exception) {
            runCatching { installer.abandonSession(id) }
            throw e
        }
    }
}

class UpdateException(message: String) : Exception(message)

private fun Exception.updateMessage(): String = when (this) {
    is UpdateException -> message.orEmpty()
    is IOException -> "Keine Verbindung zu GitHub."
    else -> "Fehler: ${message ?: javaClass.simpleName}"
}

/** Empfängt das Ergebnis der Installation vom PackageInstaller. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION) return
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        val confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
        val updater = (context.applicationContext as FrostockApp).container.updater
        updater.onInstallStatus(status, message, confirm)
    }

    companion object {
        const val ACTION = "de.ckbaxter.frostock.INSTALL_STATUS"
    }
}
