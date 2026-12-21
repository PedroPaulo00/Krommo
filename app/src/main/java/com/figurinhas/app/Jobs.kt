package com.figurinhas.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.system.Os
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Fila das conversões de vídeo/GIF, que rodam em segundo plano, uma por vez, enquanto o usuário segue usando
 * o app. A figurinha entra no pacote na hora, com `pending` e o arquivo `<id>.webp` ainda inexistente; ao
 * terminar, o arquivo vai para a pasta do pacote e `pending` sai.
 *
 * Cada conversão guarda o necessário em filesDir/jobs/<id>/ (o vídeo, os textos/emojis, um quadro de prévia
 * e job.json), então sobrevive ao app ser fechado: [start] retoma o que ficou pela metade.
 */
object Jobs {
    enum class Status { QUEUED, RUNNING, FAILED }

    /** [attempt]: tentativa em andamento, a partir de 1 (0 = preparando); [error]: motivo da falha. */
    data class State(val status: Status, val attempt: Int = 0, val error: String? = null)

    private lateinit var app: Context
    private val store by lazy { PackStore(app) }
    private val runner = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    // só as conversões ainda não concluídas; mudanças de estado passam por [lock]
    private val lock = Any()
    private val states = ConcurrentHashMap<String, State>()
    private val owners = ConcurrentHashMap<String, String>() // id -> pacote
    private val cancels = ConcurrentHashMap<String, Cancel>()
    private val preparing = ConcurrentHashMap.newKeySet<String>() // pasta sendo gravada por [enqueue]
    private val listeners = LinkedHashSet<() -> Unit>() // só na thread principal

    private const val INPUT = "input"
    private const val LAYERS = "layers.png"
    private const val FRAME = "frame.png"
    private const val SPEC = "job.json"
    private const val OUT = "out.webp"
    private const val OUT_SOUND = "out.m4a"

    private fun root(filesDir: File) = File(filesDir, "jobs")
    private fun dir(id: String) = File(root(app.filesDir), id)
    private fun id(sticker: Sticker) = sticker.file.removeSuffix(".webp")

    /** Quadro de prévia de uma figurinha ainda em conversão. */
    fun frame(filesDir: File, sticker: Sticker) = File(File(root(filesDir), id(sticker)), FRAME)

    /** null = pronta (ou nunca esteve na fila). */
    fun state(sticker: Sticker): State? = states[id(sticker)]

    /** Chamar ao abrir qualquer tela: na primeira vez, retoma as conversões interrompidas. */
    fun start(context: Context) = synchronized(this) {
        if (::app.isInitialized) return
        app = context.applicationContext
        runner.execute { resume() }
    }

    /** [listener] roda na thread principal a cada mudança (nova, tentativa, pronta, falhou, cancelada). */
    fun addListener(listener: () -> Unit) {
        listeners += listener
    }

    fun removeListener(listener: () -> Unit) {
        listeners -= listener
    }

    private fun notifyChanged() = main.post { listeners.toList().forEach { it() } }

    /**
     * Põe um trecho de [input] na fila e a figurinha pendente no fim do pacote. Devolve o pacote atualizado,
     * ou null se ele não existe mais ou já está cheio. [layers]: textos/emojis 512x512; [frame]: prévia.
     */
    fun enqueue(
        context: Context, packId: String, input: File, start: Double, duration: Double,
        region: CropRegion?, fx: Effects, layers: Bitmap?, frame: Bitmap?,
    ): Pack? {
        start(context)
        val id = UUID.randomUUID().toString()
        preparing += id
        val dir = dir(id).apply { mkdirs() }
        try {
            link(input, File(dir, INPUT))
            layers?.let { png(it, File(dir, LAYERS)) }
            frame?.let { png(it, File(dir, FRAME)) }
            val spec = JSONObject()
                .put("pack", packId).put("start", start).put("duration", duration).put("created", System.currentTimeMillis())
                .put("speed", fx.speed.toDouble()).put("reverse", fx.reverse).put("boomerang", fx.boomerang)
            region?.let { spec.put("region", JSONObject().put("x", it.x.toDouble()).put("y", it.y.toDouble()).put("w", it.w.toDouble()).put("h", it.h.toDouble())) }

            // sob o lock, para [resume] não tomar a conversão por órfã no meio do caminho
            val pack = synchronized(lock) {
                File(dir, SPEC).writeText(spec.toString())
                val sticker = Sticker("$id.webp", listOf(StickerProvider.EMOJI), pending = true)
                val updated = store.update(packId) { if (it.stickers.size >= MAX_STICKERS) null else it.copy(stickers = it.stickers + sticker) }
                if (updated != null) {
                    states[id] = State(Status.QUEUED)
                    owners[id] = packId
                }
                updated
            }
            if (pack == null) {
                dir.deleteRecursively()
                return null
            }
            runner.execute { run(id) }
            notifyChanged()
            return pack
        } catch (e: Exception) {
            dir.deleteRecursively()
            throw e
        } finally {
            preparing -= id
        }
    }

    /** Tira a figurinha do pacote e para a conversão dela, se estiver rodando. Devolve o pacote atualizado. */
    fun cancel(packId: String, sticker: Sticker): Pack? {
        val id = id(sticker)
        stop(id)
        var removed: Sticker? = null
        val updated = store.update(packId) { pack ->
            removed = pack.stickers.find { it.file == sticker.file }
            pack.copy(version = pack.version + 1, stickers = pack.stickers.filter { it.file != sticker.file })
        }
        // ficou pronta um instante antes: os arquivos já estão na pasta do pacote
        removed?.takeIf { !it.pending }?.let { gone ->
            val packDir = store.dir(packId)
            File(packDir, gone.file).delete()
            gone.sound?.let { File(packDir, it).delete() }
        }
        updated?.let { refreshTray(it) }
        notifyChanged()
        return updated
    }

    /** Antes de apagar o pacote inteiro. */
    fun cancelPack(packId: String) {
        owners.filterValues { it == packId }.keys.forEach { stop(it) }
        notifyChanged()
    }

    /** Põe de volta na fila uma conversão que falhou. */
    fun retry(sticker: Sticker) {
        val id = id(sticker)
        synchronized(lock) {
            if (states[id]?.status != Status.FAILED) return
            runCatching {
                val file = File(dir(id), SPEC)
                file.writeText(JSONObject(file.readText()).apply { remove("error") }.toString())
            }
            states[id] = State(Status.QUEUED)
        }
        runner.execute { run(id) }
        notifyChanged()
    }

    /** Esquece a conversão: na fila, nem começa; rodando, é interrompida e apaga a própria pasta ao sair. */
    private fun stop(id: String) {
        val running = synchronized(lock) {
            states.remove(id)
            owners.remove(id)
            cancels[id]?.also { it.cancel() }
        }
        if (running == null) dir(id).deleteRecursively()
    }

    private fun run(id: String) {
        val dir = dir(id)
        val cancel = Cancel()
        synchronized(lock) {
            if (states[id]?.status != Status.QUEUED) return // cancelada enquanto esperava
            cancels[id] = cancel
            states[id] = State(Status.RUNNING)
        }
        notifyChanged()
        try {
            val spec = JSONObject(File(dir, SPEC).readText())
            val packId = spec.getString("pack")
            val input = File(dir, INPUT)
            val start = spec.getDouble("start")
            val duration = spec.getDouble("duration")
            val fx = Effects(spec.getDouble("speed").toFloat(), spec.getBoolean("reverse"), spec.getBoolean("boomerang"))
            val region = spec.optJSONObject("region")?.let {
                CropRegion(it.getDouble("x").toFloat(), it.getDouble("y").toFloat(), it.getDouble("w").toFloat(), it.getDouble("h").toFloat())
            }
            val layers = File(dir, LAYERS).takeIf { it.exists() }
            val out = File(dir, OUT).apply { delete() }
            val outSound = File(dir, OUT_SOUND).apply { delete() }

            Converter.saveAnimation(input, start, duration, out, region, fx, layers, cancel) { attempt ->
                if (!cancel.cancelled) {
                    states[id] = State(Status.RUNNING, attempt)
                    notifyChanged()
                }
            }
            // o som é opcional: se falhar, a figurinha fica muda
            val sound = runCatching { Converter.saveSound(input, start, duration, outSound, fx, cancel) }
                .onFailure { if (!cancel.cancelled) Log.e("Figurinhas", "falha no som", it) }
                .getOrDefault(false)
            check(!cancel.cancelled) { "Cancelada" }
            finish(id, packId, out, outSound.takeIf { sound })
        } catch (e: Exception) {
            synchronized(lock) {
                if (cancel.cancelled) return@synchronized
                Log.e("Figurinhas", "falha ao converter", e)
                // o Converter já explica o motivo nos IllegalStateException
                val message = (e as? IllegalStateException)?.message ?: app.getString(R.string.save_error)
                states[id] = State(Status.FAILED, error = message)
                runCatching {
                    val file = File(dir, SPEC)
                    file.writeText(JSONObject(file.readText()).put("error", message).toString())
                }
            }
        } finally {
            synchronized(lock) {
                cancels.remove(id)
                if (cancel.cancelled) {
                    states.remove(id)
                    dir.deleteRecursively()
                }
            }
            notifyChanged()
        }
    }

    /** Leva o resultado para a pasta do pacote e tira o `pending` da figurinha. */
    private fun finish(id: String, packId: String, out: File, outSound: File?) {
        val packDir = store.dir(packId)
        val file = File(packDir, "$id.webp")
        val sound = outSound?.let { File(packDir, "$id.m4a") }
        move(out, file)
        if (outSound != null && sound != null) move(outSound, sound)
        val updated = synchronized(lock) {
            if (!states.containsKey(id)) null // cancelada no último instante
            else store.update(packId) { pack ->
                if (pack.stickers.none { it.file == file.name && it.pending }) null
                // a versão sobe para o WhatsApp reler o pacote
                else pack.copy(
                    version = pack.version + 1,
                    stickers = pack.stickers.map { if (it.file == file.name) it.copy(pending = false, sound = sound?.name) else it },
                )
            }.also {
                states.remove(id)
                owners.remove(id)
            }
        }
        if (updated == null) {
            file.delete()
            sound?.delete()
            if (packDir.list().isNullOrEmpty()) packDir.delete() // o pacote foi apagado
        } else {
            // o quadro de prévia serve de ícone se o Android não abrir o WebP animado (7/8)
            refreshTray(updated, File(dir(id), FRAME).takeIf { updated.stickers.first().file == file.name })
        }
        dir(id).deleteRecursively()
    }

    /** O ícone do pacote vem da primeira figurinha; enquanto ela converte, fica o anterior. */
    private fun refreshTray(pack: Pack, fallback: File? = null) {
        val first = pack.stickers.firstOrNull()?.takeIf { !it.pending } ?: return
        val dir = store.dir(pack.id)
        (BitmapFactory.decodeFile(File(dir, first.file).path) ?: fallback?.let { BitmapFactory.decodeFile(it.path) })
            ?.let { Converter.saveTrayIcon(it, File(dir, StickerProvider.TRAY_ICON)) }
    }

    /** Ao abrir o app: volta para a fila o que foi interrompido e limpa o que perdeu o par. */
    private fun resume() {
        val queued = mutableListOf<Pair<Long, String>>()
        synchronized(lock) {
            val packs = store.all()
            val dirs = root(app.filesDir).listFiles().orEmpty().filter { it.isDirectory }
            for (dir in dirs) {
                val id = dir.name
                if (id in preparing) continue
                val spec = runCatching { JSONObject(File(dir, SPEC).readText()) }.getOrNull()
                val packId = spec?.optString("pack")
                val alive = packs.find { it.id == packId }?.stickers?.any { it.file == "$id.webp" && it.pending } == true
                if (spec == null || packId == null || !alive) {
                    dir.deleteRecursively()
                    continue
                }
                owners[id] = packId
                if (spec.has("error")) {
                    states[id] = State(Status.FAILED, error = spec.getString("error"))
                } else {
                    states[id] = State(Status.QUEUED)
                    queued += spec.optLong("created") to id
                }
            }
            // pendente sem pasta (o app morreu antes de gravá-la): não há como terminar
            for (pack in packs) {
                if (pack.stickers.none { it.pending && !states.containsKey(id(it)) }) continue
                store.update(pack.id) { p -> p.copy(stickers = p.stickers.filter { !it.pending || states.containsKey(id(it)) }) }
                    ?.let { refreshTray(it) }
            }
        }
        // como os de agora, depois deste: [runner] é uma fila
        queued.sortedBy { it.first }.forEach { (_, id) -> runner.execute { run(id) } }
        notifyChanged()
    }

    /** O vídeo aberto é trocado a cada novo arquivo: a conversão precisa da própria cópia (de graça, se der). */
    private fun link(from: File, to: File) {
        try {
            Os.link(from.path, to.path)
        } catch (e: Exception) {
            from.copyTo(to, overwrite = true)
        }
    }

    private fun move(from: File, to: File) {
        if (!from.renameTo(to)) {
            from.copyTo(to, overwrite = true)
            from.delete()
        }
    }

    private fun png(bitmap: Bitmap, file: File) =
        file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }

    private const val MAX_STICKERS = 30
}
