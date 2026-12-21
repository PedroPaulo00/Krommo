package com.figurinhas.app

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.File
import java.io.FileNotFoundException

/**
 * Por onde o WhatsApp lê os pacotes. Caminhos e colunas são definidos por ele:
 * metadata, metadata/<pacote>, stickers/<pacote> e stickers_asset/<pacote>/<arquivo>.
 */
class StickerProvider : ContentProvider() {
    private val store by lazy { PackStore(context!!) }

    override fun onCreate() = true

    override fun query(
        uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, sort: String?,
    ): Cursor {
        val path = uri.pathSegments
        val cursor = when {
            path.size == 1 && path[0] == "metadata" -> metadata(store.all())
            path.size == 2 && path[0] == "metadata" -> metadata(listOfNotNull(store.get(path[1])))
            path.size == 2 && path[0] == "stickers" -> stickers(store.get(path[1]))
            else -> throw IllegalArgumentException("URI desconhecida: $uri")
        }
        cursor.setNotificationUri(context!!.contentResolver, uri)
        return cursor
    }

    private fun metadata(packs: List<Pack>): MatrixCursor {
        val cursor = MatrixCursor(
            arrayOf(
                "sticker_pack_identifier", "sticker_pack_name", "sticker_pack_publisher", "sticker_pack_icon",
                "android_play_store_link", "ios_app_download_link", "sticker_pack_publisher_email",
                "sticker_pack_publisher_website", "sticker_pack_privacy_policy_website",
                "sticker_pack_license_agreement_website", "image_data_version",
                "whatsapp_will_not_cache_stickers", "animated_sticker_pack",
            )
        )
        packs.forEach {
            cursor.addRow(
                arrayOf<Any>(
                    it.id, displayName(it.name), PUBLISHER, TRAY_ICON, "", "", "", "", "", "",
                    it.version.toString(), 0, if (it.animated) 1 else 0,
                )
            )
        }
        return cursor
    }

    private fun stickers(pack: Pack?): MatrixCursor {
        val cursor = MatrixCursor(arrayOf("sticker_file_name", "sticker_emoji", "sticker_sound_file_name"))
        // as que ainda convertem ficam de fora (o app só oferece o pacote ao WhatsApp sem nenhuma)
        pack?.ready?.forEach {
            cursor.addRow(arrayOf(it.file, it.emojis.ifEmpty { listOf(EMOJI) }.joinToString(","), it.sound.orEmpty()))
        }
        return cursor
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val path = uri.pathSegments
        if (mode != "r" || path.size != 3 || path[0] != "stickers_asset") throw FileNotFoundException("$uri")
        val pack = store.get(path[1]) ?: throw FileNotFoundException("$uri")
        // só entrega arquivos que constam no pacote, nunca um caminho qualquer
        val name = path[2]
        if (name != TRAY_ICON && pack.ready.none { it.file == name || it.sound == name }) throw FileNotFoundException("$uri")
        return ParcelFileDescriptor.open(File(store.dir(pack.id), name), ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun getType(uri: Uri): String {
        val path = uri.pathSegments
        val authority = authority(context!!)
        return when {
            path.size == 1 && path[0] == "metadata" -> "vnd.android.cursor.dir/vnd.$authority.metadata"
            path.size == 2 && path[0] == "metadata" -> "vnd.android.cursor.item/vnd.$authority.metadata"
            path.size == 2 && path[0] == "stickers" -> "vnd.android.cursor.dir/vnd.$authority.stickers"
            path.size == 3 && path[0] == "stickers_asset" ->
                when {
                    path[2] == TRAY_ICON -> "image/png"
                    path[2].endsWith(".m4a") -> "audio/mp4"
                    else -> "image/webp"
                }
            else -> throw IllegalArgumentException("URI desconhecida: $uri")
        }
    }

    // somente leitura
    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException()
    override fun delete(uri: Uri, selection: String?, args: Array<String>?): Int =
        throw UnsupportedOperationException()
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?): Int =
        throw UnsupportedOperationException()

    companion object {
        const val TRAY_ICON = "tray.png"

        /** Emoji padrão de toda figurinha nova. */
        const val EMOJI = "👻"

        /** Opções do seletor de emoji. */
        val EMOJI_CHOICES = listOf("👻", "😂", "😍", "😎", "🔥", "❤️", "😭", "🥳")

        private const val CREDIT = " | Criado com Krommo"
        private const val PUBLISHER = "dev by: @pedropaulo.mp3"

        /** Nome mostrado no WhatsApp: o pacote seguido do crédito (o limite dele é 128 caracteres). */
        fun displayName(name: String) = name.take(128 - CREDIT.length) + CREDIT

        /** Igual ao android:authorities do manifesto. */
        fun authority(context: Context) = "${context.packageName}.stickerprovider"
    }
}
