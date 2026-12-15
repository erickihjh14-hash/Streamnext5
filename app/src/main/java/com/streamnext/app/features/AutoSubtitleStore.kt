package com.streamnext.app.features

import java.io.File

/**
 * Caché en disco de los subtítulos bajados automáticamente (función 6).
 *
 * Escribe el .srt en el directorio de caché de la app y guarda su ruta en
 * memoria para que el reproductor lo adjunte como pista más, sin pasar
 * estado nuevo por el ViewModel ni por Compose. Sin red ni hilos: solo
 * ficheros y un mapa sincronizado, con poda para no crecer sin límite.
 */
object AutoSubtitleStore {

    private const val SUBTITLES_DIR = "auto_subtitles"
    private const val MAX_ENTRIES = 24

    private val lock = Any()
    private val entries = LinkedHashMap<String, Entry>()

    data class Entry(
        /** Ruta absoluta del .srt ya escrito (lista para `file://`). */
        val path: String,
        val language: String,
        val writtenAtMs: Long = System.currentTimeMillis()
    )

    /**
     * Clave estable por detalle+episodio (la misma usa el ViewModel al
     * escribir y el reproductor al leer).
     */
    fun keyFor(detailUrl: String, title: String, episodeIndex: Int): String {
        val base = detailUrl.ifBlank { title }.substringBefore('?')
        val suffix = if (episodeIndex >= 0) "|idx$episodeIndex" else ""
        return (base + suffix).lowercase()
    }

    /**
     * Pistas listas para ExoPlayer a partir de lo ya descargado. Vacío si no
     * hay nada cacheado o el fichero se podó.
     */
    fun tracksFor(
        detailUrl: String,
        title: String,
        episodeIndex: Int
    ): List<com.streamnext.app.data.model.ExtractedSubtitle> {
        val key = keyFor(detailUrl, title, episodeIndex)
        val entry = synchronized(lock) { entries[key] } ?: return emptyList()
        val file = File(entry.path)
        if (!file.exists()) return emptyList()
        return listOf(
            com.streamnext.app.data.model.ExtractedSubtitle(
                url = "file://" + entry.path,
                language = entry.language.ifBlank { "es" },
                label = "Automático (${entry.language.ifBlank { "es" }})",
                mimeType = "application/x-subrip"
            )
        )
    }

    /** Ruta candidata para una clave (no garantiza que exista el fichero). */
    fun pathFor(key: String): String? = synchronized(lock) { entries[key]?.path }

    fun has(key: String): Boolean = synchronized(lock) { entries.containsKey(key) }

    fun put(key: String, path: String, language: String) {
        synchronized(lock) {
            entries[key] = Entry(path = path, language)
            if (entries.size > MAX_ENTRIES) {
                val oldest = entries.keys.firstOrNull()
                if (oldest != null && oldest != key) {
                    entries.remove(oldest)?.let { stale ->
                        runCatching { File(stale.path).delete() }
                    }
                }
            }
        }
    }

    /**
     * Escribe el texto SRT en `cacheDir/auto_subtitles/<key-hash>.srt`.
     * Devuelve la ruta absoluta, o null si no se pudo escribir.
     */
    fun write(
        key: String,
        srtText: String,
        cacheDir: File
    ): String? {
        if (srtText.isBlank()) return null
        val dir = File(cacheDir, SUBTITLES_DIR)
        if (!dir.exists() && !dir.mkdirs()) return null
        val safeName = Integer.toHexString(key.hashCode()) + "_" + System.currentTimeMillis() + ".srt"
        val file = File(dir, safeName)
        return runCatching {
            file.writeText(srtText)
            file.absolutePath
        }.getOrNull()
    }

    /** Tope duro de la caché de subtítulos: 50 MB (plan de pulido final). */
    private const val MAX_CACHE_BYTES = 50L * 1024L * 1024L

    /**
     * Limpia ficheros antiguos (más de 7 días) para no llenar la caché y,
     * si aun así se supera el tope de 50 MB, borra los más viejos primero
     * hasta volver bajo el límite. Solo .srt/.vtt de esta carpeta.
     */
    fun pruneOld(cacheDir: File) {
        val dir = File(cacheDir, SUBTITLES_DIR)
        val files = runCatching { dir.listFiles() }.getOrNull() ?: return
        val cutoff = System.currentTimeMillis() - 7L * 24 * 60 * 60 * 1000
        for (file in files) {
            // Solo subtítulos: la carpeta es dedicada, pero ante cualquier
            // otro fichero ajeno no se toca nada que no sea .srt/.vtt.
            val isSubtitle = file.extension.equals("srt", true) || file.extension.equals("vtt", true)
            if (isSubtitle && file.lastModified() < cutoff) runCatching { file.delete() }
        }
        val remaining = runCatching { dir.listFiles() }.getOrNull().orEmpty()
            .filter { it.isFile && (it.extension.equals("srt", true) || it.extension.equals("vtt", true)) }
            .sortedBy { it.lastModified() }
        var total = remaining.sumOf { it.length() }
        for (file in remaining) {
            if (total <= MAX_CACHE_BYTES) break
            val len = file.length()
            if (runCatching { file.delete() }.getOrDefault(false)) total -= len
        }
    }
}