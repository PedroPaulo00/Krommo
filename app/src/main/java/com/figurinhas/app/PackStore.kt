package com.figurinhas.app

import android.content.Context
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class Sticker(val file: String, val emojis: List<String>, val sound: String? = null)

data class Pack(
    val id: String,
    val name: String,
    val animated: Boolean,
    val version: Int = 1, // image_data_version do WhatsApp
    val stickers: List<Sticker> = emptyList(),
)

/** Pacotes em filesDir/stickers/packs.json; arquivos de cada um em filesDir/stickers/<id>/ */
class PackStore(context: Context) {
    private val root = File(context.filesDir, "stickers")
    private val json = AtomicFile(File(root, "packs.json"))

    fun dir(packId: String) = File(root, packId).apply { mkdirs() }

    fun all(): List<Pack> {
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

    /** Insere ou substitui o pacote. */
    fun save(pack: Pack) {
        val packs = all().toMutableList()
        val i = packs.indexOfFirst { it.id == pack.id }
        if (i < 0) packs.add(pack) else packs[i] = pack
        write(packs)
    }

    /** Apaga o pacote e os arquivos dele. */
    fun delete(packId: String) {
        write(all().filter { it.id != packId })
        File(root, packId).deleteRecursively()
    }

    private fun write(packs: List<Pack>) {
        val array = JSONArray()
        packs.forEach { p ->
            val stickers = JSONArray()
            p.stickers.forEach { s ->
                stickers.put(
                    JSONObject().put("file", s.file).put("emojis", JSONArray(s.emojis)).putOpt("sound", s.sound)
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
}
