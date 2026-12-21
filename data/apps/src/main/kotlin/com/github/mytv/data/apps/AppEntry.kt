package com.github.mytv.data.apps

import android.graphics.Bitmap

data class AppEntry(
    val packageName: String,
    val className: String,
    val label: String,
    val icon: Bitmap?,
    val banner: Bitmap?,
    val versionCode: Long = 0,
    val lastUpdateTime: Long = 0,
    /** Non-empty when a custom icon replaces the app's own; part of the seed cache key. */
    val iconKey: String = "",
) {
    val tag: String
        get() = "app:$packageName/$className"
}

data class Folder(
    val id: String,
    val name: String,
    val apps: List<String>,
)
