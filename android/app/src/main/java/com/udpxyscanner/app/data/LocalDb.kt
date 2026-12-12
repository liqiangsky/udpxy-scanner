package com.udpxyscanner.app.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import org.json.JSONObject
import java.util.concurrent.Executors

data class ScanConfig(
    val id: Long = 0,
    val name: String = "",
    val dataSource: String = "",
    val region: String = "",
    val operator: String = "",
    val targetName: String = "",
    val targetAddress: String = "",
    val enabled: Boolean = true,
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
)

data class SubItem(
    val id: Long = 0,
    val name: String = "",
    val uid: String = "",
    val url: String = "",
    val type: String = "api",
    val enabled: Boolean = true,
    val lastFetchAt: Long? = null,
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
)

data class CachedEntry(
    val id: Long = 0,
    val uid: String = "",
    val host: String = "",
    val active: Boolean = false,
    val status: Int = 0,
    val createdAt: Long = 0,
    val updatedAt: Long? = null,
)

data class CachedRow(
    val host: String,
)

data class HostItem(
    val id: Long = 0,
    val host: String = "",
    val ip: String = "",
    val port: Int = 0,
    val uid: String = "",
    val region: String = "",
    val operator: String = "",
    val delay: Int = 0,
    val protocol: String = "udp",
    val target: String = "",
    val channelName: String = "",
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
) {
    val playUrl: String
        get() = "http://$host/$protocol/${target.trimStart('/')}"
}

data class Counts(
    val hosts: Int = 0,
    val cache: Int = 0,
    val orphans: Int = 0,
    val subs: Int = 0,
    val configs: Int = 0,
)

/** 内置电脑端配置的导入统计。 */
data class SeedStats(
    val parameters: Int = 0,
    val configs: Int = 0,
    val subscriptions: Int = 0,
    val hosts: Int = 0,
    val cache: Int = 0,
)

class LocalDb private constructor(context: Context) :
    SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {

    companion object {
        private const val DB_NAME = "udpxy_scanner.db"
        private const val DB_VERSION = 5
        private const val SEED_ASSET = "local_seed.json"

        const val KEY_CONCURRENCY = "concurrency"
        const val KEY_TIMEOUT = "timeout"
        const val KEY_CONFIG_DELAY = "config_delay"
        // App 内主机数据上报（设置页）独立配置，只保存在本机。
        const val KEY_REPORT_REPO = "report_repo"
        const val KEY_REPORT_TOKEN = "report_token"
        const val KEY_REPORT_LAST_AT = "report_last_at"
        const val KEY_REPORT_RESULT = "report_result"
        const val KEY_SEED_IMPORTED = "seed_imported"

        /**
         * 数据库专用线程池。
         * 不能用 Dispatchers.IO：订阅拉取会把 IO 池的线程全部占满（探测是阻塞 HTTP），
         * 页面读库的协程只能排队，看起来就是「别的页面全空」。
         */
        val DbIo: CoroutineDispatcher = Executors.newFixedThreadPool(4) { r ->
            Thread(r, "udpxy-db").apply { isDaemon = true }
        }.asCoroutineDispatcher()

        @Volatile
        private var instance: LocalDb? = null

        fun get(context: Context): LocalDb =
            instance ?: synchronized(this) {
                instance ?: LocalDb(context.applicationContext).also { instance = it }
            }
    }

    private val writeLock = Any()
    private val appContext = context.applicationContext

    init {
        // 开启 WAL：订阅拉取等密集写入期间，页面列表与统计的读请求仍可读到快照，
        // 不会被写事务长时间阻塞（原先非 WAL 时读会被饿死，页面只剩空数据）。
        setWriteAheadLoggingEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE parameter (key TEXT PRIMARY KEY, value TEXT NOT NULL DEFAULT '')")
        db.execSQL(
            """CREATE TABLE config (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                name TEXT NOT NULL,
                data_source TEXT NOT NULL DEFAULT '',
                template_region TEXT NOT NULL DEFAULT '',
                template_operator TEXT NOT NULL DEFAULT '',
                template_target_name TEXT NOT NULL DEFAULT '',
                template_target_address TEXT NOT NULL DEFAULT '',
                enabled INTEGER NOT NULL DEFAULT 1,
                created_at INTEGER NOT NULL DEFAULT 0,
                updated_at INTEGER NOT NULL DEFAULT 0)"""
        )
        db.execSQL(
            """CREATE TABLE subscription (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                name TEXT NOT NULL,
                uid TEXT NOT NULL,
                url TEXT NOT NULL DEFAULT '',
                type TEXT NOT NULL DEFAULT 'api',
                enabled INTEGER NOT NULL DEFAULT 1,
                last_fetch_at INTEGER,
                created_at INTEGER NOT NULL DEFAULT 0,
                updated_at INTEGER NOT NULL DEFAULT 0)"""
        )
        db.execSQL(
            """CREATE TABLE cache (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                uid TEXT NOT NULL,
                host TEXT NOT NULL,
                active INTEGER NOT NULL DEFAULT 0,
                status INTEGER NOT NULL DEFAULT 0,
                created_at INTEGER NOT NULL DEFAULT 0,
                updated_at INTEGER)"""
        )
        db.execSQL("CREATE UNIQUE INDEX uq_cache_host ON cache(host)")
        db.execSQL(
            """CREATE TABLE host (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                host TEXT NOT NULL,
                ip TEXT NOT NULL DEFAULT '',
                port INTEGER NOT NULL DEFAULT 0,
                uid TEXT NOT NULL DEFAULT '',
                region TEXT NOT NULL DEFAULT '',
                operator TEXT NOT NULL DEFAULT '',
                delay INTEGER NOT NULL DEFAULT 0,
                protocol TEXT NOT NULL DEFAULT 'udp',
                target TEXT NOT NULL DEFAULT '',
                channel_name TEXT NOT NULL DEFAULT '',
                created_at INTEGER NOT NULL DEFAULT 0,
                updated_at INTEGER NOT NULL DEFAULT 0)"""
        )
        db.execSQL("CREATE UNIQUE INDEX uq_host ON host(host, target, channel_name)")
        // 首次建库：同步导入内置的电脑端配置，失败不影响建库
        try {
            val stats = seedInto(db, replace = false)
            if (stats != null) {
                AppLog.i(
                    "已导入电脑端配置：配置 ${stats.configs}，订阅 ${stats.subscriptions}，" +
                        "主机 ${stats.hosts}，缓存 ${stats.cache}"
                )
            }
        } catch (e: Exception) {
            AppLog.e("导入电脑端配置失败：${e.message}")
        }
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) dropGeoColumns(db)
        if (oldVersion < 3) backfillConfigRegions(db)
        if (oldVersion < 4) backfillHostRegions(db)
        if (oldVersion < 5) dropSubscriptionCron(db)
    }

    /** v4：主机没有地区时，用同运营商、同频道的配置地区补上。 */
    private fun backfillHostRegions(db: SQLiteDatabase) {
        val before = countOf(db, "SELECT COUNT(*) FROM host WHERE region = ''")
        if (before == 0) return
        db.execSQL(
            "UPDATE host SET region = COALESCE((SELECT c.template_region FROM config c " +
                "WHERE c.template_operator = host.operator AND c.template_target_name = host.channel_name " +
                "AND c.template_region <> '' LIMIT 1), '') WHERE region = ''"
        )
        val after = countOf(db, "SELECT COUNT(*) FROM host WHERE region = ''")
        if (before > after) AppLog.i("已为 ${before - after} 台主机补上地区")
    }

    private fun countOf(db: SQLiteDatabase, sql: String): Int =
        db.rawQuery(sql, null).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }

    /** v3：给没有地区的历史配置按名称补上地区（如「广东电信3」→ 广东）。 */
    private fun backfillConfigRegions(db: SQLiteDatabase) {
        val rows = ArrayList<Pair<Long, String>>()
        db.rawQuery("SELECT id, name FROM config WHERE template_region = ''", null).use { c ->
            while (c.moveToNext()) rows.add(c.getLong(0) to c.getString(1))
        }
        var filled = 0
        rows.forEach { (id, name) ->
            val region = REGION_OPTIONS.firstOrNull { name.contains(it) } ?: return@forEach
            db.execSQL(
                "UPDATE config SET template_region = ? WHERE id = ?",
                arrayOf<Any>(region, id)
            )
            filled++
        }
        if (filled > 0) AppLog.i("已为 $filled 个历史配置补上地区")
    }

    /** v2：删除不再使用的 geo_region / geo_operator 两列，保留全部主机与缓存数据。 */
    private fun dropGeoColumns(db: SQLiteDatabase) {
        fun hasColumn(table: String, column: String): Boolean =
            db.rawQuery("PRAGMA table_info($table)", null).use { c ->
                var found = false
                while (c.moveToNext()) if (c.getString(1) == column) found = true
                found
            }
        if (hasColumn("cache", "geo_region") || hasColumn("cache", "geo_operator")) {
            db.execSQL(
                "CREATE TABLE cache_new (id INTEGER PRIMARY KEY AUTOINCREMENT, uid TEXT NOT NULL, " +
                    "host TEXT NOT NULL, active INTEGER NOT NULL DEFAULT 0, status INTEGER NOT NULL DEFAULT 0, " +
                    "created_at INTEGER NOT NULL DEFAULT 0, updated_at INTEGER)"
            )
            db.execSQL(
                "INSERT INTO cache_new(id, uid, host, active, status, created_at, updated_at) " +
                    "SELECT id, uid, host, active, status, created_at, updated_at FROM cache"
            )
            db.execSQL("DROP TABLE cache")
            db.execSQL("ALTER TABLE cache_new RENAME TO cache")
            db.execSQL("CREATE UNIQUE INDEX uq_cache_host ON cache(host)")
        }
        if (hasColumn("host", "geo_region") || hasColumn("host", "geo_operator")) {
            db.execSQL(
                "CREATE TABLE host_new (id INTEGER PRIMARY KEY AUTOINCREMENT, host TEXT NOT NULL, " +
                    "ip TEXT NOT NULL DEFAULT '', port INTEGER NOT NULL DEFAULT 0, uid TEXT NOT NULL DEFAULT '', " +
                    "region TEXT NOT NULL DEFAULT '', operator TEXT NOT NULL DEFAULT '', " +
                    "delay INTEGER NOT NULL DEFAULT 0, protocol TEXT NOT NULL DEFAULT 'udp', " +
                    "target TEXT NOT NULL DEFAULT '', channel_name TEXT NOT NULL DEFAULT '', " +
                    "created_at INTEGER NOT NULL DEFAULT 0, updated_at INTEGER NOT NULL DEFAULT 0)"
            )
            db.execSQL(
                "INSERT INTO host_new(id, host, ip, port, uid, region, operator, delay, protocol, target, " +
                    "channel_name, created_at, updated_at) SELECT id, host, ip, port, uid, region, operator, " +
                    "delay, protocol, target, channel_name, created_at, updated_at FROM host"
            )
            db.execSQL("DROP TABLE host")
            db.execSQL("ALTER TABLE host_new RENAME TO host")
            db.execSQL("CREATE UNIQUE INDEX uq_host ON host(host, target, channel_name)")
        }
    }

    /** v5：删除订阅表不再使用的 fetch_cron 列，保留订阅与主机数据。 */
    private fun dropSubscriptionCron(db: SQLiteDatabase) {
        fun hasColumn(table: String, column: String): Boolean =
            db.rawQuery("PRAGMA table_info($table)", null).use { c ->
                var found = false
                while (c.moveToNext()) if (c.getString(1) == column) found = true
                found
            }
        if (hasColumn("subscription", "fetch_cron")) {
            db.execSQL(
                "CREATE TABLE subscription_new (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, " +
                    "uid TEXT NOT NULL, url TEXT NOT NULL DEFAULT '', type TEXT NOT NULL DEFAULT 'api', " +
                    "enabled INTEGER NOT NULL DEFAULT 1, last_fetch_at INTEGER, " +
                    "created_at INTEGER NOT NULL DEFAULT 0, updated_at INTEGER NOT NULL DEFAULT 0)"
            )
            db.execSQL(
                "INSERT INTO subscription_new(id, name, uid, url, type, enabled, last_fetch_at, created_at, updated_at) " +
                    "SELECT id, name, uid, url, type, enabled, last_fetch_at, created_at, updated_at FROM subscription"
            )
            db.execSQL("DROP TABLE subscription")
            db.execSQL("ALTER TABLE subscription_new RENAME TO subscription")
        }
    }

    // ---------------------------------------------------------------- helpers

    private fun <T> query(sql: String, args: Array<String> = emptyArray(), map: (Cursor) -> T): List<T> =
        readableDatabase.rawQuery(sql, args).use { c ->
            val out = ArrayList<T>(c.count)
            while (c.moveToNext()) out.add(map(c))
            out
        }

    private fun configFrom(c: Cursor) = ScanConfig(
        id = c.getLong(0), name = c.getString(1), dataSource = c.getString(2),
        region = c.getString(3), operator = c.getString(4),
        targetName = c.getString(5), targetAddress = c.getString(6),
        enabled = c.getInt(7) == 1, createdAt = c.getLong(8), updatedAt = c.getLong(9),
    )

    private fun subFrom(c: Cursor) = SubItem(
        id = c.getLong(0), name = c.getString(1), uid = c.getString(2), url = c.getString(3),
        type = c.getString(4), enabled = c.getInt(5) == 1,
        lastFetchAt = if (c.isNull(6)) null else c.getLong(6),
        createdAt = c.getLong(7), updatedAt = c.getLong(8),
    )

    private fun cacheFrom(c: Cursor) = CachedEntry(
        id = c.getLong(0), uid = c.getString(1), host = c.getString(2),
        active = c.getInt(3) == 1, status = c.getInt(4),
        createdAt = c.getLong(5), updatedAt = if (c.isNull(6)) null else c.getLong(6),
    )

    private fun hostFrom(c: Cursor) = HostItem(
        id = c.getLong(0), host = c.getString(1), ip = c.getString(2), port = c.getInt(3),
        uid = c.getString(4), region = c.getString(5), operator = c.getString(6), delay = c.getInt(7),
        protocol = c.getString(8), target = c.getString(9), channelName = c.getString(10),
        createdAt = c.getLong(11), updatedAt = c.getLong(12),
    )

    // --------------------------------------------------------------- settings

    fun setting(key: String, def: String = ""): String =
        query("SELECT value FROM parameter WHERE key = ?", arrayOf(key)) { it.getString(0) }.firstOrNull() ?: def

    fun intSetting(key: String, def: Int): Int = setting(key, def.toString()).toIntOrNull() ?: def

    fun setSettings(values: Map<String, String>) = synchronized(writeLock) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            values.forEach { (k, v) ->
                db.execSQL("INSERT OR REPLACE INTO parameter(key, value) VALUES(?, ?)", arrayOf<Any>(k, v))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    // ------------------------------------------------------------ bundled seed

    fun seedImported(): Boolean = setting(KEY_SEED_IMPORTED) == "1"

    /** 重新导入内置的电脑端配置；overwrite 时先清空现有配置/订阅/主机/缓存。 */
    fun importBundledSeed(overwrite: Boolean = true): SeedStats? = synchronized(writeLock) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val stats = seedInto(db, replace = overwrite) ?: return@synchronized null
            db.setTransactionSuccessful()
            stats
        } finally {
            db.endTransaction()
        }
    }

    /** 读取 assets/local_seed.json 并写入；不控制事务。返回 null 表示资源缺失或 JSON 异常。 */
    private fun seedInto(db: SQLiteDatabase, replace: Boolean): SeedStats? {
        val root = try {
            appContext.assets.open(SEED_ASSET).bufferedReader(Charsets.UTF_8).use { JSONObject(it.readText()) }
        } catch (e: Exception) {
            AppLog.e("内置配置读取失败：${e.message}")
            return null
        }
        val now = System.currentTimeMillis() / 1000
        if (replace) {
            listOf("config", "subscription", "host", "cache").forEach { db.execSQL("DELETE FROM $it") }
        }
        var parameters = 0
        root.optJSONObject("parameters")?.let { obj ->
            obj.keys().forEach { key ->
                db.execSQL(
                    "INSERT OR REPLACE INTO parameter(key, value) VALUES(?, ?)",
                    arrayOf<Any>(key, obj.optString(key))
                )
                parameters++
            }
        }
        var configs = 0
        root.optJSONArray("configs")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                db.execSQL(
                    "INSERT INTO config(name, data_source, template_region, template_operator, " +
                        "template_target_name, template_target_address, enabled, created_at, updated_at) " +
                        "VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    arrayOf<Any>(
                        o.optString("name"), o.optString("dataSource"), o.optString("region"),
                        o.optString("operator"), o.optString("targetName"), o.optString("targetAddress"),
                        if (o.optBoolean("enabled", true)) 1 else 0, now, now,
                    )
                )
                configs++
            }
        }
        var subscriptions = 0
        root.optJSONArray("subscriptions")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                db.execSQL(
                    "INSERT INTO subscription(name, uid, url, type, enabled, " +
                        "last_fetch_at, created_at, updated_at) VALUES(?, ?, ?, ?, ?, ?, ?, ?)",
                    arrayOf<Any?>(
                        o.optString("name"), o.optString("uid"), o.optString("url"),
                        o.optString("type", "api"), if (o.optBoolean("enabled", true)) 1 else 0,
                        null, now, now,
                    )
                )
                subscriptions++
            }
        }
        var hosts = 0
        root.optJSONArray("hosts")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val values = ContentValues().apply {
                    put("host", o.optString("host"))
                    put("ip", o.optString("ip"))
                    put("port", o.optInt("port"))
                    put("uid", o.optString("uid"))
                    put("region", o.optString("region"))
                    put("operator", o.optString("operator"))
                    put("delay", o.optInt("delay"))
                    put("protocol", o.optString("protocol", "udp"))
                    put("target", o.optString("target"))
                    put("channel_name", o.optString("channelName"))
                    put("created_at", o.optLong("createdAt", now))
                    put("updated_at", o.optLong("updatedAt", now))
                }
                if (db.insertWithOnConflict("host", null, values, SQLiteDatabase.CONFLICT_IGNORE) != -1L) hosts++
            }
        }
        var cache = 0
        root.optJSONArray("cache")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val values = ContentValues().apply {
                    put("uid", o.optString("uid"))
                    put("host", o.optString("host"))
                    put("active", if (o.optBoolean("active")) 1 else 0)
                    put("status", o.optInt("status"))
                    put("created_at", o.optLong("createdAt", now))
                    put("updated_at", now)
                }
                if (db.insertWithOnConflict("cache", null, values, SQLiteDatabase.CONFLICT_IGNORE) != -1L) cache++
            }
        }
        db.execSQL("INSERT OR REPLACE INTO parameter(key, value) VALUES(?, '1')", arrayOf<Any>(KEY_SEED_IMPORTED))
        return SeedStats(parameters, configs, subscriptions, hosts, cache)
    }

    // ---------------------------------------------------------------- configs

    fun configs(): List<ScanConfig> = query(
        "SELECT id,name,data_source,template_region,template_operator,template_target_name," +
            "template_target_address,enabled,created_at,updated_at FROM config ORDER BY id DESC"
    ) { configFrom(it) }

    fun config(id: Long): ScanConfig? = query(
        "SELECT id,name,data_source,template_region,template_operator,template_target_name," +
            "template_target_address,enabled,created_at,updated_at FROM config WHERE id = ?",
        arrayOf(id.toString())
    ) { configFrom(it) }.firstOrNull()

    fun saveConfig(c: ScanConfig): Long = synchronized(writeLock) {
        val now = System.currentTimeMillis() / 1000
        val db = writableDatabase
        if (c.id == 0L) {
            val values = ContentValues().apply {
                put("name", c.name)
                put("data_source", c.dataSource)
                put("template_region", c.region)
                put("template_operator", c.operator)
                put("template_target_name", c.targetName)
                put("template_target_address", c.targetAddress)
                put("enabled", if (c.enabled) 1 else 0)
                put("created_at", now)
                put("updated_at", now)
            }
            return@synchronized db.insert("config", null, values)
        } else {
            val values = ContentValues().apply {
                put("name", c.name)
                put("data_source", c.dataSource)
                put("template_region", c.region)
                put("template_operator", c.operator)
                put("template_target_name", c.targetName)
                put("template_target_address", c.targetAddress)
                put("enabled", if (c.enabled) 1 else 0)
                put("updated_at", now)
            }
            db.update("config", values, "id = ?", arrayOf(c.id.toString()))
            c.id
        }
    }

    fun deleteConfig(id: Long) = synchronized(writeLock) {
        writableDatabase.delete("config", "id = ?", arrayOf(id.toString()))
        Unit
    }

    fun touchConfig(id: Long) = synchronized(writeLock) {
        writableDatabase.execSQL(
            "UPDATE config SET updated_at = ? WHERE id = ?",
            arrayOf<Any>(System.currentTimeMillis() / 1000, id)
        )
    }

    fun enabledConfigIds(): List<Long> =
        query("SELECT id FROM config WHERE enabled = 1 ORDER BY id") { it.getLong(0) }

    // ---------------------------------------------------------- subscriptions

    fun subscriptions(): List<SubItem> = query(
        "SELECT id,name,uid,url,type,enabled,last_fetch_at,created_at,updated_at " +
            "FROM subscription ORDER BY id"
    ) { subFrom(it) }

    fun subscription(id: Long): SubItem? = query(
        "SELECT id,name,uid,url,type,enabled,last_fetch_at,created_at,updated_at " +
            "FROM subscription WHERE id = ?",
        arrayOf(id.toString())
    ) { subFrom(it) }.firstOrNull()

    fun enabledUids(): List<String> =
        query("SELECT uid FROM subscription WHERE enabled = 1 ORDER BY id") { it.getString(0) }
            .distinct()

    fun subsByUid(uid: String): List<SubItem> = query(
        "SELECT id,name,uid,url,type,enabled,last_fetch_at,created_at,updated_at " +
            "FROM subscription WHERE uid = ? ORDER BY id",
        arrayOf(uid)
    ) { subFrom(it) }

    fun saveSub(s: SubItem): Long = synchronized(writeLock) {
        val now = System.currentTimeMillis() / 1000
        val db = writableDatabase
        if (s.id == 0L) {
            val values = ContentValues().apply {
                put("name", s.name)
                put("uid", s.uid)
                put("url", s.url)
                put("type", s.type)
                put("enabled", if (s.enabled) 1 else 0)
                put("created_at", now)
                put("updated_at", now)
            }
            return@synchronized db.insert("subscription", null, values)
        } else {
            val old = subscription(s.id)
            val values = ContentValues().apply {
                put("name", s.name)
                put("uid", s.uid)
                put("url", s.url)
                put("type", s.type)
                put("enabled", if (s.enabled) 1 else 0)
                put("updated_at", now)
            }
            db.update("subscription", values, "id = ?", arrayOf(s.id.toString()))
            if (old != null && old.uid != s.uid) {
                val others = query(
                    "SELECT COUNT(*) FROM subscription WHERE uid = ? AND id != ?",
                    arrayOf(old.uid, s.id.toString())
                ) { it.getInt(0) }.firstOrNull() ?: 0
                if (others == 0) {
                    db.execSQL("UPDATE cache SET uid = ? WHERE uid = ?", arrayOf<Any>(s.uid, old.uid))
                }
            }
            s.id
        }
    }

    fun deleteSub(id: Long) = synchronized(writeLock) {
        val db = writableDatabase
        val sub = subscription(id) ?: return@synchronized
        db.delete("subscription", "id = ?", arrayOf(id.toString()))
        val others = query(
            "SELECT COUNT(*) FROM subscription WHERE uid = ?",
            arrayOf(sub.uid)
        ) { it.getInt(0) }.firstOrNull() ?: 0
        if (others == 0) {
            db.delete("cache", "uid = ?", arrayOf(sub.uid))
            val configs = configs()
            configs.forEach { cfg ->
                val parts = cfg.dataSource.split(',').map { it.trim() }.filter { it.isNotEmpty() && it != sub.uid }
                if (parts.size != cfg.dataSource.split(',').count { it.trim().isNotEmpty() }) {
                    val values = ContentValues().apply {
                        put("data_source", parts.joinToString(","))
                        if (parts.isEmpty()) put("enabled", 0)
                    }
                    db.update("config", values, "id = ?", arrayOf(cfg.id.toString()))
                }
            }
        }
    }

    fun touchSubFetch(id: Long) = synchronized(writeLock) {
        writableDatabase.execSQL(
            "UPDATE subscription SET last_fetch_at = ?, updated_at = ? WHERE id = ?",
            arrayOf<Any>(System.currentTimeMillis() / 1000, System.currentTimeMillis() / 1000, id)
        )
    }

    // ------------------------------------------------------------------ cache

    fun cacheHosts(uid: String): List<String> =
        query("SELECT DISTINCT host FROM cache WHERE uid = ?", arrayOf(uid)) { it.getString(0) }

    fun existingCacheHosts(hosts: List<String>): Set<String> {
        val result = HashSet<String>()
        hosts.distinct().chunked(400).forEach { chunk ->
            val placeholders = chunk.joinToString(",") { "?" }
            query("SELECT host FROM cache WHERE host IN ($placeholders)", chunk.toTypedArray()) {
                result.add(it.getString(0))
            }
        }
        return result
    }

    fun upsertCacheBatch(uid: String, rows: List<CachedRow>): Int {
        if (rows.isEmpty()) return 0
        var inserted = 0
        synchronized(writeLock) {
            val db = writableDatabase
            val now = System.currentTimeMillis() / 1000
            db.beginTransaction()
            try {
                rows.forEach { row ->
                    val values = ContentValues().apply {
                        put("uid", uid)
                        put("host", row.host)
                        put("active", 0)
                        put("status", 1)
                        put("created_at", now)
                        put("updated_at", now)
                    }
                    if (db.insertWithOnConflict("cache", null, values, SQLiteDatabase.CONFLICT_IGNORE) != -1L) inserted++
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
        return inserted
    }

    fun markCacheActive(hosts: List<String>) {
        if (hosts.isEmpty()) return
        synchronized(writeLock) {
            val db = writableDatabase
            hosts.chunked(400).forEach { chunk ->
                val placeholders = chunk.joinToString(",") { "?" }
                db.execSQL(
                    "UPDATE cache SET active = 1 WHERE host IN ($placeholders)",
                    chunk.toTypedArray()
                )
            }
        }
    }

    fun updateCacheStatus(id: Long, status: Int) = synchronized(writeLock) {
        writableDatabase.execSQL(
            "UPDATE cache SET status = ?, updated_at = ? WHERE id = ?",
            arrayOf<Any>(status, System.currentTimeMillis() / 1000, id)
        )
    }

    fun cachePage(
        orphanOnly: Boolean,
        page: Int,
        pageSize: Int = 50,
        keyword: String = "",
    ): Pair<List<CachedEntry>, Int> {
        val where = StringBuilder(if (orphanOnly) " WHERE active = 0" else " WHERE 1 = 1")
        val args = ArrayList<String>()
        if (keyword.isNotBlank()) {
            where.append(" AND (host LIKE ? OR uid LIKE ?)")
            args.add("%$keyword%")
            args.add("%$keyword%")
        }
        val total = query("SELECT COUNT(*) FROM cache$where", args.toTypedArray()) { it.getInt(0) }.firstOrNull() ?: 0
        val offset = (page - 1) * pageSize
        val items = query(
            "SELECT id,uid,host,active,status,created_at,updated_at FROM cache$where " +
                "ORDER BY uid, id DESC LIMIT $pageSize OFFSET $offset",
            args.toTypedArray()
        ) { cacheFrom(it) }
        return items to total
    }

    fun deleteCache(ids: List<Long>) {
        if (ids.isEmpty()) return
        synchronized(writeLock) {
            val db = writableDatabase
            ids.chunked(400).forEach { chunk ->
                db.delete("cache", "id IN (${chunk.joinToString(",")})", null)
            }
        }
    }

    fun deleteCacheByUid(uid: String) = synchronized(writeLock) {
        writableDatabase.delete("cache", "uid = ?", arrayOf(uid))
        Unit
    }

    fun clearOrphans(): Int = synchronized(writeLock) {
        writableDatabase.delete("cache", "active = 0", null)
    }

    // ------------------------------------------------------------------- host

    fun hostExistsSet(hosts: List<String>): Set<String> {
        val result = HashSet<String>()
        hosts.distinct().chunked(400).forEach { chunk ->
            val placeholders = chunk.joinToString(",") { "?" }
            query("SELECT DISTINCT host FROM host WHERE host IN ($placeholders)", chunk.toTypedArray()) {
                result.add(it.getString(0))
            }
        }
        return result
    }

    fun hostPage(
        region: String,
        page: Int,
        pageSize: Int = 50,
        operatorName: String = "",
        protocol: String = "",
        keyword: String = "",
    ): Pair<List<HostItem>, Int> {
        val where = StringBuilder(" WHERE 1 = 1")
        val args = ArrayList<String>()
        if (region.isNotEmpty()) {
            where.append(" AND region = ?")
            args.add(region)
        }
        if (operatorName.isNotEmpty()) {
            where.append(" AND operator = ?")
            args.add(operatorName)
        }
        if (protocol.isNotEmpty()) {
            where.append(" AND protocol = ?")
            args.add(protocol)
        }
        if (keyword.isNotBlank()) {
            where.append(" AND (host LIKE ? OR channel_name LIKE ? OR target LIKE ?)")
            args.add("%$keyword%")
            args.add("%$keyword%")
            args.add("%$keyword%")
        }
        val total = query("SELECT COUNT(*) FROM host$where", args.toTypedArray()) { it.getInt(0) }.firstOrNull() ?: 0
        val offset = (page - 1) * pageSize
        val items = query(
            "SELECT id,host,ip,port,uid,region,operator,delay,protocol,target," +
                "channel_name,created_at,updated_at FROM host$where ORDER BY created_at DESC, id DESC " +
                "LIMIT $pageSize OFFSET $offset",
            args.toTypedArray()
        ) { hostFrom(it) }
        return items to total
    }

    /** 主机池中已有的运营商（用于筛选下拉）。 */
    fun hostOperators(): List<String> = query(
        "SELECT DISTINCT operator FROM host WHERE operator <> '' ORDER BY operator"
    ) { it.getString(0) }

    fun allHosts(): List<HostItem> = query(
        "SELECT id,host,ip,port,uid,region,operator,delay,protocol,target," +
            "channel_name,created_at,updated_at FROM host ORDER BY id"
    ) { hostFrom(it) }

    fun upsertHostBatch(rows: List<HostItem>): Int {
        if (rows.isEmpty()) return 0
        var inserted = 0
        synchronized(writeLock) {
            val db = writableDatabase
            db.beginTransaction()
            try {
                rows.forEach { r ->
                    val values = ContentValues().apply {
                        put("host", r.host)
                        put("ip", r.ip)
                        put("port", r.port)
                        put("uid", r.uid)
                        put("region", r.region)
                        put("operator", r.operator)
                        put("delay", r.delay)
                        put("protocol", r.protocol)
                        put("target", r.target)
                        put("channel_name", r.channelName)
                        put("created_at", r.createdAt)
                        put("updated_at", r.updatedAt)
                    }
                    val id = db.insertWithOnConflict("host", null, values, SQLiteDatabase.CONFLICT_IGNORE)
                    if (id == -1L) {
                        db.update(
                            "host",
                            ContentValues().apply {
                                put("delay", r.delay)
                                put("updated_at", r.updatedAt)
                            },
                            "host = ? AND target = ? AND channel_name = ?",
                            arrayOf(r.host, r.target, r.channelName)
                        )
                    } else {
                        inserted++
                    }
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
        return inserted
    }

    fun deleteHost(id: Long): Boolean = synchronized(writeLock) {
        val db = writableDatabase
        val host = query("SELECT host FROM host WHERE id = ?", arrayOf(id.toString())) { it.getString(0) }
            .firstOrNull() ?: return@synchronized false
        db.delete("host", "id = ?", arrayOf(id.toString()))
        val remaining = query("SELECT COUNT(*) FROM host WHERE host = ?", arrayOf(host)) { it.getInt(0) }
            .firstOrNull() ?: 0
        if (remaining == 0) db.delete("cache", "host = ?", arrayOf(host))
        true
    }

    fun deleteHosts(ids: List<Long>) {
        ids.forEach { deleteHost(it) }
    }

    fun updateHostDelay(id: Long, delay: Int) = synchronized(writeLock) {
        writableDatabase.execSQL(
            "UPDATE host SET delay = ?, updated_at = ? WHERE id = ?",
            arrayOf<Any>(delay, System.currentTimeMillis() / 1000, id)
        )
    }

    // ----------------------------------------------------------------- counts

    fun counts(): Counts {
        fun count(sql: String): Int = query(sql) { it.getInt(0) }.firstOrNull() ?: 0
        return Counts(
            hosts = count("SELECT COUNT(*) FROM host"),
            cache = count("SELECT COUNT(*) FROM cache"),
            orphans = count("SELECT COUNT(*) FROM cache WHERE active = 0"),
            subs = count("SELECT COUNT(*) FROM subscription"),
            configs = count("SELECT COUNT(*) FROM config"),
        )
    }
}
