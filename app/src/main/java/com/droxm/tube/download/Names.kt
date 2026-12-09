package com.droxm.tube.download

/** Nombres de archivo que aceptan FAT32, MediaStore y cualquier explorador. */
object Names {
    private val ILLEGAL = Regex("""[\\/:*?"<>|\x00-\x1F]""")
    private val SPACES = Regex("""\s+""")
    private const val MAX_STEM = 120

    fun clean(raw: String): String = raw.replace(ILLEGAL, " ").replace(SPACES, " ").trim().trim('.')

    /** "Título (720p).mp4"; sin [suffix], "Título.m4a". */
    fun fileName(title: String, suffix: String, extension: String, fallback: String): String {
        val stem = clean(title).ifEmpty { fallback }.take(MAX_STEM).trimEnd()
        val tail = if (suffix.isEmpty()) "" else " ($suffix)"
        return "$stem$tail.$extension"
    }
}
