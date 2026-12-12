package com.udpxyscanner.app.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets

/**
 * 主机数据上报：App 只把聚合好的分组 JSON 与索引清单一次性 POST 到自建 Cloudflare Worker，
 * 由 Worker 再去调 GitHub 完成 blob / 树 / 提交 / 推分支。GitHub 仓库与 Token 只保存在 Worker 侧，
 * 不下发到 App；App 本地只存 Worker 接口地址与接口密钥。
 *
 * - 只上报主机记录，按「地区 + 运营商」分组，每组一个 JSON 文件；
 * - 文件名 `{省份拼音}-{运营商英文}.json`，如 `shanxi-telecom.json`，内容即该分组的主机；
 * - 每条主机只带：host、region、operator、channelName、target、createdAt、updatedAt；
 * - 旧分组的基线对比与删除、Git Data 调用都在 Worker 完成。
 */
object Reporter {

    data class Result(val ok: Boolean, val message: String)

    /** 上报页可观察状态：Reporter 用独立协程跑上报，退出页面不中断，重进可恢复显示。 */
    data class UiState(val running: Boolean = false, val lastAt: Long = 0L, val lastResult: String = "")

    /** 一次性结果事件：后台上报完成时发出，供顶层弹 Toast；消费后置空。 */
    data class PushEvent(val ok: Boolean, val message: String, val at: Long)

    private data class GroupFile(
        val path: String,
        val body: String,
        val label: String,
        val slug: String = "",
        val region: String = "",
        val operator: String = "",
        val operatorCode: String = "",
        val count: Int = 0,
    )

    /** 脱离页面生命周期的后台协程：退出上报页不会取消正在进行的上报。 */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** 上报进行中标志：防止重复提交。 */
    @Volatile
    private var running = false

    private val _uiState = MutableStateFlow(UiState())
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()

    val pushEvent = MutableStateFlow<PushEvent?>(null)

    /** 中文省份名 → 拼音 slug（陕西 shaanxi 与山西 shanxi 区分）。 */
    private val REGION_PINYIN = mapOf(
        "北京" to "beijing", "天津" to "tianjin", "河北" to "hebei", "山西" to "shanxi",
        "内蒙古" to "neimenggu", "辽宁" to "liaoning", "吉林" to "jilin", "黑龙江" to "heilongjiang",
        "上海" to "shanghai", "江苏" to "jiangsu", "浙江" to "zhejiang", "安徽" to "anhui",
        "福建" to "fujian", "江西" to "jiangxi", "山东" to "shandong", "河南" to "henan",
        "湖北" to "hubei", "湖南" to "hunan", "广东" to "guangdong", "广西" to "guangxi",
        "海南" to "hainan", "重庆" to "chongqing", "四川" to "sichuan", "贵州" to "guizhou",
        "云南" to "yunnan", "西藏" to "xizang", "陕西" to "shaanxi", "甘肃" to "gansu",
        "青海" to "qinghai", "宁夏" to "ningxia", "新疆" to "xinjiang",
    )

    /** 运营商全称 → 英文 code。 */
    private val OPERATOR_CODE = mapOf(
        "中国电信" to "telecom",
        "中国联通" to "unicom",
        "中国移动" to "mobile",
    )

    /** 同步校验：返回 null 表示通过；否则返回带说明的失败结果（不写上报记录）。 */
    fun check(endpointRaw: String, secretRaw: String): Result? {
        val endpoint = endpointRaw.trim()
        val secret = secretRaw.trim()
        return when {
            endpoint.isBlank() -> Result(false, "未填写上报接口地址")
            !endpoint.startsWith("http://") && !endpoint.startsWith("https://") ->
                Result(false, "接口地址需以 http:// 或 https:// 开头")
            secret.isBlank() -> Result(false, "未填写接口密钥")
            running -> Result(false, "正在上报中，请勿重复提交")
            else -> null
        }
    }

    /**
     * 后台可等待上报入口：在调用方协程里直接 await，不驱动界面 running 状态、不发 Toast 事件，
     * 也不占用 [running] 防重标志（防重由调用方流水线保证）。persist=true 时把上次上报时间与结果
     * 写入设置，供后台流水线使用。
     */
    suspend fun pushOnce(db: LocalDb, endpointRaw: String, secretRaw: String, persist: Boolean = true): Result {
        val endpoint = endpointRaw.trim()
        val secret = secretRaw.trim()
        val res = try {
            doPush(db, endpoint, secret)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.e("主机上报异常：${e.message}")
            Result(false, "上报异常：${e.message ?: "未知错误"}")
        }
        if (persist) {
            val now = System.currentTimeMillis() / 1000
            val msg = if (res.ok) "成功" else res.message
            try {
                withContext(LocalDb.DbIo) {
                    db.setSettings(
                        mapOf(
                            LocalDb.KEY_REPORT_LAST_AT to now.toString(),
                            LocalDb.KEY_REPORT_RESULT to msg,
                        )
                    )
                }
            } catch (e: Exception) {
                AppLog.w("写上报记录失败：${e.message}")
            }
        }
        return res
    }

    /** 后台开始上报：先保存接口地址与密钥，完成后把时间与结果落库并更新 uiState；页面退出不影响。 */
    fun start(db: LocalDb, endpointRaw: String, secretRaw: String) {
        if (check(endpointRaw, secretRaw) != null) return
        val endpoint = endpointRaw.trim()
        val secret = secretRaw.trim()
        running = true
        _uiState.value = _uiState.value.copy(running = true)
        scope.launch {
            var res: Result
            try {
                withContext(LocalDb.DbIo) {
                    db.setSettings(
                        mapOf(
                            LocalDb.KEY_REPORT_ENDPOINT to endpoint,
                            LocalDb.KEY_REPORT_SECRET to secret,
                        )
                    )
                }
                res = pushOnce(db, endpoint, secret, persist = false)
            } catch (e: kotlinx.coroutines.CancellationException) {
                running = false
                _uiState.value = _uiState.value.copy(running = false)
                throw e
            } catch (e: Exception) {
                AppLog.e("主机上报异常：${e.message}")
                res = Result(false, "上报异常：${e.message ?: "未知错误"}")
            }
            val now = System.currentTimeMillis() / 1000
            val msg = if (res.ok) "成功" else res.message
            try {
                withContext(LocalDb.DbIo) {
                    db.setSettings(
                        mapOf(
                            LocalDb.KEY_REPORT_LAST_AT to now.toString(),
                            LocalDb.KEY_REPORT_RESULT to msg,
                        )
                    )
                }
            } catch (e: Exception) {
                AppLog.w("写上报记录失败：${e.message}")
            }
            running = false
            _uiState.value = UiState(running = false, lastAt = now, lastResult = msg)
            if (res.ok) AppLog.success("主机上报成功：${res.message}") else AppLog.e("主机上报失败：${res.message}")
            pushEvent.value = PushEvent(res.ok, res.message, now)
        }
    }

    private suspend fun doPush(db: LocalDb, endpoint: String, secret: String): Result {
        val exportedAt = System.currentTimeMillis() / 1000
        val groups = withContext(LocalDb.DbIo) {
            val hosts = db.allHosts()
            if (hosts.isEmpty()) return@withContext null
            hosts.groupBy { it.region to it.operator }.map { (key, list) ->
                val (region, operator) = key
                val opCode = operatorCode(operator)
                val slug = "${regionSlug(region)}-$opCode"
                val arr = JSONArray()
                list.forEach { h ->
                    arr.put(
                        JSONObject().apply {
                            put("host", h.host)
                            put("region", h.region)
                            put("operator", h.operator)
                            put("channelName", h.channelName)
                            put("target", h.target)
                            put("createdAt", h.createdAt)
                            put("updatedAt", h.updatedAt)
                        }
                    )
                }
                val body = JSONObject().apply {
                    put("region", region)
                    put("operator", operator)
                    put("exportedAt", exportedAt)
                    put("count", list.size)
                    put("hosts", arr)
                }
                GroupFile(
                    path = "data/$slug.json",
                    body = body.toString(),
                    label = "$region $operator",
                    slug = slug,
                    region = region,
                    operator = operator,
                    operatorCode = opCode,
                    count = list.size,
                )
            }
        } ?: return Result(false, "没有可上报的主机")

        // 索引清单：本次有哪些地区+运营商分组、各多少主机、对应哪个文件，供 H5 先读索引再按 file 加载分组
        val indexBody = JSONObject().apply {
            put("exportedAt", exportedAt)
            put("totalHosts", groups.sumOf { it.count })
            put("totalGroups", groups.size)
            put("groups", JSONArray().apply {
                groups.sortedBy { it.slug }.forEach { g ->
                    put(JSONObject().apply {
                        put("slug", g.slug)
                        put("region", g.region)
                        put("operator", g.operator)
                        put("operatorCode", g.operatorCode)
                        put("count", g.count)
                        put("file", g.path)
                    })
                }
            })
        }
        val indexFile = GroupFile(path = "data/index.json", body = indexBody.toString(), label = "index")
        val files = groups + indexFile

        val payload = JSONObject().apply {
            put("exportedAt", exportedAt)
            put("files", JSONArray().apply {
                files.forEach { f ->
                    put(JSONObject().apply {
                        put("path", f.path)
                        put("body", f.body)
                    })
                }
            })
        }

        val (code, resp) = postJson(endpoint, secret, payload)
        if (code !in 200..299) {
            return Result(false, "上报失败：$code ${extractMessage(resp)}")
        }
        val obj = obj(resp)
        val ok = obj?.optBoolean("ok", true) ?: true
        val msg = obj?.optString("message").orEmpty()
        return if (ok) {
            Result(true, msg.ifBlank { "已更新 ${groups.size} 个分组文件和索引" })
        } else {
            Result(false, msg.ifBlank { "上报服务返回失败" })
        }
    }

    private fun postJson(url: String, secret: String, body: JSONObject): Pair<Int, String> {
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 10000
                readTimeout = 30000
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Accept", "application/json")
                setRequestProperty("X-Api-Key", secret)
                setRequestProperty("User-Agent", "udpxy-scanner-app")
                doOutput = true
                outputStream.use { it.write(body.toString().toByteArray(StandardCharsets.UTF_8)) }
            }
            val code = conn.responseCode
            val text = (if (code < 400) conn.inputStream else conn.errorStream)
                ?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() }.orEmpty()
            return code to text
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            return -1 to (e.message ?: "网络错误")
        } finally {
            conn?.disconnect()
        }
    }

    private fun obj(resp: String): JSONObject? = runCatching { JSONObject(resp) }.getOrNull()

    private fun extractMessage(resp: String): String {
        val msg = obj(resp)?.optString("message").orEmpty()
        return msg.ifBlank { resp.trim().take(80) }
    }

    private fun regionSlug(region: String): String =
        REGION_PINYIN[region.trim()] ?: "region-other"

    private fun operatorCode(operator: String): String =
        OPERATOR_CODE[operator.trim()] ?: "other"
}
