package io.github.joroizin.callrecorder.update

import org.json.JSONArray
import org.json.JSONObject

internal const val UPDATE_REPO = "joroizin/myna-call-recorder"
internal const val UPDATE_PACKAGE = "io.github.joroizin.callrecorder"
internal const val UPDATE_SIGNER = "c96ea60ff95c840895e416598b37290a28d0f8553f554916fb1bd95371e115bd"
internal const val MARKER = "myna-update.json"
internal const val MAX_APK = 50L * 1024 * 1024
internal const val MAX_FEED = 2L * 1024 * 1024
internal const val MAX_MARKER = 8L * 1024
internal val sha256Pattern = Regex("[0-9a-f]{64}")
private val safeTag = Regex("v[0-9][a-zA-Z0-9._-]{0,79}")

internal data class Candidate(val tag: String, val code: Long, val name: String, val size: Long, val digest: String, val url: String)

internal class BadUpdate : Exception()
internal class CheckUnavailable : Exception()

internal fun readReleasePage(page: JSONArray, loadMarker: (String) -> String): List<Candidate> = buildList {
    for (i in 0 until page.length()) {
        val release = page.getJSONObject(i)
        if (release.getBoolean("draft") || release.optBoolean("prerelease")) continue
        val assets = release.getJSONArray("assets")
        val byName = (0 until assets.length()).map { assets.getJSONObject(it) }.groupBy { it.getString("name") }
        val markers = byName[MARKER] ?: continue
        val tag = release.getString("tag_name")
        if (markers.size != 1 || !safeTag.matches(tag) || ".." in tag) throw BadUpdate()
        val marker = markers.single()
        val markerUrl = assetUrl(tag, MARKER)
        if (marker.getString("state") != "uploaded" || marker.getString("browser_download_url") != markerUrl ||
            marker.getLong("size") !in 1..MAX_MARKER) throw BadUpdate()
        val manifest = JSONObject(loadMarker(markerUrl))
        val code = manifest.getLong("versionCode")
        val name = manifest.getString("versionName")
        val size = manifest.getLong("size")
        val digest = manifest.getString("sha256")
        val file = "myna-$code.apk"
        if (manifest.getInt("schema") != 1 || manifest.getString("packageName") != UPDATE_PACKAGE ||
            code !in 5..2_100_000_000 || !safeTag.matches("v$name") || size !in 1..MAX_APK ||
            !sha256Pattern.matches(digest) || manifest.getString("asset") != file) throw BadUpdate()
        val apk = byName[file]?.singleOrNull() ?: throw BadUpdate()
        val url = assetUrl(tag, file)
        if (apk.getString("state") != "uploaded" || apk.getLong("size") != size ||
            apk.getString("browser_download_url") != url || apk.getString("digest") != "sha256:$digest") throw BadUpdate()
        add(Candidate(tag, code, name, size, digest, url))
    }
}

internal fun selectUpdate(candidates: List<Candidate>, installedCode: Long): Candidate? {
    if (candidates.distinctBy { it.code }.size != candidates.size) throw BadUpdate()
    return candidates.filter { it.code > installedCode }.maxByOrNull { it.code }
}

private fun assetUrl(tag: String, file: String) = "https://github.com/$UPDATE_REPO/releases/download/$tag/$file"
