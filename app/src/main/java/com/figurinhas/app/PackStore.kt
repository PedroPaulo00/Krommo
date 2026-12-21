package com.figurinhas.app

import android.content.Context
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** [pending]: ainda convertendo em segundo plano (ver [Jobs]); o arquivo [file] só existe depois. */
data class Sticker(val file: String, val emojis: List<String>, val sound: String? = null, val pending: Boolean = false)

data class Pack(
    val id: String,
    val name: String,
    val animated: Boolean,
    val version: Int = 1, // image_data_version do WhatsApp
    val stickers: List<Sticker> = emptyList(),
) {
    /** As que já podem ir para o WhatsApp ou para um arquivo. */
    val ready get() = stickers.filter { !it.pending }
    val pendingCount get() = stickers.count { it.pending }
}

/**
 * Pacotes em filesDir/stickers/packs.json; arquivos de cada um em filesDir/stickers/<id>/.
 * Telas e conversões em segundo plano gravam ao mesmo tempo: toda leitura e escrita passa por [lock], e
 * mudanças usam [update], que relê o pacote antes de alterar (senão uma apagaria a mudança da outra).
 */
class PackStore(context: Context) {
    private val files = context.filesDir
    private val root = File(files, "stickers")
    private val json = AtomicFile(File(root, "packs.json"))

    fun dir(packId: String) = File(root, packId).apply { mkdirs() }

    fun all(): List<Pack> = synchronized(lock) {
        if (!json.baseFile.exists()) return emptyList()
        return JSONArray(String(json.readFully())).objects().map { p ->
            Pack(
                p.getString("id"),
                p.getString("name"),
                p.getBoolean("animated"),
                p.getInt("version"),
                p.getJSONArray("stickers").objects().map { s ->
                    val emojis = s.getJSONArray("emojis")
                    Sticker(
                        s.getString("file"),
                        // as figurinhas antigas guardaram 🙂 como padrão
                        List(emojis.length()) { emojis.getString(it) }.map { e -> if (e == "🙂") StickerProvider.EMOJI else e },
                        if (s.has("sound")) s.getString("sound") else null,
                        s.optBoolean("pending"),
                    )
                },
            )
        }
    }

    fun get(id: String) = all().find { it.id == id }

    fun create(name: String, animated: Boolean): Pack {
        val pack = Pack(UUID.randomUUID().toString(), name, animated)
        save(pack)
        return pack
    }

    /** Insere um pacote novo (ou substitui um inteiro). Para alterar um existente, use [update]. */
    fun save(pack: Pack) = synchronized(lock) {
        val packs = all().toMutableList()
        val i = packs.indexOfFirst { it.id == pack.id }
        if (i < 0) packs.add(pack) else packs[i] = pack
        write(packs)
    }

    /**
     * Altera o pacote como ele está agora no disco. [change] devolve o novo pacote, ou null para não mudar
     * nada; devolve o resultado, ou null se o pacote não existe mais ou [change] desistiu.
     */
    fun update(packId: String, change: (Pack) -> Pack?): Pack? = synchronized(lock) {
        val packs = all().toMutableList()
        val i = packs.indexOfFirst { it.id == packId }
        if (i < 0) return null
        val updated = change(packs[i]) ?: return null
        packs[i] = updated
        write(packs)
        updated
    }

    /** Apaga o pacote e os arquivos dele. */
    fun delete(packId: String) = synchronized(lock) {
        write(all().filter { it.id != packId })
        File(root, packId).deleteRecursively()
    }

    /** A imagem a mostrar: o arquivo final, ou o quadro de prévia enquanto converte. */
    fun thumb(packId: String, sticker: Sticker): File =
        if (sticker.pending) Jobs.frame(files, sticker) else File(dir(packId), sticker.file)

    private fun write(packs: List<Pack>) {
        val array = JSONArray()
        packs.forEach { p ->
            val stickers = JSONArray()
            p.stickers.forEach { s ->
                stickers.put(
                    JSONObject().put("file", s.file).put("emojis", JSONArray(s.emojis)).putOpt("sound", s.sound)
                        .apply { if (s.pending) put("pending", true) }
                )
            }
            array.put(
                JSONObject().put("id", p.id).put("name", p.name).put("animated", p.animated)
                    .put("version", p.version).put("stickers", stickers)
            )
        }

        root.mkdirs()
        val out = json.startWrite()
        try {
            out.write(array.toString().toByteArray())
            json.finishWrite(out)
        } catch (e: Exception) {
            json.failWrite(out)
            throw e
        }
    }

    private fun JSONArray.objects() = List(length()) { getJSONObject(it) }

    private companion object {
        // um só para todas as instâncias: telas, provider e fila usam cada uma a sua
        val lock = Any()
    }
}
