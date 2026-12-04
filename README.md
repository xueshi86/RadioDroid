<p align="center">
  
  <img src="app/src/main/res/drawable-xxxhdpi/ic_launcher.png" alt="RadioDroid Logo" width="96"/>
  
</p>

<h1 align="center">RadioDroid</h1>

<div align="center">
  <b>全球电台收音机 · 离线数据库 · 魔改增强版</b><br/>
  <i>Global Radio Browser · Offline Database · Enhanced Edition</i><br/>
</div>

<div align="center">
  <a href="#中文">中文介绍</a> ·
  <a href="#english">English</a> ·
  <a href="CHANGELOG.md">Changelog</a>
</div>

---

## 中文

> **更新日志**：[CHANGELOG.md](CHANGELOG.md) — 查看完整版本变更记录

### 项目由来

**RadioDroid** 是一款基于 Android 平台的全球电台收音机应用，电台数据来源于 [radio-browser.info](https://www.radio-browser.info/) 社区数据库，收录了全球数万个在线电台。

本项目 Fork 自 [segler-alex/RadioDroid](https://github.com/segler-alex/RadioDroid)（v0.86 版）。原版自 2023 年以来停止维护，且存在多个影响日常使用的 Bug（如中文搜索失效、部分英文搜索无结果等），因此在该版本基础之上进行了深度「魔改」——持续修复问题、优化体验并添加实用功能，形成了当前版本。

### 构建版本说明

本应用提供两种构建变体（Build Flavor）：

| 版本       | 说明                                                                               |
| -------- | -------------------------------------------------------------------------------- |
| **Free** | 无 Google Play Services 依赖，不支持 Chromecast 投屏，不集成 SafetyNet。纯开源构建，适合 F-Droid 或自行构建 |
| **Play** | 集成 Google Play Services，支持 Chromecast 投屏和 SafetyNet 完整性检查，适用于 Google Play 商店分发   |

两个版本的核心功能（收音机播放、离线数据库、搜索等）完全一致，区别仅在于是否包含 Google 专有服务。

### 安装与安全提示

- 请只从本仓库的 [GitHub Releases](https://github.com/xueshi86/RadioDroid/releases) 下载 APK，不要使用第三方站点，以免安装被二次打包的版本。
- 每个 Release 页面都会列出 APK 的 SHA-256 与签名证书 SHA-256。下载后可自行核对：Windows 使用 `certutil -hashfile <文件> SHA256`，macOS/Linux 使用 `shasum -a 256 <文件>`。
- 如果 Google Play 保护机制提示「可能有害」，这是侧载 APK 的扫描误报：点「更多详情」→「仍要安装」即可；安装完成后可在 Play 商店 → Play 保护机制中将该应用标记为「不是有害应用 / 保留」。不需要关闭整个 Play 保护机制。
- **包名变更（v1.16 起）**：安装包标识由 `net.programmierecke.radiodroid2` 改为 `com.xueshi86.radiodroid3`，与上游 RadioDroid 及旧版本完全隔离。升级时请先在旧版「设置 → 本地数据库 → 导出数据库」并「导出设置」，卸载旧版后再安装 v1.16，最后导入数据。
- 卸载或换签名重装前，请先在应用内「设置 → 本地数据库 → 导出数据库」和「导出设置」，避免数据丢失。
- **2027 年起 Android 开发者验证将影响侧载安装/更新**（本应用未在 Google 注册开发者身份），预授权设置与处理方法参见下文英文说明 [Install Notes (Android Developer Verification, 2027)](#install-notes-android-developer-verification-2027)；应用内入口：「设置 → 其他 → 安装政策说明（2027 年起）」。

> **系统版本支持说明**：本应用自 v1.15 起将播放内核由独立版 ExoPlayer 2.x 迁移至 AndroidX Media3，**最低系统要求相应提升为 Android 6.0+**（API 23+），**Android 6.0 以前的版本（Android 5.x 及以下）不再支持**。仍优先支持 **Android 9.0+**（API 28+），在该版本区间获得最佳体验；部分特性（如均衡器实时调节、缓冲表现）在低版本设备上可能存在小幅瑕疵，属预期行为。

### 与官方原版的主要区别

#### 核心架构变更：离线数据库模式

**原版方式**：每次浏览电台列表、搜索、按分类查看等操作，均实时向远在欧洲的 [radio-browser.info](https://www.radio-browser.info/) API 服务器发起网络请求。受服务器地理距离影响，延迟高且连接不稳定，体验较差。

**本版改为本地数据库模式**：

- 首次使用时，用户手动触发全量数据同步，将服务器上的电台数据（约 5 万+ 条目）下载存储到本地 SQLite 数据库（基于 Room 框架）
- 下载采用**多线程并行策略**：根据设备 CPU 核心数、网络延迟动态调整线程数（2-10 线程），多线程分页请求，自动测速后选择最快的 API 服务器
- 之后所有电台浏览、搜索、分类筛选、排序等操作均直接查询本地数据库，**无需网络连接**
- 数据库更新过程中支持**后台执行**（通过 WorkManager 前台服务），可切换到其他 App 继续操作
- 支持**断点续传**：中断的下载任务可在下次恢复继续，无需重新下载
- 提供**增量更新**：基于 `json/stations/lastchange` 端点仅拉取自上次同步以来变更的电台（每次批量 1000 条，uuid 水位 + REPLACE 主库直写），秒级完成、流量消耗极小；可在设置中手动触发，或开启「自动增量更新」（默认关闭；开启后每次启动应用时，若距最后一次更新超过 24 小时则静默同步，可限制仅 Wi-Fi）
- 更新前自动检查网络连通性、电量（<5% 拒绝更新，<20% 警告提示）、存储空间（需 ≥50MB 内部空间）
- 提供**数据库导入/导出**功能，换机或重装时可迁移数据，避免重复下载
- 提供**应用设置导入/导出**：设置 →「备份和恢复」→「应用设置备份」分组内含「导出设置 / 导入设置」两项，可像导入/导出数据库一样单独操作；导出把应用全部设置（排除本地数据库状态缓存、增量更新水位及导航/计数等运行时临时项；包含闹钟设置；并附带 WebDAV 的服务器地址、服务器目录与账号；WebDAV 密码因由设备绑定的 Android Keystore 加密仍不参与导出，换机导入后需重新输入密码）写入 JSON 备份文件，**同时携带我的历史（播放历史）与电台收听统计，但不包含我的收藏**（收藏在「收藏电台备份」分组单独导入导出）；导入时播放历史与本机历史合并（不替换）：同一电台只保留一条记录（本地已有则保留本地较新记录），当前电台数据库中已不存在的电台会被丢弃，合并后最多保留最近 100 个不同电台；收听统计按来源合并：每台设备安装实例对应一个独立来源桶，同一来源取较大值（重复导入同一文件、导入旧备份、同一秒重复导入均不会累积也不回退），不同来源各自保留并合计展示，不覆盖本机数据；其余设置整体替换，写回后刷新收藏/历史缓存、自动重新注册闹钟，并自动重启应用使主题、语言、紧凑模式等设置立即生效
- 提供**收藏电台独立备份**：设置 →「备份和恢复」→「收藏电台备份」分组内含「导出收藏 / 导入收藏」，与收藏页右上角溢出菜单的导入导出完全等价（M3U 播放列表）；导入前可选择「合并」（保留本机全部收藏，仅追加文件中本地没有的电台）或「覆盖」（本机收藏与文件完全一致），取消则不做任何改动；收藏不再包含在应用设置备份文件中
- 提供**统一导出文件名**：收藏 / 电台备注 / 应用设置的默认导出名统一为 `RadioDroid_<类型>_<数量>_<yyyyMMdd_HHmmss>.<扩展名>`，数量即该文件承载的数据条数（收藏电台数、备注条数、设置项数），时间精确到秒；电台数据库文件名与 WebDAV 远端固定文件名保持不变，旧版导出的文件仍可照常导入（Issue #58）
- 提供**电台自定义备注**：可为每台电台添加一条自定义备注（如收听偏好、风格标记），备注随电台显示在列表中并可参与搜索；设置 →「界面」提供显示开关（默认关闭，开启后标准模式卡片显示备注行，紧凑/网格模式始终不显示，勾选紧凑模式时该开关自动禁用）；备注支持本机 JSON 导入/导出（设置 →「备份和恢复」→「电台备注备份」分组），导入时只接受标准 UUID，并跳过当前电台数据库中已不存在的备注（本地数据库为空时不做丢弃），结果分别显示已导入与跳过条数；不混入电台数据库与设置备份；详见「电台自定义备注」章节
- 提供 **WebDAV 备份和恢复**：设置中新增「备份和恢复」子页，配置 WebDAV 服务器（服务器地址、服务器目录、账号、密码四项；密码经 Android Keystore 加密存储，HTTP 地址提示明文风险）后，可将**收藏电台**（M3U）、**离线数据库**（SQLite）、**应用设置**（JSON，远端文件名 `settings.json`）与**电台备注**（JSON，远端文件名 `station_notes.json`）单独备份或选「全部」四者同时备份，并从远端恢复（WebDAV 的设置备份/恢复与本机导入/导出复用同一套代码）；备份文件存放于「服务器地址/服务器目录/」下（目录可留空表示根目录，不存在时上传自动逐级创建 MKCOL）；配置摘要带连通性状态灯（检测中灰色/绿色交替闪烁，成功绿色，失败红色，未配置灰色）；任务进行中在设置页显示，完成后展示收藏/数据库/设置/备注分项结果，设置恢复成功后再提示重启应用；数据库恢复前先下载校验（SQLite 文件头、完整性、表结构）并需前台确认，点「替换」完成本地数据库替换，点「取消」则放弃本次待恢复的数据库（清除记录并删除已下载的临时文件），不会在下次恢复时反复提示，失败自动回滚保留原库
- **镜像服务器级联容错**：最近成功的 API 服务器会被持久化，下次启动优先复用；请求失败自动级联 DNS 镜像列表与官方静态兜底服务器（de1/de2/fi1/at1），成功即回写；级联使用短超时（5s 连接），持久化服务器超过 7 天自动重新测速

**优点**：

| 方面     | 说明                              |
| ------ | ------------------------------- |
| 响应速度   | 所有列表浏览、搜索、筛选均本地 SQLite 查询，毫秒级响应 |
| 离线可用   | 无网络环境下正常浏览电台信息，播放时仅需网络传输音频流     |
| 稳定性    | 不依赖远程 API 可用性，不受服务器故障或网络波动影响    |
| ️ 数据一致 | 搜索结果可复现，列表顺序稳定，不受服务器侧数据变更影响     |
| ⚡ 交互流畅 | 电台切换、列表滚动、实时搜索反馈均流畅无卡顿          |

**缺点**：

| 方面     | 说明                                |
| ------ | --------------------------------- |
| 首次初始化  | 全量下载 5 万+ 电台，耗时约 1-20 分钟（取决于网络质量） |
| 数据时效性  | 增量更新大幅缓解：应用启动时若距上次更新超 24h 自动同步，手动增量秒级完成 |
| 存储空间   | 本地数据库约 50MB                       |
| ️ 更新方式 | 支持手动全量 / 手动增量 / 自动增量（默认关闭，可仅 Wi-Fi）    |

#### 预置数据库文件

自 **v0.96** 起，每个版本的 Release 附件中将提供一份预下载的完整电台数据库文件。用户可直接下载并导入至应用中，无需经历耗时的首次全量同步过程，特别适合以下场景：



- 首次使用者希望开箱即用
- 网络条件有限或服务器连接不稳定的用户
- 希望快速恢复使用环境的换机用户

**用法**：在应用的「设置 → 本地数据库 → 导入数据库」中选择下载的数据库文件即可完成导入。

#### 本地电台智能显示

应用会根据用户手机的系统设置，智能优先展示与用户相关的电台：

1. **优先显示系统国家电台**：根据手机系统国家代码，从数据库筛选该国电台。国家代码通过回退链获取——优先取系统 `Locale` 的国家代码，若未设置国家（返回空值）则依次回退到 **SIM 卡国家**、**运营商网络注册国家**（`getSimCountryIso`/`getNetworkCountryIso`），跨时区/无实体 SIM 的场合也能尽量定位「本地」，不再因 `Locale` 无国家代码而直接跳过他国匹配。
2. **回退到系统语言电台**：若国家无电台（或国家代码确实缺失），尝试查询系统语言+国家的电台组合。
3. **进一步回退**：仍无结果则查询仅按语言筛选。
4. **兜底显示全部电台**：所有条件均不满足时显示全部电台列表。

> **国家/语言匹配口径**：本地数据库 `countrycode` 存 ISO 3166-1 大写代码（如 `CN`），与系统国家代码大小写一致可精确匹配；`language` 字段存 radio-browser 的英文全名（如 `english,german`），因此查询时先**将系统语言 ISO 码映射为英文全名**（`en→english`、`zh→chinese`…），并按逗号分词做包含匹配（`LIKE` 命中任一语言），避免 `en` = `english,german` 恒为空导致的语言降级失效。

刷新列表时始终遵循此优先级逻辑，确保用户首先看到最可能感兴趣的电台；闹钟等「无播放历史自动选台」的兜底逻辑与列表页保持一致，同样应用上述国家回退与语言映射。

#### 搜索功能

系统提供两种搜索入口：

**1. 快速搜索（电台 Tab 内）**

电台主列表中直接输入关键词搜索，基于本地 SQLite 数据库的 `LIKE` 查询，实时返回匹配结果。搜索结果采用**加权排序**：前缀匹配 > 词边界匹配（空格/连字符/括号/点后起始）> 包含匹配，同等权重下按点击热度排序——搜 "jazz" 时 "Jazz FM" 优先于 "Ultra Jazz"。关键词中的 `%`/`_` 通配符会被转义，不会干扰匹配。

**2. 高级多条件搜索**

独立的高级搜索页面，支持同时设置四个维度的筛选条件：

- **国家**：下拉选择，可输入过滤（本地化名/英文名双通道命中）；每个选项标注本地电台数量，如「中国 (3821)」；国名本地化显示——中文界面显示「中国/日本」而非 "China/Japan"（系统 Locale API 按 ISO 代码解析，跟随应用内语言，支持全部 8 种语言）
- **国家**（数据口径）：选项按 ISO 国家代码分组，同名变体（如 "Russia"/"Russian Federation"）自动合并，计数更准确；筛选按 `countrycode` 精确匹配
- **语言**：下拉选择，可输入过滤（前缀优先排序）
- **标签**：下拉选择，标签已拆分为单标签并按出现次数排序（热门优先），可输入过滤；修正了原版直接列出 "rock,pop" 组合串的问题
- **关键词**：文本输入，500ms 防抖延迟，避免过度查询

四个条件可任意组合（均为可选），任意条件变更时自动触发联合查询 (`searchStationsByMultiCriteria`)。支持一键重置所有筛选条件。筛选条件区域可折叠/展开，节省屏幕空间。

搜索结果支持排序：点击 Toolbar 的「排序」按钮，可按默认（相关度）、名称、热度（点击量）、投票、最近变更排序；再次选择当前排序方式可切换升 / 降序，排序偏好自动记忆。备注搜索补全命中的电台与数据库结果合并后统一参与排序。

#### SQLite FTS 全文搜索引擎

数据库内置 `radio_stations_fts` 表（SQLite FTS4），对电台名称、标签、国家、语言建立全文索引，支持按键词前缀检索（`MATCH 'kw*'`），并按名称前缀/词边界加权排序。`RadioStationDao` 提供按名称、标签、国家、语言的独立 FTS 快速搜索通道。全量/增量数据库更新后会自动重建 FTS 索引，保证新入库电台可被即时搜索到（修复了更新后 FTS 索引与主库失步的问题）。

#### 电台列表排序

点击 Toolbar 上的排序按钮弹出选择对话框：

| 排序方式  | 说明                              |
| ----- | ------------------------------- |
| 自定义顺序 | 手动排列（仅收藏夹可选；长按拖拽电台调整位置）      |
| 按名称   | 字母序排列                           |
| 按点击量  | 按 radio-browser.info 全球用户点击热度排序 |
| 按投票数  | 按社区投票数排列                        |
| 按最近变更 | 按电台信息最后更新时间排列                   |

当前排序模式高亮显示 ↑（升序）/ ↓（降序）指示，点击相同模式可切换排序方向。排序偏好自动持久化保存。任意排序状态下均可长按拖拽电台调整位置：拖拽时当前显示顺序自动固化为「自定义顺序」，手动排序即时生效并持久保留，其余电台保持原排序相对顺序。高级多条件搜索页的搜索结果同样支持排序（无「自定义顺序」项，多一项「默认排序」，即数据库相关度加权序）。

#### 随机播放

电台列表页 Toolbar 上提供随机播放按钮。点击后从本地数据库随机选取一个电台，最多尝试 10 次寻找有效播放源的电台，每次等待 10 秒验证连通性。找到有效电台则自动开始播放。

#### 回到顶部

电台列表和高级搜索页面均提供浮动按钮（FAB），列表滚动离开顶部后自动浮现，点击平滑滚回顶部。

#### 曲目历史

原版 RadioDroid 已有曲目历史功能。本应用针对流媒体 ICY 元数据中的曲目名称和艺术家信息段，优化了截取和解析逻辑，提升正确匹配和显示当前播放曲目名与艺术家的概率。同时支持通过 LastFM API 获取曲目附加元数据。

**Ogg Vorbis / Opus 流元数据支持**（新增）：大量使用 Ogg/Opus 编码的电台（欧洲小众台、播客流）曲目信息此前无法显示，现已接入 ExoPlayer 元数据链路的 `VorbisComment` 解析（TITLE/ARTIST），曲目名、艺术家、通知与曲目历史均可正常展示；相同曲目自动去重，避免通知/历史高频刷新。

**播放页标签页**（新增）：播放页新增「本台曲目」与「曲目历史」两个标签页——「本台曲目」顶部实时显示当前播放内容（电台图标、曲目名、艺术家），下方列出当前电台的历史曲目；「曲目历史」显示所有电台的全部曲目历史。正在播放的曲目随播放持续写入曲目历史，两个标签页均可查看；顶部正在播放内容可点击，弹出曲目详情面板（显示封面、曲目名、艺术家与播放时间，含查看歌词、复制曲目信息）。播放器四页（电台信息/本台曲目/曲目历史/录音列表）支持无限循环拖动：「电台信息」继续右滑直达「录音列表」、「录音列表」继续左滑直达「电台信息」，分段高亮同步。

#### 内置歌词（新增）

曲目详情的「查看歌词」不再依赖 QuickLyric（其已从 Google Play 与 F-Droid 双渠道下架），改为应用内置歌词面板，支持加载中 / 歌词内容 / 无结果三态显示并标注来源；纯音乐显示「纯音乐（无歌词）」，同步歌词（LRC）自动剥离时间戳后按纯文本展示。

**歌词来源降级链**（内置来源，依次尝试直至命中）：

1. **LRCLIB**（开源公开歌词 API）：精确匹配（artist+track+duration）→ artist+track 搜索 → 通用关键词搜索，按同步歌词优先、时长接近度、曲名匹配度综合打分选优；支持自定义实例地址（默认 lrclib.net）
2. **LrcAPI**（[HisAtri/LrcApi](https://github.com/HisAtri/LrcApi) 聚合接口，公共实例 api.lrc.cx）：按 title/artist 查询，直接返回 LRC 文本；支持自建实例地址
3. **网易云**（非官方公开接口，默认开启）：搜索 + 歌词接口均带 Referer，提升中文曲目命中率；可在设置中手动关闭

歌词结果按「艺术家+曲目」缓存到本地 Room 数据库（30 天过期），减少重复网络请求。设置「歌词」中可切换来源模式（内置来源 / 外部歌词应用）与各来源实例地址，页面顶部附有降级顺序与实例配置说明；选择「外部歌词应用」后由兼容应用（QuickLyric 协议）接管查询，内置来源的实例地址与网易云开关自动禁用。

**歌词自动查询（可选）**：设置 →「歌词」中的「自动查询歌词」默认关闭。开启后，仅在全屏播放器可见且正在播放、曲目同时具备歌手与歌名时自动查找歌词；找到后播放器歌词按钮右上角显示主题色圆点高亮，无结果、纯音乐或元数据不足时保持默认且不联网。查询带 1.5 秒防抖、缓存优先、7 天「无歌词」否定缓存、同曲单飞合并与切歌取消在途请求，长时间使用不会反复请求无歌词曲目。

#### 电台图标

应用采用智能多级缓存策略加载电台图标，确保两个核心体验：**尽快显示图标，尽量显示主图标**。

**图标获取渠道**（渐进回退）：

1. **主图标**：服务器提供的 `IconUrl`（最优先）
2. **渐进回退**：按顺序尝试以下 URL，失败立即跳到下一个：
   - `apple-touch-icon.png`
   - `apple-touch-icon-precomposed.png`
   - `android-chrome-192x192.png`
   - `favicon.ico`
   - Google Favicons 服务（兜底）

3. **HD 图标发现**（新增）：当仅有主页 URL 但无图标 URL 的回退图标加载成功后，后台解析主页 HTML 查找 Apple Touch Icon 等高分辨率 `<link>` 标签图标

**智能显示逻辑**：

图标加载后根据实际尺寸自动适配显示：

- 图标 ≥ 显示区域 50% → 原图 `CENTER_INSIDE` 显示，清晰不模糊
- 图标 < 显示区域 50% → 放大至显示区域尺寸，模糊但起标识作用
- ImageView 强制保持正方形，防止行高变形

**缓存策略**：

| 特性   | 说明                                       |
| ---- | ---------------------------------------- |
| 分层缓存 | 收藏电台图标存入永久缓存（不删除），其他电台图标存入半永久缓存（7天过期）    |
| 快速显示 | 打开页面时，有缓存的图标立即显示（不管来源），保证用户第一眼看到图标       |
| 智能升级 | 缓存为回退图标的电台，后台每4小时静默尝试获取主图标；无主图标时尝试 HD 发现 |
| 尺寸保护 | 后台获取的新图标尺寸小于当前显示图标时不替换，避免用更小的图覆盖清晰的大图    |
| 来源标记 | 系统会标记每个缓存图标的来源（主图标/回退），主图标永不再重试，回退图标定时升级 |
| 用户控制 | 设置中可关闭电台图标显示，减少缓存占用，适合存储空间紧张的用户          |

**流程示意**：

```
打开页面 → 缓存图标立即显示（保证速度）
        → 缓存是回退图标的电台：
          ├─ 有 IconUrl → 4小时后后台静默重试主图标
          │  ├─ 成功且≥当前尺寸 → 替换缓存和显示
          │  └─ 失败或<当前尺寸 → 维持现有图标
          └─ 无 IconUrl → 后台解析主页 HTML 查找 HD 图标
             └─ 成功 → 自动替换缓存和显示

无缓存 → 联网加载 IconUrl → 成功 → 保存文件缓存 + 智能显示
                            → 失败 → 立即渐进回退（5级URL）
                                   → 任意成功 → 保存文件缓存 + 标记回退来源 + 智能显示
                                   → 全部失败 → 显示动态占位图标
```

**动态电台占位符**（新增）：无图标电台不再显示统一的应用图标占位，而是自动生成「关键词/首词 + 颜色」占位图——颜色按电台 UUID 哈希稳定分配 7 色 Material 色板（同一电台永远同色）；文字取电台名称的**关键词**（跳过 FM/Radio/The 等噪声词与频率数字，如 "BBC Radio 1"→"BBC"），中文剥离「广播/电台/频率/台」等通用后缀后取前 4 字保留区分度（"济南新闻广播"→"济南新闻"），数字品牌前缀智能识别（"500首华语经典电台"→"500首"、"80后音悦台"→"80后"）；关键词提取失败时降级为首词，仍失败显示 ♪。字号按词长自适应收缩，任何长度都能放进图标。图标本体为「同色系对角双色渐变底 + 极淡同心圆环」（本色分别向白/黑混合出亮调与暗调沿左上到右下铺开，其上叠白色 13% 不透明度的同心圆环，圆心偏左上、线宽与环距按边长等比取值）：渐变与圆环带来遍布全图的明暗过渡与高频边界，被放大模糊作 Hero 背景时缩放仍有内容在位移，呼吸的缩放轴因此可见，图标本身也不再是一块平色（圆环语义上贴合电波，小尺寸下主要落在四角，不与居中关键词争抢）。列表、图标兜底、通知大图标三处显示完全一致；生成结果内存缓存，列表滚动零开销。

#### 播放点击上报（社区回馈）

播放成功时异步上报到 radio-browser.info 社区（`json/url/<uuid>` 端点），保持点击热度排名新鲜、回馈社区数据库：

- **防双计**：经链接解析端点播放的电台不再重复上报（闹钟、手动解析等路径全覆盖）
- **5 秒冷却**：同一电台冷却期内不重复上报，防缓冲抖动刷屏
- **失败静默**：上报失败不影响播放，无任何弹窗或重试
- **本地计数**：上报成功后本地 clickcount+1，点击热度排序即时生效
- **隐私开关**：可在「设置 → 互动」中关闭上报（关闭后仅本地计数，不发任何网络请求）

#### 播放器

内置播放器基于 AndroidX Media3（ExoPlayer）和 Android MediaPlayer 双引擎：

- **Media3（ExoPlayer）**：支持 HLS、ICY（Shoutcast）协议，对 Shoutcast 流解析元数据（自 v1.15 起由停止维护的独立版 ExoPlayer 2.x 迁移至官方接续的 AndroidX Media3 播放内核，迁移后 Android 6.0 以前的系统不再支持）
- **MediaPlayer**：通过 StreamProxy 代理捕获元数据
- 播放时自动解析流内嵌的 ICY 元数据（歌曲名/艺术家），用于曲目历史记录
- 支持通过 LastFM API 补充曲目封面等元数据

同时支持：外部播放器调用、MPD（Music Player Daemon）协议、DLNA 音箱（局域网自动发现，play/free 版均可用）、Chromecast 投屏（仅 Play 版）。

DLNA 推送优先使用电台的直链地址（HTTP MP3 等）。HTTPS、HLS 与 AAC/AAC+ 电台会先经本机「解码中继」转成 HTTP WAV 再推送给音箱，因此这类电台也能在只支持 HTTP MP3/WAV 的 DLNA 渲染器上播放（需要手机与音箱处于同一局域网，手机保持静音）。投放期间，通知栏与媒体卡片显示「正在 <音箱> 上播放」，暂停 / 播放 / 停止直接控制音箱，且始终只有一条通知，应用退到后台或锁屏后仍持续投放。Android 13 及以上的系统「媒体输出」面板中也会列出局域网内的 DLNA 音箱，可直接在其中选择投放（原生系统可用；MIUI 等定制 ROM 的输出面板只列小米妙播/蓝牙等系统自有设备，不展示第三方 DLNA 路由，此时请使用应用内的「播放到设备」面板）。若上游电台无法解码，应用会停止音箱播放并提示投放失败。若应用进程被系统回收或覆盖安装，中继随之中断，个别音箱会停在中继断开后的“播放中”（指示灯常亮但无声），下次启动应用会自动给该残留会话补发停止。实测小爱音箱收到 HTTPS 流会卡死其 UPnP 服务，因此不再直推 HTTPS 地址。投放中在列表里点别的电台会直接切到当前音箱；切到本机、MPD、Cast 或外部播放器时会先停止投放，切换到另一台 DLNA 音箱时会先停掉前一台，避免多个设备同时出声。投放时系统音量键直接调节音箱音量；设备面板打开期间每 15 秒重新扫描一次，音箱中途上电也能被发现，超过 60 秒未再出现的离线设备会自动移除；若音箱不支持某条直链地址，应用会自动改用本机中继重试一次。

#### 播放性能优化（硬件解码 / 音频卸载）

为降低播放时的 CPU 占用与耗电，播放器提供以下可选优化（均在「设置 → 播放器」中）：

- **优先使用硬件解码器**（默认开启）：优先选用设备硬件音频解码器；若硬件解码器初始化失败，自动回退软件解码，保证正常播放。关闭后恢复系统默认的解码器选择顺序。
- **音频卸载（实验性，默认关闭）**：应用会自动检测本机是否支持音频卸载（需 Android 10 及以上且设备硬件支持）。支持时可手动开启，把解码交由 DSP 处理，可显著降低播放耗电与 CPU 占用；开启后均衡器等音效不可用。设备不支持时该开关显示为禁用。
- **低内存机型自适应缓冲**：在低内存（老/入门）设备上自动把最大缓冲上限压缩至 15 秒，降低内存占用与 OOM 风险，最小缓冲与播放稳定性不受影响；普通设备保持既有缓冲基准不变。

#### 音量控制

应用内音量滑杆采用 dB 线性映射：0 为静音，100% 为 0dB 满功率，中间每档约 0.34dB，各档听感步进均匀、无死区；短暂失焦时自动闪避至约 -12dB。

#### MPD 播放器支持

MPD（Music Player Daemon）是一款开源的音频播放服务端程序，通常运行在 Linux 服务器、NAS 或树莓派等设备上。RadioDroid 支持将电台流推送到远程 MPD 服务器进行播放，适用于以下场景：

- **家庭音响系统**：在家庭服务器上运行 MPD，通过 RadioDroid 将电台推送到家中音响播放
- **NAS/树莓派音乐中心**：利用闲置的 NAS 或树莓派作为音频输出终端
- **多房间同步播放**：通过 MPD 的多客户端特性实现多个房间同步收听同一电台
- **远程控制**：手机作为遥控器，通过 MPD 控制远端设备的播放

**使用方法**：

1. 确保已有一台运行中的 MPD 服务器（需与手机在同一局域网或可通过公网访问）
2. 进入应用「设置 → 外部播放器 → Music Player Daemon」
3. 开启「启用 MPD」开关
4. 点击「你的服务器」添加 MPD 服务器信息：
   - **名称**：自定义标识名（如"客厅音响"、"书房 NAS"）
   - **主机**：MPD 服务器的 IP 地址或域名
   - **端口**：MPD 监听端口（默认 `6600`）
   - **密码**：如果 MPD 配置了密码认证则填写，否则留空
5. 保存后点击对应服务器条目测试连接状态
6. 在播放器选择界面中选择 MPD 作为目标播放器

**技术说明**：

| 项目   | 说明                                  |
| ---- | ----------------------------------- |
| 协议   | MPD 原生文本协议（非 HTTP），基于 TCP Socket 直连 |
| 认证   | 支持 MPD 密码认证（可选）                     |
| 连接方式 | 应用直接与 MPD 服务器建立 TCP 连接，不经过中间代理      |
| 支持操作 | 播放、暂停、恢复、停止、音量调节                    |
| 多服务器 | 支持保存多个 MPD 服务器配置并自由切换               |
| 适用网络 | 局域网优先；公网访问需确保防火墙开放 MPD 端口           |

**注意事项**：

- MPD 功能为原版 RadioDroid 已有功能，本分支未对其进行修改测试，仅添加介绍
- 手机与 MPD 服务器之间需要网络连通性（同一 WiFi 或 VPN）
- 首次使用建议先确认 MPD 服务器可从手机正常访问（可用终端工具 `telnet <IP> 6600` 测试）
- 如连接失败，请检查：MPD 服务是否运行、端口是否正确、防火墙规则、密码是否匹配

#### 代理支持

支持 HTTP 和 SOCKS5 代理，带认证用户名/密码。代理设置通过 Gson 序列化存储。每个 OkHttp 请求经 `proxyAuthenticator`（原版错误使用了 `authenticator`，已修正）处理认证。

#### ️ 多语言界面

设置中提供界面语言选择，支持：跟随系统、中文、英文、俄语、西班牙语、德语、法语、意大利语、希腊语（共 8 种语言）。通过 `initAppLanguage()` 在 `ActivityMain.onCreate()` 中动态加载生效。针对所有新增和修改过的代码界面进行了多语言的全面适配，消除了原版代码中中英文混杂显示的问题。

#### 暗色主题

支持亮色和暗色主题，可在设置中切换，默认跟随系统深浅色。修正了原版暗色模式下部分界面元素和字体颜色显示不正确的问题。常用界面元素（标题、标签、描述等）根据主题自动调整文字颜色。

#### 配色方案

在设置中提供 8 套预设配色：湖光青（默认）、经典蓝、森林绿、紫罗兰、玫瑰粉、日落橙、石墨灰、纯黑。全新安装时默认主题为「自动」（跟随系统亮暗），默认配色为「湖光青」。每套配色同时为亮色主题和暗色主题准备了一组色值，色相一致、明暗分别调优，保证两种主题下都清晰美观；配色会统一作用于顶栏、状态栏、播放条、按钮、选中文字、滑块、标签下划线与「正在播放」高亮方框。其中纯黑配色在暗色主题下会进一步把窗口与内容面切换为纯黑系，适合 OLED 屏幕省电显示。选择页为每套配色提供实时色卡缩略图（顶栏主色块 + 强调色点 + 选中标记），切换配色或旋转屏幕后状态栏与导航栏也会同步刷新。主题、配色与「启动操作」等偏好均使用与语言无关的稳定标识保存，切换应用语言或导入设置备份不会丢失已选设置。

#### 界面美化

在原版界面框架基础上做了一轮整体视觉优化，不改动页面结构、导航与操作方式：

- **设计令牌**：全项目间距、圆角、字号统一到一套设计令牌（4dp 间距基准、7 级字号），消除同类控件尺寸与留白参差的问题
- **颜色归位**：原散落在布局里的硬编码颜色统一收敛为主题属性，随亮暗主题与 8 套预设配色联动，不再出现换配色后部分元素不变色
- **状态标记**：失效（当前不可用）与已被服务器删除的电台底色由硬编码纯黄 / 纯红改为主题属性，亮色主题用浅底 + 深色文字、暗色主题用深底 + 浅色文字，电台名在任何主题下都清晰可读
- **主外壳**：标签栏改为浅色底 + 强调色选中态与加粗圆角下划线（原先选中/未选中文字色都被写死为白色，选中态几乎不可辨）；抽屉与底部导航文字色改为跟随配色；内容区与卡片分层，窗口留出层次感
- **列表**：电台列表项改为卡片（12dp 圆角、无阴影、留白分隔，替代原直角实线分隔线），补齐图标模式的点击反馈，统一行高与图标尺寸，建立标题/副标题/标签三级文字层级；「外观 → 紧凑模式」未勾选时为大图标模式（行高 80dp、图标 56dp，显示电台详情行），勾选后为小图标模式（行高 60dp、图标 40dp，不显示详情行），两种模式差异明确；大图标模式下亦收紧了卡片行高与间距，列表更紧凑
- **播放高亮**：电台列表「正在播放」的条目按当前配色（预设强调色）在电台图标外围绘制 3dp 圆角高亮框，并叠加半透明强调色遮罩与加粗标题；列表的大图标与紧凑两种模式、收藏页的「图标模式」（网格）均已绘制，网格模式下高亮框容器（80dp）与图标（72dp）等宽等高并四周留白均匀，比例方正；选择「圆形图标」时高亮框与遮罩蒙层一并裁成圆形，不会在圆图标四角露出方块
- **播放器**：迷你播放条与全屏播放器统一封面圆角与柔和阴影，控制按钮改为圆形并保证 48dp 触摸目标，信息层级重排；未播放时封面回退显示最后播放电台的图标（不再整页空白）；两行页签合并为单行四段分段控件（电台信息 | 本台曲目 | 曲目历史 | 录音列表，原「专辑封面」与「信息」两页合并为「电台信息」页；中文四标签统一四字等宽，其余语言采用相近宽度命名），选中段为强调色胶囊、文字按亮度自动取黑/白，四个页面统一支持页内横滑与分段高亮双向联动；「电台信息」页为整页沉浸式 Hero——分段条之下到控制条之上全部为电台图标放大模糊背景（无图标电台用主题色渐变兜底），前景为 92dp 无衬底图标（不带白底卡片、描边与投影，形状跟随「外观 → 圆形图标」显示为圆形或方形，图标中心对齐 Hero 高度的 25% 处，适配大小不一或无图标的电台）、自适应字号最多 3 行居中的电台名、强调色圆点 + 正在播放曲目（置于状态胶囊下一行，停止/暂停后隐藏且不影响上方内容位置）、比特率/编码/地区/语言元数据胶囊、缓冲时长与流量两枚相邻状态胶囊（样式与元数据胶囊统一：同底色无描边、高度对齐 20sp、保留时钟/流量行首图标；未播放时仅显示标签名；本次收听/累计收听不再显示，风格标签不再展示）、贴底居中的「添加备注」轻量入口，中段信息组中心对齐 Hero 高度 55%、组内各行间距统一 12dp，播放时 Hero 背景保持静止（播放态呼吸动效的代码保留但暂时关闭），背景虚化由「源图缩到 128px 宽 + 2 次盒式模糊（半径 6）」一次性生成，再以约 17× 放大铺满全屏，背景不透明度 0.75，毛玻璃质感下电台图标的明暗层次与色块轮廓清晰可辨，信息组区域另有文字护盾软渐变保证白字在任何时候清晰；录音中信息页在「正在播放」行下显示「正在录音」行（红色圆点 + 录音文件名，整行居中），点击录音按钮停留当前页不再跳转录音列表，录音行与录音列表页录音块按标签互斥呈现，胶囊描边等颜色随配色方案联动；展开态顶栏常显电台图标、电台名、连接状态图标（位于 ⋮ 收纳按钮前）与 ⋮ 菜单，分段条上方不再重复显示电台名行；录音状态栏为浮层卡片样式（圆角半透明深底 + 强调色细描边），仅随「电台信息」与「录音列表」显示，录音列表条目单行显示、超长文件名走马灯循环滚动（与曲目历史一致），省下的空间让曲目列表等内容区显示更多行
- **设置与对话框**：设置页分组标题走强调色、字号与设置项一致，对话框统一 16dp 圆角与文字按钮风格，文本框与下拉框替换为 Material 控件
- **确认弹窗**：WebDAV 恢复收藏确认弹窗的说明文案分行显示（要点逐条列出），操作按钮按「覆盖 / 合并 / 取消」等宽等距排列，避免误触
- **触摸目标**：操作按钮触摸区域统一 ≥48dp，修正部分 24–36dp 的偏小点击区
- **操作标签**：电台列表展开卡片中的 8 个操作图标（主页/分享/收藏/闹钟/缓冲/均衡器/转播/刷新）下方显示文字标签，图标含义一目了然
- **动效**：列表卡片按下有轻微抬升与微缩反馈，迷你播放条与全屏播放器切换补 150ms 淡入淡出；过渡统一控制在 200ms 以内，并尊重系统「关闭动画」设置
- **状态反馈**：列表空态与错误态改为居中的矢量图标 + 主文案 + 操作按钮，搜索类列表补居中加载态，加载态与空态互斥，避免结果返回前误闪
- **空态覆盖**：收藏、录音、曲目历史、闹钟等列表统一空态样式（居中矢量图标 + 提示文案）；全屏播放器内分页的空态按剩余可视高度居中，不再被裁切
- **曲目列表**：全屏播放器内的「本台曲目 / 曲目历史 / 录音列表」三个列表补齐 1dp 行间分割线，条目不再粘连，分割线颜色与「正在播放」行一致，暗色主题下不再深浅不一；录音列表条目统一单行显示（超长文件名省略号截断），行高整齐一致
- **表单统一**：WebDAV 服务器配置弹窗改用 Material `TextInputLayout` 外描边表单（浮动标签、密码可见性切换），与设置页其它表单外观一致

#### 均衡器

提供双套预设方案。一套调用 Android 系统原生均衡器预设，不同设备厂商的预设名称和调音效果可能存在差异；另一套为应用内置预设，包含「人声」（适合新闻、访谈、脱口秀等以人声为主的节目，砍低频、抬中频与临场感的语音清晰度曲线）、「音乐」（适合音乐类电台的通用调音方案，温和 V 形曲线），以及三个使用场景类预设：「清晰收音」（针对 64~128kbps 低码率流的低频浑浊与高频嘶声，砍两端、抬语音临场）、「夜间收听」（小音量下压两端防轰头刺耳、轻抬中频保清晰）与「怀旧暖声」（中低频暖声、柔化齿音，适合老歌/爵士台和小扬声器）。

同时支持电台个性化均衡器设置：在电台详情中点击均衡器按钮，可为单个电台单独配置均衡器参数，实现不同电台自动切换不同音效的个性化体验。

均衡器页顶部新增「生效范围」下拉（Issue #58）：**全局电台**（默认）编辑全局配置，作用于全部电台；**收藏电台** 则是独立于全局的专用设置（开关、预设、频段、低音增强互不干扰、持久保存）——打开「启用均衡器」开关即批量给收藏列表全部电台写入逐台个性均衡器配置（个性配置优先于全局，收藏电台直接生效），关闭开关批量取消、回退全局；开关打开期间调整的预设/频段/低音增强也会同步到全部收藏电台。批量写入与逐台单独设置互为"后操作者生效"。收藏模式页面底部附有边界情况说明。

#### 电台缓存策略

电台详情中提供「缓存策略」配置按钮，允许为每个电台单独设置播放缓冲策略，实现个性化的播放体验：

| 策略   | 说明                      | 适用场景        |
| ---- | ----------------------- | ----------- |
| 轻度缓冲 | 缓冲 2.5 秒后开始播放，内存占用小、延迟低 | 网络稳定、追求快速播放 |
| 增强缓冲 | 缓冲 10 秒后开始播放，有效吸收网络波动   | 网络偶尔不稳定     |
| 极限缓冲 | 缓冲 30 秒后开始播放，最大限度抵御网络中断 | 网络中度不稳定     |

**使用方式**：在电台详情界面点击「缓存策略」按钮，选择适合该电台的策略，配置自动保存并立即生效（若当前正在播放该电台则自动重启播放）。

**为什么需要按电台单独设置**：不同电台的流媒体服务器质量参差不齐——有些服务器稳定流畅，适合轻度缓冲快速响应；有些服务器波动频繁，需要更长缓冲时间来平滑播放中断。为每个电台单独设置策略，可在播放速度和稳定性之间取得最佳平衡。

**注意事项**：缓冲时间越长，曲目历史记录与当前实际播放的内容可能出现时间差。因为曲目历史显示的是电台流当前的歌曲信息，而你的播放器由于较长的缓冲，实际播放的内容还在"排队"中——你可能听到的还是上一首歌，但曲目历史已经显示了下一首歌的标题。缓冲时间越长，这个时间差就越大。轻度缓冲（2.5 秒）基本不会出现此问题。

#### 电台自定义备注

可为每台电台添加一条**自定义备注**，标记个人收听偏好（如「爵士」「晚间听」「音质纯净」），弥补电台官方标签无法承载主观收听体验的不足。

**编辑入口**：电台列表展开详情区点击「备注」行，或全屏播放器信息页的备注行；支持保存与清除，输入按实际显示宽度自动截断，不会在备注行内换行。

**显示与搜索**：设置 →「界面」→「电台备注」开关（默认关闭）——开启后标准模式电台卡片统一增高显示备注行，搜索同时匹配电台备注；关闭时保持原样，搜索不匹配备注。紧凑模式与网格模式始终不显示备注（勾选「紧凑模式」时该开关自动灰色禁用）。

**备注样式**：备注文字与行首备注小图标统一使用当前配色方案的强调色（随配色联动），在列表中醒目可辨；无备注时的占位提示以次要色弱化显示。

**导入导出与备份**：备注以独立 JSON 文件存储（与收藏、数据库、设置互不混合）：

- 本机导入/导出：设置 →「备份和恢复」→「电台备注备份」分组内「导出电台备注 / 导入电台备注」（与应用设置备份分开的独立分组）；无备注时导出前有确认提示，导入空文件为无操作并提示，格式无效时本地备注保持不变
- WebDAV 备份/恢复：新增「电台备注」独立分项（远端文件名 `station_notes.json`），选「全部」时一并备份；恢复采用覆盖合并（远端已有的电台备注覆盖本地，本地其余备注保留）

#### ️ 其他功能

- **收藏电台**：支持添加/移除收藏，长按拖拽排序（任意排序状态下可用，拖拽后自动切换为自定义顺序），滑动删除，撤销操作（Snackbar），M3U 导入/导出（导出文件附带电台图标地址；本地数据库同步后会自动补全旧文件缺失的封面）；也可在设置 →「备份和恢复」→「收藏电台备份」中导入/导出，导入时可选合并或覆盖
- **历史记录**：播放过的电台列表，最多保留最近 100 个不同电台（同一电台重播只提前不重复），支持一键清除；不再提供单独导出，播放历史随「应用设置备份」导出，导入时与本机历史去重合并（Issue #58）
- **内置歌词**：曲目详情「查看歌词」打开内置歌词面板，来源按 LRCLIB → LrcAPI → 网易云音乐依次降级尝试，支持自定义/自建实例地址与本地缓存；设置 →「歌词」可开启「自动查询歌词」，全屏播放时按当前曲目自动查询，找到后歌词按钮高亮；详见「内置歌词」章节
- **睡眠定时器**：沉浸式深色玻璃底部弹层，大号倒计时 + 预计停止时间 + 可拖动的 1–120 分钟进度条；提供 5/10/15/30/60/90 分钟六档预设，也可自由选择任意分钟数，取消/开始定时一键操作，并保存默认时长。开始计时后，全屏播放器 Hero 底部的定时按钮会就地展开为「月亮 + 剩余时间」胶囊并逐秒递减，剩余 1 分钟内切换为主题强调色，到点自动收回原按钮
- **控制条与 Hero 快捷入口**：全屏播放器控制条为 录音 · 上一台 · 播放 · 下一台 · 换台 五键，上一台/下一台严格沿当前点播来源列表（收藏、历史、本地电台、访问/投票排行、最近更新、搜索结果等）的显示顺序切换；「换台」弹出「我的收藏 / 历史」底部弹层，点击电台即换台播放，右上角「显示全部」跳转对应列表页。收藏按钮位于信息页 Hero 右上角，睡眠定时器与歌词按钮分列 Hero 底部备注行左右，歌词直接打开内置歌词面板
- **累计收听时长**：电台信息页 Hero 的缓冲/流量胶囊下一行常显「累计收听」胶囊（时:分:秒，播放中每秒实时走动，未听过显示 00:00:00）；统计自安装起本电台的累计收听时长，持久保存直至卸载应用，随「导出/导入设置」与 WebDAV 设置备份/恢复一同携带（Issue #58）
- **电台收听统计**：设置 → 其他 → 统计项下新增入口，打开紧凑模式列表（电台图标 · 名称 · 累计收听时长），只列听过的电台并按累计时长从多到少排序；统计按设备来源分桶保存，导入其他设备的备份后按来源合并（同一来源取较大值，重复导入不累积），存在多个来源时统计页工具栏可切换「合计全部来源 / 仅本机」（Issue #58）
- **闹钟**：支持设置指定时间自动播放指定电台。闹钟默认仅生效一次，如需每天重复请在闹钟编辑界面开启「重复」开关。点闹钟页工具条「+」直接进入闹钟设置界面（电台、时间、音量渐增等设置项齐全），在界面内点时间按钮选择时间；点「取消」不会留下未确认的闹钟
- **录音功能**：录制当前播放的电台流为音频文件，无需存储权限；同一分钟内重复录制同一曲目时文件名自动追加序号（_1、_2…），不会覆盖旧录音；录音可在列表长按「导出」到自选位置或「分享」到其它应用；录音列表每条录音前显示所属电台图标，与「本台曲目 / 曲目历史」一致
- **电台详情展开**：点击展开按钮显示网站访问、分享、添加闹钟等操作
- **趋势图标**：电台列表显示点击量趋势（上升/下降/持平）
- **国家图标**：电台列表显示所属国家的国旗图标
- **Android TV 支持**：检测 TV 设备自动启用频道管理
- **网络类型指示器**：播放时显示当前使用的 Wi-Fi 或移动数据图标，直观了解网络类型
- **外部控制**：支持经标准 MediaSession / MediaBrowser 对外控制（Tasker「媒体控制」、`cmd media_session dispatch`、车机蓝牙、语音助手等），停止后仍可外部「续播」；支持按名称（精确优先）或 mediaId 播放指定电台
- **检查更新**：设置中提供「检查更新」入口与可选的「自动检查更新」开关（应用启动时静默检查，每天最多一次，可限定仅 Wi-Fi）。通过 GitHub Releases API 获取最新版本，与当前版本比对后弹出提示，弹窗显示版本号与安装包大小；点「查看更新详情」可跳转 GitHub Release 页面查看完整说明（不在应用内直接展示中文正文，避免其它语言用户看到无法理解的内容）。可一键下载新版本 APK；下载带进度通知，完成后 APK 保存到系统「下载/RadioDroid」目录，应用内会弹出提示并提供「打开下载目录」按钮，请在文件管理器中点击 APK 完成安装（应用不再申请「安装未知应用」权限，以降低 Play Protect 误报）（Issue #62）

---

## English

> **Changelog**: [CHANGELOG.md](CHANGELOG.md) — view the full version history

### Introduction

**RadioDroid** is an Android global radio browser app powered by the [radio-browser.info](https://www.radio-browser.info/) community database, which hosts tens of thousands of online radio stations worldwide.

This project is a heavily customized fork of [segler-alex/RadioDroid](https://github.com/segler-alex/RadioDroid) (v0.86). The original has been unmaintained since 2023 and had several bugs affecting daily usage. This fork introduces deep architectural changes, bug fixes, and practical features.

### Build Variants

| Variant  | Description                                                                                                                            |
| -------- | -------------------------------------------------------------------------------------------------------------------------------------- |
| **Free** | No Google Play Services dependency, no Chromecast casting, no SafetyNet. Pure open-source build, suitable for F-Droid or self-building |
| **Play** | Includes Google Play Services, supports Chromecast casting and SafetyNet integrity checks, for Google Play Store distribution          |

Core functionality is identical across both variants. The difference is the availability of Google proprietary services.

### Installation & Security Notes

- Download APKs only from this repository's [GitHub Releases](https://github.com/xueshi86/RadioDroid/releases), not from third-party sites, to avoid repackaged builds.
- Every Release page lists the APK's SHA-256 and signing certificate SHA-256. Verify after downloading: on Windows use `certutil -hashfile <file> SHA256`; on macOS/Linux use `shasum -a 256 <file>`.
- If Google Play Protect says "might be harmful", it is a false positive for a sideloaded APK: tap "More details" → "Install anyway"; after installation you can mark it as "Not harmful / Keep app" under Play Store → Play Protect. There is no need to disable Play Protect entirely.
- **Package name change (since v1.16)**: the application ID changed from `net.programmierecke.radiodroid2` to `com.xueshi86.radiodroid3`, fully separating it from the upstream RadioDroid and older builds. To upgrade, first export your database and settings in the old version, uninstall it, install v1.16, then import the data.
- Before uninstalling or reinstalling with a different signature, export your data via Settings → Local database → Export database and Export settings.

> **System Version Note**: Since v1.15 the playback core has been migrated from the standalone ExoPlayer 2.x to AndroidX Media3, so the **minimum supported system is Android 6.0+** (API 23+); **versions before Android 6.0 (Android 5.x and below) are no longer supported**. The app is still optimized for **Android 9.0+** (API 28+), where it delivers the best experience; some features (e.g., real-time equalizer adjustments, buffering behavior) may have minor quirks on lower versions, which is expected.

#### Install Notes (Android Developer Verification, 2027)

Starting in **January 2027**, Google is rolling out its **Android developer verification** program worldwide. This app is a free, open-source project and is **not registered** with that program (registration requires government ID and a fee). Practical consequences on **GMS-certified devices** (nearly every Android phone sold outside China; Russian devices are affected with more uncertainty):

- **New installs** from GitHub or any third-party source may be blocked with an **"unverified developer"** warning.
- **Already-installed copies keep working**, but normal in-app updates will also be blocked by the same check.
- The block is **device-level, not app-level**: Google does not warn about, delist, or remotely remove this app — the only gate is the system installer.

**Recommended one-time setup (do it now, before enforcement reaches your region):**

1. Enable **Developer options** (usually Settings → About phone → tap **Build number** 7 times).
2. In Developer options, turn on **"Allow installation of unverified apps"**, accept the disclaimer, **reboot**, and **wait ~24 hours** as prompted.
3. Return to the toggle and choose **Allow permanently**.

After that, installs and updates work exactly as before, on every device, forever. One caution: **do not uninstall the app casually** — after uninstalling, a fresh install goes through the full verification flow again.

**Alternatives that skip the 24-hour wait:**

- **adb from a computer**: `adb install -r <apk>` — not subject to the waiting flow. One-click helper scripts: [`tools/install-adb.bat`](tools/install-adb.bat) (Windows) / [`tools/install-adb.sh`](tools/install-adb.sh) (macOS/Linux).
- **Shizuku** (community tool): once set up via wireless debugging (Android 11+), it installs packages with shell privileges, equivalent to adb.
- Custom ROMs and devices **without Google services** (e.g., LineageOS) are not affected at all.

In-app entry point: **Settings → Other → Install policy info (from 2027)**. If an install or update gets blocked, open the file manager, find the APK under `Download/RadioDroid/`, and follow the steps above.

### Key Differences from Official RadioDroid

#### Core Architecture: Offline Database Mode

**Original approach**: Every list browsing, search, or category operation made real-time API requests to [radio-browser.info](https://www.radio-browser.info/) servers in Europe, causing high latency and poor UX.

**This version uses a local database approach**:

- On first use, manually trigger a full data sync that downloads all ~50,000+ stations into a local SQLite database (Room framework)
- Multi-threaded parallel downloading: dynamically adjusts thread count (2-10) based on CPU cores and network latency, with automatic server selection by speed testing
- All subsequent browsing, searching, filtering, and sorting operate directly on the local database — **no network required**
- Database updates run in the background via WorkManager foreground service, allowing other app usage
- Resumable downloads: interrupted syncs can continue from where they left off
- Pre-sync checks: network connectivity, battery level (<5% blocks update, <20% warns), storage space (≥50MB internal)
- Database export/import for migration across devices or after reinstall
- App settings export/import: the "App Settings Backup" group under Settings → Backup and Restore provides "Export Settings / Import Settings"; export writes all app settings (excluding runtime/temporary items such as the local database status cache, the incremental-sync watermark and navigation/counter state; including alarm settings; and additionally carrying the WebDAV server address, server directory and username; the WebDAV password is still excluded because it is encrypted with a device-bound Android Keystore key and must be re-entered after importing on another device) to a JSON backup file **together with My history (play history) and the per-station listen stats, but NOT My favorites** (favorites are exported/imported separately in the "Favorites Backup" group). On import, play history is merged into the existing history (not replaced): each station is kept only once (a local entry wins as the newer one), stations no longer present in the current station database are dropped, and at most the 100 most recent distinct stations are kept; listen stats are merged by source: each device install has its own source bucket, per source the larger value is kept (repeated imports of the same file, importing older backups or importing twice within the same second never accumulate nor roll back), different sources are kept separately and shown as a total without overwriting local data; all other settings are replaced. The favourites/history caches are reloaded, alarms are re-registered automatically, and the app restarts automatically so that theme, language, compact mode, etc. take effect immediately
- Standalone favorites backup: the "Favorites Backup" group under Settings → Backup and Restore provides "Export Favorites / Import Favorites", equivalent to the overflow menu on the Favorites page (M3U playlist). Before importing you can choose "Merge" (keep all local favorites and append only stations missing locally) or "Overwrite" (make the local list match the file exactly); Cancel makes no changes. Favorites are no longer included in the app settings backup file
- Unified export file names: default export names for favourites / station notes / app settings follow `RadioDroid_<type>_<count>_<yyyyMMdd_HHmmss>.<ext>`, where the count is the number of main records the file carries (favourite stations, notes, settings entries) and the time is precise to the second; the database file name and the fixed WebDAV remote names are unchanged, and files exported by older versions still import normally (Issue #58)
- Station notes: attach a personal note to any station (e.g. listening preferences, style tags); notes are shown in the station list and are searchable; a display toggle under Settings → Appearance (off by default) shows the note row in standard-mode cards, while compact/grid views never show notes; notes support local JSON export/import (Settings → Backup and Restore → Station Notes Backup); on import only standard UUIDs are accepted, notes for stations no longer present in the current station database are skipped (no filtering when the local database is empty), and the result reports imported vs. skipped counts; notes are kept out of the radio database and the settings backup; see the "Station Notes" section
- WebDAV backup and restore: a dedicated Settings → Backup and Restore section (four fields: server address, server directory, username, password; Basic auth, password encrypted via Android Keystore, with a plaintext warning for HTTP addresses) backs up and restores favourites (M3U), the offline database (SQLite), app settings (JSON, remote file `settings.json`) and station notes (JSON, remote file `station_notes.json`) individually, or all four at once via "All" (WebDAV settings backup/restore reuses the same code as the local export/import); backup files are stored under "server address/server directory/" (directory is optional and auto-created via MKCOL on upload); the configuration entry shows a connectivity indicator (gray/green blinking while checking, green on success, red on failure, gray when not configured); tasks show an in-progress state and report per-item results for favourites, the database, settings and notes (a successful settings restore is followed by a restart prompt); database restores are downloaded and validated (SQLite header, integrity, schema) first and require foreground confirmation — "Replace" completes the local database replacement, while "Cancel" discards the pending database restore (clearing the record and deleting the downloaded temporary file) so it is not prompted again on the next restore — with automatic rollback to the original database on failure

**Pros**:

| Aspect         | Description                                                                     |
| -------------- | ------------------------------------------------------------------------------- |
| Speed          | All operations are local SQLite queries with millisecond response times         |
| Offline        | Browse and search stations without internet; only audio streaming needs network |
| Stability      | Independent of remote API availability; unaffected by server outages            |
| ️  Consistency | Search results and list ordering are stable and reproducible                    |
| ⚡ UX           | Smooth station switching, scrolling, and real-time search feedback              |

**Cons**:

| Aspect         | Description                                                              |
| -------------- | ------------------------------------------------------------------------ |
| Initial Setup  | Full download of 50K+ stations takes 1-20 minutes (network-dependent)    |
| Data Freshness | Station data is a snapshot; new/modified stations require manual refresh |
| Storage        | Local database uses approximately 50MB                                   |
| ️  Updates     | Not real-time; manual user trigger required                              |

#### Pre-built Database Files

Starting from **v0.96**, a pre-downloaded full radio database file will be attached to each release. Users can import it directly into the app, bypassing the time-consuming initial full sync. This is especially useful for:

- First-time users who want out-of-the-box experience
- Users with limited network connectivity or unstable server access
- Users switching devices who want to quickly restore their environment

**Usage**: Import the downloaded database file via **Settings → Local Database → Import Database** in the app.

#### Smart Local Station Display

The app intelligently prioritizes stations based on the user's device locale:

1. **System country first**: Filters stations by device country code (`Locale.getDefault().getCountry()`)
2. **Fallback to language + country**: If no stations match the country
3. **Language-only fallback**: If still no results
4. **Show all stations**: As final fallback

Refreshing always follows this priority logic.

#### Search

Two search modes:

**1. Quick Search (Stations Tab)**

Real-time keyword search using local SQLite `LIKE` queries with pattern matching.

**2. Advanced Multi-Criteria Search**

Dedicated search page with four filter dimensions:

- **Country**: Dropdown from all countries in the database
- **Language**: Dropdown from all languages
- **Tag**: Dropdown from all tags
- **Keyword**: Text input with 500ms debounce

All four criteria are optional and combinable. Any change triggers an automatic multi-condition query. One-tap reset for all filters. Filter area is collapsible.

Search results can be sorted via the toolbar Sort button: Default (relevance), Name, Click Count, Votes, or Recent Change. Tapping the same mode again toggles ascending/descending; preferences are persisted. Note-matched stations are merged into the database results and sorted together.

#### SQLite FTS Full-Text Search

`radio_stations_fts` table (SQLite FTS4) indexes station name, tags, country, and language. Dedicated FTS search channels provided per field via `RadioStationDao`.

#### Station List Sorting

Sort options via toolbar button dialog:

| Mode          | Description                                        |
| ------------- | -------------------------------------------------- |
| Custom Order  | Manual arrangement (favorites only; long-press drag to reorder) |
| Name          | Alphabetical order                                 |
| Click Count   | By global click popularity from radio-browser.info |
| Votes         | By community vote count                            |
| Recent Change | By last modification timestamp                     |

Current sort mode displayed with ↑ (ascending) / ↓ (descending). Tapping the same mode toggles direction. Preferences are persisted. Long-press drag to reorder works in any sort mode: dragging bakes the currently displayed order into "Custom Order", so manual reordering takes effect immediately and persists, while the remaining stations keep their sorted relative order. The multi-criteria search page also supports sorting (no "Custom Order" option; adds "Default Order" — the database relevance ranking).

#### Shuffle Play

Random play button on the station list toolbar. Picks a random station from the local database, retrying up to 10 times (10-second timeout each) to find a working station.

#### Scroll to Top

Floating action button appears when list is scrolled down. Tapping smoothly scrolls back to the top.

#### Track History

Original RadioDroid already had track history. This version optimizes the parsing logic for stream ICY metadata (track name and artist), improving matching and display accuracy. Also fetches supplementary metadata via LastFM API.

**Player page tabs** (new): The player page now has a "Current Station History" tab and a "Track History" tab — the former shows the currently playing content at the top (station icon, track, artist) with the filtered history of the current station below; the latter shows the full track history of all stations. The currently playing track is continuously written to the history, visible in both tabs; the top "now playing" header is tappable and opens a track details panel (with lyrics and copy info actions).

#### Built-in Lyrics (new)

"View lyrics" in track details no longer depends on QuickLyric (delisted from both Google Play and F-Droid). The app now ships a built-in lyrics panel with loading / content / no-result states and source attribution; instrumental tracks show a dedicated message, and synced lyrics (LRC) are displayed as plain text with timestamps stripped.

**Lyrics source fallback chain** (built-in sources, tried in order until a hit):

1. **LRCLIB** (open lyrics API): exact match (artist+track+duration) → artist+track search → generic keyword search, scored by synced availability, duration closeness and title similarity; custom instance URL supported (default lrclib.net)
2. **LrcAPI** ([HisAtri/LrcApi](https://github.com/HisAtri/LrcApi) aggregator, public instance api.lrc.cx): title/artist query returning raw LRC text; self-hosted instance URL supported
3. **NetEase Cloud Music** (unofficial public API, enabled by default): improves hit rate for Chinese tracks; can be disabled in settings

Lyrics are cached in the local Room database keyed by artist+track (30-day expiry) to reduce repeated network requests. The settings "Lyrics" section lets you switch source mode (built-in / external lyrics app) and configure instance URLs, with a header note explaining the fallback order and instance configuration; in "external lyrics app" mode lookups are handled by a compatible app (QuickLyric intent protocol) and the built-in source options (instance URLs, NetEase toggle) are disabled automatically.

**Optional auto-fetch**: "Auto-fetch lyrics" in Settings → Lyrics is off by default. When enabled, lyrics are looked up automatically only while the full-screen player is visible and playing, and only when both artist and title are available. A found result adds an accent dot to the lyrics button; no result, instrumental tracks, or missing metadata keep the button unchanged and send no request. Lookups are debounced (1.5 s), cache-first, backed by a 7-day negative cache, coalesced per song, and cancelled when the track changes, so tracks without lyrics are not requested repeatedly.

#### Station Icons

The app uses a smart multi-level caching strategy to ensure two core experiences: **show icons as fast as possible, show primary icons whenever possible**.

**Icon Sources** (progressive fallback):

1. **Primary Icon**: Server-provided `IconUrl` (highest priority)
2. **Progressive Fallback**: Tries each URL in sequence, jumping to the next on failure:
   - `apple-touch-icon.png`
   - `apple-touch-icon-precomposed.png`
   - `android-chrome-192x192.png`
   - `favicon.ico`
   - Google Favicons service (last resort)
3. **HD Icon Discovery** (new): When a fallback icon loads for a station with homepage URL but no icon URL, the app parses the homepage HTML in the background to find high-resolution `<link>` tag icons

**Smart Display Logic**:

After loading, icons are automatically adapted based on actual size:

- Icon ≥ 50% of display area → `CENTER_INSIDE` original display, crisp and clear
- Icon < 50% of display area → Scaled up to display size, blurry but identifiable
- ImageView forced to square aspect ratio to prevent row height distortion

**Caching Strategy**:

| Feature         | Description                                                                                                                              |
| --------------- | ---------------------------------------------------------------------------------------------------------------------------------------- |
| Layered Cache   | Favorite station icons go into permanent cache (never deleted), others go into semi-permanent cache (7-day expiry)                       |
| Fast Display    | When opening a page, cached icons display immediately regardless of source, ensuring users see icons at first glance                     |
| Smart Upgrade   | Stations with fallback icons silently retry the primary icon every 4 hours; if no primary icon exists, attempt HD discovery              |
| Size Protection | A newly fetched icon smaller than the currently displayed one will not replace it, preventing degradation                                |
| Source Tracking | Each cached icon is marked with its source (primary/fallback). Primary icons are never retried; fallback icons are periodically upgraded |
| User Control    | Icons can be disabled in Settings to reduce cache size, ideal for users with limited storage                                             |

**Flow Diagram**:

```
Open page → Cached icons display immediately (speed first)
         → Stations with fallback icons:
           ├─ Has IconUrl → Retry primary icon after 4h in background
           │  ├─ Success & ≥ current size → Replace cache and display
           │  └─ Failed or < current size → Keep current icon
           └─ No IconUrl → Parse homepage HTML for HD icons in background
              └─ Success → Auto-replace cache and display

No cache → Load IconUrl from network → Success → Save to file cache + smart display
                                       → Failed → Progressive fallback (5 URLs)
                                              → Any success → Save file cache + mark fallback source + smart display
                                              → All failed → Show placeholder icon
```

#### Player

Dual-engine playback:

- **Media3 (ExoPlayer)**: HLS, ICY (Shoutcast) supports stream metadata parsing (since v1.15 the playback core has been migrated from the discontinued standalone ExoPlayer 2.x to the officially maintained AndroidX Media3; after the migration, systems before Android 6.0 are no longer supported)
- **MediaPlayer**: Via StreamProxy for metadata capture
- Live ICY metadata extraction (song/artist) for track history
- LastFM API for supplementary track artwork

Also supports: external player, MPD protocol, DLNA speakers (automatic LAN discovery, available in both play and free variants), Chromecast (Play variant only).

DLNA playback prefers the station's direct stream URL (HTTP MP3, etc.). HTTPS, HLS and AAC/AAC+ stations are first decoded by an on-device relay and pushed as HTTP WAV, so they also play on DLNA renderers that only support HTTP MP3/WAV (the phone and speaker must be on the same LAN; the phone stays silent during relay). While casting, the notification and media card show "Playing on <speaker>", and pause/play/stop control the speaker directly with only a single notification; playback continues when the app is in the background or the screen is locked. On Android 13 and later, LAN DLNA speakers are also listed in the system Media Output panel (on stock ROMs; custom ROMs such as MIUI list only their own MiLink/Bluetooth devices and never show third-party DLNA routes, so use the in-app "Play to device" panel there). If the upstream station cannot be decoded, the app stops the speaker and reports the failure. If the app process is killed or the app is reinstalled, the relay stops and some speakers stay in "playing" with the indicator on but no sound; the next app launch automatically sends Stop to that stale session. HTTPS streams are no longer pushed directly because some speakers (Xiaomi speakers have been observed to hang) freeze their UPnP service on HTTPS. While casting, picking another station sends it to the current speaker; switching to the phone, MPD, Cast or an external player stops the cast first, and switching to another DLNA speaker stops the previous one, so devices never play at the same time. While casting, the hardware volume keys adjust the speaker volume. While the device panel is open it re-scans every 15 seconds, so speakers powered on later are still found, and devices not seen for 60 seconds are removed; if a speaker cannot play a direct stream URL, the app automatically retries once through the on-device relay.

#### Playback Performance Optimizations (Hardware Decoding / Audio Offload)

To reduce CPU usage and battery drain during playback, the player offers the following optional optimizations (all in **Settings → Player**):

- **Prefer hardware decoder** (on by default): Prefers the device hardware audio decoder. If hardware decoder initialization fails, playback automatically falls back to software decoding so it always keeps working. Turning it off restores the system default decoder order.
- **Audio offload (experimental, off by default)**: The app automatically detects whether the device supports audio offload (requires Android 10 or newer and compatible hardware). When supported, you can enable it manually to hand decoding over to the DSP, greatly reducing battery and CPU usage; the equalizer and other audio effects will not work while enabled. The toggle is disabled on unsupported devices.
- **Adaptive buffering on low-RAM devices**: On low-memory (old/entry-level) devices the maximum buffer is automatically capped at 15 seconds to reduce memory usage and OOM risk, without affecting the minimum buffer or playback stability. Regular devices keep their existing buffering baseline.

#### Volume Control

The in-app volume slider uses a dB-linear mapping: 0 is mute, 100% is 0dB full power, with roughly 0.34dB per step in between, giving uniform perceived steps and no dead zones across the range; during brief audio focus loss the volume is automatically ducked to about -12dB.

#### MPD (Music Player Daemon) Support

MPD (Music Player Daemon) is an open-source audio playback server program that typically runs on Linux servers, NAS devices, or Raspberry Pi. RadioDroid supports streaming radio stations to a remote MPD server for playback. This feature is useful for:

- **Home Audio System**: Run MPD on a home server and push radio streams to your home speakers via RadioDroid
- **NAS/Raspberry Pi Music Center**: Use idle NAS or Raspberry Pi as an audio output device
- **Multi-Room Sync**: Leverage MPD's multi-client capabilities to sync the same radio across multiple rooms
- **Remote Control**: Use your phone as a remote control for playback on distant devices via MPD

**How to Use**:

1. Ensure you have a running MPD server (must be accessible from your phone on the same LAN or via public network)
2. Go to **Settings → External Player → Music Player Daemon**
3. Enable the "Enable MPD" toggle
4. Tap **"Your servers"** to add an MPD server:
   - **Name**: Custom identifier (e.g., "Living Room", "Office NAS")
   - **Host**: IP address or domain name of the MPD server
   - **Port**: MPD listening port (default `6600`)
   - **Password**: Fill in if MPD has password authentication configured; leave blank otherwise
5. After saving, tap the server entry to test connection status
6. Select MPD as the target player in the player selector dialog

**Technical Details**:

| Item                 | Description                                                                |
| -------------------- | -------------------------------------------------------------------------- |
| Protocol             | Native MPD text protocol (not HTTP), direct TCP Socket connection          |
| Authentication       | Supports optional MPD password authentication                              |
| Connection           | App establishes direct TCP connection to MPD server, no intermediate proxy |
| Supported Operations | Play, Pause, Resume, Stop, Volume Control                                  |
| Multi-Server         | Save and switch between multiple MPD server configurations                 |
| Network              | LAN recommended; public access requires firewall rule for MPD port         |

**Notes**:

- MPD is an existing feature from the original RadioDroid; this fork has not modified or tested it, documentation is provided for reference only
- Network connectivity between phone and MPD server is required (same WiFi or VPN)
- Before first use, verify MPD is reachable from your phone (test with `telnet <IP> 6600` in terminal)
- If connection fails, check: MPD service running?, correct port?, firewall rules?, password match?

#### Proxy Support

HTTP and SOCKS5 proxy with username/password authentication. Settings serialized via Gson. Uses `proxyAuthenticator` (fixed from the original's incorrect `authenticator`).

#### Equalizer

Two sets of presets available. One uses the Android system's built-in equalizer presets, whose names and sound profiles may vary across device manufacturers; the other is built into the app, featuring "Vocal" (optimized for news, talk shows, podcasts) and "Music" (general-purpose tuning for music stations).

Also supports per-station equalizer customization: tap the equalizer button in station details to configure equalizer parameters for individual stations, enabling automatic switching to different sound profiles when switching stations.

The equalizer page has a new "Apply to" scope selector at the top (Issue #58): **All stations (global)** (default) edits the global configuration that affects every station, while **Favourite stations** provides a dedicated set of settings independent from the global ones (enable switch, preset, band sliders and bass boost are separate and persist over time) — turning on its enable switch writes the current favourite-station configuration to every station in the favourites list (per-station settings take precedence over the global one, so favourites take effect immediately), and turning it off removes those per-station settings and falls back to the global configuration. While the switch is on, preset/slider/bass-boost changes are synced to all favourite stations as well. Batch applying and per-station configuring follow a "last operation wins" rule. The favourite-stations page shows boundary-case notes at the bottom.

#### Per-Station Buffer Strategy

The station details page provides a **Buffer Strategy** configuration button, allowing you to set a specific playback buffering strategy for each individual station:

| Strategy        | Description                                                         | Best For                       |
| --------------- | ------------------------------------------------------------------- | ------------------------------ |
| Light Buffer    | Plays after 2.5s buffering, low memory usage, low latency           | Stable networks, fast playback |
| Enhanced Buffer | Plays after 10s buffering, absorbs network fluctuations             | Occasionally unstable networks |
| Extreme Buffer  | Plays after 30s buffering, maximum resilience against interruptions | Moderately unstable networks   |

**How to Use**: Open station details, tap the "Buffer Strategy" button, and select the strategy that best fits the station. Settings are saved automatically and take effect immediately (if the station is currently playing, playback restarts with the new strategy).

**Why per-station?**: Different radio stations have vastly different stream server quality — some are rock-solid and benefit from light buffering for quick response, while others experience frequent interruptions and need longer buffers to play smoothly. Setting a strategy per station gives you the best balance between playback speed and stability.

**Note**: Longer buffer times may cause the track history to get out of sync with what you're actually hearing. This is because the track history shows the current song from the radio stream, while your player — due to the longer buffer — is still playing content that entered the queue earlier. For example, you might still be hearing Song A, but the track history already shows Song B's title. The longer the buffer, the larger this gap becomes. Light buffer (2.5s) essentially avoids this issue.

#### Station Notes

Attach a **personal note** to any station to mark your listening preferences (e.g. "jazz", "evening listening", "crystal clear"), covering what the official radio-browser tags cannot express.

**Editing**: tap the note row in the expanded area of a station list item, or the note row on the full-screen player info page; notes can be saved or cleared, and input is truncated by the actual display width so it never wraps inside the note row.

**Display and search**: the "Station notes" toggle under Settings → Appearance (off by default) — when enabled, standard-mode station cards grow uniformly to show the note row and search matches station notes as well; when disabled, the list stays as before and search ignores notes. Compact and grid views never show notes.

**Export/import and backup**: notes are stored in a standalone JSON file (kept separate from favourites, the database and settings):

- Local export/import: "Export Notes / Import Notes" under Settings → Backup and Restore → Station Notes Backup; exporting with no notes asks for confirmation first, importing an empty file is a no-op with a notice, and an invalid format leaves local notes untouched
- WebDAV backup/restore: a dedicated "Station notes" item (remote file `station_notes.json`), included in "All" operations; restore merges over the local notes (remote entries override matching stations, other local notes are kept)

#### ️ Multi-Language UI

Language selector in settings: System, Chinese, English, Russian, Spanish, German, French, Italian, Greek (8 languages in total). Loaded dynamically in `ActivityMain.onCreate()` via `initAppLanguage()`. All new and modified UI code has full multi-language support.

#### Dark Theme

Light/dark theme toggle in settings. Fixed incorrect colors on certain UI elements in dark mode. Text colors automatically adjust per theme.

#### Color Schemes

Settings offer 8 preset color schemes: Lake Teal (default), Classic Blue, Forest Green, Violet, Rose, Sunset Orange, Graphite, and Pure Black. On a fresh install the theme defaults to Auto (follows the system light/dark setting) and the color scheme to Lake Teal. Each scheme defines a separate set of colors for the light and dark themes — same hue, individually tuned brightness — so they stay clear and attractive in both. A scheme applies consistently to the toolbar, status bar, player bar, buttons, selected text, sliders, tab underline, and the "now playing" highlight box. Pure Black additionally switches the window and content surfaces to true-black tones in dark mode, ideal for power-saving on OLED screens. The picker shows a live color swatch for every scheme (toolbar color block + accent dot + selection mark), and the status and navigation bars refresh as soon as you switch schemes or rotate the screen.

#### UI Polish

A full visual pass over the original interface, leaving page structure, navigation and interactions unchanged:

- **Design tokens**: project-wide spacing, corner radii and type scale unified into one token set (4dp spacing base, 7-step type scale)
- **Color roles**: hardcoded colors scattered across layouts consolidated into theme attributes, so every element follows the light/dark theme and the 8 preset color schemes
- **Status markers**: the background of unavailable and server-deleted stations moved from hardcoded pure yellow/red to theme attributes — light tints with dark text in the light theme, dark tints with light text in the dark theme, so station names stay readable in either theme
- **App shell**: the tab bar now uses a surface background with an accent-colored selected state and a thicker rounded underline (previously both selected and unselected text colors were hardcoded white, making the selection nearly invisible); drawer and bottom navigation text colors follow the scheme; content and cards are layered for depth
- **Lists**: station rows are now cards (12dp radius, no shadow, whitespace instead of straight divider lines), with click feedback in icon mode, consistent row heights and icon sizes, and a three-level text hierarchy; in large-icon mode the row height and spacing are further tightened for a denser list
- **Playing highlight**: the "currently playing" station row draws a 3dp rounded highlight frame around the station icon in the current scheme's accent color, with a translucent accent overlay and a bold title — shown in both large-icon and compact list modes as well as the favourites page's icon (grid) mode; in grid mode the frame container (80dp) and icon (72dp) are equal in width and height with even spacing on all sides, so the frame is perfectly square. With circular icons enabled, the frame and overlay are clipped to a circle too, so no square corners peek out around the round icon
- **Player**: mini player and full-screen player share rounded artwork with a soft shadow and circular control buttons meeting the 48dp touch target; when nothing is playing the artwork falls back to the last played station's icon (no longer a blank page); the two tab rows are merged into a single-row five-segment control (Album art | Info | Station tracks | History | Recordings, all five pages kept) with an accent-colored pill for the selected segment, label color picked by luminance, and two-way sync between in-page swiping and the segment highlight — the freed row height gives track lists more visible rows
- **Settings & dialogs**: accent-colored section titles matching the type size of other settings rows, 16dp dialog radius with text-button style, Material text fields and dropdowns
- **Confirmation dialogs**: the WebDAV restore-favourites confirmation dialog now shows its explanation on separate lines (bullet points) with equal-width, evenly spaced "Overwrite / Merge / Cancel" buttons to prevent mis-taps
- **Touch targets**: action button touch areas unified to ≥48dp (was as small as 24–36dp in places)
- **Action labels**: the 8 action icons in a station's expanded details (home/share/favorite/alarm/buffer/equalizer/relay/refresh) now show text labels underneath, so their meaning is obvious at a glance
- **Motion**: a subtle press lift/scale on list cards and a 150ms crossfade when switching between the mini player and the full-screen player; all transitions stay under 200ms and respect the system "animations off" setting
- **State feedback**: empty and error states now show a centered vector icon with primary text and an action button; search lists gained a centered loading state that is mutually exclusive with the empty state to avoid flashing
- **Empty-state coverage**: favourites, recordings, song history and alarms share one empty-state style (centered vector icon + caption); empty states inside the full-screen player's pager are centered within the remaining visible height instead of being clipped
- **Track lists**: the "current station tracks / song history / recordings" lists in the full-screen player gained 1dp row dividers so entries no longer run together, with the same divider color as the "currently playing" row so they no longer differ in shade in the dark theme
- **Unified forms**: the WebDAV server configuration dialog now uses Material `TextInputLayout` outlined fields (floating label, password visibility toggle), matching the other settings forms

#### ️ Other Features

- **Favorites**: Add/remove with undo snackbar, long-press drag to reorder (works in any sort mode; dragging switches to Custom Order), swipe-to-delete, M3U import/export (exported files include station icon URLs; covers missing from older files are backfilled automatically once the local database is synced); also available under Settings → Backup and Restore → Favorites Backup, where import offers merge or overwrite
- **History**: Played station list, keeping up to the 100 most recent distinct stations (replaying a station moves it to the front instead of duplicating it), with one-tap clear; no longer exported separately — play history is included in the App Settings Backup and merged with deduplication on import (Issue #58)
- **Built-in Lyrics**: "View lyrics" opens a built-in lyrics panel; sources are tried in fallback order LRCLIB → LrcAPI → NetEase Cloud Music, with custom/self-hosted instance URLs and local caching supported — see the "Built-in Lyrics" section for details
- **Sleep Timer**: Immersive dark glass bottom sheet with a large countdown, expected stop time, and a draggable 1–120 minute slider; six presets (5/10/15/30/60/90 min) plus any custom minute, cancel/start actions, and remembered default duration
- **Total Listening Time**: A "Total listening" chip is always shown in the hero area of the station info page (below the buffer/data chip row; HH:MM:SS, ticking every second while playing, 00:00:00 for never-played stations). It accumulates per station since app installation and persists until uninstall; the data is carried along by Settings export/import and WebDAV settings backup/restore (Issue #58)
- **Station Listening Statistics**: A new entry under Settings → Other → Statistics opens a compact list (station icon · name · total listening time) that only includes played stations, sorted by accumulated time in descending order; stats are stored per device source bucket and merged by source on import (per source the larger value is kept, repeated imports never accumulate); with multiple sources the stats page toolbar offers a "total across sources / this device only" toggle (Issue #58)
- **Alarm**: Schedule a station to play at a specified time. Alarms are one-time by default; enable the "repeat" toggle in the alarm editor for daily recurrence
- **Recording**: Record live radio streams to audio files without storage permissions; long-press a recording to export it to a chosen location or share it to other apps
- **Station Detail Expansion**: Website visit, share, alarm
- **Trend Icons**: Click trend indicators (rising/falling/flat)
- **Country Flags**: Flag icons per station in list view
- **Android TV**: Auto-detect TV devices, channel management
- **Network Type Indicator**: Shows Wi-Fi or mobile data icon during playback for at-a-glance network awareness
- **Update Check**: A "Check for update" entry in Settings plus an optional "Check for update automatically" toggle (checked silently at app start, at most once per day, optionally Wi-Fi only). The latest version is fetched from the GitHub Releases API and compared to the current one, showing a prompt with the version and APK size; "View release details" opens the GitHub Release page with the full notes (the Chinese-only body is not shown in-app, so non-Chinese users are not presented with text they cannot read). The new APK can be downloaded with one tap and a progress notification. The APK is saved to the system "Downloads/RadioDroid" folder, and the app shows a prompt with an "Open Downloads" button; tap the APK in your file manager to install it (the app no longer requests the "install unknown apps" permission, reducing Play Protect false positives) (Issue #62)

---

## Changelog

> 完整的历史记录已迁移至 [CHANGELOG.md](CHANGELOG.md)。

---

<p align="center">
  
  <sub>Built with ❤️ based on <a href="https://github.com/segler-alex/RadioDroid">segler-alex/RadioDroid</a></sub>
  
</p>
