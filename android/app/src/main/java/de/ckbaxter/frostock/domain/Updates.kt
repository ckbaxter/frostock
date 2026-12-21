package de.ckbaxter.frostock.domain

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Reine Logik der Update-Prüfung, ohne Android-Abhängigkeiten (damit sie sich als Unit-Test prüfen lässt).
 *
 * Quelle sind die GitHub-Releases des öffentlichen Repositorys. Dort liegen Server-Releases (`vX.Y.Z`) und
 * App-Releases (`android-vX.Y.Z`) nebeneinander, deshalb zählen nur Tags mit [ANDROID_TAG_PREFIX].
 */
const val UPDATE_REPO = "ckbaxter/Frostock"
const val ANDROID_TAG_PREFIX = "android-v"

@Serializable
data class GhRelease(
    @SerialName("tag_name") val tagName: String,
    val name: String? = null,
    val body: String? = null,
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    @SerialName("html_url") val htmlUrl: String? = null,
    val assets: List<GhAsset> = emptyList(),
)

@Serializable
data class GhAsset(
    val name: String,
    @SerialName("browser_download_url") val downloadUrl: String,
    val size: Long = 0,
    /** Bei neueren Releases liefert GitHub hier z. B. "sha256:…". */
    val digest: String? = null,
)

/** Ein gefundenes App-Update. [sha256Url] zeigt auf die Datei `frostock-X.Y.Z.apk.sha256` aus dem Release-Workflow. */
data class UpdateInfo(
    val version: String,
    val tag: String,
    val notes: String,
    val apkName: String,
    val apkUrl: String,
    val apkSize: Long,
    val sha256Url: String?,
    val digestSha256: String?,
    val pageUrl: String?,
)

/** Zerlegt "1.2.3" (auch "android-v1.2.3" oder "1.2.3-dev") in Zahlen. Null, wenn es keine Version ist. */
fun parseVersion(text: String): List<Int>? {
    val core = text.removePrefix(ANDROID_TAG_PREFIX).removePrefix("v").substringBefore('-').substringBefore('+')
    val parts = core.split('.')
    if (parts.size != 3) return null
    return parts.map { it.toIntOrNull()?.takeIf { n -> n >= 0 } ?: return null }
}

/** Vergleicht zwei Versionen nach Zahlen. Nicht lesbare Versionen gelten als älteste. */
fun compareVersions(a: String, b: String): Int {
    val va = parseVersion(a)
    val vb = parseVersion(b)
    if (va == null || vb == null) return compareValues(va != null, vb != null)
    for (i in 0 until 3) {
        val c = va[i].compareTo(vb[i])
        if (c != 0) return c
    }
    return 0
}

/**
 * Sucht unter den Releases die neueste App-Version, die neuer als [installed] ist.
 * Entwürfe, Vorabversionen und Releases ohne APK werden übergangen.
 */
fun pickUpdate(releases: List<GhRelease>, installed: String): UpdateInfo? {
    val best = releases
        .asSequence()
        .filter { !it.draft && !it.prerelease && it.tagName.startsWith(ANDROID_TAG_PREFIX) }
        .filter { parseVersion(it.tagName) != null }
        .filter { r -> r.assets.any { it.name.endsWith(".apk") } }
        .maxWithOrNull { x, y -> compareVersions(x.tagName, y.tagName) }
        ?: return null
    if (compareVersions(best.tagName, installed) <= 0) return null
    val apk = best.assets.first { it.name.endsWith(".apk") }
    val sha = best.assets.firstOrNull { it.name == apk.name + ".sha256" }
    return UpdateInfo(
        version = best.tagName.removePrefix(ANDROID_TAG_PREFIX),
        tag = best.tagName,
        notes = best.body.orEmpty().trim(),
        apkName = apk.name,
        apkUrl = apk.downloadUrl,
        apkSize = apk.size,
        sha256Url = sha?.downloadUrl,
        digestSha256 = apk.digest?.takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:")?.lowercase(),
        pageUrl = best.htmlUrl,
    )
}

/** Liest den Hash aus einer Datei im Format von `sha256sum` ("<hash>  <datei>"). */
fun parseSha256File(text: String): String? {
    val hash = text.trim().split(Regex("\\s+")).firstOrNull()?.lowercase() ?: return null
    return hash.takeIf { it.length == 64 && it.all { c -> c in '0'..'9' || c in 'a'..'f' } }
}

/** Ob die tägliche automatische Prüfung wieder fällig ist. */
fun updateCheckDue(lastCheckMillis: Long, nowMillis: Long, intervalMillis: Long = 24L * 60 * 60 * 1000): Boolean =
    lastCheckMillis <= 0 || nowMillis - lastCheckMillis >= intervalMillis || nowMillis < lastCheckMillis
