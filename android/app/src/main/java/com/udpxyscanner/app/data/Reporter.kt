package com.udpxyscanner.app.data

import android.util.Base64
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
 * 主机数据上报到 GitHub 仓库。
 *
 * - 只上报主机记录，按「地区 + 运营商」分组，每组一个 JSON 文件；
 * - 文件名 `{省份拼音}-{运营商英文}.json`，如 `shanxi-telecom.json`，内容即该分组的主机；
 * - 每条主机只带：host、region、operator、channelName、target、createdAt、updatedAt；
 * - 仓库与 Token 由用户在设置里填写，只保存在本机。
 *
 * 写入走 Git Data API：本次要更新的所有文件先各自建成 blob，再合成一棵新目录树、
 * 一次提交（commit）更新到默认分支——**一次上报只产生一个 commit**，而不是每个文件一个提交。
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

    private const val API = "https://api.github.com"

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
    fun check(repoRaw: String, tokenRaw: String): Result? {
        val repo = repoRaw.trim()
        val token = tokenRaw.trim()
        return when {
            token.isBlank() -> Result(false, "未填写 GitHub Token")
            !repo.contains('/') || repo.startsWith('/') || repo.endsWith('/') ->
                Result(false, "仓库格式应为 owner/repo")
            running -> Result(false, "正在上报中，请勿重复提交")
            else -> null
        }
    }

    /**
     * 后台可等待上报入口：在调用方协程里直接 await，不驱动界面 running 状态、不发 Toast 事件，
     * 也不占用 [running] 防重标志（防重由调用方流水线保证）。persist=true 时把上次上报时间与结果
     * 写入设置，供后台流水线使用。
     */
    suspend fun pushOnce(db: LocalDb, repoRaw: String, tokenRaw: String, persist: Boolean = true): Result {
        val repo = repoRaw.trim()
        val token = tokenRaw.trim()
        val res = try {
            doPush(db, repo, token)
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

    /** 后台开始上报：先保存仓库与 Token，完成后把时间与结果落库并更新 uiState；页面退出不影响。 */
    fun start(db: LocalDb, repoRaw: String, tokenRaw: String) {
        if (check(repoRaw, tokenRaw) != null) return
        val repo = repoRaw.trim()
        val token = tokenRaw.trim()
        running = true
        _uiState.value = _uiState.value.copy(running = true)
        scope.launch {
            var res: Result
            try {
                withContext(LocalDb.DbIo) {
                    db.setSettings(
                        mapOf(
                            LocalDb.KEY_REPORT_REPO to repo,
                            LocalDb.KEY_REPORT_TOKEN to token,
                        )
                    )
                }
                res = pushOnce(db, repo, token, persist = false)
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

    private suspend fun doPush(db: LocalDb, repo: String, token: String): Result {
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

        return withContext(Dispatchers.IO) {
            val branch = fetchDefaultBranch(repo, token)
                ?: return@withContext Result(false, "仓库不存在或鉴权错误")

            // 引用在上报期间被移动（单人使用概率极低）时，重新取基线再整批提交一次
            var lastError = "未知错误"
            repeat(2) { attempt ->
                when (val outcome = commitAll(repo, token, branch, files)) {
                    is CommitOutcome.Ok -> return@withContext Result(true, "已更新 ${groups.size} 个分组文件和索引")
                    is CommitOutcome.Conflict -> lastError = outcome.message
                    is CommitOutcome.Fail -> return@withContext Result(false, outcome.message)
                }
            }
            Result(false, "更新分支失败：$lastError")
        }
    }

    private sealed class CommitOutcome {
        data class Ok(val commitSha: String) : CommitOutcome()
        data class Conflict(val message: String) : CommitOutcome()
        data class Fail(val message: String) : CommitOutcome()
    }

    /** 把本次所有分组文件打包进一个 commit 更新到默认分支。 */
    private fun commitAll(
        repo: String,
        token: String,
        branch: String,
        groups: List<GroupFile>,
    ): CommitOutcome {
        // 1. 取默认分支当前最新提交；404 表示仓库还是空的（还没有任何提交）
        val latestCommit: String?
        run {
            val (code, resp) = http("GET", "$API/repos/$repo/git/ref/heads/$branch", token, null)
            latestCommit = when (code) {
                200 -> obj(resp)?.optJSONObject("object")?.optString("sha").orEmpty().ifBlank { null }
                404 -> null
                else -> return CommitOutcome.Fail("读取分支失败：$code ${extractMessage(resp)}")
            }
        }

        // 2. 取基线目录树（空仓库没有基线树，新建即可）；并列出基线 data/ 下已有的文件
        var oldDataPaths: Set<String> = emptySet()
        val baseTree: String? = latestCommit?.let { commitSha ->
            val (code, resp) = http("GET", "$API/repos/$repo/git/commits/$commitSha", token, null)
            if (code != 200) return CommitOutcome.Fail("读取提交失败：$code ${extractMessage(resp)}")
            val treeSha = obj(resp)?.optJSONObject("tree")?.optString("sha").orEmpty().ifBlank { null }
            oldDataPaths = loadDataPaths(repo, token, treeSha)
            treeSha
        }

        // 3. 每个分组文件建一个 blob
        val blobShas = ArrayList<String>(groups.size)
        for (group in groups) {
            val content = Base64.encodeToString(group.body.toByteArray(StandardCharsets.UTF_8), Base64.NO_WRAP)
            val payload = JSONObject().apply {
                put("content", content)
                put("encoding", "base64")
            }
            val (code, resp) = http("POST", "$API/repos/$repo/git/blobs", token, payload)
            if (code !in 200..201) {
                return CommitOutcome.Fail("${group.label} 上传失败：$code ${extractMessage(resp)}")
            }
            blobShas.add(
                obj(resp)?.optString("sha").orEmpty().ifBlank {
                    return CommitOutcome.Fail("${group.label} 上传失败：未返回 blob 标识")
                }
            )
        }

        // 4. 合成新目录树：本次列出的分组覆盖/新增；本次已无主机记录的旧分组 JSON 用空 SHA 条目标记删除
        val treeEntries = JSONArray()
        groups.forEachIndexed { index, group ->
            treeEntries.put(
                JSONObject().apply {
                    put("path", group.path)
                    put("mode", "100644")
                    put("type", "blob")
                    put("sha", blobShas[index])
                }
            )
        }
        val writePaths = groups.map { it.path }.toSet()
        oldDataPaths.filterNot { it in writePaths }.forEach { oldPath ->
            treeEntries.put(
                JSONObject().apply {
                    put("path", oldPath)
                    put("sha", JSONObject.NULL)
                }
            )
        }
        val treePayload = JSONObject().apply {
            baseTree?.let { put("base_tree", it) }
            put("tree", treeEntries)
        }
        val (treeCode, treeResp) = http("POST", "$API/repos/$repo/git/trees", token, treePayload)
        if (treeCode !in 200..201) {
            return CommitOutcome.Fail("创建目录树失败：$treeCode ${extractMessage(treeResp)}")
        }
        val newTree = obj(treeResp)?.optString("sha").orEmpty().ifBlank {
            return CommitOutcome.Fail("创建目录树失败：未返回树标识")
        }

        // 5. 建一个提交，父提交即基线（空仓库没有父提交）
        val parents = JSONArray().apply { latestCommit?.let { put(it) } }
        val commitPayload = JSONObject().apply {
            put("message", "update ${groups.size} report file(s)")
            put("tree", newTree)
            put("parents", parents)
        }
        val (commitCode, commitResp) = http("POST", "$API/repos/$repo/git/commits", token, commitPayload)
        if (commitCode !in 200..201) {
            return CommitOutcome.Fail("创建提交失败：$commitCode ${extractMessage(commitResp)}")
        }
        val newCommit = obj(commitResp)?.optString("sha").orEmpty().ifBlank {
            return CommitOutcome.Fail("创建提交失败：未返回提交标识")
        }

        // 6. 把分支指向新提交；空仓库首次需要新建引用
        if (latestCommit != null) {
            val (code, resp) = http(
                "PATCH",
                "$API/repos/$repo/git/refs/heads/$branch",
                token,
                JSONObject().apply { put("sha", newCommit); put("force", true) },
            )
            return when (code) {
                200, 201 -> CommitOutcome.Ok(newCommit)
                409, 422 -> CommitOutcome.Conflict("引用已变更：$code ${extractMessage(resp)}")
                else -> CommitOutcome.Fail("更新分支失败：$code ${extractMessage(resp)}")
            }
        }
        val (code, resp) = http(
            "POST",
            "$API/repos/$repo/git/refs",
            token,
            JSONObject().apply { put("ref", "refs/heads/$branch"); put("sha", newCommit) },
        )
        return if (code in 200..201) {
            CommitOutcome.Ok(newCommit)
        } else {
            CommitOutcome.Fail("创建分支失败：$code ${extractMessage(resp)}")
        }
    }

    /** 列基线目录树里 data/ 前缀下已有的 blob 文件路径；读不到返回空集合（本次不删旧文件，安全降级）。 */
    private fun loadDataPaths(repo: String, token: String, treeSha: String?): Set<String> {
        if (treeSha.isNullOrBlank()) return emptySet()
        val (code, resp) = http("GET", "$API/repos/$repo/git/trees/$treeSha?recursive=1", token, null)
        if (code != 200) return emptySet()
        val arr = obj(resp)?.optJSONArray("tree") ?: return emptySet()
        val out = HashSet<String>()
        for (i in 0 until arr.length()) {
            val entry = arr.optJSONObject(i) ?: continue
            val path = entry.optString("path")
            if (entry.optString("type") == "blob" && path.startsWith("data/")) out.add(path)
        }
        return out
    }

    /** 取仓库默认分支名；仓库不存在、无权限或网络错误返回 null。 */
    private fun fetchDefaultBranch(repo: String, token: String): String? {
        val (code, resp) = http("GET", "$API/repos/$repo", token, null)
        if (code != 200) return null
        return obj(resp)?.optString("default_branch").orEmpty().ifBlank { null }
    }

    private fun http(method: String, url: String, token: String, body: JSONObject?): Pair<Int, String> {
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = 10000
                readTimeout = 15000
                setRequestProperty("Authorization", "token $token")
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "udpxy-scanner-app")
            }
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                conn.outputStream.use { it.write(body.toString().toByteArray(StandardCharsets.UTF_8)) }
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
