package com.motionssalt.saltvault.core.transfer

import java.io.File

/**
 * Reused from EverBrowse (vjumbo264/forgebuild apps/everbrowse/core/download/FileNames.kt),
 * extended with SAF duplicate-name resolution.
 */
object FileNames {
    fun sanitize(name: String): String {
        var clean = name.replace(Regex("[\\\\/:*?\"<>|\\x00-\\x1f]"), "_").trim().trimStart('.')
        if (clean.length > 150) {
            val ext = clean.substringAfterLast('.', "").take(20)
            clean = clean.take(150 - ext.length - 1) + if (ext.isEmpty()) "" else ".$ext"
        }
        return clean.ifBlank { "file" }
    }

    fun unique(dir: File, name: String): File {
        var file = File(dir, name)
        val dot = name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var n = 1
        while (file.exists()) file = File(dir, "$stem (${n++})$ext")
        return file
    }

    fun uniqueName(existingNames: Set<String>, rawName: String): String {
        val name = sanitize(rawName)
        if (name !in existingNames) return name
        val dot = name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var n = 1
        while ("$stem ($n)$ext" in existingNames) n++
        return "$stem ($n)$ext"
    }
}
