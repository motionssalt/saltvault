package com.motionssalt.saltvault.core.index

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class IndexPart(
    val idx: Int,
    val msgId: Long,
    val off: Long,
    val size: Long,
    val sha256: String,
)

data class IndexFileEntry(
    val id: String,
    val name: String,
    val path: String,
    val tgName: String,
    val size: Long,
    val sha256: String,
    val mime: String = "application/octet-stream",
    val tags: List<String> = emptyList(),
    val note: String = "",
    val partCount: Int = 1,
    val parts: List<IndexPart> = emptyList(),
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
) {
    val primaryMessageId: Long get() = parts.minByOrNull { it.idx }?.msgId ?: 0L
}

data class ChannelIndex(
    val v: Int = SaltVaultIndex.INDEX_VERSION,
    val rev: Int = 0,
    val channelId: String,
    val tool: String,
    val updatedAt: Long = 0L,
    val folders: List<String> = emptyList(),
    val files: Map<String, IndexFileEntry> = emptyMap(),
    val tombstones: Map<String, Long> = emptyMap(),
) {
    val totalBytes: Long get() = files.values.sumOf { it.size }
    val fileCount: Int get() = files.size
}

data class DecodedCaption(
    val id: String,
    val name: String,
    val path: String,
    val size: Long,
    val sha256: String,
    val tags: List<String>,
    val mime: String,
    val note: String,
    val updatedAt: Long,
    val part: DecodedPartInfo?,
)

data class DecodedPartInfo(
    val idx: Int,
    val count: Int,
    val off: Long,
    val size: Long,
    val sha256: String,
)

data class FolderListing(
    val path: String,
    val folders: List<String>,
    val files: List<IndexFileEntry>,
)

class IndexCorruptException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

object SaltVaultIndex {
    const val INDEX_VERSION = 1
    const val CAPTION_PREFIX = "SV1|"
    const val INDEX_CAPTION_PREFIX = "SVIDX1|"
    const val INDEX_FILE_NAME = "index.json"
    const val MAX_CAPTION_UNITS = 1024
    const val TOMBSTONE_TTL_SEC = 30L * 24L * 3600L

    fun normalizeFolderPath(raw: String?): String {
        if (raw.isNullOrBlank()) return "/"
        val s = raw.replace('\\', '/').trim()
        if (s.isEmpty() || s == ".") return "/"
        val cleaned = mutableListOf<String>()
        for (segment in s.split('/')) {
            val p = segment.trim()
            if (p.isEmpty() || p == ".") continue
            if (p == "..") {
                if (cleaned.isNotEmpty()) cleaned.removeAt(cleaned.lastIndex)
                continue
            }
            cleaned.add(p.take(120))
        }
        return if (cleaned.isEmpty()) "/" else "/" + cleaned.joinToString("/")
    }

    fun expandParents(path: String): List<String> {
        val norm = normalizeFolderPath(path)
        if (norm == "/") return emptyList()
        val out = mutableListOf<String>()
        var cur = ""
        for (part in norm.trim('/').split('/')) {
            cur = "$cur/$part"
            out.add(cur)
        }
        return out
    }

    fun normalizeTags(tags: List<String>): List<String> {
        val out = linkedSetOf<String>()
        for (t in tags) {
            val clean = t.trim().lowercase().take(40)
            if (clean.isNotEmpty()) out.add(clean)
            if (out.size >= 24) break
        }
        return out.toList()
    }

    fun generateFileId(): String = "f_" + UUID.randomUUID().toString().replace("-", "").take(16)

    fun makeTgCodeName(fileId: String, originalName: String, partIndex: Int = 0, partCount: Int = 1): String {
        val short = fileId.removePrefix("f_").filter { it.isLetterOrDigit() }.take(24).ifEmpty { "file" }
        val dot = originalName.lastIndexOf('.')
        val rawExt = if (dot > 0 && dot < originalName.lastIndex) originalName.substring(dot).lowercase() else ""
        val ext = if (rawExt.length in 2..12 && rawExt.drop(1).all { it.isLetterOrDigit() }) rawExt else ""
        return if (partCount <= 1) "sv_$short$ext"
        else "sv_$short.p%03dof%03d%s".format(partIndex + 1, partCount, ext)
    }

    private fun truncatePreserveExt(name: String, maxUnits: Int): String {
        if (name.length <= maxUnits) return name
        if (maxUnits <= 4) return name.take(maxUnits.coerceAtLeast(1))
        val dot = name.lastIndexOf('.')
        if (dot > 0 && name.length - dot < maxUnits - 2) {
            val ext = name.substring(dot)
            val stem = name.substring(0, dot).take((maxUnits - ext.length - 1).coerceAtLeast(1))
            return "$stem~$ext"
        }
        return name.take(maxUnits - 1) + "~"
    }

    /** Encodes a compact SV1|{...} caption guaranteed to stay <= 1024 UTF-16 code units. */
    fun encodeFileCaption(
        fileId: String,
        name: String,
        path: String,
        size: Long,
        sha256: String,
        tags: List<String> = emptyList(),
        updatedAt: Long = System.currentTimeMillis() / 1000L,
        mime: String = "application/octet-stream",
        note: String = "",
        part: DecodedPartInfo? = null,
    ): String {
        val cleanName = name.trim().ifEmpty { "file" }
        val normPath = normalizeFolderPath(path)
        val normTags = normalizeTags(tags).toMutableList()

        fun build(n: String, p: String, t: List<String>, mt: String?, nt: String?): String {
            val obj = JSONObject()
            obj.put("id", fileId)
            obj.put("n", n)
            obj.put("p", p)
            obj.put("s", size)
            obj.put("h", sha256.lowercase())
            obj.put("m", updatedAt)
            if (t.isNotEmpty()) obj.put("t", JSONArray(t))
            if (!mt.isNullOrBlank() && mt != "application/octet-stream") obj.put("mt", mt.take(80))
            if (!nt.isNullOrBlank()) obj.put("note", nt.trim().take(240))
            if (part != null) {
                obj.put("pt", JSONArray().apply {
                    put(part.idx)
                    put(part.count)
                    put(part.off)
                    put(part.size)
                    put(part.sha256.lowercase())
                })
            }
            return CAPTION_PREFIX + obj.toString()
        }

        var mt: String? = mime
        var nt: String? = note
        var encoded = build(cleanName, normPath, normTags, mt, nt)
        if (encoded.length <= MAX_CAPTION_UNITS) return encoded

        nt = null
        encoded = build(cleanName, normPath, normTags, mt, nt)
        if (encoded.length <= MAX_CAPTION_UNITS) return encoded

        while (normTags.isNotEmpty()) {
            normTags.removeAt(normTags.lastIndex)
            encoded = build(cleanName, normPath, normTags, mt, nt)
            if (encoded.length <= MAX_CAPTION_UNITS) return encoded
        }

        mt = null
        encoded = build(cleanName, normPath, emptyList(), mt, nt)
        if (encoded.length <= MAX_CAPTION_UNITS) return encoded

        for (budget in listOf(160, 96, 64, 32, 16)) {
            encoded = build(truncatePreserveExt(cleanName, budget), normPath, emptyList(), null, null)
            if (encoded.length <= MAX_CAPTION_UNITS) return encoded
        }

        val shortPath = "/" + normPath.trim('/').take(200)
        encoded = build(truncatePreserveExt(cleanName, 32), shortPath, emptyList(), null, null)
        return if (encoded.length <= MAX_CAPTION_UNITS) encoded
        else build(truncatePreserveExt(cleanName, 16), "/", emptyList(), null, null)
    }

    fun decodeFileCaption(caption: String?): DecodedCaption? {
        if (caption.isNullOrBlank() || !caption.startsWith(CAPTION_PREFIX)) return null
        return runCatching {
            val obj = JSONObject(caption.removePrefix(CAPTION_PREFIX).trim())
            val id = obj.optString("id")
            val name = obj.optString("n")
            val size = obj.optLong("s", -1L)
            val sha = obj.optString("h")
            if (id.isBlank() || name.isBlank() || size < 0L || sha.length != 64) return null
            val tagsArr = obj.optJSONArray("t")
            val tags = mutableListOf<String>()
            if (tagsArr != null) {
                for (i in 0 until tagsArr.length()) tags.add(tagsArr.optString(i))
            }
            val pt = obj.optJSONArray("pt")
            val partInfo = if (pt != null && pt.length() == 5) {
                DecodedPartInfo(pt.getInt(0), pt.getInt(1), pt.getLong(2), pt.getLong(3), pt.getString(4).lowercase())
            } else null
            DecodedCaption(
                id = id,
                name = name,
                path = normalizeFolderPath(obj.optString("p", "/")),
                size = size,
                sha256 = sha.lowercase(),
                tags = normalizeTags(tags),
                mime = obj.optString("mt", "application/octet-stream"),
                note = obj.optString("note", ""),
                updatedAt = obj.optLong("m", 0L),
                part = partInfo,
            )
        }.getOrNull()
    }

    fun encodeIndexCaption(rev: Int, channelId: String, tool: String, updatedAt: Long): String {
        val obj = JSONObject()
            .put("rev", rev)
            .put("ch", channelId)
            .put("tool", tool.take(64))
            .put("u", updatedAt)
        return INDEX_CAPTION_PREFIX + obj.toString()
    }

    fun decodeIndexCaptionRev(caption: String?): Int? {
        if (caption.isNullOrBlank() || !caption.startsWith(INDEX_CAPTION_PREFIX)) return null
        return runCatching {
            val obj = JSONObject(caption.removePrefix(INDEX_CAPTION_PREFIX).trim())
            if (obj.has("rev")) obj.getInt("rev") else null
        }.getOrNull()
    }

    fun empty(channelId: String, tool: String): ChannelIndex = ChannelIndex(
        v = INDEX_VERSION,
        rev = 0,
        channelId = channelId,
        tool = tool,
        updatedAt = 0L,
    )

    fun parseBytes(raw: ByteArray, fallbackChannelId: String = ""): ChannelIndex {
        try {
            val obj = JSONObject(String(raw, Charsets.UTF_8))
            val v = obj.optInt("v", -1)
            if (v != INDEX_VERSION) throw IndexCorruptException("Unsupported index version: $v")
            val rev = obj.optInt("rev", -1)
            if (rev < 0) throw IndexCorruptException("Invalid index revision: $rev")
            val filesObj = obj.optJSONObject("files") ?: throw IndexCorruptException("Index missing files object")

            val foldersArr = obj.optJSONArray("folders") ?: JSONArray()
            val folders = sortedSetOf<String>()
            for (i in 0 until foldersArr.length()) {
                val nf = normalizeFolderPath(foldersArr.optString(i))
                if (nf != "/") folders.add(nf)
            }

            val files = linkedMapOf<String, IndexFileEntry>()
            val keys = filesObj.keys()
            while (keys.hasNext()) {
                val fid = keys.next()
                val f = filesObj.optJSONObject(fid) ?: continue
                val partsArr = f.optJSONArray("parts") ?: JSONArray()
                val parts = mutableListOf<IndexPart>()
                for (i in 0 until partsArr.length()) {
                    val p = partsArr.optJSONObject(i) ?: continue
                    parts.add(
                        IndexPart(
                            idx = p.optInt("idx", i),
                            msgId = p.optLong("msg_id", 0L),
                            off = p.optLong("off", 0L),
                            size = p.optLong("size", 0L),
                            sha256 = p.optString("sha256", "").lowercase(),
                        ),
                    )
                }
                val tagsArr = f.optJSONArray("tags") ?: JSONArray()
                val tags = (0 until tagsArr.length()).map { tagsArr.optString(it) }
                files[fid] = IndexFileEntry(
                    id = f.optString("id", fid),
                    name = f.optString("name", fid),
                    path = normalizeFolderPath(f.optString("path", "/")),
                    tgName = f.optString("tg_name", ""),
                    size = f.optLong("size", 0L),
                    sha256 = f.optString("sha256", "").lowercase(),
                    mime = f.optString("mime", "application/octet-stream"),
                    tags = normalizeTags(tags),
                    note = f.optString("note", ""),
                    partCount = f.optInt("part_count", parts.size.coerceAtLeast(1)),
                    parts = parts,
                    createdAt = f.optLong("created_at", 0L),
                    updatedAt = f.optLong("updated_at", 0L),
                )
            }

            val tombstones = mutableMapOf<String, Long>()
            val tombObj = obj.optJSONObject("tombstones")
            if (tombObj != null) {
                val tk = tombObj.keys()
                while (tk.hasNext()) {
                    val id = tk.next()
                    tombstones[id] = tombObj.optLong(id, 0L)
                }
            }

            return ChannelIndex(
                v = INDEX_VERSION,
                rev = rev,
                channelId = obj.optString("channel_id", fallbackChannelId),
                tool = obj.optString("tool", ""),
                updatedAt = obj.optLong("updated_at", 0L),
                folders = folders.toList(),
                files = files,
                tombstones = tombstones,
            )
        } catch (e: IndexCorruptException) {
            throw e
        } catch (e: Exception) {
            throw IndexCorruptException("Corrupt index.json: ${e.message}", e)
        }
    }

    fun toBytes(index: ChannelIndex): ByteArray {
        val obj = JSONObject()
        obj.put("v", INDEX_VERSION)
        obj.put("rev", index.rev)
        obj.put("channel_id", index.channelId)
        obj.put("tool", index.tool)
        obj.put("updated_at", index.updatedAt)
        obj.put("folders", JSONArray(index.folders.sorted()))

        val filesObj = JSONObject()
        for ((fid, entry) in index.files) {
            val f = JSONObject()
                .put("id", entry.id)
                .put("name", entry.name)
                .put("path", normalizeFolderPath(entry.path))
                .put("tg_name", entry.tgName)
                .put("size", entry.size)
                .put("sha256", entry.sha256.lowercase())
                .put("mime", entry.mime)
                .put("tags", JSONArray(entry.tags))
                .put("note", entry.note)
                .put("part_count", entry.partCount)
                .put("created_at", entry.createdAt)
                .put("updated_at", entry.updatedAt)
            val partsArr = JSONArray()
            for (p in entry.parts) {
                partsArr.put(
                    JSONObject()
                        .put("idx", p.idx)
                        .put("msg_id", p.msgId)
                        .put("off", p.off)
                        .put("size", p.size)
                        .put("sha256", p.sha256.lowercase()),
                )
            }
            f.put("parts", partsArr)
            filesObj.put(fid, f)
        }
        obj.put("files", filesObj)

        val tombObj = JSONObject()
        for ((id, ts) in index.tombstones) tombObj.put(id, ts)
        obj.put("tombstones", tombObj)

        return obj.toString().toByteArray(Charsets.UTF_8)
    }

    fun addFile(index: ChannelIndex, entry: IndexFileEntry): ChannelIndex {
        val normPath = normalizeFolderPath(entry.path)
        val folders = (index.folders + expandParents(normPath)).distinct().sorted()
        val files = index.files.toMutableMap().apply {
            put(entry.id, entry.copy(path = normPath, tags = normalizeTags(entry.tags)))
        }
        val tombs = index.tombstones.toMutableMap().apply { remove(entry.id) }
        return index.copy(folders = folders, files = files, tombstones = tombs)
    }

    fun moveOrRename(
        index: ChannelIndex,
        fileId: String,
        newName: String? = null,
        newPath: String? = null,
        now: Long = System.currentTimeMillis() / 1000L,
    ): ChannelIndex {
        val cur = index.files[fileId] ?: return index
        val cleanName = newName?.trim()?.takeIf { it.isNotEmpty() && !it.contains('/') } ?: cur.name
        val normPath = if (newPath != null) normalizeFolderPath(newPath) else cur.path
        val folders = (index.folders + expandParents(normPath)).distinct().sorted()
        val updated = cur.copy(name = cleanName, path = normPath, updatedAt = now)
        val files = index.files.toMutableMap().apply { put(fileId, updated) }
        return index.copy(folders = folders, files = files)
    }

    fun deleteFile(
        index: ChannelIndex,
        fileId: String,
        now: Long = System.currentTimeMillis() / 1000L,
    ): ChannelIndex {
        val cutoff = now - TOMBSTONE_TTL_SEC
        val files = index.files.toMutableMap().apply { remove(fileId) }
        val tombs = index.tombstones.toMutableMap().apply {
            put(fileId, now)
            entries.removeAll { it.value < cutoff }
        }
        return index.copy(files = files, tombstones = tombs)
    }

    fun mkdir(index: ChannelIndex, folderPath: String): ChannelIndex {
        val norm = normalizeFolderPath(folderPath)
        if (norm == "/") return index
        return index.copy(folders = (index.folders + expandParents(norm)).distinct().sorted())
    }

    fun merge(remote: ChannelIndex, local: ChannelIndex, now: Long = System.currentTimeMillis() / 1000L): ChannelIndex {
        val tombs = mutableMapOf<String, Long>()
        for ((k, v) in remote.tombstones) tombs[k] = maxOf(tombs[k] ?: 0L, v)
        for ((k, v) in local.tombstones) tombs[k] = maxOf(tombs[k] ?: 0L, v)

        val files = linkedMapOf<String, IndexFileEntry>()
        for (fid in (remote.files.keys + local.files.keys)) {
            val r = remote.files[fid]
            val l = local.files[fid]
            val cand = when {
                r != null && l != null -> if (l.updatedAt >= r.updatedAt) l else r
                else -> l ?: r
            } ?: continue
            val delTs = tombs[fid]
            val entryTs = maxOf(cand.updatedAt, cand.createdAt)
            if (delTs != null && delTs >= entryTs) continue
            files[fid] = cand
        }
        val folders = (remote.folders + local.folders + files.values.flatMap { expandParents(it.path) })
            .filter { it != "/" }
            .distinct()
            .sorted()
        val cutoff = now - TOMBSTONE_TTL_SEC
        return ChannelIndex(
            v = INDEX_VERSION,
            rev = maxOf(remote.rev, local.rev) + 1,
            channelId = remote.channelId.ifBlank { local.channelId },
            tool = remote.tool.ifBlank { local.tool },
            updatedAt = now,
            folders = folders,
            files = files,
            tombstones = tombs.filterValues { it >= cutoff },
        )
    }

    fun listFolder(index: ChannelIndex, folder: String = "/", search: String = ""): FolderListing {
        val target = normalizeFolderPath(folder)
        val prefix = if (target == "/") "/" else "$target/"
        val q = search.trim().lowercase()

        val files = index.files.values.filter { entry ->
            val ep = normalizeFolderPath(entry.path)
            if (q.isNotEmpty()) {
                val scopeOk = target == "/" || ep == target || ep.startsWith(prefix)
                scopeOk && (
                    entry.name.lowercase().contains(q) ||
                        ep.lowercase().contains(q) ||
                        entry.id.lowercase().contains(q) ||
                        entry.tags.any { it.contains(q) }
                    )
            } else {
                ep == target
            }
        }

        val subfolders = if (q.isNotEmpty()) emptyList() else {
            val children = sortedSetOf<String>()
            for (fp in index.folders) {
                val nf = normalizeFolderPath(fp)
                if (target == "/") {
                    val top = nf.trim('/').substringBefore('/')
                    if (top.isNotEmpty()) children.add("/$top")
                } else if (nf.startsWith(prefix)) {
                    val child = nf.removePrefix(prefix).substringBefore('/')
                    if (child.isNotEmpty()) children.add("$prefix$child")
                }
            }
            children.toList()
        }

        return FolderListing(target, subfolders, files)
    }

    /** Reconstruct index from raw (msgId, caption, fileName) channel messages. */
    fun rebuildFromMessages(
        messages: List<Triple<Long, String, String>>,
        channelId: String,
        tool: String,
        now: Long = System.currentTimeMillis() / 1000L,
    ): Pair<ChannelIndex, List<Long>> {
        val oldIndexIds = mutableListOf<Long>()
        var maxRev = 0
        val grouped = linkedMapOf<String, Pair<DecodedCaption, MutableMap<Int, IndexPart>>>()
        val expectedCounts = mutableMapOf<String, Int>()

        for ((msgId, caption, fileName) in messages) {
            val idxRev = decodeIndexCaptionRev(caption)
            if (idxRev != null || fileName == INDEX_FILE_NAME) {
                oldIndexIds.add(msgId)
                if (idxRev != null) maxRev = maxOf(maxRev, idxRev)
                continue
            }
            val dec = decodeFileCaption(caption) ?: continue
            val existing = grouped[dec.id]
            val partsMap = existing?.second ?: mutableMapOf()
            val bestMeta = if (existing != null && existing.first.updatedAt > dec.updatedAt) existing.first else dec
            if (dec.part == null) {
                expectedCounts[dec.id] = 1
                partsMap[0] = IndexPart(0, msgId, 0L, dec.size, dec.sha256)
            } else {
                expectedCounts[dec.id] = maxOf(expectedCounts[dec.id] ?: 1, dec.part.count)
                partsMap[dec.part.idx] = IndexPart(dec.part.idx, msgId, dec.part.off, dec.part.size, dec.part.sha256)
            }
            grouped[dec.id] = bestMeta to partsMap
        }

        val files = linkedMapOf<String, IndexFileEntry>()
        val folders = sortedSetOf<String>()
        for ((fid, pair) in grouped) {
            val expected = expectedCounts[fid] ?: 1
            val (meta, partsMap) = pair
            if (partsMap.size < expected) continue
            val ordered = partsMap.keys.sorted().take(expected).map { partsMap.getValue(it) }
            folders.addAll(expandParents(meta.path))
            files[fid] = IndexFileEntry(
                id = fid,
                name = meta.name,
                path = meta.path,
                tgName = if (expected == 1) makeTgCodeName(fid, meta.name) else "sv_${fid.removePrefix("f_")}.multi",
                size = meta.size,
                sha256 = meta.sha256,
                mime = meta.mime,
                tags = meta.tags,
                note = meta.note,
                partCount = expected,
                parts = ordered,
                createdAt = meta.updatedAt.takeIf { it > 0 } ?: now,
                updatedAt = meta.updatedAt.takeIf { it > 0 } ?: now,
            )
        }
        return ChannelIndex(
            v = INDEX_VERSION,
            rev = maxRev + 1,
            channelId = channelId,
            tool = tool,
            updatedAt = now,
            folders = folders.toList(),
            files = files,
            tombstones = emptyMap(),
        ) to oldIndexIds.distinct()
    }
}
