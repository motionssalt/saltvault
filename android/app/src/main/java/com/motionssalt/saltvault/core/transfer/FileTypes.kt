package com.motionssalt.saltvault.core.transfer

import android.webkit.MimeTypeMap

enum class FileCategory { VIDEO, AUDIO, IMAGE, ARCHIVE, DOCUMENT, CODE, OTHER }

/**
 * Reused & adapted from EverBrowse (vjumbo264/forgebuild apps/everbrowse/core/download/FileTypes.kt).
 */
object FileTypes {
    fun category(name: String, mime: String? = null): FileCategory {
        val ext = name.substringAfterLast('.', "").lowercase()
        val m = mime.orEmpty().lowercase()
        return when {
            m.startsWith("video/") || ext in setOf("mp4", "mkv", "mov", "webm", "avi", "m4v") -> FileCategory.VIDEO
            m.startsWith("audio/") || ext in setOf("mp3", "wav", "flac", "ogg", "m4a", "aac", "opus") -> FileCategory.AUDIO
            m.startsWith("image/") || ext in setOf("jpg", "jpeg", "png", "webp", "gif", "heic", "svg") -> FileCategory.IMAGE
            ext in setOf("zip", "tar", "gz", "7z", "rar", "xz", "bz2") || m.contains("zip") || m.contains("compressed") -> FileCategory.ARCHIVE
            ext in setOf("pdf", "doc", "docx", "txt", "md", "csv", "xlsx", "pptx") || m.startsWith("text/plain") || m == "application/pdf" -> FileCategory.DOCUMENT
            ext in setOf("kt", "java", "py", "ts", "js", "json", "xml", "yml", "yaml", "sh", "sql", "html", "css") -> FileCategory.CODE
            else -> FileCategory.OTHER
        }
    }

    fun mimeFor(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        if (ext.isBlank()) return "application/octet-stream"
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
    }

    fun formatBytes(bytes: Long): String {
        if (bytes < 0) return "Unknown"
        if (bytes < 1024) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024) return "%.1f KB".format(kb)
        val mb = kb / 1024.0
        if (mb < 1024) return "%.1f MB".format(mb)
        val gb = mb / 1024.0
        return "%.2f GB".format(gb)
    }

    fun formatEta(bytesRemaining: Long, speedBps: Long): String {
        if (bytesRemaining <= 0 || speedBps <= 0) return ""
        val sec = bytesRemaining / speedBps
        return when {
            sec < 60 -> "${sec}s left"
            sec < 3600 -> "${sec / 60}m ${sec % 60}s left"
            else -> "${sec / 3600}h ${(sec % 3600) / 60}m left"
        }
    }
}
