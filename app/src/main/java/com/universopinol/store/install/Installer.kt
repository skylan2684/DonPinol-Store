package com.universopinol.store.install

import android.app.DownloadManager
import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import java.io.File

/** Resultado de una instalación, para que la pantalla se entere. */
data class InstallResult(val packageName: String, val ok: Boolean, val message: String = "")

object InstallEvents {
    private val _events = MutableSharedFlow<InstallResult>(extraBufferCapacity = 8)
    val events: SharedFlow<InstallResult> = _events
    fun emit(r: InstallResult) { _events.tryEmit(r) }
}

/**
 * La tienda NO instala apps por su cuenta: descarga y verifica la APK (SHA-256) y la deja en «Descargas».
 * La instalación la hace el usuario con el instalador de Android, igual que con cualquier archivo descargado.
 */
object Handoff {
    /**
     * Guarda la APK ya verificada en la carpeta Descargas.
     * Android 10 o más nuevo: no necesita permisos de almacenamiento.
     * Android anterior a 10 (p. ej. radios de carro): usa el método clásico y necesita el permiso de almacenamiento.
     */
    fun saveToDownloads(context: Context, apk: File, displayName: String) {
        if (Build.VERSION.SDK_INT < 29) { saveLegacy(context, apk, displayName); return }
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, displayName)
            put(MediaStore.Downloads.MIME_TYPE, "application/vnd.android.package-archive")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: error("No se pudo guardar en Descargas.")
        try {
            val out = resolver.openOutputStream(uri) ?: error("No se pudo guardar en Descargas.")
            out.use { o -> apk.inputStream().use { it.copyTo(o) } }
            val done = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
            resolver.update(uri, done, null, null)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
    }

    @Suppress("DEPRECATION")
    private fun saveLegacy(context: Context, apk: File, displayName: String) {
        val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        if (!dir.exists() && !dir.mkdirs()) error("No se pudo guardar en Descargas.")
        val dest = File(dir, displayName)
        try {
            apk.inputStream().use { i -> dest.outputStream().use { o -> i.copyTo(o) } }
        } catch (e: Exception) {
            dest.delete()
            error("No se pudo guardar en Descargas. Da permiso de almacenamiento a la tienda en los ajustes de Android.")
        }
        // Lo anota en la app «Descargas» para que aparezca en la lista (si el sistema no lo permite, el archivo igual queda guardado).
        runCatching {
            val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            dm.addCompletedDownload(displayName, displayName, true, "application/vnd.android.package-archive", dest.absolutePath, dest.length(), false)
        }
    }
}
