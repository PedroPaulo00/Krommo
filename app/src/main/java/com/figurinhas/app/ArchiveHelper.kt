package com.figurinhas.app

import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import java.io.OutputStream
import java.util.concurrent.Executors

/**
 * Exportar, importar e fazer backup de pacotes pelo seletor de arquivos do Android (sem permissão extra).
 * Crie na própria activity (os seletores precisam ser registrados antes de ela abrir).
 */
class ArchiveHelper(
    private val activity: ComponentActivity,
    private val storeOf: () -> PackStore,
    private val message: (String) -> Unit,
    private val onImported: () -> Unit,
) {
    private val worker = Executors.newSingleThreadExecutor()
    private var pending: ((OutputStream) -> Unit)? = null

    private val saver = activity.registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri ->
        val job = pending
        pending = null
        if (uri != null && job != null) write(uri, job)
    }

    private val opener = activity.registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) import(uri)
    }

    // um pacote sem figurinha pronta geraria um arquivo que nem o próprio app importa
    fun export(pack: Pack) {
        val fresh = storeOf().get(pack.id) ?: return
        if (fresh.ready.isEmpty()) return message(activity.getString(R.string.export_empty))
        pending = { PackArchive.export(storeOf(), fresh, it) }
        saver.launch(PackArchive.safeName(fresh.name) + PackArchive.EXTENSION)
    }

    fun exportAll(packs: List<Pack>) {
        val withStickers = packs.filter { it.ready.isNotEmpty() }
        if (withStickers.isEmpty()) return message(activity.getString(R.string.export_empty))
        pending = { PackArchive.exportAll(storeOf(), withStickers, it) }
        saver.launch("Krommo-backup.zip")
    }

    fun pickImport() = opener.launch(arrayOf("*/*"))

    fun close() = worker.shutdown()

    private fun write(uri: Uri, job: (OutputStream) -> Unit) = worker.execute {
        val ok = runCatching {
            checkNotNull(activity.contentResolver.openOutputStream(uri, "wt")).use(job)
        }.onFailure { Log.e("Figurinhas", "falha ao exportar", it) }.isSuccess
        activity.runOnUiThread { message(activity.getString(if (ok) R.string.export_done else R.string.export_error)) }
    }

    /** Importa um .wastickers, zip de figurinhas ou backup. */
    fun import(uri: Uri) {
        message(activity.getString(R.string.importing))
        worker.execute {
            val result = runCatching {
                checkNotNull(activity.contentResolver.openInputStream(uri)).use {
                    PackArchive.import(storeOf(), it, displayName(uri), activity.cacheDir)
                }
            }.onFailure { Log.e("Figurinhas", "falha ao importar", it) }
            activity.runOnUiThread {
                result.onSuccess {
                    var text = if (it.packs.size == 1) {
                        activity.getString(R.string.import_done, it.packs[0].name, it.packs[0].stickers.size)
                    } else {
                        activity.getString(R.string.import_many, it.packs.size)
                    }
                    if (it.dropped > 0) text += activity.getString(R.string.import_dropped, it.dropped)
                    if (it.failed > 0) text += activity.getString(R.string.import_failed, it.failed)
                    onImported()
                    message(text)
                }.onFailure {
                    // PackArchive explica o motivo nos IllegalStateException
                    message((it as? IllegalStateException)?.message ?: activity.getString(R.string.import_error))
                }
            }
        }
    }

    private fun displayName(uri: Uri): String {
        val name = runCatching {
            activity.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
        }.getOrNull()
        return name?.substringBeforeLast('.')?.takeIf { it.isNotBlank() } ?: activity.getString(R.string.imported_pack)
    }
}
