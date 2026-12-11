# UDPXY Scanner App · 现状交互与设计说明

> 本文件描述当前 App **已实现**的界面与交互口径，与代码一一对应，不是待办方案；文中每一项都能在对应源码里找到实现。
>
> 范围：`app/src/main/java/com/udpxyscanner/app` 下的 Compose 界面、交互与 `Reporter` 上报（本文件位于 Android 工程根目录，源码路径均相对工程根）。`data/` 层的 ScanEngine、LocalDb、实体模型、扫描/拉取/复测规则、网络与并发参数不在本文档变更范围。
>
> 代码索引：`AppRoot.kt`（导航 / 状态保留 / 浮层 / 退出返回）、`HomeScreen.kt`、`ConfigsScreen.kt`、`SubscriptionsScreen.kt`、`HostsScreen.kt`、`SettingsScreen.kt`、`ReportScreen.kt`、`LogsDialog.kt`、`Common.kt`（公共组件与弹层）、`Theme.kt`（色板 / 字号 / 形状）、`Reporter.kt`（GitHub 上报）、`LocalDb.kt`（本机配置与上报记录）。

---

## 一、产品定位与核心对象

纯本地运行的直播源扫描与管理工具：在手机内拉取订阅、按配置扫描 UDPXY 主机、测延迟、沉淀可用播放源；数据存 SQLite，不依赖服务器。

| 对象 | 对应实体 | 含义 | 关键字段 |
|------|----------|------|----------|
| 扫描配置 | ScanConfig | 一条扫描模板：扫哪个频道/地址、哪个地区/运营商、取自哪些订阅、是否启用 | name、targetName、targetAddress、region、operator、dataSource、enabled、运行状态 |
| 订阅源 | SubItem | 一组直播源的来源（API/JSON 或文本/m3u），可拉取、可排队 | name、uid、url、type、enabled、lastFetchAt、拉取进度 |
| 主机池 | HostItem | 扫描验证通过、可播放的主机 | host、channelName、target、protocol、region、operator、delay、updatedAt、playUrl |
| 游离主机 | CachedEntry | 订阅里拉到、但未被扫描采用的主机，可复测后转正或清理 | host、uid、status（在线/离线/未检测） |
| 统计 | Counts | 主机数、游离数、订阅数、配置数、缓存总数 | hosts、orphans、subs、configs、cache |

引擎能力（交互只能触发，不能改其规则）：跑配置扫描、停止扫描/停止单配置、取消排队；拉取订阅、停止单订阅/全部、取消订阅排队；批量复测；单主机测延迟；游离主机健康检测；主机归一化。运行态通过 `scanState`、`subRuns`、`subsRunning`、`subQueuedIds`、`scanQueuedIds` 等状态流驱动界面刷新。

---

## 二、信息架构与页面层级

5 Tab 扁平结构，无独立 Push 栈；新建/编辑、日志、上报配置以全屏覆盖页进入，选择与操作走底部 Sheet。层级从底到顶：

1. **5 Tab 内容**：概览 / 扫描 / 订阅 / 主机 / 设置；`AppRoot` 用 `rememberSaveableStateHolder` + `SaveableStateProvider` 按 Tab 保留各屏组合与筛选、分段状态。
2. **底部悬浮胶囊 TabBar**：编辑器、日志页、上报配置页打开时隐藏。
3. **全屏覆盖页**：配置/订阅编辑器、运行日志 `LogsPage`、上报配置 `ReportConfigPage`。
4. **弹层**：Action Sheet、Select Sheet（`SheetHostLayer`，铺在全屏页之上）。
5. **HUD 提示浮层**：`IosSnackbarHost`，在所有页面与弹层最上层，保证提示不被盖住。

导航关系：

```
概览 ──点击统计块──▶ 对应 Tab（主机块定位到 可用/游离 分段）
概览 / 设置 ──▶ 运行日志全屏页
设置 ──▶ 数据上报配置全屏页
列表卡片点按 ──▶ Action Sheet
表单选择字段 ──▶ 底部 Select Sheet
危险操作 ──▶ 确认 Dialog
```

返回与退出：

- `BackHandler` 仅在编辑器、日志页、上报页、弹层都关闭时接管：第一次弹 Toast「再按一次退出应用」，2 秒内再按一次才退出 App；编辑器、日志页、上报页各自的 `BackHandler` 负责关闭本页。
- Tab 选中项与主机分段状态用 `rememberSaveable` 保留；主机分段（可用/游离）状态提到根节点，从概览卡片跳转后仍停留在目标分段，跨 Tab 不丢。

---

## 三、逐屏现状

### 3.1 概览（HomeScreen）

- **统计 2×2 卡片**：可用主机（蓝 · Dns）、游离主机（橙 · CloudQueue）、订阅源（绿 · RssFeed）、扫描配置（紫 · TravelExplore）；整格可点，跳到对应 Tab（主机卡跳到对应分段）；数据未加载时显示「—」；统计每 2 秒轮询一次。
- **任务卡**：仅在扫描或订阅拉取时出现。标题 + 配置/订阅名、百分比、`阶段 · 已完成/总数 · 剩余 N`、3dp 进度条；无总数时显示阶段文案，拉取任务显示「正在处理 N 个订阅」。
- **快捷操作**：扫描全部（主按钮）↔ 进行中替换为停止扫描；拉取全部（绿主按钮）↔ 停止拉取。没有启用配置时提示「没有启用的扫描配置」，没有可拉订阅时提示「没有可拉取的订阅」。
- **最近日志**：最近 3 条，等宽字体，按级别着色（错误红 / 警告橙 / 成功绿 / 其他二级灰）；空态「暂无日志」；底部「查看全部日志」进入日志全屏页。

### 3.2 扫描配置（ConfigsScreen）

- **卡片**：配置名 + 状态徽章（扫描中 / 排队中 / 已启用 / 已停用）；频道名 + 目标地址；地区 / 运营商；数据源与创建时间。
- **操作（Action Sheet）**，顺序固定为：停止扫描 → 取消排队 → 开始扫描 → 编辑配置 → 删除配置（红色置底）。进行中隐藏编辑与删除；排队中显示取消排队。
- **编辑器字段**：名称、数据源（多选 Sheet，不选 = 全部启用订阅）、地区（单选 Sheet）、运营商（单选 Sheet）、频道名称、播放目标地址、启用 Switch。
- **编辑器**：全屏表单，顶部取消 / 保存。校验：名称、运营商、频道名、目标地址均必填，保存按钮随校验启停；未保存改动时点取消或系统返回，先弹「放弃修改？」确认（放弃 / 继续编辑），无改动才关闭编辑器。

### 3.3 订阅（SubscriptionsScreen）

- **卡片**：状态徽章、uid 小标签；URL 或「纯推送型订阅（无 URL）」；类型 · 上次拉取时间；拉取中行内进度。
- **操作（Action Sheet）**：停止拉取 → 取消排队 → 开始拉取 → 编辑订阅 → 删除订阅（红色置底，拉取中隐藏删除）；纯推送型（URL 空）不显示「开始拉取」。
- **编辑器字段**：名称、来源标识 uid、订阅地址（留空 = 纯推送型）、格式 Segmented（API / JSON · 文本 / m3u）、启用 Switch。
- **编辑器**：全屏表单；校验：名称、uid 必填；同样带未保存离开确认。

### 3.4 主机（HostsScreen，可用 / 游离分段）

- **分段控件**：`可用主机 N` / `游离主机 N`；分段状态与概览跳转联动。
- **过滤**：搜索框常驻（300ms 防抖刷新，可搜 IP / 频道 / 播放地址）；地区、运营商 Pill 横向滚动；有过滤时出现「重置」；游离分段隐藏地区/运营商 Pill。
- **可用主机卡片**：第一行 IP（等宽半粗）+ 延迟徽章（正常灰底灰字，失败红浅底红字）；第二行频道名加粗 + target 等宽灰；第三行地区 / 运营商；第四行更新时间（三级灰）。
- **游离主机卡片**：主机地址 + `uid · 在线/离线/未检测`；右侧「检测」文字按钮 + 删除图标；忙碌时转圈。
- **可用主机操作（Action Sheet）**：测延迟、复制全部信息、删除主机；**游离主机操作**：检测、删除。
- **批量清理**：游离清空走主机页头部红色入口 → 确认 Dialog（标明条数、不可恢复）。头部「复测」对全部主机批量复测，忙碌期禁用；单主机在 Action Sheet 里「测延迟」，行内转圈，完成更新延迟徽章，失败标红。

### 3.5 设置（SettingsScreen）

- **扫描参数分组**：并发数 20–64（默认 30）、请求超时 2–10 秒（默认 5）、配置间隔 3–10 秒（默认 3），每行标题 + 当前值 + Slider。参数改完不立即入库，点底部「保存参数」后写入本机并弹「参数已保存」。
- **数据上报分组**：一行入口（副标题「GitHub 仓库、Token 与主机上报」），进入上报配置全屏页。
- **关于分组**：版本 v0.0.1，说明「纯本地运行：SQLite 本地存储，无需服务器」；运行日志入口。
- 游离主机清理在主机页头部，不在设置页。

### 3.6 数据上报（ReportConfigPage + Reporter）

- **页面**：从设置「数据上报」进入的独立全屏页，标题「数据上报」、副标题「GitHub 仓库与 Token 保存在本机」、右上关闭按钮。
- **配置区**：
  - 上次上报：`时间 · 结果`，未上报显示「尚未上报」；Reporter 内存状态优先，本机数据库记录兜底，退出页面后重进可恢复「上报中 / 上次时间与结果」。
  - GitHub 仓库输入（`owner/repo`）；GitHub Token 输入（有 Contents 读写权限，仅保存在本设备）。
  - 「保存配置」次按钮：只把仓库与 Token 存本机，不触发上报。
  - 「立即上报」主按钮：上报中显示「上报中…」并禁用，防止重复提交。
- **本地校验**（不写上报记录）：Token 为空提示「未填写 GitHub Token」；仓库格式不是 `owner/repo` 提示格式错误；上报中提示「正在上报中，请勿重复提交」。
- **上报口径**：只上报主机记录，按「地区 + 运营商」分组，每组一个 JSON，路径 `data/{省份拼音}-{运营商code}.json`（如 `shanxi-telecom.json`；陕西 `shaanxi` 与山西 `shanxi` 区分；运营商：电信 `telecom`、联通 `unicom`、移动 `mobile`；未匹配地区用 `region-other`、运营商用 `other`）。
- **JSON 内容**：每条主机只带 `host`、`region`、`operator`、`channelName`、`target`、`createdAt`、`updatedAt`；文件头含 `region`、`operator`、`exportedAt`、`count`、`hosts`。这些 JSON 供最终 H5 网页使用，PC 端不依赖。
- **索引文件** `data/index.json`：本次上报的清单与统计——`exportedAt`、`totalHosts`、`totalGroups`、`groups` 数组（每项 `slug`、`region`、`operator`、`operatorCode`、`count`、`file`），按 slug 排序；H5 先读索引，再按 `file` 加载对应分组数据。
- **提交方式**：走 Git Data API——本次所有分组文件各自建 blob，合成一棵新目录树，**一次上报只产生一个 commit** 更新到默认分支；本次已无主机记录的旧分组 JSON 在同一 commit 中删除（仅删除 `data/` 前缀下的文件；基线目录树读不到时安全保留、不误删）；引用在上报期间被移动时，最多重新取基线整批提交一次；主机池为空时返回「没有可上报的主机」。
- **结果与记录**：成功/失败由 `Reporter.pushEvent` 送到根节点弹 HUD（成功「上报成功」，失败「上报失败：原因」）；完成时间与结果写入本机库；Token 只存本设备，不复用 PC 本地推送的 key。网络超时：连接 10 秒、读取 15 秒。

### 3.7 运行日志（LogsPage）

- 全屏覆盖页；标题「运行日志」+ 副标题「N 条 · 含时间与级别」；右上清空日志、关闭按钮。
- 列表倒序（最新在上）；级别色：错误 E 红、警告 W 橙、成功 S 绿、调试 D 三级灰、其他二级灰；空态「暂无日志」。

---

## 四、通用交互口径

- **点按反馈**：卡片/按钮走 `iosPress`（按到 0.97–1.0 透明度，松弛起弹）；`iosClickable` 不使用 Material 涟漪。
- **Action Sheet**：标题为记录名，`SheetDetailRow` 展示地区、运营商、目标、数据源等信息；操作顺序固定为 进行态动作 → 常规操作 → 红色危险操作置底（`destructive = true`）。
- **Select Sheet**：单选带对勾、点选即关闭；多选勾选不离，底部「完成」按钮关闭。
- **确认 Dialog**：居中，标题 + 说明 + 取消 + 红色确认；确认文案用动宾结构（「删除主机」「清空游离」），不用「确定」。
- **提示反馈（HUD 浮层）**：顶层胶囊浮层，深色底 `#E61C1C1E`、白字、底部居中偏上（距底 92dp）、圆角 14dp；显示 3 秒后自动消失；计时被取消（连续提示、页面切换、组合重启）时 `finally` 兜底复位隐藏，避免常驻；失败反馈带原因；浮层不长驻、不阻断操作。事件统一在 `AppRoot` 收集：`ScanEngine.scanEvent`、`ScanEngine.subEvent`、`Reporter.pushEvent`——非当前 Tab 的页面不在组合中，挂在各页会收不到，所以一律挂顶层。
- **键盘**：点输入框以外的空白处，清焦点并收键盘；点按钮/行等子控件由其自身 clickable 消费，不重复触发；选择类字段点击直接弹 Sheet，不弹键盘；表单按 `imePadding` 避让键盘。
- **空态 / 加载 / 错误**：空态为灰色图标 + 两行提示（标题说结果，副行说怎么产生）；加载用居中转圈；操作失败用浮层说明原因（连接失败 / 超时 / 无可用配置等），不弹阻断 Dialog。
- **无障碍**：图标按钮带 `contentDescription`；触摸目标 ≥ 44×44；颜色不单承载信息（徽章另带文字）。

---

## 五、视觉基线（Theme.kt / Common.kt）

- **主题**：跟随系统深浅色；新增颜色一律走 `Ios` 语义色，不写死 hex，保证深色下对比度达标。
- **色板**：主色 `#007AFF`（深色 `#0A84FF`）、成功 `#34C759`（深色 `#30D158`）、警告 `#FF9500`、危险 `#FF3B30`（深色 `#FF453A`）；辅助紫 `#AF52DE`、青 `#5AC8FA`；页面底 `#F2F2F7`（深色黑）、卡片白（深色 `#1C1C1E`）、分隔线 `#C6C6C8`、二级灰 `#8A8A8E`。
- **字号阶梯**（iOS 文字样式，字号/行高）：34/41、28/34、22/28、20/25、17/22（半粗）、15/20、13/18、12/16、11/13。
- **形状**：基础圆角 6 / 8 / 10 / 14 / 20 dp；任务卡圆角 16；底部胶囊 TabBar 圆角 30、高 60、阴影 10、半透明磨砂背景 + 1dp 细边框（Android 无系统级毛玻璃，用半透明色模拟）。
- **TabBar 激活色**：概览 / 设置用主色蓝，扫描紫，订阅绿，主机蓝；图标 23dp、文字 10sp。
- **公共组件清单**（`Common.kt`）：`ScreenHeader`、`IosCard`、`IosGroup`、`IosRow`、`IosDivider`、`IosTextField`、`IosPickerField`、`IosSlider`、`IosSwitch`、`IosSegmented`、`IosPrimaryButton`、`IosSecondaryButton`、`IosIconButton`、`IosIconBadge`、`StatCard`、`Pill`、`InfoLine`、`SheetDetailRow`、`IosActionSheet`、`ConfirmDialog`、`IosSelectSheet`、`IosSearchField`、`SectionTitle`、`EmptyHint`、`IosLoading`、`FormPageHeader`、`FormContentScroll`。

---

## 六、不在变更范围

- `data/` 引擎与数据库、扫描/拉取/复测规则、实体字段、网络与并发参数。

---

## 七、构建与运行现状约束

- 工程无 Gradle Wrapper 脚本；使用系统 Gradle 8.14，在工程根目录执行 `:app:assembleDebug`；产物 `app/build/outputs/apk/debug/app-debug.apk`。
- 上报写入依赖 GitHub Git Data API 与有效 Token；本机不缓存远端文件，每次上报基于默认分支最新提交构建目录树。
