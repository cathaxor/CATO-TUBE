package com.cathaxor.catotube

import android.content.Context

internal const val edition = "Lite"
internal const val adaptivePlayback = false
internal fun inspectSite(context: Context, url: String): MediaResult? = null

internal fun searchMedia(context: Context, query: String): MediaResult? = null

internal fun loadComments(url: String): List<Pair<String, String>> = emptyList()
