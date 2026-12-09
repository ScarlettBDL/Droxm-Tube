package com.droxm.tube.download

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import java.io.File
import java.io.OutputStream

/**
 * Dónde queda lo descargado. Adaptado de Droxm-Music (BitChord, GPL-3.0).
 *
 *  - **Android 10+**: MediaStore, en `Movies/Droxm` o `Music/Droxm`. `IS_PENDING` mantiene la
 *    fila invisible hasta que el archivo está completo, así que una descarga cancelada nunca
 *    deja un archivo a medias que alguien pueda abrir.
 *  - **Android 8–9**: carpeta propia de la app (`Android/data/…`), que no pide permisos. El
 *    archivo se escribe como `.part` y se renombra al terminar.
 */
object DownloadStore {
    const val FOLDER = "Droxm"

    enum class Kind(val mime: String, val directory: String) {
        VIDEO("video/mp4", Environment.DIRECTORY_MOVIES),
        AUDIO("audio/mp4", Environment.DIRECTORY_MUSIC),
    }

    class Pending internal constructor(
        private val context: Context,
        val uri: Uri,
        val name: String,
        private val kind: Kind,
        private val part: File?,
        private val target: File?,
    ) {
        fun openStream(): OutputStream =
            part?.outputStream()
                ?: context.contentResolver.openOutputStream(uri)
                ?: error("No se pudo abrir $name para escribir")

        /** Para MediaMuxer, que necesita poder volver atrás en el archivo. */
        fun openDescriptor(): ParcelFileDescriptor =
            if (part != null) {
                ParcelFileDescriptor.open(
                    part,
                    ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_CREATE or
                        ParcelFileDescriptor.MODE_TRUNCATE,
                )
            } else {
                context.contentResolver.openFileDescriptor(uri, "rw") ?: error("No se pudo abrir $name para escribir")
            }

        /** @return el uri con el que se llega al archivo terminado. */
        fun commit(): Uri {
            if (part != null && target != null) {
                if (!part.renameTo(target)) error("No se pudo terminar de escribir $name")
                return Uri.fromFile(target)
            }
            context.contentResolver.update(
                uri,
                ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) },
                null,
                null,
            )
            return uri
        }

        fun abort() {
            part?.delete()
            if (part == null) runCatching { context.contentResolver.delete(uri, null, null) }
        }
    }

    fun begin(context: Context, name: String, kind: Kind, title: String? = null): Pending {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, kind.mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "${kind.directory}/$FOLDER")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
                if (title != null) put(MediaStore.MediaColumns.TITLE, title)
            }
            val collection = if (kind == Kind.VIDEO) {
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            } else {
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            }
            val uri = context.contentResolver.insert(collection, values)
                ?: error("No se pudo crear $name en ${kind.directory}")
            return Pending(context, uri, name, kind, part = null, target = null)
        }
        val base = context.getExternalFilesDir(kind.directory) ?: context.filesDir
        val folder = File(base, FOLDER)
        if (!folder.exists() && !folder.mkdirs()) error("No se pudo crear ${folder.path}")
        val target = File(folder, name)
        val part = File(folder, "$name.part")
        part.delete()
        return Pending(context, Uri.fromFile(target), name, kind, part = part, target = target)
    }

    /** Si [uri] todavía nombra un archivo que está ahí: el usuario puede borrarlo desde cualquier explorador. */
    fun exists(context: Context, uri: Uri): Boolean = runCatching {
        if (uri.scheme == "file") return uri.path?.let { File(it).exists() } == true
        context.contentResolver.openFileDescriptor(uri, "r")?.use { true } == true
    }.getOrDefault(false)

    fun delete(context: Context, uri: Uri): Boolean = runCatching {
        if (uri.scheme == "file") {
            uri.path?.let { File(it).delete() } == true
        } else {
            context.contentResolver.delete(uri, null, null) > 0
        }
    }.getOrDefault(false)
}
