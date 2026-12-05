package com.cathaxor.catotube

import android.net.Uri

internal class TorrentPane(activity: MainActivity) {
    val view = activity.text("Torrents are available in CATO-TUBE Full.", 16)
    fun addFile(uri: Uri) = Unit
    fun close() = Unit
}
