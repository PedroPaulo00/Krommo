package com.figurinhas.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FilterOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Pacotes em arquivo. Um pacote é um .wastickers (zip) com title.txt, author.txt, tray.png, as figurinhas
 * (01.webp, 02.webp…), os sons (.m4a) e o krommo.json com emojis e sons. Um backup é um zip com um
 * .wastickers por pacote.
 *
 * Ao importar nada do arquivo é confiado: os nomes são ignorados (só o último trecho conta), cada item tem
 * limite de tamanho e cada figurinha é conferida (WebP 512x512, dentro dos limites do WhatsApp).
 */
object PackArchive {
    const val EXTENSION = ".wastickers"
    private const val MANIFEST = "krommo.json"
    private const val MAX_ITEM = 8L * 1024 * 1024
    private const val MAX_NESTED = 512L * 1024 * 1024
    private const val MAX_ENTRIES = 500
    private const val MAX_STICKERS = 30
    private const val STICKER_MAX_BYTES = 100 * 1024
    private const val ANIMATION_MAX_BYTES = 500 * 1024
    private const val SOUND_MAX_BYTES = 256 * 1024

    /** [dropped]: figurinhas ignoradas por não seguirem as regras; [failed]: pacotes do backup que não abriram. */
    class Imported(val packs: List<Pack>, val dropped: Int, val failed: Int)

    /** Nome seguro para arquivo. */
    fun safeName(name: String) =
        name.replace(Regex("[^\\p{L}\\p{N} _.-]"), "_").trim().take(40).ifBlank { "pacote" }

    // --- exportar ---

    fun export(store: PackStore, pack: Pack, sink: OutputStream) {
        ZipOutputStream(sink).use { writePack(store, pack, it) }
    }

    fun exportAll(store: PackStore, packs: List<Pack>, sink: OutputStream) {
        ZipOutputStream(sink).use { outer ->
            packs.forEachIndexed { i, pack ->
                outer.putNextEntry(ZipEntry("%02d-%s%s".format(i + 1, safeName(pack.name), EXTENSION)))
                // o zip de dentro não pode fechar o de fora
                val inner = ZipOutputStream(object : FilterOutputStream(outer) {
                    override fun write(b: ByteArray, off: Int, len: Int) = outer.write(b, off, len)
                    override fun close() = flush()
                })
                writePack(store, pack, inner)
                inner.finish()
                outer.closeEntry()
            }
        }
    }

    private fun writePack(store: PackStore, pack: Pack, zip: ZipOutputStream) {
        val dir = store.dir(pack.id)
        fun text(name: String, value: String) {
            zip.putNextEntry(ZipEntry(name))
            zip.write(value.toByteArray())
            zip.closeEntry()
        }
        fun file(name: String, source: File) {
            zip.putNextEntry(ZipEntry(name))
            source.inputStream().use { it.copyTo(zip) }
            zip.closeEntry()
        }

        text("title.txt", pack.name)
        text("author.txt", "Krommo")
        File(dir, StickerProvider.TRAY_ICON).takeIf { it.exists() }?.let { file("tray.png", it) }
        val items = JSONArray()
        // as que ainda convertem não têm arquivo
        pack.ready.forEachIndexed { i, sticker ->
            val webp = "%02d.webp".format(i + 1)
            file(webp, File(dir, sticker.file))
            val item = JSONObject().put("file", webp).put("emojis", JSONArray(sticker.emojis))
            sticker.sound?.let {
                val m4a = "%02d.m4a".format(i + 1)
                file(m4a, File(dir, it))
                item.put("sound", m4a)
            }
            items.put(item)
        }
        text(MANIFEST, JSONObject().put("name", pack.name).put("animated", pack.animated).put("stickers", items).toString())
    }

    // --- importar ---

    /** Lê um .wastickers, um zip de figurinhas ou um backup. [cache] guarda os arquivos temporários. */
    fun import(store: PackStore, input: InputStream, fallbackName: String, cache: File): Imported {
        val work = File(cache, "import-" + UUID.randomUUID()).apply { mkdirs() }
        try {
            return read(store, input, fallbackName, work, allowNested = true)
        } finally {
            work.deleteRecursively()
        }
    }

    private fun read(store: PackStore, input: InputStream, fallbackName: String, work: File, allowNested: Boolean): Imported {
        val files = HashMap<String, File>() // nome em minúsculas -> arquivo
        val nested = ArrayList<Pair<String, File>>()
        var count = 0
        ZipInputStream(input).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.isDirectory) continue
                check(++count <= MAX_ENTRIES) { "O arquivo tem itens demais" }
                val base = baseName(entry.name)
                val isNested = allowNested && base.lowercase().endsWith(EXTENSION)
                val target = File(work, "f${files.size + nested.size}")
                if (!copyLimited(zip, target, if (isNested) MAX_NESTED else MAX_ITEM)) {
                    target.delete()
                    continue
                }
                if (isNested) nested.add(base to target) else files[base.lowercase()] = target
            }
        }

        if (nested.isEmpty()) {
            val (pack, dropped) = build(store, files, fallbackName)
            return Imported(listOf(pack), dropped, 0)
        }
        val packs = ArrayList<Pack>()
        var dropped = 0
        var failed = 0
        nested.forEachIndexed { i, (name, file) ->
            val sub = File(work, "n$i").apply { mkdirs() }
            runCatching {
                file.inputStream().use { read(store, it, name.removeSuffix(EXTENSION), sub, allowNested = false) }
            }.onSuccess {
                packs += it.packs
                dropped += it.dropped
            }.onFailure { failed++ }
            file.delete()
        }
        check(packs.isNotEmpty()) { "Nenhum pacote válido no backup" }
        return Imported(packs, dropped, failed)
    }

    private class Item(val file: File, val emojis: List<String>, val sound: File?, val animated: Boolean)

    /** Valida os arquivos e cria o pacote. Devolve o pacote e quantas figurinhas foram ignoradas. */
    private fun build(store: PackStore, files: Map<String, File>, fallbackName: String): Pair<Pack, Int> {
        val manifest = files[MANIFEST]?.let { runCatching { JSONObject(it.readText()) }.getOrNull() }
        val title = manifest?.optString("name")?.takeIf { it.isNotBlank() }
            ?: files["title.txt"]?.let { runCatching { it.readText().lineSequence().first().trim() }.getOrNull() }?.takeIf { it.isNotBlank() }
            ?: fallbackName
        val name = title.take(100)

        // (arquivo, emojis, som) na ordem do pacote; sem manifesto, todos os .webp por nome
        val listed = manifest?.let { m ->
            runCatching {
                val array = m.getJSONArray("stickers")
                List(array.length()) {
                    val o = array.getJSONObject(it)
                    val emojis = o.optJSONArray("emojis")?.let { e -> List(e.length()) { i -> e.optString(i) } }.orEmpty()
                    Triple(baseName(o.getString("file")).lowercase(), emojis, o.optString("sound").takeIf { s -> s.isNotBlank() }?.let(::baseName)?.lowercase())
                }
            }.getOrNull()
        } ?: files.keys.filter { it.endsWith(".webp") }.sorted().map { Triple(it, emptyList<String>(), null as String?) }

        var dropped = 0
        val items = ArrayList<Item>()
        for ((fileName, emojis, soundName) in listed) {
            val file = files[fileName]
            val animated = file?.let { isWebp(it) && Converter.isAnimated(it) }
            if (file == null || animated == null || !validSticker(file, animated)) {
                dropped++
                continue
            }
            val sound = soundName?.let { files[it] }?.takeIf { it.length() in 1..SOUND_MAX_BYTES }
            val clean = emojis.filter { it.isNotBlank() }.take(3).ifEmpty { listOf(StickerProvider.EMOJI) }
            items += Item(file, clean, sound, animated)
        }
        // o WhatsApp não mistura estáticas e animadas num pacote: vale o tipo da primeira
        val animatedPack = items.firstOrNull()?.animated ?: error("Nenhuma figurinha válida no arquivo")
        val sameType = items.filter { it.animated == animatedPack }
        dropped += items.size - sameType.size
        val chosen = sameType.take(MAX_STICKERS)
        dropped += sameType.size - chosen.size

        val id = UUID.randomUUID().toString()
        val dir = store.dir(id)
        try {
            val stickers = chosen.map { item ->
                val webp = "${UUID.randomUUID()}.webp"
                item.file.copyTo(File(dir, webp))
                var sound: String? = null
                // som só em pacote animado
                if (animatedPack) item.sound?.let {
                    val m4a = "${UUID.randomUUID()}.m4a"
                    it.copyTo(File(dir, m4a))
                    sound = m4a
                }
                Sticker(webp, item.emojis, sound)
            }
            // o Android 7/8 pode não abrir WebP animado: aí vale o ícone que veio no arquivo
            val tray = BitmapFactory.decodeFile(File(dir, stickers.first().file).path)
                ?: files["tray.png"]?.let(::smallImage)
            checkNotNull(tray) { "Figurinha ilegível" }
            Converter.saveTrayIcon(tray, File(dir, StickerProvider.TRAY_ICON))
            val pack = Pack(id, name, animatedPack, 1, stickers)
            store.save(pack)
            return pack to dropped
        } catch (e: Exception) {
            dir.deleteRecursively()
            throw e
        }
    }

    private fun baseName(path: String) = path.substringAfterLast('/').substringAfterLast('\\')

    private fun isWebp(file: File): Boolean {
        val head = ByteArray(12)
        file.inputStream().use { if (it.read(head) < head.size) return false }
        return String(head, 0, 4) == "RIFF" && String(head, 8, 4) == "WEBP"
    }

    /** WebP 512x512 dentro do limite de tamanho do WhatsApp. */
    private fun validSticker(file: File, animated: Boolean): Boolean {
        if (file.length() > if (animated) ANIMATION_MAX_BYTES else STICKER_MAX_BYTES) return false
        val size = Converter.STICKER_SIZE
        // animada pelo cabeçalho: o Android 7/8 pode não abri-la
        if (animated) return Converter.canvasSize(file) == size to size
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        return bounds.outWidth == size && bounds.outHeight == size
    }

    /** Imagem pequena (o ícone de 96 px); null se não abrir ou for grande demais. */
    private fun smallImage(file: File): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth !in 1..1024 || bounds.outHeight !in 1..1024) return null
        return BitmapFactory.decodeFile(file.path)
    }

    /** Copia até [limit] bytes; false se o item passar disso. */
    private fun copyLimited(input: InputStream, target: File, limit: Long): Boolean {
        var total = 0L
        val buffer = ByteArray(32 * 1024)
        target.outputStream().use { out ->
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                total += n
                if (total > limit) return false
                out.write(buffer, 0, n)
            }
        }
        return true
    }
}
