package com.cosmotune.reading.data

import com.cosmotune.watch.WatchDownloads
import com.cosmotune.watch.WatchDownload
import com.cosmotune.watch.torrent.NaturalOrder
import java.io.File

/** Only selected files from one finished Watch download. Never scan the destination for other files. */
internal data class ReadingTransfer(val name: String, val files: List<File>) {
    fun audioFiles() = files.map { file ->
        ReadingFolderFile(file.absolutePath, file.name, file.length(), file.lastModified()) { file.inputStream() }
    }
}

private val preview = Regex("""(?i)(?:^|[\s._-])(?:preview|sample|excerpt)(?:[\s._-]|$)""")

/** Run on the IO dispatcher. Watch validates the destination and the helper verifies all selected pieces. */
internal fun WatchDownloads.readingTransfers(audio: Boolean): List<ReadingTransfer> = items.value.flatMap { job ->
    val torrent = job.torrent ?: return@flatMap emptyList()
    if (job.status != WatchDownload.Status.DONE || torrent.indexes.size != torrent.paths.size) return@flatMap emptyList()
    val paths = torrent.paths.map { it.replace('\\', '/') }.distinct().filter { path ->
        val ext = path.substringAfterLast('.', "").lowercase()
        val supported = if (audio) ext != "mp4" && ext in ReadingAudioMeta.extensions else ext == "epub" || ext == "pdf"
        supported && path.split('/').none { it.isBlank() || it == "." || it == ".." || ':' in it || preview.containsMatchIn(it) }
    }
    if (paths.isEmpty()) return@flatMap emptyList()
    val root = runCatching { fileOf(job).let { it.canonicalFile.takeIf { root -> root.parentFile == it.parentFile && root.isDirectory } } }
        .getOrNull() ?: return@flatMap emptyList()
    // Multi-file torrents can store each display path underneath the torrent's top-level folder.
    val base = job.title.takeIf { it.isNotBlank() && it != "." && it != ".." && it.none { c -> c in "/\\:" } }
    fun resolve(path: String): File? {
        val candidates = listOfNotNull(File(root, path), base?.let { File(File(root, it), path) })
        return candidates.firstOrNull { file ->
            runCatching { file.canonicalFile == file && file.isFile && file.length() > 0 }.getOrDefault(false)
        }
    }
    paths.groupBy { path ->
        if (!audio || path.endsWith(".m4b", true)) path else path.substringBeforeLast('/', "")
    }.mapNotNull { (group, names) ->
        val files = names.sortedWith(NaturalOrder).mapNotNull(::resolve)
        if (files.size != names.size) return@mapNotNull null
        ReadingTransfer(group.substringAfterLast('/').ifBlank { job.title }, files)
    }
}.groupBy { entry ->
    // Several completed selections of the same torrent share one download directory.
    val first = entry.files.first()
    if (audio && !first.extension.equals("m4b", true)) first.parentFile else first
}.values.map { selections ->
    val first = selections.first()
    if (selections.size == 1) first else first.copy(
        files = selections.flatMap { it.files }.distinct().sortedWith(compareBy(NaturalOrder) { it.name })
    )
}
