package com.udpxyscanner.app.data

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.asCoroutineDispatcher
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * 本地扫描 / 订阅拉取 / 复测引擎。
 * 逻辑与后端 engine + validator + source_cache 对齐：
 * 前置去重 -> 健康检查 -> 批量入库。
 */
object ScanEngine {

    data class ScanState(
        val running: Boolean = false,
        val name: String = "",
        val index: Int = 0,
        val total: Int = 0,
        val phase: String = "",
        val done: Int = 0,
        val candidates: Int = 0,
        val valid: Int = 0,
        val id: Long = 0,
    )

    data class SubRun(
        val name: String = "",
        val phase: String = "",
        val checked: Int = 0,
        val total: Int = 0,
    )

    private lateinit var app: Context
    private val db: LocalDb get() = LocalDb.get(app)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** 网络探测专用线程池：不能和 Dispatchers.IO 共用，否则会把页面读库的协程饿死。 */
    private val netIo = Executors.newFixedThreadPool(96) { r ->
        Thread(r, "udpxy-net").apply { isDaemon = true }
    }.asCoroutineDispatcher()

    val scanState = MutableStateFlow(ScanState())
    val subRuns = MutableStateFlow<Map<Long, SubRun>>(emptyMap())
    val subsRunning = MutableStateFlow(false)

    /** 一次性结束 / 结果事件，供界面弹 toast；消费后置空。 */
    val scanEvent = MutableStateFlow<String?>(null)
    val subEvent = MutableStateFlow<String?>(null)

    /** 等待拉取的订阅队列（严格一个接一个）。 */
    val subQueuedIds = MutableStateFlow<List<Long>>(emptyList())
    private val subPending = ArrayDeque<Long>()
    private val subPendingIds = ConcurrentHashMap.newKeySet<Long>()
    private val subLock = Any()

    /** 等待扫描的配置队列。 */
    val scanQueuedIds = MutableStateFlow<List<Long>>(emptyList())

    private fun syncSubQueue() {
        synchronized(subLock) { subQueuedIds.value = subPending.toList() }
    }

    private fun syncScanQueue() {
        scanQueuedIds.value = queue.toList().filter { it !in skipIds }
    }

    private val queue = ConcurrentLinkedQueue<Long>()
    private val skipIds = ConcurrentHashMap.newKeySet<Long>()
    private val cancelledSubs = ConcurrentHashMap.newKeySet<Long>()
    private val stopScan = AtomicBoolean(false)
    private val stopCurrent = AtomicBoolean(false)
    private val stopSubs = AtomicBoolean(false)
    private val probeSem = Semaphore(64)

    private var scanJob: Job? = null
    private var subJob: Job? = null

    /** 每轮扫描 / 拉取的版本号：旧协程退出时若已被新一轮取代，不再复位顶部运行标志。 */
    private val scanGen = AtomicInteger(0)
    private val subGen = AtomicInteger(0)

    fun init(context: Context) {
        app = context.applicationContext
        AppLog.i("本地引擎就绪")
    }

    private fun intSetting(key: String, def: Int) = db.intSetting(key, def)

    // ------------------------------------------------------------------ scan

    fun runConfigs(ids: List<Long>) {
        if (ids.isEmpty()) {
            AppLog.w("没有可扫描的配置")
            return
        }
        if (scanState.value.running) {
            var added = 0
            ids.forEach { if (!queue.contains(it)) { queue.add(it); added++ } }
            syncScanQueue()
            AppLog.i("已加入扫描队列 $added 个，当前排队 ${scanQueuedIds.value.size} 个")
            return
        }
        stopScan.set(false)
        queue.clear()
        ids.forEach { queue.add(it) }
        syncScanQueue()
        // 提交即把首个配置置为“准备中”，不等 scanLoop 调度与读库；scanLoop 会覆盖完整进度
        val gen = scanGen.incrementAndGet()
        scanState.value = ScanState(running = true, phase = "准备中", candidates = queue.size, id = ids.first())
        scanJob = scope.launch { scanLoop(gen) }
    }

    fun stopScan() {
        stopScan.set(true)
        stopCurrent.set(false)
        queue.clear()
        skipIds.clear()
        // 直接清空排队与顶部运行标志，不等后台循环收尾；旧轮退出时有版本号保护，不会清掉新一轮
        scanQueuedIds.value = emptyList()
        scanState.value = ScanState()
        AppLog.w("已请求停止扫描")
    }

    fun stopConfig(id: Long) {
        if (!scanState.value.running) {
            AppLog.w("当前没有扫描任务")
            return
        }
        if (scanState.value.id == id) {
            // 和 PC 一致：中断当前这一个，继续队列里的下一个
            stopCurrent.set(true)
            scanState.value = scanState.value.copy(name = "", id = 0, phase = "已中断当前")
            AppLog.w("已中断当前配置 #$id，继续下一个")
            return
        }
        queue.remove(id)
        skipIds.add(id)
        syncScanQueue()
        AppLog.w("已移除排队：配置 #$id")
    }

    /** 取消还在队列里、尚未开始的配置。 */
    fun cancelQueuedConfig(id: Long) {
        if (queue.remove(id)) {
            syncScanQueue()
            AppLog.w("已取消排队：配置 #$id")
        }
    }

    fun isRunning(): Boolean = scanState.value.running

    /** 等待当前订阅拉取协程结束；没有在跑的任务时立即返回。供后台流水线串行编排使用。 */
    suspend fun awaitSubscriptionsDone() = subJob?.join() ?: Unit

    /** 等待当前扫描 / 复测协程结束；没有在跑的任务时立即返回。供后台流水线串行编排使用。 */
    suspend fun awaitScanDone() = scanJob?.join() ?: Unit

    private suspend fun scanLoop(gen: Int) {
        var index = 0
        var totalValid = 0
        val total = queue.size
        while (true) {
            if (stopScan.get()) break
            val id = queue.poll() ?: break
            syncScanQueue()
            if (skipIds.remove(id)) {
                index++
                continue
            }
            val cfg = db.config(id)
            if (cfg == null) {
                index++
                continue
            }
            if (!cfg.enabled) {
                AppLog.w("配置已禁用：${cfg.name}")
                index++
                continue
            }
            AppLog.i("开始扫描：${cfg.name}")
            stopCurrent.set(false)
            scanState.value = ScanState(true, cfg.name, index, maxOf(total, index + 1), "取数", 0, id = id)
            try {
                totalValid += scanConfig(cfg)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.e("扫描异常 ${cfg.name}: ${e.message}")
            }
            stopCurrent.set(false)
            db.touchConfig(id)
            index++
            if (queue.isNotEmpty() && !stopScan.get()) {
                val wait = intSetting(LocalDb.KEY_CONFIG_DELAY, 3)
                scanState.value = scanState.value.copy(phase = "等待 ${wait}s")
                delay(wait * 1000L)
            }
        }
        val stopped = stopScan.get()
        stopScan.set(false)
        stopCurrent.set(false)
        queue.clear()
        skipIds.clear()
        syncScanQueue()
        if (gen == scanGen.get()) {
            scanState.value = ScanState()
            scanEvent.value = if (stopped) "扫描已停止" else "扫描完成，入库 $totalValid 条"
        }
        if (stopped) AppLog.w("扫描已停止，本次入库 $totalValid 条")
        else AppLog.success("扫描队列结束，本次入库 $totalValid 条")
    }

    private suspend fun scanConfig(cfg: ScanConfig): Int {
        val uids = if (cfg.dataSource.isBlank()) db.enabledUids()
        else cfg.dataSource.split(',').map { it.trim() }.filter { it.isNotEmpty() }

        // 数据源里的节点全部验证，不做任何归属地预筛
        val candidates = LinkedHashMap<String, String>()
        uids.forEach { uid ->
            db.cacheHosts(uid).forEach { host ->
                if (!candidates.containsKey(host)) candidates[host] = uid
            }
        }
        if (candidates.isEmpty()) {
            AppLog.w("${cfg.name}：数据源没有候选主机（先拉取订阅）")
            return 0
        }

        // 已在主机池的跳过，只验证还没入库的节点
        val existing = db.hostExistsSet(candidates.keys.toList())
        val fresh = candidates.filterKeys { it !in existing }
        if (fresh.isEmpty()) {
            AppLog.i("${cfg.name}：${candidates.size} 个候选全部已在主机池")
            return 0
        }

        val timeoutMs = intSetting(LocalDb.KEY_TIMEOUT, 5) * 1000
        val concurrency = intSetting(LocalDb.KEY_CONCURRENCY, 30)
        val sem = Semaphore(concurrency)
        val done = AtomicInteger()
        val total = fresh.size
        AppLog.i("${cfg.name}：验证 $total 个候选（缓存 ${candidates.size} 个，已在主机池跳过 ${existing.size} 个，并发 $concurrency）")
        scanState.value = scanState.value.copy(phase = "验证", candidates = total, done = 0, valid = 0)

        val valid = ArrayList<ValidHost>()
        val lock = Any()
        coroutineScope {
            fresh.entries.map { (host, uid) ->
                async {
                    sem.withPermit {
                        if (stopScan.get() || stopCurrent.get()) return@withPermit
                        val result = verify(host, cfg.targetAddress, timeoutMs)
                        if (result != null) synchronized(lock) {
                            valid.add(ValidHost(host, result.first, result.second, uid))
                        }
                        val d = done.incrementAndGet()
                        if (d % 20 == 0 || d == total) {
                            scanState.value = scanState.value.copy(done = d)
                        }
                    }
                }
            }.awaitAll()
        }
        if (valid.isEmpty()) {
            AppLog.w("${cfg.name}：无有效主机")
            return 0
        }
        AppLog.i("${cfg.name}：验证通过 ${valid.size}/${total}")

        val now = System.currentTimeMillis() / 1000
        val rows = valid.map { v ->
            val ip = v.host.substringBefore(':')
            val port = v.host.substringAfter(':', "").toIntOrNull() ?: 80
            HostItem(
                host = v.host, ip = ip, port = port, uid = v.uid,
                region = cfg.region, operator = cfg.operator,
                delay = v.delay, protocol = v.protocol,
                target = cfg.targetAddress.trim(), channelName = cfg.targetName.trim(),
                createdAt = now, updatedAt = now,
            )
        }
        val inserted = db.upsertHostBatch(rows)
        db.markCacheActive(rows.map { it.host })
        AppLog.success("${cfg.name}：${rows.size} 条有效，入库 $inserted 条")
        return inserted
    }

    private data class ValidHost(val host: String, val delay: Int, val protocol: String, val uid: String)

    // ---------------------------------------------------------- subscriptions

    fun fetchSubscriptions(ids: List<Long>) {
        val list = ids.distinct()
        if (list.isEmpty()) {
            AppLog.w("没有可拉取的订阅")
            return
        }
        if (subsRunning.value) {
            // 进行中就加入队列，不再直接拒绝
            var added = 0
            synchronized(subLock) {
                list.forEach { if (subPendingIds.add(it)) { subPending.addLast(it); added++ } }
            }
            syncSubQueue()
            AppLog.i("已加入拉取队列 $added 个，当前排队 ${subQueuedIds.value.size} 个")
            return
        }
        stopSubs.set(false)
        cancelledSubs.clear()
        synchronized(subLock) {
            subPending.clear()
            subPendingIds.clear()
            list.forEach { subPending.addLast(it); subPendingIds.add(it) }
        }
        syncSubQueue()
        // 与扫描一致：提交即把首个订阅置为“准备中”运行态，其余留在排队，不等协程调度与首次读库
        val gen = subGen.incrementAndGet()
        subsRunning.value = true
        subRuns.value = mapOf(list.first() to SubRun(phase = "准备中"))
        subJob = scope.launch { subLoop(list, gen) }
    }

    /** 取消还在队列里、尚未开始的订阅。 */
    fun cancelQueuedSub(id: Long) {
        val removed = synchronized(subLock) {
            if (subPendingIds.remove(id)) { subPending.remove(id); true } else false
        }
        if (removed) {
            syncSubQueue()
            AppLog.w("已取消排队：订阅 #$id")
        }
    }

    fun stopAllSubscriptions() {
        stopSubs.set(true)
        synchronized(subLock) {
            subPending.clear()
            subPendingIds.clear()
        }
        // 直接清空排队、运行态与顶部运行标志，不等后台协程收尾；旧轮退出时有版本号保护
        subQueuedIds.value = emptyList()
        subRuns.value = emptyMap()
        subsRunning.value = false
        AppLog.w("已请求停止整轮订阅拉取")
    }

    fun stopSubscription(id: Long) {
        cancelledSubs.add(id)
        subRuns.value = subRuns.value - id
        AppLog.w("已终止订阅 #$id")
    }

    private suspend fun subLoop(initial: List<Long>, gen: Int) {
        subsRunning.value = true
        stopSubs.set(false)
        try {
            while (!stopSubs.get()) {
                val id = synchronized(subLock) {
                    val next = subPending.removeFirstOrNull()
                    if (next != null) subPendingIds.remove(next)
                    next
                } ?: break
                syncSubQueue()
                AppLog.i("开始拉取订阅 #$id，排队 ${subQueuedIds.value.size} 个")
                runSub(id)
            }
        } finally {
            if (gen == subGen.get()) {
                val stopped = stopSubs.get()
                subRuns.value = emptyMap()
                subsRunning.value = false
                cancelledSubs.clear()
                stopSubs.set(false)
                synchronized(subLock) {
                    subPending.clear()
                    subPendingIds.clear()
                }
                syncSubQueue()
                subEvent.value = if (stopped) "订阅拉取已停止" else "订阅拉取完成"
            }
        }
        AppLog.i("订阅拉取结束")
    }

    private suspend fun runSub(id: Long) {
        try {
            processSubscription(id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.e("订阅拉取失败 #$id: ${e.message}")
            subRuns.value = subRuns.value - id
        }
    }

    private data class RawHost(val host: String)

    private suspend fun processSubscription(id: Long) {
        val sub = db.subscription(id) ?: run {
            subRuns.value = subRuns.value - id
            return
        }
        if (!sub.enabled) {
            AppLog.w("订阅已禁用：${sub.name}")
            subRuns.value = subRuns.value - id
            return
        }
        if (sub.url.isBlank()) {
            AppLog.i("跳过 ${sub.name}：纯推送型订阅（无 URL）")
            subRuns.value = subRuns.value - id
            return
        }
        setRun(id, sub.name, "拉取", 0, 0)
        val raw = fetchHosts(sub)
        if (stopSubs.get() || cancelledSubs.contains(id)) {
            subRuns.value = subRuns.value - id
            AppLog.w("${sub.name}：已取消")
            return
        }
        if (raw.isEmpty()) {
            subRuns.value = subRuns.value - id
            AppLog.w("${sub.name}：未获取到数据")
            db.touchSubFetch(id)
            return
        }

        val normalized = LinkedHashMap<String, RawHost>()
        raw.forEach { item ->
            val host = normalizeHost(item.host) ?: return@forEach
            if (!normalized.containsKey(host)) normalized[host] = item
        }
        AppLog.i("${sub.name}：拉取 ${raw.size} 条，有效 ${normalized.size} 条")

        val existing = db.existingCacheHosts(normalized.keys.toList())
        val fresh = normalized.filterKeys { it !in existing }
        if (fresh.isEmpty()) {
            subRuns.value = subRuns.value - id
            AppLog.i("${sub.name}：${normalized.size} 条全部已存在，跳过探测")
            db.touchSubFetch(id)
            return
        }

        setRun(id, sub.name, "探测", 0, fresh.size)
        val pending = ArrayList<CachedRow>()
        val checked = AtomicInteger()
        val inserted = AtomicInteger()
        fun flush() {
            if (pending.isEmpty()) return
            val batch = ArrayList(pending)
            pending.clear()
            inserted.addAndGet(db.upsertCacheBatch(sub.uid, batch))
        }

        coroutineScope {
            fresh.keys.map { host ->
                async(netIo) {
                    probeSem.withPermit {
                        if (stopSubs.get() || cancelledSubs.contains(id)) return@withPermit
                        val ok = healthCheck(host, 5000)
                        if (ok) {
                            synchronized(pending) {
                                pending.add(CachedRow(host))
                                if (pending.size >= 50) flush()
                            }
                        }
                        val d = checked.incrementAndGet()
                        if (d % 20 == 0 || d == fresh.size) {
                            updateRun(id) { it.copy(phase = "探测", checked = d, total = fresh.size) }
                        }
                    }
                }
            }.awaitAll()
        }
        synchronized(pending) { flush() }

        subRuns.value = subRuns.value - id
        db.touchSubFetch(id)
        AppLog.success("${sub.name}：新增 ${inserted.get()} 条（探测 ${fresh.size} 个）")
    }

    private fun setRun(id: Long, name: String, phase: String, checked: Int, total: Int) {
        subRuns.value = subRuns.value + (id to SubRun(name, phase, checked, total))
    }

    private fun updateRun(id: Long, transform: (SubRun) -> SubRun) {
        val current = subRuns.value[id] ?: return
        subRuns.value = subRuns.value + (id to transform(current))
    }

    private fun fetchHosts(sub: SubItem): List<RawHost> {
        val text = httpText(sub.url, 30000)
        if (text.isNullOrBlank()) {
            AppLog.w("${sub.name}：请求失败或返回为空")
            return emptyList()
        }
        if (sub.type.equals("text", true)) {
            val regex = Regex("""https?://([^/\s]+)/(?:rtp|udp)/""")
            return regex.findAll(text).map { RawHost(it.groupValues[1]) }.toList()
        }
        return try {
            val body = JSONObject(text)
            val array = body.optJSONArray("hosts") ?: return emptyList()
            (0 until array.length()).mapNotNull { i ->
                val item = array.optJSONObject(i) ?: return@mapNotNull null
                val host = item.optString("host")
                if (host.isBlank()) null
                else RawHost(host)
            }
        } catch (e: Exception) {
            AppLog.e("${sub.name}：JSON 解析失败 ${e.message}")
            emptyList()
        }
    }

    /** 只保留合法的 ip:port（域名也允许，交给 DNS 解析）。 */
    fun normalizeHost(raw: String): String? {
        var value = raw.trim()
        if (value.isEmpty()) return null
        value = value.removePrefix("http://").removePrefix("https://")
        value = value.substringBefore('/')
        if (value.isEmpty() || value.contains(' ')) return null
        val host = value.substringBefore(':')
        val portPart = value.substringAfter(':', "")
        if (host.isEmpty()) return null
        if (portPart.isEmpty()) return null
        val port = portPart.toIntOrNull() ?: return null
        if (port !in 1..65535) return null
        if (!host.matches(Regex("^[A-Za-z0-9.-]+$"))) return null
        return "$host:$port"
    }

    // --------------------------------------------------------------- recheck

    fun recheck() {
        if (scanState.value.running) {
            AppLog.w("扫描进行中，暂不能复测")
            return
        }
        stopScan.set(false)
        val gen = scanGen.incrementAndGet()
        scanJob = scope.launch { recheckLoop(gen) }
    }

    private suspend fun recheckLoop(gen: Int) {
        val hosts = db.allHosts()
        if (hosts.isEmpty()) {
            AppLog.w("主机池为空，无需复测")
            return
        }
        val timeoutMs = intSetting(LocalDb.KEY_TIMEOUT, 5) * 1000
        val concurrency = intSetting(LocalDb.KEY_CONCURRENCY, 30)
        scanState.value = ScanState(true, "主机复测", 0, 1, "首轮验证", 0, hosts.size, 0)
        AppLog.i("开始复测 ${hosts.size} 个主机（并发 $concurrency）")

        val okIds = ConcurrentHashMap.newKeySet<Long>()
        val done = AtomicInteger()
        val sem = Semaphore(concurrency)
        coroutineScope {
            hosts.map { host ->
                async(netIo) {
                    sem.withPermit {
                        if (stopScan.get()) return@withPermit
                        val result = verify(host.host, host.target, timeoutMs)
                        if (result != null) {
                            okIds.add(host.id)
                            db.updateHostDelay(host.id, result.first)
                        }
                        val d = done.incrementAndGet()
                        if (d % 10 == 0 || d == hosts.size) {
                            scanState.value = scanState.value.copy(done = d)
                        }
                    }
                }
            }.awaitAll()
        }

        val failed = hosts.filter { it.id !in okIds }
        var removed = 0
        if (failed.isNotEmpty()) {
            AppLog.w("首轮失败 ${failed.size} 个，二次复测")
            scanState.value = scanState.value.copy(phase = "二次复测", done = 0, candidates = failed.size)
            val failedIds = ConcurrentHashMap.newKeySet<Long>()
            coroutineScope {
                failed.map { host ->
                    async(netIo) {
                        sem.withPermit {
                            if (stopScan.get()) return@withPermit
                            val result = verify(host.host, host.target, timeoutMs)
                            if (result != null) db.updateHostDelay(host.id, result.first)
                            else failedIds.add(host.id)
                        }
                    }
                }.awaitAll()
            }
            failedIds.forEach { id ->
                if (db.deleteHost(id)) removed++
            }
        }
        if (gen == scanGen.get()) {
            scanState.value = ScanState()
            scanEvent.value = "复测完成，淘汰 $removed 条"
        }
        AppLog.success("复测完成：淘汰 $removed 条，保留 ${hosts.size - removed} 条")
    }

    // ------------------------------------------------------------------ http

    private fun open(url: String, timeoutMs: Int): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            requestMethod = "GET"
            instanceFollowRedirects = true
            useCaches = false
            setRequestProperty("User-Agent", "udpxy-scanner/2.0")
            setRequestProperty("Connection", "close")
        }

    private fun httpText(url: String, timeoutMs: Int): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = open(url, timeoutMs)
            if (conn.responseCode != 200) {
                AppLog.w("HTTP ${conn.responseCode}: $url")
                return null
            }
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } catch (e: Exception) {
            AppLog.w("请求失败 $url: ${e.message}")
            null
        } finally {
            conn?.disconnect()
        }
    }

    fun healthCheck(host: String, timeoutMs: Int): Boolean {
        var conn: HttpURLConnection? = null
        return try {
            conn = open("http://$host/status", timeoutMs)
            if (conn.responseCode != 200) return false
            val buffer = ByteArray(4096)
            val read = conn.inputStream.read(buffer)
            if (read <= 0) return false
            val body = String(buffer, 0, read, Charsets.UTF_8)
            body.contains("udpxy", ignoreCase = true)
        } catch (e: Exception) {
            false
        } finally {
            conn?.disconnect()
        }
    }

    /** 单主机测延迟（主机池用），失败返回 null。 */
    fun testDelay(host: String, target: String, protocol: String): Int? {
        val path = target.trim().trimStart('/')
        if (path.isEmpty()) return null
        val timeoutMs = intSetting(LocalDb.KEY_TIMEOUT, 5) * 1000
        var conn: HttpURLConnection? = null
        val started = System.currentTimeMillis()
        return try {
            conn = open("http://$host/${protocol.ifBlank { "rtp" }}/$path", timeoutMs)
            if (conn.responseCode != 200 && conn.responseCode != 206) return null
            if (conn.inputStream.read(ByteArray(512)) > 0) (System.currentTimeMillis() - started).toInt() else null
        } catch (e: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    /** 依次尝试 rtp / udp 播放地址，返回 (延迟毫秒, 协议)。 */
    private fun verify(host: String, target: String, timeoutMs: Int): Pair<Int, String>? {
        val path = target.trim().trimStart('/')
        if (path.isEmpty()) return null
        for (proto in listOf("rtp", "udp")) {
            if (stopScan.get() || stopCurrent.get()) return null
            var conn: HttpURLConnection? = null
            val started = System.currentTimeMillis()
            try {
                conn = open("http://$host/$proto/$path", timeoutMs)
                if (conn.responseCode != 200) continue
                val input = conn.inputStream
                repeat(3) { attempt ->
                    val buffer = ByteArray(512)
                    val read = input.read(buffer)
                    if (read > 0) {
                        return (System.currentTimeMillis() - started).toInt() to proto
                    }
                    if (attempt < 2) Thread.sleep(500)
                }
            } catch (e: Exception) {
                // 换下一个协议
            } finally {
                conn?.disconnect()
            }
        }
        return null
    }
}
