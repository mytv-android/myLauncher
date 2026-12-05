package com.github.mytv.core.update

import org.json.JSONArray
import org.json.JSONObject

object UpdateManifestParser {
    private val SHA256 = Regex("^[0-9a-fA-F]{64}$")

    fun parse(text: String): UpdateManifest {
        val root = JSONObject(text)
        val versionCode = root.getLong("versionCode")
        val versionName = root.getString("versionName")
        val minSdk = root.getInt("minSdk")
        val url = root.getString("url")
        val size = root.getLong("size")
        val sha256 = root.getString("sha256")
        require(versionCode > 0) { "versionCode" }
        require(versionName.isNotBlank()) { "versionName" }
        require(minSdk > 0) { "minSdk" }
        require(size > 0) { "size" }
        require(SHA256.matches(sha256)) { "sha256" }
        require(url.startsWith("https://") || url.startsWith("http://")) { "url" }

        val notesJson: JSONArray = root.optJSONArray("notes") ?: JSONArray()
        val notes = ArrayList<ReleaseNote>(notesJson.length())
        for (index in 0 until notesJson.length()) {
            val item = notesJson.optJSONObject(index) ?: continue
            val noteVersion = item.optLong("versionCode", 0L)
            val noteText = item.optString("text", "")
            if (noteVersion > 0 && noteText.isNotBlank()) {
                notes += ReleaseNote(noteVersion, noteText)
            }
        }
        val dm = if (root.isNull("dm")) null else root.optString("dm", "").ifBlank { null }
        return UpdateManifest(
            versionCode = versionCode,
            versionName = versionName,
            minSdk = minSdk,
            url = url,
            size = size,
            sha256 = sha256.lowercase(),
            dm = dm,
            notes = notes,
        )
    }
}
