/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.core.filesystem

/** Coarse categories that decide icon, thumbnail and which built-in viewer opens a file. */
enum class FileCategory {
    FOLDER, IMAGE, RAW_IMAGE, VIDEO, AUDIO, PDF, TEXT, CODE, MARKDOWN, STRUCTURED, TABLE, OFFICE_DOCUMENT,
    OFFICE_SPREADSHEET, OFFICE_PRESENTATION, EBOOK, APK, FONT, ARCHIVE, OTHER,
}

data class FileType(val mimeType: String, val category: FileCategory)

/**
 * File type detection by extension and, where available, by content ("magic bytes"). Content
 * wins over the extension so that a renamed file still opens in the right viewer, and a file
 * whose content does not match its extension is not handed to a decoder that expects otherwise.
 */
object FileTypes {

    private val byExtension: Map<String, FileType> = buildMap {
        fun put(category: FileCategory, mime: String, vararg ext: String) = ext.forEach { put(it, FileType(mime, category)) }
        // Images
        put(FileCategory.IMAGE, "image/jpeg", "jpg", "jpeg", "jpe", "jfif")
        put(FileCategory.IMAGE, "image/png", "png")
        put(FileCategory.IMAGE, "image/webp", "webp")
        put(FileCategory.IMAGE, "image/gif", "gif")
        put(FileCategory.IMAGE, "image/heic", "heic")
        put(FileCategory.IMAGE, "image/heif", "heif", "hif")
        put(FileCategory.IMAGE, "image/avif", "avif")
        put(FileCategory.IMAGE, "image/bmp", "bmp", "dib")
        put(FileCategory.IMAGE, "image/svg+xml", "svg")
        put(FileCategory.IMAGE, "image/x-icon", "ico", "cur")
        put(FileCategory.RAW_IMAGE, "image/x-adobe-dng", "dng")
        put(FileCategory.RAW_IMAGE, "image/x-canon-cr2", "cr2")
        put(FileCategory.RAW_IMAGE, "image/x-canon-cr3", "cr3")
        put(FileCategory.RAW_IMAGE, "image/x-nikon-nef", "nef")
        put(FileCategory.RAW_IMAGE, "image/x-sony-arw", "arw")
        put(FileCategory.RAW_IMAGE, "image/x-olympus-orf", "orf")
        put(FileCategory.RAW_IMAGE, "image/x-panasonic-rw2", "rw2")
        put(FileCategory.RAW_IMAGE, "image/x-fuji-raf", "raf")
        // Video
        put(FileCategory.VIDEO, "video/mp4", "mp4", "m4v")
        put(FileCategory.VIDEO, "video/x-matroska", "mkv")
        put(FileCategory.VIDEO, "video/webm", "webm")
        put(FileCategory.VIDEO, "video/quicktime", "mov")
        put(FileCategory.VIDEO, "video/x-msvideo", "avi")
        put(FileCategory.VIDEO, "video/3gpp", "3gp", "3gpp")
        put(FileCategory.VIDEO, "video/mp2t", "ts", "m2ts", "mts")
        // Audio
        put(FileCategory.AUDIO, "audio/mpeg", "mp3")
        put(FileCategory.AUDIO, "audio/aac", "aac")
        put(FileCategory.AUDIO, "audio/mp4", "m4a", "m4b", "alac")
        put(FileCategory.AUDIO, "audio/flac", "flac")
        put(FileCategory.AUDIO, "audio/ogg", "ogg", "oga")
        put(FileCategory.AUDIO, "audio/opus", "opus")
        put(FileCategory.AUDIO, "audio/x-wav", "wav")
        put(FileCategory.AUDIO, "audio/x-matroska", "mka")
        put(FileCategory.AUDIO, "audio/amr", "amr")
        // Documents
        put(FileCategory.PDF, "application/pdf", "pdf")
        put(FileCategory.TEXT, "text/plain", "txt", "log", "text", "nfo", "conf", "cfg", "ini", "properties", "env", "gitignore")
        put(FileCategory.MARKDOWN, "text/markdown", "md", "markdown")
        put(FileCategory.STRUCTURED, "application/json", "json", "geojson")
        put(FileCategory.STRUCTURED, "text/xml", "xml", "plist")
        put(FileCategory.STRUCTURED, "application/yaml", "yaml", "yml")
        put(FileCategory.STRUCTURED, "application/toml", "toml")
        put(FileCategory.TABLE, "text/csv", "csv")
        put(FileCategory.TABLE, "text/tab-separated-values", "tsv")
        put(FileCategory.CODE, "text/x-kotlin", "kt", "kts")
        put(FileCategory.CODE, "text/x-java", "java")
        put(FileCategory.CODE, "text/x-c", "c", "h")
        put(FileCategory.CODE, "text/x-c++", "cpp", "cc", "cxx", "hpp", "hh")
        put(FileCategory.CODE, "text/x-python", "py")
        put(FileCategory.CODE, "text/javascript", "js", "mjs", "cjs")
        put(FileCategory.CODE, "text/x-typescript", "tsx")
        put(FileCategory.CODE, "text/x-shellscript", "sh", "bash", "zsh")
        put(FileCategory.CODE, "text/html", "html", "htm", "xhtml")
        put(FileCategory.CODE, "text/css", "css", "scss")
        put(FileCategory.CODE, "text/x-go", "go")
        put(FileCategory.CODE, "text/x-rust", "rs")
        put(FileCategory.CODE, "text/x-swift", "swift")
        put(FileCategory.CODE, "text/x-csharp", "cs")
        put(FileCategory.CODE, "application/x-php", "php")
        put(FileCategory.CODE, "text/x-ruby", "rb")
        put(FileCategory.CODE, "application/sql", "sql")
        put(FileCategory.CODE, "text/x-gradle", "gradle")
        put(FileCategory.CODE, "text/x-lua", "lua")
        put(FileCategory.CODE, "text/x-dart", "dart")
        put(FileCategory.OFFICE_DOCUMENT, "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "docx")
        put(FileCategory.OFFICE_DOCUMENT, "application/vnd.oasis.opendocument.text", "odt")
        put(FileCategory.OFFICE_DOCUMENT, "application/rtf", "rtf")
        put(FileCategory.OFFICE_SPREADSHEET, "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "xlsx")
        put(FileCategory.OFFICE_SPREADSHEET, "application/vnd.oasis.opendocument.spreadsheet", "ods")
        put(FileCategory.OFFICE_PRESENTATION, "application/vnd.openxmlformats-officedocument.presentationml.presentation", "pptx")
        put(FileCategory.OFFICE_PRESENTATION, "application/vnd.oasis.opendocument.presentation", "odp")
        put(FileCategory.EBOOK, "application/epub+zip", "epub")
        put(FileCategory.APK, "application/vnd.android.package-archive", "apk")
        put(FileCategory.APK, "application/vnd.apks", "apks", "xapk", "apkm")
        put(FileCategory.FONT, "font/ttf", "ttf")
        put(FileCategory.FONT, "font/otf", "otf")
        put(FileCategory.FONT, "font/woff", "woff")
        put(FileCategory.FONT, "font/woff2", "woff2")
        // Archives
        put(FileCategory.ARCHIVE, "application/zip", "zip", "jar")
        put(FileCategory.ARCHIVE, "application/x-7z-compressed", "7z")
        put(FileCategory.ARCHIVE, "application/x-tar", "tar")
        put(FileCategory.ARCHIVE, "application/gzip", "gz", "tgz")
        put(FileCategory.ARCHIVE, "application/x-xz", "xz", "txz")
        put(FileCategory.ARCHIVE, "application/zstd", "zst", "tzst")
        put(FileCategory.ARCHIVE, "application/x-bzip2", "bz2", "tbz2")
        put(FileCategory.ARCHIVE, "application/vnd.rar", "rar")
        put(FileCategory.ARCHIVE, "application/x-lzma", "lzma")
        put(FileCategory.ARCHIVE, "application/x-iso9660-image", "iso")
        put(FileCategory.ARCHIVE, "application/x-cpio", "cpio")
    }

    private val compoundExtensions = mapOf(
        "tar.gz" to "application/gzip", "tar.xz" to "application/x-xz", "tar.zst" to "application/zstd",
        "tar.bz2" to "application/x-bzip2",
    )

    fun extensionOf(name: String): String {
        val lower = name.lowercase()
        compoundExtensions.keys.firstOrNull { lower.endsWith(".$it") }?.let { return it }
        val dot = lower.lastIndexOf('.')
        return if (dot <= 0 || dot == lower.length - 1) "" else lower.substring(dot + 1)
    }

    fun fromName(name: String): FileType {
        val ext = extensionOf(name)
        compoundExtensions[ext]?.let { return FileType(it, FileCategory.ARCHIVE) }
        return byExtension[ext] ?: FileType("application/octet-stream", FileCategory.OTHER)
    }

    fun fromMime(mime: String): FileCategory =
        byExtension.values.firstOrNull { it.mimeType == mime }?.category ?: when {
            mime.startsWith("image/") -> FileCategory.IMAGE
            mime.startsWith("video/") -> FileCategory.VIDEO
            mime.startsWith("audio/") -> FileCategory.AUDIO
            mime.startsWith("text/") -> FileCategory.TEXT
            else -> FileCategory.OTHER
        }

    /** How many leading bytes [sniff] wants to see. */
    const val SNIFF_BYTES = 64

    /**
     * Detects the type from the first bytes of the content. Returns null if the content is not
     * recognised (plain text and many formats have no signature).
     */
    fun sniff(head: ByteArray): FileType? {
        fun at(offset: Int, vararg bytes: Int) =
            head.size >= offset + bytes.size && bytes.indices.all { head[offset + it] == bytes[it].toByte() }
        fun ascii(offset: Int, s: String) = at(offset, *s.map { it.code }.toIntArray())
        return when {
            at(0, 0xFF, 0xD8, 0xFF) -> FileType("image/jpeg", FileCategory.IMAGE)
            at(0, 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) -> FileType("image/png", FileCategory.IMAGE)
            ascii(0, "GIF87a") || ascii(0, "GIF89a") -> FileType("image/gif", FileCategory.IMAGE)
            ascii(0, "RIFF") && ascii(8, "WEBP") -> FileType("image/webp", FileCategory.IMAGE)
            ascii(0, "RIFF") && ascii(8, "WAVE") -> FileType("audio/x-wav", FileCategory.AUDIO)
            ascii(0, "RIFF") && ascii(8, "AVI ") -> FileType("video/x-msvideo", FileCategory.VIDEO)
            ascii(0, "BM") && head.size > 14 && at(6, 0, 0, 0, 0) -> FileType("image/bmp", FileCategory.IMAGE)
            at(0, 0, 0, 1, 0) -> FileType("image/x-icon", FileCategory.IMAGE)
            ascii(4, "ftyp") -> {
                val brand = String(head, 8, minOf(4, head.size - 8), Charsets.US_ASCII)
                when (brand) {
                    "heic", "heix", "hevc", "hevx", "heim", "heis" -> FileType("image/heic", FileCategory.IMAGE)
                    "mif1", "msf1" -> FileType("image/heif", FileCategory.IMAGE)
                    "avif", "avis" -> FileType("image/avif", FileCategory.IMAGE)
                    "M4A ", "M4B " -> FileType("audio/mp4", FileCategory.AUDIO)
                    "qt  " -> FileType("video/quicktime", FileCategory.VIDEO)
                    "3gp4", "3gp5", "3gp6", "3g2a" -> FileType("video/3gpp", FileCategory.VIDEO)
                    "crx " -> FileType("image/x-canon-cr3", FileCategory.RAW_IMAGE)
                    else -> FileType("video/mp4", FileCategory.VIDEO)
                }
            }
            at(0, 0x1A, 0x45, 0xDF, 0xA3) -> {
                val text = String(head, Charsets.ISO_8859_1)
                if ("webm" in text) FileType("video/webm", FileCategory.VIDEO) else FileType("video/x-matroska", FileCategory.VIDEO)
            }
            ascii(0, "ID3") || at(0, 0xFF, 0xFB) || at(0, 0xFF, 0xF3) || at(0, 0xFF, 0xF2) ->
                FileType("audio/mpeg", FileCategory.AUDIO)
            ascii(0, "fLaC") -> FileType("audio/flac", FileCategory.AUDIO)
            ascii(0, "OggS") -> {
                if (String(head, Charsets.ISO_8859_1).contains("OpusHead")) FileType("audio/opus", FileCategory.AUDIO)
                else FileType("audio/ogg", FileCategory.AUDIO)
            }
            ascii(0, "%PDF-") -> FileType("application/pdf", FileCategory.PDF)
            at(0, 0x50, 0x4B, 0x03, 0x04) || at(0, 0x50, 0x4B, 0x05, 0x06) -> sniffZip(head)
            at(0, 0x37, 0x7A, 0xBC, 0xAF, 0x27, 0x1C) -> FileType("application/x-7z-compressed", FileCategory.ARCHIVE)
            ascii(0, "Rar!") -> FileType("application/vnd.rar", FileCategory.ARCHIVE)
            at(0, 0x1F, 0x8B) -> FileType("application/gzip", FileCategory.ARCHIVE)
            at(0, 0xFD, 0x37, 0x7A, 0x58, 0x5A, 0x00) -> FileType("application/x-xz", FileCategory.ARCHIVE)
            at(0, 0x28, 0xB5, 0x2F, 0xFD) -> FileType("application/zstd", FileCategory.ARCHIVE)
            ascii(0, "BZh") -> FileType("application/x-bzip2", FileCategory.ARCHIVE)
            head.size > 262 && ascii(257, "ustar") -> FileType("application/x-tar", FileCategory.ARCHIVE)
            at(0, 0x00, 0x01, 0x00, 0x00, 0x00) || ascii(0, "true") -> FileType("font/ttf", FileCategory.FONT)
            ascii(0, "OTTO") -> FileType("font/otf", FileCategory.FONT)
            ascii(0, "wOFF") -> FileType("font/woff", FileCategory.FONT)
            ascii(0, "wOF2") -> FileType("font/woff2", FileCategory.FONT)
            at(0, 0x47) && head.size >= 189 && head[188] == 0x47.toByte() -> FileType("video/mp2t", FileCategory.VIDEO)
            ascii(0, "II*\u0000") || ascii(0, "MM\u0000*") -> null // TIFF based RAW: keep extension result.
            else -> null
        }
    }

    /** ZIP based formats are distinguished by the name of the first entry. */
    private fun sniffZip(head: ByteArray): FileType {
        val text = String(head, Charsets.ISO_8859_1)
        return when {
            "mimetypeapplication/epub+zip" in text -> FileType("application/epub+zip", FileCategory.EBOOK)
            "mimetypeapplication/vnd.oasis.opendocument.text" in text ->
                FileType("application/vnd.oasis.opendocument.text", FileCategory.OFFICE_DOCUMENT)
            "mimetypeapplication/vnd.oasis.opendocument.spreadsheet" in text ->
                FileType("application/vnd.oasis.opendocument.spreadsheet", FileCategory.OFFICE_SPREADSHEET)
            "mimetypeapplication/vnd.oasis.opendocument.presentation" in text ->
                FileType("application/vnd.oasis.opendocument.presentation", FileCategory.OFFICE_PRESENTATION)
            "AndroidManifest.xml" in text || "classes.dex" in text || "META-INF/" in text && "resources.arsc" in text ->
                FileType("application/vnd.android.package-archive", FileCategory.APK)
            else -> FileType("application/zip", FileCategory.ARCHIVE)
        }
    }

    /**
     * Combines extension and content: content signatures win, except for ZIP containers whose
     * extension names a more specific ZIP based format (docx, xlsx, apks, jar, ...).
     */
    fun detect(name: String, head: ByteArray?): FileType {
        val byName = fromName(name)
        val byContent = head?.let { sniff(it) } ?: return byName
        if (byContent.mimeType == "application/zip" && byName.category != FileCategory.OTHER) return byName
        if (byContent.category == FileCategory.FONT && byName.category != FileCategory.FONT &&
            byName.category != FileCategory.OTHER) return byName
        if (byContent.category == FileCategory.VIDEO && byName.category == FileCategory.AUDIO) return byName
        return byContent
    }

    /** True if [head] looks like text (no NUL bytes, valid UTF-8 or mostly printable). */
    fun looksLikeText(head: ByteArray): Boolean {
        if (head.isEmpty()) return true
        if (head.any { it == 0.toByte() }) return false
        val printable = head.count { val c = it.toInt() and 0xff; c >= 0x20 || c == 0x09 || c == 0x0A || c == 0x0D || c >= 0x80 }
        return printable >= head.size * 0.95
    }
}
