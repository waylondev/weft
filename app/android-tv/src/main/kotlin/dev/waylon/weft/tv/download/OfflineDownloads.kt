package dev.waylon.weft.tv.download

import android.content.Context
import dev.waylon.weft.core.model.Container
import dev.waylon.weft.core.model.MediaId
import dev.waylon.weft.core.provider.ProviderHub
import dev.waylon.weft.core.store.WeftStore
import dev.waylon.weft.tv.diag.Diag
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * 一条离线缓存。
 *
 * [mediaId] 存的是**实际播放的身份**：分集视频存分集 id（`bili:BVxxx?p=2` 这类），
 * 这样播放页拿到 target 就能直接比对，不需要再理解"剧集/正片"的区别。
 */
data class DownloadEntry(
    val key: String,
    val providerId: String,
    val mediaId: String,
    val title: String,
    val coverUrl: String? = null,
    val durationMs: Long = 0,
    val state: String = PENDING,
    val totalBytes: Long = 0,
    val doneBytes: Long = 0,
    val files: List<String> = emptyList(),
    val error: String? = null,
    val createdAt: Long = 0,
    /**
     * 失败原因是"这个源的流形态不支持离线"（HLS/DASH 分片清单），而不是网络抖动。
     * 这类条目重试也不会成功，UI 直接说明原因、不提供"重试缓存"，避免用户反复点。
     */
    val unsupported: Boolean = false,
) {
    val progress: Float
        get() = if (totalBytes <= 0) 0f else (doneBytes.toFloat() / totalBytes).coerceIn(0f, 1f)

    val isDone: Boolean get() = state == DONE && files.isNotEmpty()

    companion object {
        const val PENDING = "pending"
        const val DOWNLOADING = "downloading"
        const val DONE = "done"
        const val FAILED = "failed"
    }
}

/**
 * 离线缓存仓库 + 下载队列。
 *
 * 为什么不用数据库：这个清单和「观看记录」「收藏」不是一类东西（那两样要跨启动随时查、还要排序），
 * 缓存清单只有几十条，一个 JSON 文件就够，省掉一次 schema 迁移的风险——迁移写错是会让老用户升级即崩的。
 *
 * 为什么串行：电视盒子和小米的存储写入是瓶颈，两条并发下载只会互相把进度拖成龟速，
 * 而且用户看到的"同时卡住"比"一个一个来"更像是坏了。
 */
object OfflineDownloads {

    private const val INDEX = "index.json"
    private const val TAG = "WeftDownload"

    /** 下载前额外预留的空间，避免恰好写满导致系统或其它应用异常。 */
    private const val RESERVE_BYTES = 50L * 1024 * 1024

    /**
     * 空间预检纯逻辑：拿不到总大小（[requiredBytes]<=0，如 HEAD 不支持）时不拦截，避免误杀；
     * 已知大小时要求可用空间不少于「总大小 + 预留」。
     */
    internal fun hasEnoughSpace(
        usableBytes: Long,
        requiredBytes: Long,
        reserveBytes: Long = RESERVE_BYTES,
    ): Boolean = requiredBytes <= 0L || usableBytes >= requiredBytes + reserveBytes

    private fun formatMb(bytes: Long): String = "%.1f MB".format(bytes / 1024.0 / 1024.0)

    private var root: File? = null
    private var hub: ProviderHub? = null
    private var store: WeftStore? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val itemLock = Any()
    private val _items = MutableStateFlow<List<DownloadEntry>>(emptyList())
    val items: StateFlow<List<DownloadEntry>> = _items

    private val queue = ArrayDeque<String>()
    private var running = false
    private val cancelled = HashSet<String>()

    fun init(context: Context, hub: ProviderHub, store: WeftStore) {
        if (root != null) return
        this.hub = hub
        this.store = store
        val dir = File(context.filesDir, "offline")
        dir.mkdirs()
        root = dir
        _items.value = readIndex(dir)
        Diag.log(TAG, "离线缓存就绪 ${_items.value.size} 条，目录 ${dir.absolutePath}")
        // 上次进程被杀时没下完的，重启后接着下（用户点过缓存就是想要它）
        _items.value.filter { it.state == DownloadEntry.PENDING || it.state == DownloadEntry.DOWNLOADING }
            .forEach { enqueueExisting(it.key) }
    }

    fun entry(mediaId: MediaId): DownloadEntry? =
        _items.value.firstOrNull { it.mediaId == mediaId.toString() }

    /** 已缓存完的本地文件（按片段顺序）；没有就返回 null，播放页据此决定走网络还是走本地。 */
    fun localFiles(mediaId: MediaId): List<String>? =
        entry(mediaId)?.takeIf { it.state == DownloadEntry.DONE && it.files.isNotEmpty() }
            ?.files
            ?.filter { File(it).exists() }
            ?.takeIf { it.isNotEmpty() }

    fun enqueue(mediaId: MediaId, title: String, coverUrl: String?, durationMs: Long) {
        val key = keyOf(mediaId)
        // 上一轮被取消/删除时可能残留取消标记（isCancelled 只在下载循环里消费），
        // 重新缓存必须清掉，否则新任务会在第一个分片前被立刻中止。
        synchronized(cancelled) { cancelled.remove(key) }
        val existing = _items.value.firstOrNull { it.key == key }
        if (existing != null) {
            // 已完成 / 排队中 / 下载中：幂等忽略，不能重复入队、不能打断正在写的任务。
            // 只有失败（含用户取消）允许"再点一次重试"——旧实现这里直接 return，
            // 详情页的「重试缓存」点了完全没反应。
            if (existing.state != DownloadEntry.FAILED) return
            val reset = existing.copy(
                state = DownloadEntry.PENDING,
                error = null,
                unsupported = false,
                totalBytes = 0,
                doneBytes = 0,
                files = emptyList(),
            )
            synchronized(itemLock) {
                _items.value = _items.value.map { if (it.key == key) reset else it }
                persist()
            }
            Diag.log(TAG, "重新加入缓存队列 $key $title")
            enqueueExisting(key)
            return
        }
        val entry = DownloadEntry(
            key = key,
            providerId = mediaId.providerId,
            mediaId = mediaId.toString(),
            title = title,
            coverUrl = coverUrl,
            durationMs = durationMs,
            state = DownloadEntry.PENDING,
            createdAt = System.currentTimeMillis(),
        )
        synchronized(itemLock) {
            _items.value = _items.value + entry
            persist()
        }
        Diag.log(TAG, "加入缓存队列 $key $title")
        enqueueExisting(key)
    }

    /** 「我的」页失败卡片点击重试：条目已带齐身份信息，直接按 key 重新排队。 */
    fun retry(key: String) {
        val entry = _items.value.firstOrNull { it.key == key } ?: return
        if (entry.state != DownloadEntry.FAILED || entry.unsupported) return
        enqueue(MediaId.parse(entry.mediaId), entry.title, entry.coverUrl, entry.durationMs)
    }

    fun cancel(key: String) {
        synchronized(cancelled) { cancelled += key }
        update(key) { it.copy(state = DownloadEntry.FAILED, error = "已取消") }
    }

    fun remove(key: String) {
        synchronized(cancelled) { cancelled += key }
        val entry = _items.value.firstOrNull { it.key == key } ?: return
        runCatching { dirOf(entry).deleteRecursively() }
        synchronized(itemLock) {
            _items.value = _items.value.filterNot { it.key == key }
            persist()
        }
        Diag.log(TAG, "删除缓存 $key")
    }

    /**
     * 离线目录实际占用字节（含分片、未完成的 part 与临时文件）。
     * 只 stat 元数据、不读内容；目录可能有几个 GB，调用方必须放在 IO 线程。
     */
    fun usedBytes(): Long = runCatching {
        val dir = root ?: return@runCatching 0L
        if (!dir.exists()) return@runCatching 0L
        dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }.getOrDefault(0L)

    /**
     * 清空全部离线缓存：取消排队/下载中的任务、删掉整个离线目录内容并重置清单。
     * 缓存可再生，这里不做确认；防误触的两步确认放在「我的」页按钮上。
     * 正在写的分片靠取消标记在下一个分片前停止，已打开的文件句柄由系统在关闭后回收。
     */
    fun clearAll() {
        val keys = _items.value.map { it.key }
        synchronized(cancelled) { keys.forEach { cancelled += it } }
        synchronized(queue) { queue.clear() }
        root?.let { dir -> runCatching { dir.listFiles()?.forEach { it.deleteRecursively() } } }
        synchronized(itemLock) {
            _items.value = emptyList()
            persist()
        }
        Diag.log(TAG, "清空全部缓存 ${keys.size} 条")
    }

    /**
     * 只清理失败条目（含「不支持离线」的 HLS/DASH 与用户取消）：它们没有可播放的本地文件、
     * 重试也多半不会成功，用户不必为删掉这些异常项而清空全部已完成缓存。
     * 不碰排队 / 下载中 / 已完成；返回删除条数。
     */
    fun clearFailed(): Int {
        val failed = _items.value.filter { it.state == DownloadEntry.FAILED }
        if (failed.isEmpty()) return 0
        val keys = failed.map { it.key }.toSet()
        synchronized(cancelled) { keys.forEach { cancelled += it } }
        failed.forEach { entry -> runCatching { dirOf(entry).deleteRecursively() } }
        synchronized(itemLock) {
            _items.value = _items.value.filterNot { it.key in keys }
            persist()
        }
        Diag.log(TAG, "清理失败/不支持缓存 ${failed.size} 条")
        return failed.size
    }

    private fun enqueueExisting(key: String) {
        synchronized(queue) {
            if (!queue.contains(key)) queue.addLast(key)
        }
        pump()
    }

    private fun pump() {
        synchronized(queue) {
            if (running) return
            running = true
        }
        scope.launch {
            while (true) {
                val key = synchronized(queue) { queue.removeFirstOrNull() } ?: break
                val entry = _items.value.firstOrNull { it.key == key } ?: continue
                runCatching { download(entry) }
                    .onFailure { error ->
                        Diag.log(TAG, "缓存失败 $key: ${error.message}")
                        update(key) { it.copy(state = DownloadEntry.FAILED, error = error.message) }
                    }
            }
            synchronized(queue) { running = false }
        }
    }

    private suspend fun download(entry: DownloadEntry) = withContext(Dispatchers.IO) {
        val hub = hub ?: return@withContext
        val store = store ?: return@withContext
        if (isCancelled(entry.key)) return@withContext
        update(entry.key) { it.copy(state = DownloadEntry.DOWNLOADING, error = null, doneBytes = 0) }

        val target = MediaId.parse(entry.mediaId)
        val spec = hub.resolve(target, store.settings.value.maxQuality)
        // 现有下载器只会把「一个直链 + 若干分片直链」按顺序写成 mp4（B站 durl 这类渐进式流）。
        // HLS(m3u8)/DASH(mpd) 是播放清单 + ts/fmp4 分片，把清单文本存成 .mp4 会得到一个
        // 假的「已缓存」，本地按 progressive 解析必然失败。这类流本期不做离线：明确标记不支持，
        // 绝不产出打不开的假文件。
        val candidate = spec.candidates.firstOrNull { it.container == Container.PROGRESSIVE }
        if (candidate == null) {
            val kind = spec.candidates.firstOrNull()?.container?.name ?: "分片"
            val message = "该视频是 $kind 分片流，暂不支持离线缓存"
            update(entry.key) {
                it.copy(
                    state = DownloadEntry.FAILED,
                    unsupported = true,
                    error = message,
                    doneBytes = 0,
                    totalBytes = 0,
                )
            }
            Diag.log(TAG, "跳过不支持离线的容器 $kind ${entry.key}")
            return@withContext
        }
        val urls = buildList {
            add(candidate.url)
            addAll(candidate.segments)
        }
        val dir = dirOf(entry).apply { mkdirs() }
        // 先量总大小，进度才有意义；量不到就让进度显示成"下载中"而不是 0%
        val sizes = urls.map { probe(it, candidate.headers) }
        val total = sizes.sum()
        update(entry.key) { it.copy(totalBytes = total, durationMs = spec.durationMs ?: it.durationMs) }

        // 电视盒子存储常被占满：开始写之前先预检，避免下到一半磁盘满、留下残片还反复重试。
        // HEAD 拿不到大小（total=0）时不拦截，交给实际写入与系统报错。
        val usable = dir.usableSpace
        if (!hasEnoughSpace(usable, total)) {
            val message = "存储空间不足：需要约 ${formatMb(total)}，当前可用 ${formatMb(usable)}，请清理后重试"
            update(entry.key) {
                it.copy(state = DownloadEntry.FAILED, error = message, doneBytes = 0, totalBytes = total)
            }
            Diag.log(TAG, "空间不足，跳过缓存 ${entry.key} need=$total usable=$usable")
            return@withContext
        }

        val files = mutableListOf<String>()
        var written = 0L
        var lastPersist = 0L
        urls.forEachIndexed { index, url ->
            if (isCancelled(entry.key)) {
                // 取消发生在分片边界：删掉可能只写了一半的当前分片，避免残片长期占空间。
                File(dir, "part$index.mp4").delete()
                return@withContext
            }
            val file = File(dir, "part$index.mp4")
            try {
                fetch(url, candidate.headers, file) { delta ->
                    written += delta
                    val now = System.currentTimeMillis()
                    if (now - lastPersist > 400) {
                        lastPersist = now
                        update(entry.key) { it.copy(doneBytes = written) }
                    }
                }
            } catch (t: Throwable) {
                // 网络中断 / 磁盘满等：删除写了一半的当前分片再上抛，由队列标记失败；
                // 已完成的前序分片保留（重试时同名覆盖），删除整条缓存时目录会被整体清掉。
                runCatching { file.delete() }
                throw t
            }
            files += file.absolutePath
        }
        update(entry.key) {
            it.copy(
                state = DownloadEntry.DONE,
                files = files,
                doneBytes = written,
                totalBytes = if (written > 0) written else it.totalBytes,
            )
        }
        Diag.log(TAG, "缓存完成 ${entry.key} ${files.size} 段 ${written / 1024 / 1024}MB")
    }

    private fun probe(url: String, headers: Map<String, String>): Long = runCatching {
        (URL(url).openConnection() as HttpURLConnection).run {
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
            connectTimeout = 8_000
            readTimeout = 8_000
            requestMethod = "HEAD"
            val length = contentLengthLong
            disconnect()
            if (length > 0) length else 0L
        }
    }.getOrDefault(0L)

    private fun fetch(
        url: String,
        headers: Map<String, String>,
        file: File,
        onBytes: (Long) -> Unit,
    ) {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
            connectTimeout = 15_000
            readTimeout = 30_000
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) error("HTTP $code")
            connection.inputStream.use { input ->
                FileOutputStream(file).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        onBytes(read.toLong())
                    }
                    output.flush()
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun isCancelled(key: String): Boolean = synchronized(cancelled) {
        if (cancelled.remove(key)) true else false
    }

    /**
     * 状态更新走同步块而不是协程锁：下载进度回调是 `InputStream.read` 里的普通回调，
     * 不能挂起；而清单本身的读写都在毫秒级，用 synchronized 反而简单可靠。
     */
    private fun update(key: String, block: (DownloadEntry) -> DownloadEntry) {
        synchronized(itemLock) {
            _items.value = _items.value.map { if (it.key == key) block(it) else it }
            persist()
        }
    }

    private fun keyOf(mediaId: MediaId): String =
        mediaId.toString().replace(':', '_').replace('/', '_').replace('?', '_').replace('&', '_')

    private fun dirOf(entry: DownloadEntry): File = File(root, entry.key)

    private fun persist() {
        val dir = root ?: return
        val array = JSONArray()
        _items.value.forEach { entry ->
            array.put(
                JSONObject().apply {
                    put("key", entry.key)
                    put("providerId", entry.providerId)
                    put("mediaId", entry.mediaId)
                    put("title", entry.title)
                    put("coverUrl", entry.coverUrl ?: "")
                    put("durationMs", entry.durationMs)
                    put("state", entry.state)
                    put("totalBytes", entry.totalBytes)
                    put("doneBytes", entry.doneBytes)
                    put("error", entry.error ?: "")
                    put("createdAt", entry.createdAt)
                    put("unsupported", entry.unsupported)
                    put("files", JSONArray(entry.files))
                },
            )
        }
        runCatching {
            val temp = File(dir, "$INDEX.tmp")
            temp.writeText(array.toString())
            temp.renameTo(File(dir, INDEX))
        }.onFailure { Diag.log(TAG, "写索引失败: ${it.message}") }
    }

    private fun readIndex(dir: File): List<DownloadEntry> {
        val file = File(dir, INDEX)
        if (!file.exists()) return emptyList()
        return runCatching {
            val array = JSONArray(file.readText())
            (0 until array.length()).mapNotNull { index ->
                val obj = array.optJSONObject(index) ?: return@mapNotNull null
                val files = obj.optJSONArray("files")?.let { list ->
                    (0 until list.length()).map { list.getString(it) }
                } ?: emptyList()
                DownloadEntry(
                    key = obj.getString("key"),
                    providerId = obj.optString("providerId"),
                    mediaId = obj.getString("mediaId"),
                    title = obj.optString("title"),
                    coverUrl = obj.optString("coverUrl").takeIf { it.isNotBlank() },
                    durationMs = obj.optLong("durationMs"),
                    state = obj.optString("state", DownloadEntry.PENDING),
                    totalBytes = obj.optLong("totalBytes"),
                    doneBytes = obj.optLong("doneBytes"),
                    files = files,
                    error = obj.optString("error").takeIf { it.isNotBlank() },
                    createdAt = obj.optLong("createdAt"),
                    unsupported = obj.optBoolean("unsupported", false),
                )
            }
        }.getOrElse {
            Diag.log(TAG, "读索引失败: ${it.message}")
            emptyList()
        }
    }
}
