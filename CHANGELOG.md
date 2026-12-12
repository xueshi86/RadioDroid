# Changelog
All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.0.0/).

> 以下为 fork 后本项目发布的版本历史（原维护于 README 的 Changelog 章节，2026-08-26 整合迁入，README 现仅保留入口链接）。

## v1.17

*2026-12-05*

**网络指示灯改为统一图标（用户反馈）**

- **调整**：取消「空心格」与格数编码。WiFi 与移动数据各有一枚**同标准**的实心图标（`ic_conn_wifi` 弧带、`ic_conn_signal` 信号条）：同为 24dp 画布、同样的视觉粗细、都不含空心格，**形状只区分网络类型，颜色只表达质量**（绿/黄/红），换网或换档时图标大小、粗细不再变化
- **修复**：上一版把两种网络并成同一枚「信号条」图标，导致 WiFi 下显示的是流量的信号条造型，与当前网络不符；现恢复按网络类型选图标，同时保持「同标准实心、无空心格」的新规范
- **清理**：删除 6 个旧的分档图标（WiFi/移动数据 × 三格/二格/一格），布局预览图与注释同步
- **文案**：设置页「网络状况指示灯」说明由「颜色与格数」改为「颜色」，同步 8 种语言

**硬件解码起播不再逐个电台试错（用户反馈）**

- **现象**：测试机上 AAC 电台每次起播都要先试硬件解码、等看门狗超时（缓冲足够但位置冻结约 4 秒）后才回落软件，每个同类电台都被拖慢数秒
- **方案**：新增 `DecoderCompatibilityStore`——看门狗确认某编码在本机硬解不可用时（缓冲 ≥5 秒仍不吐 PCM）把该编码记入本机记忆；之后同编码电台在**创建解码器时**就直接走软件候选，不再先试硬件再回落
- **取舍说明**：没有采用「后台合成码流探测」——厂商解码器是否可用取决于具体码流（同一条流换设备/换版本即正常），MediaCodec 能力查询也只会报告「支持」，探测无法预判；以真实播放的失败证据学习，效果等价且没有额外耗电与误判
- **安全网**：记忆 7 天后自动过期重试一次，系统/ROM 更新后仍有机会用回硬件；已在用软件解码时看门狗不再判「硬解卡死」，避免无谓的重建
- **文案**：硬件优先开关的说明同步补充「记住本机不可用的编码」，8 种语言

**修复 iHeart 字段格式把广告块当艺术家/曲目（用户反馈）**

- **现象**：播放 102.7 KIIS FM 等 iHeart 电台时，广告段仍被识别为艺术家「Spot Block」、曲名「End」
- **根因**：iHeart 已改为字段串下发元数据（`title="End",artist="Spot Block",song_spot="T"…`）；v1.17 加入的非音乐节目标识检测只锚定整串开头，而该串串首是 `title=` 而不是 `Spot Block`，保护未命中，解析结果仍是「艺术家 Spot Block + 曲目 End」，看上去像问题复发
- **修复**：解析成功后再对拆出的「艺术家」复核一次——它本身是广告块/节目段标记时，还原为单一节目名（如 `Spot Block - End`），不再产生假艺术家；标记检测同时归一不间断空格等 Unicode 空白、剥掉串首引号与标点噪声，避免带前缀噪声的标记绕过锚定匹配
- **新增**：回归测试 2 例（iHeart 字段串、带引号与前置空白的标记），单元测试全部通过

**修复 WebDAV 备份/恢复任务卡在「任务进行中」（用户反馈）**

- **现象**：恢复备份后两项入口一直显示「任务进行中…」，强杀应用重启后仍然如此；任务进行中「备份」「恢复」按钮依旧可以点击
- **根因**：网络类错误被当作「可重试」交给 WorkManager 退避重试，最多 6 次、指数退避（30 秒→1 分→2 分→4 分→8 分），真机 `dumpsys jobscheduler` 里能看到该任务挂着 8 分钟的最小延迟反复排队；WorkManager 的任务是持久化的，所以强杀重启后仍在排队，界面就一直停在「任务进行中」。另外原实现只把摘要改成「任务进行中」，**从未禁用入口**，用户可以在任务进行中反复发起
- **修复**：网络错误最多重试 1 次（10 秒线性退避），失败立即如实报错，不再出现十几分钟的假「进行中」
- **修复**：进入「备份和恢复」页面时，若发现排队任务没有开始时间（旧版本遗留）或排队超过 5 分钟，自动取消该残留任务并把界面恢复为可操作状态
- **修复**：任务进行中禁用「备份」「恢复」两个入口（置灰），点击不再能重复发起

**WebDAV 连通性检查说明（用户反馈）**

- **排查**：真机日志显示连通性失败是 `java.net.ConnectException: Failed to connect to /192.168.1.103:5005 … ECONNREFUSED`——服务器端口没有服务在监听，与密码是否正确无关，因此输错、输对密码都只会显示同一个失败结果；请在服务器侧确认 WebDAV 服务已开启、地址与端口可用。保存配置后应用会自动重新检测，服务器恢复后无需重启应用
- **修复**：导入应用设置时若服务器的地址或账号与原来不同，会一并清除本机保存的旧密码（旧密码对新服务器必然无效），避免带着错误密码去做连通性检查

**WebDAV 未配置/配置不完整的引导（用户反馈）**

- **修复**：新安装且未配置 WebDAV、或导入设置后只有地址与账号而缺少密码（密码加密绑定设备，无法随备份迁移）时，配置项统一显示「未配置」
- **修复**：配置缺失时点击「备份」「恢复」直接提示「配置不完整」并提供「编辑」入口，不再先让用户选完备份类型才发现无法执行
- **修复**：保存配置后立即用完整配置重新测试连通性并刷新本页状态；每次重测都会作废上一轮检测，配置改对后不会再停留在上一次的错误信息里（认证失败 / 网络错误 / 配置无效等仍分项显示）
- **新增**：「配置不完整」提示文案，同步 8 种语言资源

**修复导入备份文件时设置与备注互相混入（用户反馈）**

- **现象**：导入应用设置时，弹出的备份文件列表把「电台备注」备份也列了出来（两者扩展名同为 .json），容易选错甚至导入报错
- **修复**：应用内备份文件列表按文件名类型段过滤——「导入设置」只列 `RadioDroid_Settings_*` 备份，「导入电台备注」只列 `RadioDroid_Notes_*` 备份，互不交叉；若该文件夹里没有匹配项则退回按扩展名列出，保证被改名的旧备份仍能导入

**网络状况图标调整（Issue #62）**

- **调整**：「图标呼吸提示」默认关闭（此前默认开启）；曾手动开启过的用户保持原选择
- **优化**：起播阶段仍是黄色（连接/缓冲检测中），但**一旦真正出声（播放位置开始前进）立刻转绿**，不再要求先播满 1 秒；起播头 3 秒内播放器自身的状态抖动、瞬时不占也算正常播放，不会刚响就跳黄
- **优化**：出声后若缓冲余量变薄、出现中断或短暂重缓冲，才重新切黄；一次重缓冲超过 4 秒、数据停滞、断网才切红，与上一版的听感分档一致
- **优化**：迷你播放器指示灯刷新由 3 秒缩短到 1 秒，与全屏播放器同步，颜色切换跟手

**修复 AsiaFM 等电台播放不出声（骁龙硬件 AAC 解码器卡死）**

- **现象**：播放部分电台（AsiaFM 亚洲经典台等）时始终没有声音，缓冲时长一路涨到 40 秒以上后自动停止；其他电台正常
- **根因**：音频解码器选了骁龙平台的 `c2.qti.aac.hw.decoder`。该硬件解码器对这类流（24kHz 单声道 AAC 等）会卡死：只喂入 3~4 帧后不再产出任何 PCM，Codec2 管线被占满，播放器一直停在 BUFFERING，缓冲区只增不减。同一条流换用 AOSP 软件解码器 `c2.android.aac.decoder` 立即正常播放（真机对照验证：硬件解码 `state=BUFFERING / pos=0 / 缓冲持续增长`，软件解码 `state=READY / isPlaying=true / 进度正常推进`）
- **排查结论**：这不是本次缓冲重构引入的问题——用改动前的构建（同一份代码、去掉自适应缓冲）在同一台真机上对照，硬件解码器同样卡死；也排除了渲染器构造（换回系统默认渲染器）、起播时序（延迟起播）、缓冲参数（换回旧参数）三种可能。问题出在厂商硬件 AAC 解码器对这些流的处理上
- **修复**：保留硬件解码优先（省电、延迟低），并新增解码器看门狗——数据在到达（缓冲已够 2.5 秒）但播放位置连续 4 秒不动时，判定为解码器卡死，**仅对本次播放会话**改用软件解码器重建一次；识别不到异常就继续用硬件解码，不做「一刀切禁用硬解」（Issue #62）
- **同时修复**：Android 15+ 上每次停止播放会泄漏一个硬件解码器实例——Media3 1.11 的 `AsynchronousMediaCodecAdapter.release()` 先调用系统 `LoudnessCodecController.removeMediaCodec()` 再 `codec.release()`，两者之间无异常保护；解码器 flush 失败进入未配置状态时前者抛 `IllegalArgumentException: Could not extract codec loudness information`，导致 `codec.release()` 永不执行。累积两三个后新解码器申请直接 `NO_MEMORY`，系统资源管理器强行回收正在播放的解码器，声音随即断续、失真、像快放。新增 `RadioRenderersFactory` 用 `loudnessCodecController = null` 构造音频渲染器，响度仍由应用自己的 `LoudnessAudioProcessor` 负责（Issue #62）
- **修复**：网络监视回调注册后会立即回报一次当前网络，旧逻辑在起播阶段又对播放器做了一次重连准备（重复 prepare），现在只在「断网已停止、网络恢复」时才重连，正常起播与播放不再被打断（Issue #62）
- **验证**：真机连续切换 6 个电台，`NO_MEMORY`、解码器被系统回收、`Reset failed`、时间戳不连续异常计数均为 0；AsiaFM 亚洲经典台先选中 `c2.qti.aac.hw.decoder`（硬件解码），看门狗在位置冻结约 4 秒后自动切换 `c2.android.aac.decoder` 并正常出声，缓冲稳定在 4~5 秒不再增长；正常电台全程使用硬件解码

**修复设置备份跨设备导入被异常收听统计阻断（Issue #62）**

- **现象**：Android 12 上导出的 v1.16 设置备份在 Android 11 上导入时报「设置备份文件无效：Invalid listen stats data」，导致全部设置都无法导入
- **根因**：设置备份中的收听统计在导入前采用严格校验，只要存在一条异常记录（单台时长越界、名称或图标地址超长——库中存在使用数千字符内嵌 data URI 图标的电台），就会拒绝整个设置文件；而导出直接复制 SharedPreferences 原始串，历史异常统计可能原样带进备份
- **修复**：收听统计解析统一改为宽容策略——越界条目跳过、超长名称/图标截断到防御上限、桶数超限部分忽略，统计部分完全无法解析时只忽略统计并记录日志，不再阻断其余设置导入（Issue #62）
- **加固**：写入收听统计时同样截断超长名称与图标地址，避免异常数据再次进入设置备份（Issue #62）

**备注导入跳过提示更明确（Issue #62）**

- **调整**：导入备注存在被跳过的条目时，提示文案说明跳过原因（备注为空、电台标识无效或内容过长），并明确其余备注不受影响；同步 8 种语言资源（Issue #62）

**投屏按钮仅在电台页面显示（Issue #62）**

- **调整**：投屏（播放到设备）按钮改为只在电台相关页面显示，设置等页面不再出现；工具栏开关仍用于控制电台页面是否显示该按钮（Issue #62）
- **修复**：FREE 版设置中不再隐藏「播放到设备」开关，解决免费版用户无法关闭投屏图标的问题（Issue #62）
- **调整**：「播放到设备」（投屏）按钮默认关闭，需要的用户在设置 →「外观」→「工具栏按钮」中开启

**换台弹窗文案与小屏适配（Issue #62）**

- **调整**：换台弹窗「查看全部收藏/历史」改为「前往收藏/历史」，明确这是跳转到主界面列表而非显示子集；页签名称与底部导航统一（如西语「Ver todas las favoritas」改为「Ir a Favoritos」），同步 8 种语言资源（Issue #62）
- **优化**：跳转链接只占页签之外的剩余宽度，长文案单行自动缩小、放不下时省略，避免小屏设备上页签或链接被截断（Issue #62）

**播放缓冲改为全自动自适应（功能性变更）**

- **移除**：取消按电台设置的 3 档手动缓冲（轻量/增强/极限）及电台详情中的缓冲按钮、对话框与相关字符串；启动时一次性清理旧偏好键，老用户升级无感
- **新增**：会话级自适应缓冲控制器——不做任何持久化记忆，每次播放按当前网络、设备与电台实时状况自动决定参数，换台即重置
- **优化**：取消启动时的墙钟等待，起播门槛改由媒体缓冲阈值把关，配合后台持续蓄缓冲，起播速度明显提升
- **优化**：根据带宽余量、缓冲填充速率、重缓冲次数与长时间零字节自动分级处理；音频中断超过阈值时自动升档并重建播放器，避免无限卡顿
- **加固**：计量网络下限制缓冲上限减少流量浪费；低内存机型钳制上限且不再反复升档，避免「升档—仍卡—再升档」死循环；控制器异常时回落保守参数
- **修复**：网络恢复时优先从现有缓冲续播，不再直接重连导致刚恢复又断；地址失效（404/410）停止无意义重试
- **修复**：播放器内部停止（出错/断网超时/放弃）后界面按钮不再停留「正在播放」假播放态，统一回到待播放按钮
- **新增**：不可恢复卡死自动止损——升档次数用尽后仍连续无数据（播放中约 30 秒、起播阶段约 45 秒），自动停止播放并提示「当前电台暂时无法播放」，不再无限假播放
- **新增**：网络状况与「WiFi/移动数据」图标完全合并（图标略放大）——形状区分连接类型（WiFi 弧线 / 移动数据竖条），颜色 + 实心格数表达质量：绿 3 格全实心、黄前两格实心、红仅第一格实心，未达标的格子画成空心（三格恒定显示，缺几格一眼可见）；迷你播放器与全屏播放器顶栏共用同一图标，正在拉数据、蓄缓冲或重试时缓慢呼吸。全屏播放器信息页的缓冲胶囊恢复为原来的时钟图标（不再单独显示指示灯）。点击图标可查看具体原因（带宽不足、连接不稳定、电台无响应、地址失效等）、落后直播秒数，并可「重新连接」；地址失效时提供「重新解析地址」（显式点击触发、24 小时限频）
- **新增**：指示灯呼吸语义——正在拉数据/蓄缓冲/重试时缓慢明暗变化（红色节奏稍快），绿灯与无网络、地址失效、放弃止损等终态保持常亮，用「闪=在努力、稳=放心听」区分工作与稳定
- **调整**：指示灯分档改为按「用户实际听感」，不再只看缓冲量——持续稳定播放（即便缓冲只有 3~5 秒，如 Pyongyang）就是绿灯；出现过中断（短暂重缓冲，或 30 秒内重缓冲过）为黄灯；一次重缓冲超过 4 秒、数据停滞、断网、地址失效才红灯（Issue #62）
- **优化**：分档切换方向性防抖——变差（绿→黄→红）立即生效，不再出现「已经在断音却还亮绿灯」；变好只需 4 秒连续稳定即可回绿，不会因相邻两次采样抖动而反复跳色（Issue #62）
- **优化**：指示灯跟手与配色——由播放状态广播驱动刷新（点播放约 0.5 秒内出现、点停止立即消失），设置项改动即时生效；呼吸最暗时仍可辨色；起播超 30 秒无音频转红「电台无响应」，黄色灯文案补充「缓冲余量偏少」避免黄灯配「连接稳定」的矛盾
- **优化**：网络状况对话框的按钮顺序调整为左侧「重新连接」、右侧「关闭」，更常用的关闭按钮落在右利手更顺手的位置；「回到最新」更名为「重新连接」
- **新增**：设置 →「外观」→「界面」新增「网络状况图标」与「图标呼吸提示」两个开关（呼吸为图标的子设置，关闭显示时自动置灰并停止呼吸）：开启后显示当前使用的网络（WiFi/流量），并用图标的颜色与格数反映电台网络状况；关闭后不再显示该图标

**版本发布**

- **变更**：应用版本号升级至 1.17（versionCode 126）

**文档**

- **改版**：README 按高 star 开源项目版式重写——英文介绍在前、中文介绍在后，按使用场景分模块（收听、发现、曲目与歌词、电台库、个性化、备份更新、外放与兼容性），亮点与常用功能前置；内容按旧版 README 梳理迁移并补齐遗漏项（回到顶部、点击图标收藏/趋势箭头开关、dB 音量与自动缓冲、播放器四页循环、Last.fm 封面、歌词来源自定义、统计范围切换、镜像容错等），同时校正与项目实际不符的表述（配色名 Lake Teal、均衡器预设 Clarity、国家/地区数量等）；首页标语明确为「离线浏览，在线收听」，并移除未经实测的 Android TV 描述；新增 6 张应用界面截图（`docs/screenshots/`）与项目徽章，内容改为面向用户的使用说明；原详细版 README 备份为 `README_legacy.md`（本地保留、不跟踪）

## v1.16

*2026-11-29*

**修复本地电台列表卡顿与崩溃风险（Issue #61）**

- **现象**：用户升级 v1.15 后反映电台列表滚动极慢，随后闪退回桌面
- **根因**：本地电台页「国家→语言→全部」降级链路上的四条查询没有 `LIMIT`，一旦回退到「全部电台」就会把整个电台库（数万条）读入内存；而 v1.15 起列表更新改为主线程 `DiffUtil`（含移动检测），大列表下差异计算接近 O(N²)，低内存设备上表现为长时间卡顿（ANR）乃至 OOM 闪退
- **修复**：`getStationsByCountryCodeAll` / `getStationsByLanguageAll` / `getStationsByLanguageAndCountry` / `getAllStationsByClickCount` 统一补 `LIMIT 1000`，与排行、最近更新等列表的显示上限一致；列表适配器在数据超过 300 条时直接全量刷新，不再执行 DiffUtil；列表更新期间点按条目或侧滑删除不再因 `NO_POSITION` 抛数组越界
- **说明**：用户设备为 realme C25（4GB 内存，Android 13），与「大列表进内存 + 主线程 DiffUtil 导致低端机卡顿/闪退」的判断吻合；Issue 中「权限变多」经比对 1.14/1.15 两个 flavor 的发布 APK，实际仅新增 1 个普通权限 `CHANGE_WIFI_MULTICAST_STATE`（DLNA 组播发现，无需用户授权、不弹窗），其余权限在 v1.14 已存在

**Play 渠道减害与安装安全（Issue #62）**

- **包名变更**：applicationId 由 `net.programmierecke.radiodroid2` 改为 `com.xueshi86.radiodroid3`，与上游 RadioDroid 及旧版本完全隔离；旧版用户需先导出数据库/设置，卸载旧版后安装 v1.16 并导入数据
- **移除安装权限**：删除 `REQUEST_INSTALL_PACKAGES`，应用不再申请「安装未知应用」；自更新下载完成后不再由应用拉起安装器，而是保存到系统「下载/RadioDroid」目录，并提示用户打开下载目录，由系统文件管理器/安装器完成安装
- **下载目录**：Android 10+ 通过 MediaStore 写入公共下载目录；Android 9 及以下在已授予存储权限时写入公共下载目录，否则回退到应用专属外部目录，更新流程不中断
- **降低 Play Protect 误报**：去掉「应用内安装 APK」这一 PHA 启发式强特征，减少「可能有害」提示的触发面
- **targetSdk 36**：targetSdkVersion 33 → 36，适配 Android 15/16 强制 edge-to-edge（顶栏延伸至状态栏、底栏与列表避让导航栏），并满足 Google Play 新应用目标 API 要求
- **安装安全提示**：README 与 Release 页面增加 SHA-256、签名证书 SHA-256 与 Play Protect 误报处理指引
- **更新内容展示**：更新弹窗不再直接显示 Release 中文正文，改为显示版本号/安装包大小，并提供「查看更新详情」按钮跳转 GitHub Release 页面，避免非中文用户看到无法理解的文案
- **修复**：targetSdk 36 下 Android 16 主界面顶栏与状态栏重叠；返回手势直接退出应用（关闭预测性返回，恢复原有的「再按一次退出」逻辑）（Issue #62）
- **修复**：全屏播放器顶部标题行与系统状态栏重叠；改为由展开态顶栏（含 ⋮ 菜单行的迷你播放条）整体下移状态栏高度，全屏内容区不再重复留白，避免出现上下错位的空白条（Issue #62）
- **修复**：收藏/电台列表滚动时内容绘制到状态栏区域，状态栏图标与列表文字重叠；主界面增加固定状态栏底色（Issue #62）
- **修复**：收藏/电台列表上拉时标签页和按钮行随列表滚动并与状态栏重叠；主界面顶栏改为固定，只有电台列表滚动（Issue #62）
- **修复**：搜索关键词时结果列表反复被旧查询覆盖而抖动；搜索只保留一个结果观察者（Issue #62）
- **修复**：展开电台卡片时主页按钮图标不显示；`gmd-home` 字体图标替换为矢量图标 `ic_home_24dp`（Issue #62）
- **修复**：主页按钮改为普通 ImageButton 后，展开详情因 ViewHolder 类型不匹配崩溃；同步调整字段类型（Issue #62）
- **修复**：快速连续启动或 Activity 重建时，历史分页流被多个 `TrackHistoryViewModel` 重复收集导致崩溃（`Attempt to collect twice from pageEventFlow`）；`getAllHistoryPaged()` 改为每次调用返回独立的 Pager/LiveData（Issue #62）
- **优化**：所有列表页（收藏、历史、搜索、本地电台、分类/排行榜等）的「回到顶部」统一改为直接跳顶，不再缓慢滚动，避免低端机上长列表上滚长时间无响应
- **优化**：播放器切换弹窗的「显示全部」改为「查看全部收藏 / 查看全部历史」，文案随页签变化并加粗，避免误解为全部电台
- **修复**：详情为空时不再隐藏描述行，确保国家旗帜正常显示（如法国电台 📻 Radio Reccord Chill House）；电台名中的 emoji 保持原样，与全屏播放器一致（Issue #62）
- **发布**：1.16 起 release 构建使用独立 release keystore 签名，不再使用 debug 证书

**版本发布**

- **变更**：应用版本号升级至 1.16（versionCode 125）

**2027 年起 Android 开发者验证（ADV）应对：预授权引导**

- **背景**：Google 将于 2027 年 1 月起在全球推行 Android 开发者身份验证，未注册开发者的应用在 GMS 认证设备上会被系统拦截侧载安装与更新；本应用为免费公益项目、未在 Google 注册（注册需政府证件与 25 美元费用），因此按「免费路线」做用户自助引导，不改变分发方式
- **设置新增说明入口**：设置 → 其他 新增「安装政策说明（2027 年起）」，弹窗说明拦截风险、一次性预授权步骤（开发者选项 → 允许安装未验证应用 → 重启等待 24 小时 → 选永久允许）及 adb/Shizuku 备选安装路径；应用文案同步 8 种语言资源
- **下载完成弹窗追加提示**：更新包下载完成后提示用户，若系统因「未验证开发者」拦截安装，应到设置中的说明入口查看处理方法，避免误判为下载损坏
- **README 安装说明**：新增英文「Install Notes (Android Developer Verification, 2027)」章节，含预授权步骤（强调装后勿卸载、每台设备只需一次）、adb 命令与一键脚本，中文安装提示区仅保留指引链接
- **一键安装脚本**：新增 `tools/install-adb.bat`（Windows）与 `tools/install-adb.sh`（macOS/Linux），`adb install -r` 不受 24 小时等待限制
- **说明**：预授权为每台设备一次性操作，选「永久允许」后本应用后续安装与更新不再受影响；已安装应用不受校验影响，请勿随意卸载

**收听统计计时健壮性与落盘优化**

- **单调计时**：电台收听会话的起止与实时读数改用 `SystemClock.elapsedRealtime()`，不再受用户修改系统时间或 NTP 校时影响；此前墙钟前跳会一次性多记时长、后跳会漏记，极端前跳还会让单台秒数超过解析上限，在下次启动时被整条丢弃
- **异常时长防护**：单次结算时长收敛到 24 小时以内，正常每 60 秒结算一次的节奏不受影响，避免异常时间差写入不合理的大值
- **坏数据备份**：统计 JSON 无法解析时把原始串另存到独立键 `station_listen_stats_corrupt`，防止后续落盘覆盖主键后无法恢复
- **最终结算可靠落盘**：服务销毁路径改用同步 `commit()`，避免 `apply()` 异步写盘在进程随即被回收时丢失最后一次结算
- **后台增量落盘**：所有统计写入改由单线程队列串行执行，JSON 序列化不再占用主线程；按桶缓存序列化结果，只有发生变化的桶会重新序列化，导入来源桶保持不变时不再重复序列化
- **写入合并**：变更后延迟约 2 秒落盘，高频缓冲/暂停抖动产生的连续写入合并为一次，减少 SharedPreferences 磁盘 IO；导入与 UUID 迁移仍会立即安排落盘
- **冷启动优化**：统计文件改为首次访问时懒加载，不再在 `Application.onCreate` 主线程解析；启动自愈线程读取统计时会顺带在后台完成加载
- **导入上限补齐**：合并导入数据后对所有来源桶执行条数裁剪，同一来源桶多次导入不同文件也不会突破 500 条上限
- **实时时长按电台校验**：`getStationListenExtraMillis` 增加电台 UUID 参数，查看非正在播放的电台时不再把当前会话时长错算到该电台上
- **元数据及时持久化**：仅电台名称/图标变化、不足 1 秒时也会安排落盘，改名后不必等到下次累计满一秒才生效
- **线程可见性**：会话起始时刻、归属电台与播放状态标记为 `volatile`，供 UI/绑定线程读取时及时可见
- **落盘队列细节**：启用取消即移除策略，被取消的防抖任务立即从延迟队列出队；服务销毁的同步落盘等待上限由 5 秒缩短到 2 秒，超时后写入仍在后台继续，避免销毁路径长时间阻塞

**收听统计范围按钮文案优化**

- **问题**：统计页右上角按钮原为名词短语「统计范围」，用户看不出这是可点击的切换操作
- **修复**：改为动作型文案「切换统计范围」，明确告知点击后会切换统计口径；8 种语言同步更新（Switch range / Сменить диапазон / Cambiar ámbito / Bereich wechseln / Changer la portée / Cambia ambito / Αλλαγή εύρους）

**全屏播放器睡眠定时改为倒计时胶囊**

- **交互**：计时开始后，Hero 底部的圆形定时按钮就地展开为「月亮图标 + 剩余时间」胶囊并逐秒递减；点击仍打开定时弹层，可查看剩余、调整或取消
- **低时间提示**：剩余 60 秒内时间文字、图标与胶囊描边切换为主题强调色，静态提示、不闪烁，适配 8 套配色预设
- **恢复**：计时到点后胶囊自动收回圆形按钮，播放停止逻辑不变
- **服务端修正**：定时结束将剩余秒数归零并先广播更新，避免 UI 停在 `0:01`；开始定时立即广播，胶囊无需等待首次 tick；剩余时间改按单调时钟的结束时刻计算，主线程卡顿或 Doze 下显示不滞后
- **文案**：新增 `sleep_timer_chip_content_desc` 并同步 8 种语言

**歌词自动查询（新增）**

- **开关**：设置 →「歌词」新增「自动查询歌词」，默认关闭；说明文案从用户角度描述查询条件、按钮高亮与省电行为，同步 8 种语言
- **触发条件**：仅在自动查询开启、歌词来源为内置来源、全屏播放器可见且正在播放时查询；曲目需同时具备歌手与歌名，缺失或为「未知」占位时不发起任何请求
- **高亮**：查到可阅读歌词后，全屏播放器 Hero 底部歌词按钮右上角显示主题色圆点（白描边）并更新无障碍描述；无结果、纯音乐、元数据不足均保持默认，纯音乐按无歌词处理
- **性能**：元数据稳定 1.5 秒后再查询；缓存优先，新增 7 天「无歌词」否定缓存，避免广告/无歌词曲目反复联网；同一首歌的自动与手动查询单飞合并；切歌、收起播放器、暂停或关闭开关时取消在途请求并丢弃迟到结果
- **健壮性**：自动通道使用 8 秒单次调用超时与 12 秒总预算，独立 Dispatcher 可真正中断请求；临时网络错误不写否定缓存，同一首歌最多自动重试 1 次；歌词缓存增加 500 条上限与定期清理，缓存键改用 `Locale.ROOT` 归一化大小写
- **外部模式**：选择「外部歌词应用」时自动查询开关禁用并显示不可用说明，运行期也会二次拦截，避免逐首拉起外部应用

**修复 Android 14+ 更新本地数据库崩溃**

- **现象**：Android 14 及以上设备点击「更新本地数据库」（全量更新）时应用闪退；增量更新与播放不受影响
- **根因**：v1.16 将 targetSdk 提升到 36，但 WorkManager 仍为 2.7.1，其内置 `SystemForegroundService` 未声明 `foregroundServiceType`，全量更新调用 `setForegroundAsync()` 时被系统以 `MissingForegroundServiceTypeException` 终止进程
- **修复**：清单补充 `FOREGROUND_SERVICE_DATA_SYNC` 权限并合并声明 WorkManager 前台服务类型为 `dataSync`；`ForegroundInfo` 在 Android 10+ 显式传入 `FOREGROUND_SERVICE_TYPE_DATA_SYNC`
- **兼容性**：新增权限在 Android 13 及以下会被系统忽略，不影响旧版本；增量更新路径不启动前台服务，行为不变

**修复取消更新后再次更新卡在「准备中（可能被系统暂停）」**

- **现象**：更新过程中点取消，再次点击「更新本地数据库」后进度框一直停留在「准备中（可能被系统暂停）」，没有进度
- **根因**：取消操作与运行中的 Worker 共用更新锁，取消线程 3 秒拿不到锁就直接返回，取消标志与状态均未写入；被取消的 Worker 仍继续下载并持锁，后续新任务 5 秒抢锁超时失败；失败分支又因「开始时间在 30 分钟内」不清状态，残留的 `is_updating=true` 使界面永久显示暂停，且 `startUpdate` 因 `isUpdating()` 为 true 静默不启动新任务
- **修复**：取消时先无条件写入取消标志与状态，再取消 WorkManager；全量下载按批次检查取消标记并尽快释放更新锁；锁超时失败时若已取消或无有效运行任务则清理状态；`startUpdate` 在确有任务时提示「更新正在进行」并返回是否启动成功，不再弹出空进度框；进度框检测到僵尸状态持续 10 秒后按失败收尾
- **文案**：新增 `update_already_running` 并同步 8 种语言
- **补充修复**：取消流程在等待更新锁期间若检测到 `update_id` 已变化（用户已开始新更新），跳过后续取消操作，避免延迟执行的 `cancelAllWorkByTag` 误杀刚入队的新任务；新更新开始 5 秒内不再显示「可能被系统暂停」提示
- **补充修复 2**：取消更新时立即中止在途下载请求（OkHttp `Call.cancel()`），点「更新」时若锁仍被占用会即时提示「正在等待上一次更新退出…」并自动入队接管，等待期间对话框显示恢复现场提示，等待中被取消则立即退出
- **补充修复 3**：取消后的收尾阶段全面响应取消：在途请求（含响应体读取阶段，此前 execute() 返回即移出注册表导致数 MB 响应体读取期间无法中止）立即中止（OkHttp `Call.cancel()`）；下载后 JSON 解析改用 `JsonReader` 流式解析（大国响应数 MB，原 org.json 一次性解析不可中断、实测卡 8~15 秒），可在任意两条记录间响应取消；临时库批量插入按批检查。旧任务收尾从实测最长 54 秒缩短到 1~3 秒内释放更新锁；点「更新」时若锁仍被占用会即时提示「正在等待上一次更新退出…」并自动入队接管（等锁上限 15 秒兜底），不再误报「更新失败」

**高频模块稳定性与性能优化**

- **闪退防护（Android 13/14+）**：播放服务动态注册「音频设备断开」「音量变化」系统广播时未指定导出标志，在 targetSdk 36 设备上可能抛 `SecurityException` 导致播放服务崩溃；改为系统广播统一以 `RECEIVER_NOT_EXPORTED` 注册
- **闪退防护（生命周期）**：设置页网络检测、应用更新检查、数据库导入/导出，以及全屏播放器元数据回调中的 `requireContext()`/`requireActivity()` 改为空安全调用，避免操作进行中离开页面时抛 `IllegalStateException` 崩溃
- **收藏/历史查询**：`has()`/`getById()` 原先每次都线性遍历列表并为每条记录解析一次 UUID 别名 JSON，列表绑定时每行还会重复查询 2~3 次；改为列表内容变化时重建 UUID 索引，查询降为 O(1)，每行仅查询一次
- **UUID 别名表**：增加内存缓存，`resolve()` 不再每次调用都解析一遍 JSON（写入采用写时复制发布，避免后台记录别名与前台读取的并发竞态）；设置恢复等改写偏好的场景会主动失效缓存
- **台标读取**：内存缓存命中时不再重复做文件存在性与长度检查，滚动长列表时每行省去 2 次文件系统调用（缓存文件位于 filesDir 且所有删除路径都会同步失效内存缓存，无 stale 路径风险）
- **台标落盘**：截断检测与 PNG 压缩/写入原本在 Picasso 回调（主线程）执行，现移至后台单线程串行处理，完成后回主线程刷新视图，减少滚动卡顿
- **全量更新内存峰值**：临时库搬运到主库改为分页读取（每页 2000 条、按 rowid 稳定排序防丢行）写入，不再一次性把数万条电台全部加载进内存，峰值占用由数十 MB 降至约 2MB，降低低内存设备 OOM 风险
- **搜索性能**：模糊匹配改为带早停的限定编辑距离算法，编辑距离超过命中阈值即提前返回，输入搜索词时明显不相似的电台不再参与完整距离矩阵计算

**修复增量更新在整库替换后重放大量变更**

- **现象**：全量更新（或数据库导入/WebDAV 数据库恢复）后再点「增量更新」，会从最近的变更一直同步到上万条，看起来像把整个数据库重更一遍，长时间不停止
- **根因**：增量同步依赖持久化的「变更时间水位」（上次增量同步到的最新变更时间）。但全量更新、数据库导入、WebDAV 数据库恢复这三种"整库替换"操作完成后都没有重置水位——替换后的本地库已是最新完整快照，而水位仍停留在旧时间点，导致增量把水位以来的全部历史变更重放一遍；若替换用的快照比水位旧，还会静默漏掉之间的变更
- **修复**：新增 `resetIncrementalWatermark()`，在三种整库替换成功后清除水位，下一次增量自动以本地库最大 lastchangetime 重新锚定，只同步快照之后的真实变更
- **兼容性**：REPLACE 主键直写保证重放幂等无数据损坏；水位重置不涉及界面文案，无需新增语言资源

**文件选择器定位到上次导出目录（厂商选择器兼容）**

- **现象**：部分厂商（如小米）系统文件选择器在「导入」数据库/应用设置/电台备注/收藏电台时不定位到上次导出的目录（如 Download/RadioDroid），而是打开「最近/浏览」页面，需要重新翻找
- **根因**：从「下载」目录保存文件时，厂商选择器返回下载管理器的数字 ID document URI；导入时据此换算 `EXTRA_INITIAL_URI` 的逻辑无法从数字 ID 得到父目录，塞给选择器的是文件本身 URI，厂商选择器不识别即回退到「最近」
- **修复**：换算逻辑对下载管理器 URI 做专门处理——`raw:` 路径取父目录、数字 ID 反查下载条目的真实路径后换算为外部存储目录 URI（厂商选择器普遍支持），均失败时兜底到 Download 根目录；数据库、应用设置、电台备注、收藏电台的导出（CREATE_DOCUMENT）也统一补充同样定位，与导入对称
- **补充（厂商选择器完全忽略 EXTRA_INITIAL_URI 的机型，如小米 HyperOS）**：按厂商门控——原生等支持初始目录定位的设备保持原有 SAF 选择器行为完全不变；小米/Redmi/POCO 走备用方案：首次导入时通过 SAF 选择一次备份文件夹（文件夹授权由系统持久化保存，不受厂商选择器差异影响），之后每次导入直接在应用内列出该文件夹中对应类型的备份文件（按文件名倒序，点选即导入），不再经过厂商文件选择器；对话框提供「选择其他文件夹」「使用系统文件选择器」兜底。覆盖数据库、应用设置、电台备注、收藏电台四类导入。说明：导出能默认定位到上次目录是因为系统选择器对「保存」动作单独记忆位置，小米的「打开」界面不共享该记忆，因此导入无法用同样方式实现

## v1.15

*2026-11-28*

**新增 DLNA 音箱投屏（第一阶段：设备发现 + 应用内统一设备面板）**

- **设备发现**：新增自研精简 UPnP/SSDP 客户端（`dlna` 包），在 Wi-Fi 下搜索 `MediaRenderer`，解析设备描述并提取 AVTransport / RenderingControl 控制地址；新增普通权限 `CHANGE_WIFI_MULTICAST_STATE`，发现期间持有 MulticastLock 并绑定 Wi-Fi 网络
- **统一入口**：工具栏投屏按钮改为打开“播放到设备”面板（free 版同样可用），面板内并列展示 本机 / 外部播放器 / Cast 设备 / DLNA 音箱 / MPD 服务器；Cast 设备通过 androidx MediaRouter 枚举，DLNA 设备实时发现
- **推送播放**：选择 DLNA 音箱后通过 SOAP `SetAVTransportURI` + `Play` 把电台流地址交给音箱播放，成功后暂停本机播放，避免双声；DLNA 与 Cast 互斥
- **文案**：新增 3 条界面文案并同步 8 种语言；工具栏按钮名称由“投屏/Cast”改为“播放到设备”
- **说明**：本阶段仅覆盖直链（HTTP MP3/AAC 等）电台；HLS/HTTPS 兼容与通知栏系统媒体输出面板融合在后续阶段实现

**重做「播放到设备」面板并修复 DLNA 播放问题**

- **面板重设计**：标题下方显示当前电台；设备行改为 56dp 紧凑行（左类型图标 + 名称/副标题 + 右侧单个播放/暂停按钮），按 Cast / DLNA / MPD 分区，MPD 行与其他设备统一；停止与音量调节收进行尾更多菜单，顶部保留「启用 MPD / 添加 MPD 服务器」文字按钮，不再被 128dp 大卡片占满
- **本机暂停**：选择 DLNA 音箱后立即暂停本机播放并停止录音（此前只在 `isPlaying()` 为真时暂停，缓冲/切换瞬间会漏判，导致手机与音箱同时出声）
- **本机转码中继**：新增 `StreamRelayServer` / `PcmTeeAudioSink`，手机上用 ExoPlayer 拉流并解码为 PCM，再以“无限长 WAV（audio/wav）”经本机 HTTP 服务转发给音箱，从而支持只认 HTTP MP3/WAV 的 DLNA 渲染器播放 HTTPS、AAC/AAC+ 与 HLS 电台。实测小爱音箱 4683：HTTPS AAC、HTTP AAC+、HLS 三类电台均可正常出声，播放进度持续递增；中继播放器音量固定为 0，手机端不会出声，播放期间持有 WakeLock / WiFiLock
- **切台修复**：音箱正在播放 A 电台时，在新电台的面板里 DLNA 行此前显示“暂停”，点一下只是停掉旧电台，无法直接切到新电台；现在按电台区分，显示“正在播放：A”，点击即可把音箱切到当前电台
- **HTTPS 不再直推**：实测小爱音箱收到 HTTPS 流会卡死整个 UPnP 服务（TCP 9999 仍可连接但不响应、SSDP 也停止），需断电重启才能恢复；现在 HTTPS、HLS、AAC/AAC+ 地址一律走本机中继转成 HTTP WAV，MP3 等 HTTP 直链仍直接推送（因此中继要求手机与音箱处于同一局域网）
- **失败回滚**：上游电台无法解码或 15 秒内拿不到音频格式时，中继返回 503、关闭监听并回调上层，音箱停止播放、界面提示“投放失败”，不再让音箱停在“播放中”却无声
- **后台持续投放**：中继期间由 `PlayerService` 的前台通知保活。此前只持有 WakeLock，应用切到后台会被系统判定为缓存进程而冻结，中继线程随之停摆，表现为“手机一离开前台，音箱就断流”；现在退到后台（甚至锁屏）仍持续转发
- **音质与抗抖动**：中继改用低延迟 WiFiLock，音箱连接禁用 Nagle 并放大发送缓冲（256KB），PCM 缓冲增大到 512KB，并在开始推流前先攒约 2 秒音频，减少 WiFi 抖动造成的欠载爆音与断续
- **拖音修复**：此前在 `AudioSink.handleBuffer` 调用前整块写入 PCM，sink 缓冲不足返回 false 重试时同一段音频会被重复转发（实测输出比实时多 32%、AudioTrack 欠载计数 2 万+），音箱听起来就是拖音/结巴；现在只转发 sink 实际消费的字节，并按声明格式把推流限速到实时（44.1kHz 立体声 176.4 KB/s，实测稳定在 176 947 B/s）
- **投放按钮与真实状态同步**：面板打开期间及投放进行中都会轮询音箱的真实传输状态；只有音箱正在播放“当前电台”时才显示暂停按钮，正在放别的电台时显示「正在播放：X」和播放三角，点击即把当前电台覆盖过去；音箱端自行停止后界面自动回到播放状态并释放中继
- **中继健壮性**：PCM 缓冲改为非阻塞环形缓冲，音箱暂停或不读数据时不再卡住播放线程（此前会触发 StuckPlayerException 并使整个中继卡死），推流同时限制在实时速率以内

**投放融合系统播放：通知栏远程控制与媒体输出面板**

- **通知栏远程模式**：向 DLNA 音箱投放后，播放服务切换为远程输出模式，通知栏与媒体卡片显示「正在 <音箱> 上播放」，媒体键的暂停 / 播放 / 停止直接控制音箱（暂停后显示「已在 <音箱> 上暂停」），不再额外弹出第二条中继通知；播放状态以音箱真实传输状态为准，音箱端自行停止后通知自动收起
- **中继通知合并**：删除独立前台服务 `DlnaRelayService`，中继与音频解码由 `PlayerService` 统一持有前台通知、WakeLock 与 WiFiLock，投放期间始终只有一条通知，后台与锁屏保活能力不变
- **远程模式下的本机行为**：投放期间录音入口提示不支持（音频不在本机解码链路上）；拔出耳机、蓝牙断开不再暂停播放或关闭应用，手机屏幕音量键的“静音即暂停”也不再干扰投放
- **投放残留自愈**：音箱播放的是本机中继地址，进程被系统回收或覆盖安装时中继随之消失，部分渲染器不会自行超时——实测小爱音箱 4683 一直停在 `PLAYING`（指示灯常亮、时间为 0、无声）。现在中继投放期间会把音箱的 AVTransport 地址落盘，应用下次启动时自动给残留会话补发 Stop；直链投放不落盘、不受影响
- **系统媒体输出面板（Android 13+）**：新增 `MediaRoute2ProviderService` 实现 `DlnaRouteProviderService`，把发现到的 DLNA 音箱以音频路由形式发布给系统“媒体输出”切换器，可直接在系统面板里选择音箱投放当前电台；系统按需触发发现、面板关闭即停止扫描。实测本机 MIUI（Android 16）的输出面板只列出小米妙播/蓝牙等系统自有设备：它不发起 MediaRouter2 发现，且即使应用主动发现、系统已绑定本 Provider 并发布 DLNA 路由，面板仍不展示第三方路由（Chromecast 的系统路由同样未被绑定）；原生 Android 13+ 会正常请求发现并显示。应用内“播放到设备”面板仍是所有机型的可靠入口，API 30 以下系统不会加载该类，兼容性不受影响

**修复 DLNA 投放的状态一致性与入口冲突**

- **状态竞态**：投放状态由轮询线程与播放/暂停/停止操作并发修改，停止投放后一次在途的轮询仍可能把状态写回“播放中”，出现界面与通知显示正在播放、但会话已被清空的幽灵状态。现在会话状态统一加锁，并用代次/版本号丢弃过期的轮询结果与已作废的播放请求
- **轮询空转**：中继失败或清理会话后没有重算轮询开关，轮询线程会每 2 秒空转下去；现在所有清空投放设备的路径都会同步停止轮询
- **切换音箱**：从音箱 A 切到音箱 B 时只对新音箱发指令，旧音箱（尤其是直链投放）会一直播放且再没有控制入口；现在切换前先停止前一个音箱
- **切换播放方式**：选择 MPD、Cast 或外部播放器时不会退出 DLNA，手机与音箱会同时出声；投放中在列表里点新电台时只是恢复了旧流，界面已换台而音箱仍在放旧电台。现在 MPD/Cast/外部播放会先停止投放，投放中点新电台则把新电台重新投到当前音箱（闹钟仍在本机播放）
- **系统媒体输出面板**：发现请求的引用计数未配对，系统多次更新偏好后会重复开始发现、Service 销毁后仍在后台扫描并回调；现在开始/结束严格配对
- **设备换 IP**：设备列表判重只比较 UDN 与名称，音箱 DHCP 换地址后仍使用旧的控制地址，点击播放失败；现在同时比较设备描述地址与控制地址
- **系统路由服务权限**：`DlnaRouteProviderService` 此前 `exported=true` 却未声明绑定权限，任意应用都能绑定并触发投放/停止；现在声明 `BIND_MEDIA_ROUTE2_PROVIDER_SERVICE` 权限，并移除对该服务无意义的 `foregroundServiceType`
- **停止失败兜底**：停止音箱时若首次 SOAP 请求失败（网络抖动）会直接放弃，直链投放会留下一直播放且界面上已无控制入口的音箱；现在自动重试一次
- **残留会话清理重试**：启动时补发 Stop 若失败（Wi-Fi 尚未就绪）也会清掉落盘记录，音箱会永久停在中继死链上；现在仅停止成功才清除记录，并在下次打开设备面板时重试，同时避免把本进程正在使用的会话误判为残留

**提升 DLNA 设备发现与直链播放的可用性**

- **周期发现**：面板打开后新增每 15 秒重新扫描（此前只扫描一次 4 秒），音箱在面板打开之后才上电也能出现在列表里；系统媒体输出面板请求发现期间同样保持刷新
- **离线清理**：记录每个设备最近一次被发现的时间，超过 60 秒未再出现即从列表移除（正在投放/暂停的设备除外），避免列表长期保留已关闭的音箱
- **并行抓取**：设备描述改为并行抓取（最多 4 个线程），此前串行抓取时一台响应慢的设备会占满整个发现窗口，导致其他音箱漏检
- **直链回退**：直链投放后 15 秒内被音箱停掉（多为不支持该地址/编码）会自动改用本机中继重试一次；回退也失败则回滚投放状态并收起通知，不会卡在“播放中”

**完善 DLNA 面板交互与音量控制**

- **本地行状态**：投放时“RadioDroid/本机”行此前会把音箱状态当成手机状态显示为正在播放，点击还会误暂停音箱；现在投放时本机显示为空闲，点击会先停止投放再在手机上播放当前电台
- **设备菜单**：正在使用的音箱行新增溢出菜单，可停止投放、音量 ±10，与 MPD 服务器行的能力对齐
- **搜索提示**：播放面板始终显示 DLNA 分区，没有设备时区分“正在搜索…”与“未找到设备，请确认手机与音箱在同一 Wi-Fi”，不再显示成功能不存在的空列表
- **音量键**：投放模式下把系统音量键映射到音箱音量（此前只调整手机媒体音量，而中继播放器是静音的，按键没有任何效果）；退出投放后恢复控制手机音量

**补齐德/法/意/希腊文缺失翻译（共 1225 条）**

- **现状核查**：以默认英文 816 条为基准，四种语言存量缺口合计 1241 条（de 312 / fr 255 / it 256 / el 418）；其中各含 4 条 `translatable="false"` 条目（录制文件命名格式模板）按设计不翻译，实际补齐 1225 条
- **补齐**：de +308、fr +251、it +252、el +414，覆盖闹钟、缓冲策略、均衡器、多条件搜索、网络测速、数据库更新、代理、蓝牙/耳机行为、工具栏按钮、录音等此前缺失的全部界面文案；另将落后的 `values-en`（缺 204 条）与默认英文对齐
- **质量校验**：全部条目通过 XML 合法性校验、占位符（`%1$s`/`%d`/`%%` 等）与英文原文一致性比对、Android 转义规则扫描（`\'` `\"` `\n` `\u200b`），8 种语言对默认英文的缺失数归零（`translatable="false"` 条目除外）

**修复 Lint 检查中的必要问题**

- **Android 13+ 广播注册**：均衡器内部广播接收器补充 `RECEIVER_NOT_EXPORTED` 标志，发送端改为 `setPackage(getPackageName())` 显式限定包名，避免未来 targetSdk 升级到 34 后崩溃及隐式广播安全问题
- **无障碍**：3 处「回到顶部」悬浮按钮补充 `contentDescription`（新增 `content_desc_scroll_to_top`，同步 8 种语言资源）
- **兼容性**：电台名自适应字号改用 AppCompat `app:autoSize*` 属性，修复 API 23–25 上字号不自适应的问题；`@TargetApi` 统一替换为 `@RequiresApi`；过小的 10.5sp 标签提升至 11sp
- **资源一致性**：移除 ru/es 中与默认值重复且标记 `translatable="false"` 的 4 条死条目，消除 `Untranslatable` 警告
- **结果**：Lint 0 error，目标警告（`UnspecifiedRegisterReceiverFlag`/`Untranslatable`/`ContentDescription`/`UnusedAttribute`/`SmallSp`/`UseRequiresApi`）全部归零

**修复 CI 与代码审查发现的问题**

- **CI Gradle 版本不匹配**：升级 AGP 8.9.1 后本地 wrapper 已用 8.11.1，但三个 CI 工作流（android-ci / release / instrumented-tests）仍固定 `gradle-version: 8.5`，低于 AGP 8.9.1 要求的最低 8.11.1，CI 在配置阶段即失败；统一升到 8.11.1 与 wrapper 一致
- **CI lint 30 errors**：`DlnaManager` 引用 Media3 `@UnstableApi`（`StreamRelayServer`）未显式 opt-in，全量 lint 在 `abortOnError=true` 下报 30 个错误级告警会中断 CI lint 步骤；按其余 Media3 依赖类的统一写法补类级 `@OptIn(markerClass = UnstableApi.class)`
- **全屏播放器收藏监听器泄漏**：收藏按钮状态监听此前用方法引用 `this::updateFavouriteButton` 注册——每次进入全屏播放器都会创建新引用实例，去重失效，且退出时未注销（旧版 Observable 观察者用固定字段可成对注销）；改为固定字段 `favouriteUpdateListener` 注册并在 `stopUpdating()` 成对注销，消除应用级 `FavouriteManager` 对 Fragment 的持有累积与重复回调
- **README 过时描述**：README（中/英）仍保留已删除的「音量映射增强」开关、系统音量补偿表与指数曲线描述，按响度均衡改造后的实际行为（dB 线性音量曲线、失焦闪避 -12dB）重写「音量控制」章节
- **响度均衡说明文案改写**：设置页响度均衡的三条说明（功能主说明、开启时自动关闭音频卸载的提示、卸载被禁用的提示）原先偏技术化（dB 数值、峰值余量、解码链、校准/增益等术语），改写为用户视角——说清「换台时音量自动调平稳、约一秒生效」与「两者不能同时开」，同步 8 种语言资源；行为本身无任何变化
- **Wrapper 恢复官方下载源**：`gradle-wrapper.properties` 此前为绕过本机网络问题改指腾讯镜像，海外 CI 与贡献者可能变慢或不可达；恢复为官方 `services.gradle.org`，版本仍为 8.11.1
- **重建 Lint 基线**：`lint-baseline.xml` 中 177 条条目因代码变动已失效（lint 报告 `LintBaselineFixed`），按 free/play 两个变体重新生成并取并集，同时只保留既有已采用的告警类型（不新增对 `UnusedResources`/`RtlHardcoded` 等类型的屏蔽）；过期条目降至 3 条，全量 lint 仍 0 error

**修复收听统计在进程重启后被清空**

- **现象**：播放电台超过 10 秒后，设置 → 收听统计已能看到该台的累计时长；杀掉进程或重启设备再进统计页，累计时长全部归零。logcat 伴随 `ListenStatsManager: Entry seconds out of range`
- **原因**：分桶（v2）改造时写侧漏掉了 `{"v":2,"devices":{...}}` 外壳，直接把 `Map<桶ID, 桶数据>` 序列化进 SharedPreferences；而读侧只在 `root.has("devices")` 时才按桶结构解析，否则按 v1 扁平格式把桶对象当作条目读，取不到 `s` 字段拿到 -1，判为越界后走「数据损坏」分支删除整个键。于是每次启动都先把统计读成空，再写回空
- **修复**：写侧补回版本外壳；读侧新增无外壳分桶的识别分支（桶值含 `e` 对象即按分桶解读），v1 旧格式与旧备份文件都能正确迁移；启动加载改为宽松模式——单条数据异常只跳过该条并重写一份干净文件，不再因一条坏数据清空整库（导入外部文件仍保持严格校验，越界即整体拒绝）

**新增响度均衡（按台响度自动补偿，默认关闭）**

- **动机**：不同电台的流音量差异很大，换台时常要反复调音量。台内音量起伏属于节目本身，不做压缩——要做的是把各台的响度基线拉到相近水平
- **测量**：解码链内挂一个 `AudioProcessor`，按 ITU-R BS.1770-4 / EBU R128 实时计算 K 加权响度：400ms 块 / 100ms 步进、-70 LUFS 绝对门限 + 相对门限、3s 短时与 60s 积分双估计；滤波系数按实际采样率现算，44.1kHz 与 48kHz 读数一致。另按原始样本统计峰值（快攻慢放，6dB/s 释放）。测量在施加增益之前，避免"压得越狠、测得越轻、继续压"的正反馈
- **施加（关键修复）**：增益不再塞进 `player.setVolume()`，改为在音频处理器内直接乘在 PCM 上。ExoPlayer 对音量参数硬限幅在 [0,1]（`Util.constrainValue(volume, 0f, 1f)`），旧做法把它与用户音量相乘后，乘积超过 1 的部分被静默丢弃——系统音量一高，响台的衰减就被吞掉，"越嘈杂越不齐"。现在响度增益与用户音量彻底解耦：用户音量只做整体缩放，响度只补偿台间差，两者串联相乘互不侵占
- **双向调整**：偏响的台衰减（上限 -12dB），偏轻的台提升（上限 +6dB），换台时不再"只解决一半"。提升量额外受峰值余量约束（峰值天花板 -1.5dBFS），因为谈话台常是"均值低、峰值高"，盲提会把爆破音顶穿；峰值未知时一律不提升
- **软膝限幅**：提升时可能顶到满刻度，处理器内加软限幅（-6dBFS 起，`over/(1+over)` 平滑到 1.0），带滞回（>1.05 接合、<1.02 退出）防止抖动。衰减路径永不接合，压台的音质完全不受影响；16bit 通路逐样本夹取，提升叠加大信号也不会整数溢出
- **收敛**：测到首个可信读数后按 8dB/s 在约 1 秒内完成首次校准，之后降为 1dB/s 跟踪台内漂移，±1.5 LU 死区内不调整；轮询间隔 250ms。增益按 8ms 时间常数逐样本平滑，换台一次跳 6dB 也不会有"嗒"声
- **上一台增益起步**：新电台没有本次运行的测量时，不猜固定值，而是沿用**上一台实际生效的增益**作为起点——电台之间响度本就同数量级，这比固定 -4dB 更接近正确值，开台那一下的跳变更小；本次运行首播仍用 -4dB 兜底
- **起步只继承衰减、不继承提升**：两个方向的难受程度不对称——上一台是 -9dB 时带到新台最多让开台那一下偏轻，一秒内爬回来是"渐强"；上一台是 +5dB 时若照带，切到本来就偏响的台会**先过响 5dB** 再被压回来，听感是"先炸一下"。因此起步值上限取 0dB
- **诊断日志**：`Loudness start`（起步值来源）、`Loudness adjust`（实测响度、峰值、决策增益，变化 ≥0.5dB 才打一条）与 `Volume fade done`（渐入终态的音量与线性增益），release 未混淆，`adb logcat -s PlayerService` 可直接核对"是否真的在压/在提"以及提升量是否被峰值余量卡住
- **修复开台永久静音（开发期回归）**：切到任何电台都无声，播放状态显示 PLAYING、`AudioTrack` 帧数持续增长，但耳听为零。根因是开台流程先 `setVolume(0f)` 消爆音，而该调用同时把播放器记录的"当前音量"改写为 0，随后渐入逻辑又回头读这个值当目标——等于"从 0 渐入到 0"，终态恒为静音。改为用常量满音量档作渐入终态，不再回读播放器状态；只为这条路径存在的访问器一并删除
- **复测（修复后）**：系统媒体音量 10/150 时，应用层轨道增益 `G db 0.00`、`FrmCnt 22050 / FrmRdy 22050`、零 underrun，耳听清晰；日志 `Volume fade done: volume=100.0, gain=1.0` 与 `Loudness start: start=-4.0dB` 均与预期一致。排查期间一处判断需更正：`dumpsys media.audio_flinger` 里的 `G db` 反映的是应用层 `AudioTrack.setVolume` 的增益，系统媒体音量并不体现在这一栏；当时读到的 -43dB 正是渐入终态被写成近 0 的直接证据，而非"系统音量太低"
- **音量曲线重画（同时修复存量缺陷）**：删除"音量映射增强"（maxGain 随系统音量 0.5~2.0 × 指数曲线 0.5~2.0）——该组合的乘积交给 ExoPlayer 后被截在 1.0，**应用内音量 50% 以上全部是死区**，且高端"提升 1 倍"从未生效。改为单条 dB 线性曲线：0 静音、100% 为 0dB 满功率、中间每档 0.34dB，值域收敛到 [0,1]，每一档都有效且听感步进均匀。设置页对应开关一并移除；短暂失焦的闪避音量按新曲线从 40 调到 65（≈ -12dB）
- **不落盘**：测量结果只存在播放服务的内存里（按「电台 uuid + 流地址」索引，回到本次运行听过的台直接到位），**应用重启即全部遗忘，重新校准约 1 秒**。trade-off 是每次冷启动要多花这一秒，换来的是彻底没有「换流地址后旧响度被套用」「导入旧备份把响度倒推回去」「档案无限增长」这一整类边界问题——旧版本遗留的 `loudness_profile_*` 键会在服务启动时清掉，导入旧备份时也会跳过
- **开关切换即时生效（修复静默失效）**：音频链是否挂响度处理器，由 `LoudnessRenderersFactory` 在**创建播放器时**决定，运行中的播放器无法追加处理器。原先切换开关只重设增益控制器，于是播放中打开开关会出现"开关已亮、日志已打 `Loudness start`、实际零效果"，必须切一次台才生效——这类静默失效最难发现。现在开关变化时用同一台重走播放流程（250ms 去抖合并连点），新播放器按最新偏好装配音频链；关闭时同样重建，避免残留处理器继续压/提音量。重建后从本次运行的测量记忆直接到位（`Loudness start: remembered=…`），不必重新校准一秒；播放器未在播放时只同步状态，恢复播放本来就会整台重建
- **互斥**：音频卸载把 PCM 直通硬件、处理器不会执行，因此开启响度均衡时自动关闭并禁用卸载开关；闹钟播放不参与响度均衡（响铃需要足够音量，且音量走 `setVolumeLinear` 精确增益，不受滑杆曲线影响）
- **说明**：设置项描述写明作用机理（双向调整、峰值约束、只保留在本次运行内、上一台增益起步），开启并与卸载冲突时以追加一行提示的方式保留完整说明（不再整段替换）
- **验收**：K 加权与双门限的数值对齐 pyloudnorm 参考实现，12 组合成信号（纯音/混频/静音/阶梯）误差 ≤0.05 LU；增益决策、峰值约束与软限幅、16bit 溢出兜底、音量曲线单调性、起步继承方向另有 33 组单测（全量 174 例）。真机四台实测：怀集 -9.85、国际新闻 -19.92、清晨 -12.51、CCTV-4 -15.75 LUFS，补偿后全部落在 -16.00（±0.06），原本 10 LU 的台间差被抹平，提升系数最高到 1.58（旧架构下会被截成 1.0）；峰值 -0.19dBFS 的台只压不提

**修复页签内列表上下滑动被误判为左右翻页**

- **现象**：本地电台、访问排行、投票排行、最近更新、搜索页签中，上拉加载下一页或下拉时手指稍带角度就会被识别为翻页，列表滚动中断并回弹
- **原因**：页签内容嵌在 ViewPager2 内，其内部水平 RecyclerView 在事件拦截阶段只比较水平位移与 `touchSlop`，不比较水平/垂直位移大小，斜向滑动即被抢走事件。首版补偿实现（按下即声明归属、`|dx| > |dy|` 即放行）存在两处硬伤：一是没有 touchSlop 门槛，按下后首个 `MOVE` 事件的 1~2px 抖动即可让判断成立，立刻交还父级；二是 `requestDisallowInterceptTouchEvent` 放开后无法收回（父级已拦截，子 View 只会收到 `CANCEL`），一次误判即整段手势失效，故上下滑动几乎必然误翻页
- **修复**：`VerticalPrioritySwipeRefreshLayout` 重写方向判定——①位移越过 `touchSlop` 才判定，观察期内不动归属；②水平位移须达垂直位移的 1.5 倍（纵向滚动的斜向抖动比值通常 0.6~0.9，真实翻页手势普遍大于 3）才认作翻页并交还 ViewPager2；③判给列表即锁定至手势结束，灰区一律归列表，逐帧重申拦截标志防止嵌套滚动中途被复位；④多指按下直接判给列表

**修复「本台曲目 / 曲目历史」台标显示为占位图**

- **现象**：播放数据源中无 favicon 字段的电台（如 Asia FM 亚洲金电台）时，播放器区域能正确显示台标，但「本台曲目」与「曲目历史」列表行内始终是占位图
- **原因**：曲目历史表只存了入库当时的 `stationIconUrl`，该值为空时列表直接落到占位图；而补查电台主页地址的分支又要求 `stationIconUrl` 非空才触发，形成死结。播放器侧走的是 `HomePageUrl` 抓站点 favicon 的兜底链路，故两侧表现不一致
- **修复**：列表侧改为按 `stationUuid` 从数据库补齐图标与主页地址（与播放器同一套 favicon 兜底链路），命中后局部刷新该行换出真实图标；空结果同样缓存，避免查不到的电台在滚动时反复查库。补齐逻辑抽为 `StationIconMetaResolver`，「本台曲目 / 曲目历史」与「收听统计」共用

**修复设置内「收听统计」台标显示为占位图**

- **现象**：设置 → 收听统计列表中，在播放器能显示台标的电台（如 Asia FM 亚洲金电台）仍显示占位图
- **原因**：与曲目历史同源。统计条目只持久化了入库当时的图标地址，调用图标加载时主页地址固定传 `null`，因此无 favicon 的电台拿不到站点 favicon 兜底
- **修复**：进入页面后按 `stationUuid` 批量回查数据库补齐图标与主页地址（一次 `IN` 查询分批取回，结果按 uuid 缓存），拿到后重建列表换出真实台标；补不到地址的条目仍走占位图

**修复无 SIM 卡设备闹钟取不到「本地电台」首台**

- **现象**：WiFi-only 设备（平板/无卡手机）首次安装、播放历史为空时创建闹钟，不会从「本地电台」页自动取台，只能走数据库兜底查询
- **原因**：`getLocalStationsFragment()` 用固定下标 `IDX_LOCAL` 换算 FragmentStateAdapter 的 `itemId`；而「本地电台」页仅在能取到国家码时才加入页签，无 SIM 且无网络国家码时该页不存在、adapter 列表整体左移，定位到的是「访问排行」页，被 `instanceof` 挡下后回退到未 attach 的空实例
- **修复**：改为按实例在 adapter 中的实际下标定位（新增 `indexOf`），页面不存在或尚未 attach 时返回 null，由调用方走原有数据库兜底链路

**导入文件时定位到上次导出目录**

- **现象**：导出收藏（或数据库/设置/备注）到某文件夹后，导入时系统文件选择器仍从默认位置开始，需逐级翻找
- **原因**：系统文档选择器对 `ACTION_CREATE_DOCUMENT` 与 `ACTION_OPEN_DOCUMENT` 分别记忆位置，两者不共享
- **修复**：新增 `utils/DocumentPicker`，导出成功后记录文件位置（收藏/数据库/设置/备注四个独立键），导入时通过 `DocumentsContract.EXTRA_INITIAL_URI`（API 26+）把选择器定位到该目录；收藏导出导入覆盖设置页与主页菜单两个入口；低版本系统忽略该参数，行为不变

**播放内核迁移至 AndroidX Media3（重大底层变更）**

- **迁移**：播放内核由已停止维护的独立版 ExoPlayer 2.18.2（`com.google.android.exoplayer2`，2023-03 后无任何修复）整体迁移至官方接续维护的 **AndroidX Media3 1.11.1**（`androidx.media3`，与 ExoPlayer 同源代码），共迁移 7 个源文件（ExoPlayerWrapper、IcyDataSource、RadioDataSourceFactory、HardwareFirstMediaCodecSelector、ShoutcastInfo、RecordingsAdapter、IcyDataSourceTest），项目内已无旧包残留
- **API 适配**：`InvalidResponseCodeException` 采用 Media3 新构造签名（响应消息/异常/响应体参数）；`DefaultBandwidthMeter` 改为带 Context 的 Builder 惰性创建；`DefaultDataSourceFactory` 改为 `DefaultDataSource.Factory`；AGP 8 默认 nonTransitiveRClass 下 `colorError` 属性改从 `androidx.appcompat.R` 引用
- **音频卸载 API 适配**：Media3 1.9+ 移除了 `DefaultRenderersFactory.setEnableAudioOffload`，改由 `TrackSelectionParameters.AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_ENABLED` 控制，实验性「音频卸载」开关（默认关闭）行为不变
- **最低系统要求变更**：Media3 1.9+ 要求 **Android 6.0（API 23）**，应用 minSdk 由 16 调整为 23，**Android 5.x 及以下设备不再支持**（README 已同步说明）；minSdk 23 后恒假/恒真的旧系统兼容分支已同步清理（见下方「清理 Android 5.x 及以下兼容死代码」）
- **构建工具链升级**：AGP 7.4.2 → 8.9.1、Gradle 8.5 → 8.11.1（wrapper 改用腾讯镜像下载）、Kotlin 插件 1.8.21 → 1.9.24、compileSdk 33 → 36（Media3 1.11.1 要求）；移除 AGP 8 已废弃的 release 块 `lintOptions` 配置；OkHttp 3.12.13 维持不升级（IcyDataSource 深度依赖其行为）
- **验证**：free/play 双渠道编译通过，`assembleFreeDebug`/`assembleFreeRelease` 打包通过，单元测试（含 IcyDataSourceTest）全部通过；真机（Android 16）完整回归通过：直播流播放（AAC 硬解 + ICY 歌名）、切台、HLS（正常流播放与失效流 404 错误路径）、录音与录音回放、闹钟触发（精确闹钟 + 音量渐增 + 音量恢复）、均衡器（启用/调增益后播放不中断不静音）、硬件优先解码开关（`hardwareFirst=true` 时硬解选中），全程零崩溃
- **说明**：本次迁移无任何界面文案变动，8 种语言资源无需同步；`MediaBrowserServiceCompat`（Android Auto 浏览器服务）暂留 androidx.media，Media3 对其向后兼容，后续单独迁移

**修复电台非音乐节目标识被误拆为艺术家/曲目**

- **修复**：广播自动化电台（如 102.7 KIIS FM 所在的 iHeart 系统）在广告块/节目段发送的 ICY 标记（「Spot Block - End」）被按「艺术家 - 曲目」惯例误拆为艺术家「Spot Block」、曲目「End」——根因是原有防误拆保护仅覆盖 `text=` 字段格式路径，覆盖不到主流的「 - 」分割路径。现解析链最前端新增非音乐节目标识检测：锚定整串匹配 Spot Block、Commercial Break、Legal/Station ID、PSA、Promo、新闻/天气/交通/体育播报、Top of the Hour 等自动化常用标记，命中后整体作为节目名展示、不再分割；模式不做子串匹配，含相同单词的真实歌曲（如 Queen「News of the World」）不受影响
- **新增**：`StreamLiveInfo` 解析回归测试 6 例（Spot Block 带/不带连字符、Commercial Break、正常歌曲、含标识词歌曲、无连字符标题），全部单元测试 115 例通过
- **优化**：元信息解析器整体收敛——①诊断日志统一收敛到 debug 构建（release 构建零诊断输出，删除每次元数据更新的逐字符 Unicode dump 与 UTF-8 字节 dump 及无调用者的 `bytesToHex`）；②「最后手段」智能分割只接受空格包裹的分隔符（「 - 」「 | 」「 / 」「: 」），裸「-」「|」「/」「:」不再分割，杜绝 Anti-Hero、AC/DC 类连字/含符号词被拆出假艺术家（含 `parsePlusSeparatedFormat` 同类收紧）；③不再对全大写艺术家/曲目做首字母大写改写（MGMT、HAIM 等全大写正式名称忠实保留，电台原始输出优先于格式美化）；④feat. 处理改为两侧空格的独立单词匹配且大小写不敏感——原实现 `contains("feat\\.")` 匹配的是含反斜杠的字面量，feat./ft. 分割实际从未生效，现已真正可用；「with」裸子串不再误拆含 with 字样的艺术家名
- **新增**：回归测试 4 例（全大写艺术家/曲目保留、feat 分割、with 连写名不拆），单元测试共 119 例全部通过

**清理 Android 5.x 及以下兼容死代码**

- **清理**：minSdk 23 后 `SDK_INT < 23` 分支恒假、`>= 19` 判断恒真，移除全部死分支——均衡器四处（设置页入口的 5.x 禁用分支、均衡器页实时 attach 的版本判断与禁用降级、播放服务 `applyEqualizerSettings` 的版本短路、电台列表逐台均衡器入口的隐藏分支）、播放器两处（低内存机型缓冲压缩的 KITKAT 版本守卫、5.x 启动缓冲延迟缩短分支）；删除失去引用的字符串 `equalizer_unsupported_android5`（默认 + zh/en/ru/es/de/fr/it/el 共 9 处资源）及 `EqualizerActivity` 无用的 `Build` import
- **行为不变**：被删分支在 Android 6.0+ 上从未执行；低内存机型缓冲压缩逻辑保留（改为无条件判断 `isLowRamDevice`）；注释中保留的「Android 5.x 爆音」等表述为历史根因说明，对应渐入/轮询兜底逻辑在全部版本上仍有效
- **验证**：free/play 双渠道编译通过

**清理编译期过时 API 警告（简单批次）**

- **背景**：javac 报告约 100 条 `[deprecation]` 警告（API 被标记过时，仅提示不影响编译运行）；本轮修复其中所有一行级/低风险项，其余结构性迁移项按需逐步处理
- **修复**：①`Handler` 无参构造改显式 `Looper.getMainLooper()`（13 处，含 `CustomFilter.ResultsHandler` 补显式 super）；②`new Locale(String)`/`Locale(String,String)` 改 `Locale.forLanguageTag`/`Locale.Builder`（应用语言初始化、启动动作反查、地区胶囊，共 11 处，语言初始化 if-链同步收敛为一行）；③`StationSaveManager` 误用的已废弃 framework 类 `android.preference.PreferenceManager` 改为 `androidx.preference.PreferenceManager`（6 条警告）；④底部导航 `setOnNavigationItemSelectedListener` → `setOnItemSelectedListener`、底部弹层 `setBottomSheetCallback` → `addBottomSheetCallback`、移除无用的 `MenuItemCompat`；⑤`ViewModelProviders.of` → `ViewModelProvider(this)`；⑥耳机键事件 `getParcelableExtra` 按 API 33 分支使用类型化新 API（旧分支 `@SuppressWarnings` 保留）；⑦删除 minSdk 23 后恒真的 `JELLY_BEAN_MR1` 死分支（应用语言初始化处 `config.locale` 分支）；⑧无 UUID 旧电台回退查询 `Utils.getStationById` 仍是有效功能路径，调用处显式 `@SuppressWarnings`
- **构建**：`app/build.gradle` 永久开启 `-Xlint:deprecation`，今后过时 API 均输出具体位置便于持续治理
- **遗留**（结构性迁移项，功能正常，逐项按需处理）：AsyncTask ×5 处（可改 Executor/协程）、`Observable`/`Observer` ×20 条（播放器↔UI 通知链，可改自定义监听接口）、Paging 2 `PagedList` ×4（迁移 Paging 3）、`Fragment.onActivityCreated` ×4、`startActivityForResult` ×2（可改 ActivityResultLauncher）、`NetworkInfo`/`ConnectivityManager` ×6（可改 `NetworkCapabilities`）、`Window` 状态栏/导航栏着色 ×2（可改 EdgeToEdge）、`Fragment.requestPermissions` ×1、语言应用处 `Resources.updateConfiguration` ×1

**过时 API 迁移（个位数批次）**

- **Paging 3 迁移**：曲目历史分页由 Paging 2 API（`PagedList`/`LivePagedListBuilder`/`PagedListAdapter`）迁移至 Paging 3（`PagingData`/`Pager`/`PagingDataAdapter`）；连带 **Room 2.2.6 → 2.4.3** 并新增 `room-paging` 依赖（Room 返回 `PagingSource` 需要，schema 无变化，编译期全量校验）；DAO 两个 `DataSource.Factory` 改返回 `PagingSource`，Repository 改 `Pager` + `PagingLiveData.getLiveData`（保留动态 `dao()` 获取以兼容数据库重建场景），ViewModel/Fragment 观察者改 `PagingData` 类型，提交改 `submitData(lifecycle, …)`；电台图标主页预载由「整页遍历 + 全列表刷新」改为「按绑定条目惰性补缓存 + `notifyItemChanged` 局部刷新」（PagingData 无法下标遍历且 `notifyDataSetChanged` 不允许）
- **网络检测**：`Utils.hasWifiConnection`/`hasAnyConnection` 改用 `NetworkCapabilities`（`getActiveNetwork` + `TRANSPORT_WIFI` / `NET_CAPABILITY_INTERNET`），替代已过时的 `getNetworkInfo(TYPE_WIFI)`/`getActiveNetworkInfo`/`NetworkInfo.isConnected`（飞行模式语义不变：`getActiveNetwork` 返回 null）
- **语言应用**：`ActivityMain` 语言初始化迁移到 `attachBaseContext` + `createConfigurationContext`（替代已过时的 `Resources.updateConfiguration`），删除 `initAppLanguage`；`FragmentSettings.updateAppLanguage` 精简为仅同步全局 `Locale`（配置由 attachBaseContext 统一应用，切换语言仍走 recreate），顺带消除其中 5 处残留的 `new Locale(String)`
- **文件选择**：收藏导出/导入的 SAF 选择器 `startActivityForResult` → `registerForActivityResult(StartActivityForResult)`，`onActivityResult` 两分支抽为独立处理器后删除该 override（相关 requestCode 常量一并移除）
- **Fragment 生命周期**：两个播放器 Fragment 的 `onActivityCreated` 体迁入 `onViewCreated`（等价更早回调，视图字段均已在 onCreateView 赋值）
- **偏好类**：另有 7 个文件（RadioAlarmManager、RadioBrowserServerManager、ClickReporter、StationDataMigrator、StationNoteManager、StationSelfHealer、StationUuidAliases）残留在用的 framework `android.preference.PreferenceManager` 全部改为 `androidx.preference.PreferenceManager`
- **显式抑制**（无等价替代，保持行为）：系统栏着色 `setStatusBarColor`/`setNavigationBarColor` 按 API 35 分档——35+ 强制 edge-to-edge 后着色已失效，直接跳过（真替代属界面行为变更，另行评估）；`Utils.verifyStoragePermissions(Fragment…)` 的 `Fragment.requestPermissions` 保留旧行为（`registerForActivityResult` 需生命周期前置注册，静态工具方法无法实现，且涉及 4 个设置 Fragment 共 10+ 处 request-code 回调链重构，另行安排）
- **验证**：free/play 双渠道编译通过，单元测试 119 例全部通过；剩余过时 API 仅 AsyncTask（约 60 条）与 `Observable`/`Observer`（约 16 条）两个大件，按计划单独迁移

**过时 API 大件迁移（AsyncTask / Observable）与权限链重构**

- **死代码清理**：删除 `RadioStationDao` 5 个无任何消费方的 `DataSource.Factory` 分页查询方法及 `RadioStationRepository` 对应包装（`getAllStationsPaged`/`getStationsByClickCountPaged`/`getStationsByVotesPaged`/`getStationsByLastChangeTimePaged`/`searchStationsPaged`）；删除 `FragmentSettings` 中整块注释掉的历史 `updateDnsList` AsyncTask 代码
- **AsyncTask 全量迁移**（约 20 处，10 个文件）：新增共享工具 `utils/BackgroundTask`（共享并行池 + 主线程回调，对应 `THREAD_POOL_EXECUTOR` 语义）；需要串行的场景（StationSaveManager 导入/导出/信息补全）改独立单线程执行器排队——`ActivityMain` 4 处（快捷方式按 UUID 查台、SAF 收藏导出/导入、旧文件对话框导入）、`AlarmReceiver` 闹钟启动重试链、`FragmentSettingsDatabase` 2 处（数据库状态刷新，重复 UI 更新块顺势收敛为单一方法）、`ProxySettingsDialog` 连接测试（取消语义改 `Call.cancel()`，比线程中断更可靠）、`StationActions` 复制/分享流地址 2 处、`PlayerService` 播放列表解析（内部类转方法）、`RadioDroidBrowser` Android Auto 图标加载、`StationPopupMenu.kt`；核心类 `PlayStationTask` 与 `GetRealLinkAndPlayTask` 改为显式 `run()`（PlayStationTask 补 `cancel()` 挥发标志位，对齐原 `cancel(true)` 语义）
- **Observable/Observer 全量迁移**：`StationSaveManager` 去 `extends Observable`（其自带的 `StationUpdateListener` 机制本就存在，`FragmentStarred` 切换为该接口）；`RadioAlarmManager`/`RecordingsManager` 内部 Observable 子类删除，改 `AlarmsChangedListener`/`RecordingsChangedListener` 监听接口（`CopyOnWriteArrayList`）；`FragmentAlarm`/`FragmentPlayerFull`/`FragmentStarred` 全部切换，`FavouritesObserver` 内部类删除
- **Fragment 存储权限链重构**：`FragmentSettingsBase` 新增统一入口 `withStoragePermission(Runnable)`（ActivityResultLauncher 单 launcher + 挂起动作，授权续跑/拒绝统一 Toast），替换 3 个设置 Fragment 共 7 处旧 request-code 链；`FragmentSettingsDatabase.onRequestPermissionsResult`（约 45 行）与 `PERM_REQ_STORAGE_*` 常量 ×8、`Utils.verifyStoragePermissions(Fragment…)`（含过时 `Fragment.requestPermissions`）全部删除；Activity 版入口（非过时）保持不变
- **系统栏着色维持现状**（用户确认）：`setStatusBarColor`/`setNavigationBarColor` 在 Android 7~14 上无任何非过时替代 API，保持 35 分档 + `@SuppressWarnings`；真正的替代（Edge-to-Edge 全面改版）单独立项
- **构建**：`-Xmaxwarns 10000` 放宽 javac 默认 100 条警告截断上限——发现此前所有统计都被截断，实际还隐藏约 99 条其他类别的过时 API 警告（见下）
- **验证**：free/play 双渠道编译通过，单元测试 119 例全部通过；**AsyncTask 与 Observable/Observer 警告清零**
- **新暴露**（此前被 100 条截断隐藏，约 99 条，待后续逐批处理）：`onActivityCreated` ×10、`getAdapterPosition` ×9、`Thread.getId` ×7、`NetworkInfo`/`CONNECTIVITY_ACTION` ×14、`FragmentPagerAdapter` ×5（→ FragmentStateAdapter）、`JobIntentService` ×4（→ WorkManager）、`setRetainInstance` ×4（→ ViewModel）、`KeyPairGeneratorSpec` ×9（→ KeyGenParameterSpec）、`requestAudioFocus` 等音频焦点 ×5、`WifiManager` 常量 ×4、`stopForeground`/`getParcelableExtra`/`getFragmentManager`/`getSerializable`/`Resources.getDrawable` 等一行级项约 20 条

**lint 错误级告警清零（171 → 0 项）**

- **背景**：过时 API 治理期间以 lint `NewApi` 做兼容性兜底验证，顺带暴露了其余 171 项错误级告警（164 条 Media3 `@UnstableApi` opt-in、3 条参数常量、2 条权限、2 条视图转换），本轮全部修复
- **修复 `HttpDataSourceException` 参数顺序（真 bug）**：lint `WrongConstant` 揭示 Media3 1.11.1 新构造器签名是 `(DataSpec, int errorCode, int type)`（错误码在前、连接类型在后），低风险批次升级构造器时两者传反——运行时 ExoPlayer 会把 `TYPE_OPEN`(1)/`TYPE_READ`(2) 当错误码、把 3000 系错误码当连接类型，导致错误分类与断流重连判定异常；3 处调用已按正确顺序修正
- **蓝牙权限门控**：`HeadsetConnectionReceiver` ACL 连接/断开日志读取 `device.getName()` 在 API 31+ 需要 `BLUETOOTH_CONNECT` 运行时权限，新增门控（未授权时日志输出占位符，不影响后续处理逻辑）
- **MPD 播放器选择列表视图转换**：`list_item_mpd_server.xml` 两个音量按钮布局 tag 为 `ImageButton` 而代码按 `AppCompatImageButton` 引用（AppCompat 自动转换后的隐式 cast），布局显式声明 `AppCompatImageButton` 消除告警
- **Media3 `@UnstableApi` 显式 opt-in（×164）**：`ExoPlayerWrapper`/`IcyDataSource`/`RadioDataSourceFactory`/`HardwareFirstMediaCodecSelector`/`RecordingsAdapter`/`ShoutcastInfo` 六个深度依赖 Media3 底层 API（数据源、编解码器选择、事件线程等）的类，统一加类级 `@OptIn(markerClass = UnstableApi.class)` 显式声明依赖——这是 Media3 官方推荐的使用姿势，升级版本时编译期仍能感知不稳定 API 变动
- **验证**：free/play 双渠道 lint **错误级告警清零（0 项）**（警告级历史遗留项仍在基线中），单元测试全部通过

**过时 API 清理（结构性迁移批次，28 → 0 条，警告清零）**

- **WebDAV 凭据加密**：`KeyPairGeneratorSpec` → `KeyGenParameterSpec`（API 23+，与 minSdk 23 对齐后无版本分支），证书 subject/序列号/有效期 1:1 迁移，并显式声明 PKCS1 padding 与加解密用途位；AndroidKeyStore 中旧密钥持久保存，升级安装后已存的 WebDAV 密码仍可正常解密
- **播放服务去 JobIntentService**：全项目无 `enqueueWork` 调用且 `onHandleWork` 为空实现（纯继承残留），`PlayerService` 基类改为 `Service`；`onStartCommand` 显式返回 `START_REDELIVER_INTENT` 保持原「服务被杀后重启并重投递 intent」语义
- **主页页签迁移 ViewPager2**：`layout_tabs.xml` 与 `FragmentTabs` 由 ViewPager1 + 已过时 `FragmentPagerAdapter` 迁移至 **ViewPager2 + FragmentStateAdapter**；TabLayout 联动改 `TabLayoutMediator`（删除 support 库 bug 时期遗留的 post workaround）；当前显示 fragment 按 FragmentStateAdapter 的 `"f"+itemId` tag 规则查询（`getCurrentVisibleFragment`/`getLocalStationsFragment`），页面切换监听改 `OnPageChangeCallback`
- **CONNECTIVITY_ACTION 广播清零**：`ConnectivityChecker` 的广播回退分支在 minSdk 23 下恒不执行（`SDK_INT >= LOLLIPOP` 恒真），直接删除整个死分支；`ExoPlayerWrapper` 的网络恢复监听（断流挂起 → 网络恢复续播）改用 `ConnectivityManager.NetworkCallback`（`onAvailable` 触发恢复，固定主线程回调），替代已过时的 `CONNECTIVITY_ACTION` 广播
- **setRetainInstance ×4**：换台弹窗（页签状态本就每次重建重置）与歌词弹窗（已有 `onSaveInstanceState` 恢复路径）直接移除调用；曲目详情弹窗改 `TrackHistoryEntry`（新增 `Serializable`）经 arguments 传递 + `newInstance` 工厂 + 无参构造（此前仅靠 retain 保住构造注入字段，进程恢复会崩溃的隐患一并消除）；播放器选择弹窗的 `MPDClient` 改从 Application 单例获取（与调用方传入来源一致）、点播电台经 arguments（`Parcelable`）传递
- **工具补充**：`CompatUtils` 新增 Bundle 版 `getParcelable` API 33 分档
- **验证**：free/play 双渠道全量重编译 **deprecation 警告清零（0 条）**，单元测试全部通过；真机回归建议覆盖：主页页签切换与 TabLayout 联动、断网恢复播放（断流 → 恢复 → 续播）、WebDAV 已存密码解密、换台/MPD 播放器选择弹窗旋转
- **行为差异说明**：ViewPager2 对非相邻页 fragment 采取销毁重建策略（旧 FragmentPagerAdapter 仅 detach），5 个页签数据均实时取自数据库/Repository，切回后自动重载，无状态丢失

**过时 API 清理（低风险批次，99 → 28 条）**

- **机械替换**：`Fragment.onActivityCreated` → `onViewCreated` ×5 类（历史/收藏/本地电台/多搜索/列表基类，注释与日志文案同步更新）；`ViewHolder.getAdapterPosition` → `getBindingAdapterPosition` ×9（4 个 Adapter/手势工具类）；`Fragment.getFragmentManager` → `getParentFragmentManager` ×3（FragmentSettings）
- **新增版本分档工具 `utils/CompatUtils`**（deprecation 抑制集中一处）：`threadId()`（API 34+ `Thread.threadId`，替代 `Thread.getId` ×7）、`getParcelableExtra()`/`getSerializable()`（API 33+ 类型化重载，替代 Intent/Bundle 旧方法 ×4）、`createWifiLock()`（API 29+ `WIFI_MODE_FULL_LOW_LATENCY`，替代 `WIFI_MODE_FULL_HIGH_PERF`/`WIFI_MODE_FULL` ×5，其中 AlarmReceiver 与 PlayerService 原 `HONEYCOMB_MR1` 死分支一并删除）
- **PlayerService**：删除 `MediaSessionCompat` 两个 HANDLES 标志设置（API 21+ 系统默认启用）；`stopForeground(boolean)` ×3 分档为 API 29+ int 模式常量（`STOP_FOREGROUND_REMOVE`/`STOP_FOREGROUND_DETACH`）；音频焦点 `requestAudioFocus`/`abandonAudioFocus` 旧分支为 API 26 以下回退路径，方法级显式抑制
- **回调拆分迁移**：ExoPlayer `AnalyticsListener.onPlayerStateChanged`（Media3 已拆分）改为 `onPlaybackStateChanged` + `onPlayWhenReadyChanged` 双回调，成员变量桥接保持「state 就绪且 playWhenReady 才通知 Playing」原语义；删除空 override `onDrmKeysLoaded`（父接口已有默认实现）
- **一行级项**：`Resources.getColor`/`getDrawable` → `ContextCompat` ×2；`NetworkInfo` 简单查询（活动网络存在即视为已连接，对等语义）→ `NetworkCapabilities` ×3 处（ConnectivityChecker/FragmentSettings/RadioStationRepository）；`Configuration.locale` → `getLocales().get(0)`；`new Locale("", code)` → `Locale.Builder`；`HttpDataSourceException` 三个旧构造器升级为带错误码的新构造器（连接失败→`ERROR_CODE_IO_NETWORK_CONNECTION_FAILED`，读阶段→`ERROR_CODE_IO_UNSPECIFIED`）；`DataRadioStation.StationId` 回退比较路径与 MediaRouter legacy 回调（ControllerCallback 迁移属结构性改动）显式抑制
- **顺带修复**：`StreamLiveInfo` Parcel 反序列化时 `rawMetadata` 未初始化（原直接把 null 传给 `readMap`），现先创建 `HashMap` 再读入，并按 API 34+ 分档使用带类型参数的 `readMap`
- **验证**：free/play 双渠道全量重编译通过（注：增量编译只回报改动文件的警告，统计需 `--rerun-tasks`）；剩余 28 条均为结构性迁移项——`KeyPairGeneratorSpec` ×9（→ KeyGenParameterSpec）、`JobIntentService` ×4（→ WorkManager）、`FragmentPagerAdapter` ×5（→ FragmentStateAdapter）、`setRetainInstance` ×4（→ ViewModel）、`CONNECTIVITY_ACTION` 广播 ×5（→ NetworkCallback，仅 API 23 回退路径），另行安排

**版本发布**

- **变更**：应用版本号升级至 1.15（versionCode 124）

**全屏播放器按钮布局改版（Issue #58）**

- **调整**：控制条五键改为 录音 · 上一台 · 播放 · 下一台 · 换台，上一台/下一台沿当前点播列表（收藏或历史）顺序切换电台
- **调整**：收藏按钮移至 Hero 图右上角；睡眠定时器移至 Hero 底部备注行左方；备注行右方新增歌词按钮，点击直接打开内置歌词面板（复用曲目详情的歌词弹层）
- **优化**：Hero 上的收藏、定时、歌词三键统一为 40dp 半透明白圆底 + 白色图标，与 Hero 的元数据胶囊、白色文字体系一致，不抢视觉重心；歌词按钮采用音符图标，避免与换台的方框列表图标混淆
- **修复**：上一台/下一台改为严格沿用点播来源列表的显示顺序——从收藏页点播就按收藏顺序、从历史页点播就按历史顺序，本地电台、访问排行、投票排行、最近更新、搜索结果、换台弹窗等列表同理；此前这些列表点播后会回退到收藏/历史顺序
- **调整**：Hero 底部备注行最多显示两行，超出两行再省略；单行时仍贴页面底部，长备注向上增高，不再被左右两侧按钮挤成一行截断

**睡眠定时器弹窗改版**

- **改版**：睡眠定时器由原「分钟数滑杆」对话框改为沉浸式深色玻璃底部弹层，包含大号倒计时、预计停止时间、进度条与预设时长，与全屏播放器的 Hero 视觉风格统一
- **新增**：5 / 10 / 15 / 30 / 60 / 90 分钟六档预设，三列铺满弹层；进度条可自由拖动，支持 1–120 分钟内任意分钟数（如 12、27 分钟），超过 1 小时倒计时按 `01:30:00` 格式显示
- **调整**：底部操作统一为「取消定时 / 开始定时」，取消后倒计时归零并显示「定时已取消」，开始后记住所选时长作为下次默认值
- **兼容**：工具栏与全屏播放器 Hero 的定时按钮共用新弹层；深色弹层在浅色/深色主题下均保持白色文字与玻璃质感，新增文案同步补齐 8 种语言资源
- **修复**：暗色主题下进度条轨道近乎全黑看不清——轨道改为自绘 4dp 半透明浅色细线，进度填充、滑块描边、预设选中底色与「开始定时」按钮统一取当前主题的明亮强调色，8 套预设配色在明暗主题下均清晰可辨
- **修复**：倒计时跨过 60 分钟时数字字号与位置跳动——统一使用 64sp 并固定倒计时最小宽度、右对齐，`59:59 → 01:00:00` 切换时数字与右侧「剩余」标签不再位移

**统一导出文件命名与备份范围调整（Issue #58）**

- **修复**：在「我的历史」页导出播放列表时，默认文件名此前误用收藏模板（`RadioDroid_Favorites_…`）且数量取的是收藏电台数；现改为独立的 `History` 命名并按历史电台数计数，导出内容逻辑不变
- **调整**：抽取统一的导出文件命名方法，收藏 / 历史 / 电台备注 / 应用设置的默认文件名沿用 `RadioDroid_<类型>_<数量>_<yyyyMMdd_HHmmss>.<扩展名>`，数量依次为收藏电台数、备注条数、设置项数；日期与时间分段且时间精确到秒，避免同一分钟内多次导出重名。电台数据库文件名因导入端依赖原有时间戳格式、WebDAV 远端固定文件名均保持不变；SAF 的 `EXTRA_TITLE` 仅为建议名，旧版导出的文件与旧版导入解析完全不受影响
- **修复**：应用设置导入 / WebDAV 设置恢复写入默认 SharedPreferences 后，收藏与历史的常驻内存缓存不会刷新——界面仍显示旧列表，且下一次保存会用旧内存把刚导入的内容覆盖回去；现导入 / 恢复后统一重新加载并通知界面刷新（收听统计自带偏好监听自动重载）
- **调整**：应用设置备份文件不再包含我的收藏电台；「备份和恢复」页新增独立的「收藏电台备份」分组（导出收藏 / 导入收藏，M3U 文件，与收藏页右上角溢出菜单的导入导出等价），收藏的所有导入统一提供「合并 / 覆盖」选择——合并保留本机全部收藏并追加文件中本地没有的电台，覆盖使本机收藏与文件完全一致
- **调整**：取消「我的历史」页的软盘导出按钮与导出入口，历史不再单独导出，改由应用设置备份携带；设置备份范围说明明确包含全部应用设置（含闹钟设置）、我的电台播放历史与电台收听统计，但不含我的收藏；导入设置时播放历史与本机历史合并（不替换），其余设置整体替换；导入完成后应用自动重启，无需用户手动重启
- **新增**：电台收听统计升级为按「来源」分桶存储（v2 结构）：每台设备安装实例对应一个随机 installId 来源桶（存于 `noBackupFilesDir`，不随系统自动备份漂移），旧版本数据与旧格式备份文件统一归入固定 `legacy` 桶；导入设置时统计按来源合并——同一来源桶内按电台取较大值（幂等：同一文件重复导入、旧备份导入、同一秒重复导入均不会累积也不回退），不同来源桶各自保留、合计展示；合并判断不依赖时间戳与导入顺序，多设备互导备份不会重复计时或覆盖本机数据
- **新增**：统计合并统一入口 `mergeImported`（本地导入与 WebDAV 恢复共用），在锁内完成解析-合并-落盘，避免与播放结算并发写丢失数据；导入前先整体校验（文件超大 >4 MiB、桶数超限、结构/数值异常、来自更新版本的文件均整体拒绝），非法文件在任何设置写入前被拒，本地数据零改动
- **新增**：统计页存在多个来源桶时工具栏提供「统计范围」切换（合计全部来源 / 仅本机），副标题实时显示当前口径；仅有本机桶时不显示切换入口；说明文案同步补齐 8 种语言资源
- **调整**：播放历史上限由 25 条提升至 100 条；历史合并导入时按电台去重，同一电台只保留一条记录（本地已有则保留本地较新记录，不重复追加），并从当前电台数据库中丢弃已不存在的电台，其余电台正常合并
- **调整**：电台备注导入增加边界保护——只接受标准 UUID，跳过空备注与超长备注；UUID 已失效的条目优先按备注携带的名称/流地址与别名解析到当前电台，仍无法匹配时保留原 UUID 写入并等待后续自愈，不再丢弃（本地数据库为空时同样保留）；导入结果分别显示已导入与跳过条数；文件过大（>2 MiB）或结构无效时整体拒绝，本地备注不变
- **文案**：以上备份范围与导入方式说明同步补齐 8 种语言资源

**统一「历史」入口命名（Issue #58）**

- **调整**：换台弹窗第二页签由「最近收听」（西班牙语界面显示为 Escuchadas recientemente）更名为「我的历史」，与第一页签「我的收藏」命名结构对应、两侧页签宽度更均衡——两者本就是同一数据源（播放历史），不同取名与翻译曾造成用户误会；8 种语言同步统一译名（历史页签均采用对应「我的历史」表述，德语主菜单同步由 "Bisher gespielt" 修正为 "Verlauf"）

**均衡器新增「生效范围」选择与收藏电台批量应用（Issue #58）**

- **新增**：均衡器页顶部新增「生效范围」下拉（全局电台 / 收藏电台）：默认全局电台，设置作用于全部电台；选择收藏电台时下方为独立于全局的专用设置（开关、预设、频段、低音增强与全局互不干扰，且持久保存），打开开关即给收藏列表全部电台批量写入逐台个性均衡器配置（个性配置优先于全局，收藏电台直接生效），关闭开关则批量取消、回退全局；开关打开期间调整预设/频段/低音增强也会同步到全部收藏电台
- **说明**：收藏模式开关显示实际状态（收藏电台中存在逐台个性配置即开启）；批量写入与逐台单独设置互为「后操作者生效」；之后新增收藏的电台不自动获得该配置，重新开关一次即可；收藏模式底部新增边界情况说明（独立保存不影响全局、批量与逐台互为覆盖、取消收藏保留设置、重新播放后生效等），文案同步补齐 8 种语言资源

**均衡器预设扩充与调优**

- **新增**：应用内置预设新增 3 个使用场景类预设（与系统曲风类预设方向正交、零重复）——「清晰收音」[-3,+1,+2,+2,-2]（针对 64~128kbps 低码率流的低频浑浊与高频嘶声，砍两端、抬语音临场）、「夜间收听」[-2,0,+1,0,-2]（小音量下压两端防轰头刺耳、轻抬中频保清晰）、「怀旧暖声」[+3,+3,0,-1,-2]（Loudness 响度曲线变体，中低频暖声、柔化齿音，适合老歌/爵士台和小扬声器）；三个预设总增幅均 ≤3dB，长时间收听不疲劳、不削波
- **调整**：「人声」预设 3.6kHz 频段由 +7dB 收敛至 +6dB（[-5,-2,+4,+6,+2]），避免均衡器无预放大时纯提升挤占动态余量产生削波；「音乐」预设数值不变
- **重构**：应用内置预设由两套重复的 if-else 收拢为统一 CustomPreset 表驱动，>5 频段设备按中心频率回退映射逻辑保持不变
- **兼容**：新增预设名称同步补齐 8 种语言资源，并补齐德/法/意/希腊语此前缺失的「自定义/人声/音乐」预设名称翻译

**恢复并升级「累计收听」时长显示（Issue #58）**

- **新增**：全屏播放器电台信息页 Hero 新增「累计收听」胶囊，置于缓冲/流量胶囊行的下一行、正在播放行的上一行；播放中与未播放均常显，从未听过的电台显示 00:00:00，播放中每秒实时走动，时长格式恒为 时:分:秒
- **说明**：与旧版「累计收听」（仅播放服务运行期间全部电台合计、停止即清零）语义不同，新版统计自安装起本电台的累计收听时长，持久保存直至卸载应用；播放中每 60 秒落盘一次，退出/换台/停止即时结算
- **新增**：设置 → 其他 → 统计项下新增「电台收听统计」，点击打开紧凑模式列表（仅电台图标、电台名与累计收听时长），只列听过的电台并按累计时长从多到少排序；新增文案同步补齐 8 种语言资源
- **兼容**：收听统计数据随「导出/导入设置」正确导出导入，WebDAV 设置备份/恢复亦正确携带
- **调整**：收听统计最多保留 500 个电台，超出后自动淘汰累计收听最少的条目（正在播放的电台始终保留）；旧版本已超限的数据在载入时自动裁剪，避免长期使用后统计文件无限膨胀、拖慢每分钟落盘与设置备份

**代码清理（无功能变化）**

- **清理**：删除 4 个已无入口的列表 Fragment（FragmentStations、FragmentCategories、FragmentCategoriesLocal、FragmentSearchLocal）、ItemAdapterCategory、PlaylistM3U/PlaylistM3UEntry、MediaPlayer 播放器栈（minSdk 16 下不可达）及空文件 ActivityRadioStationDetail，共约 3300 行
- **清理**：移除无引用布局与图标资源；将播放器布局实际引用的上一台/下一台图标重新纳入版本控制，修复干净克隆时资源缺失的构建隐患
- **修复**：PlayerService 改为 `exported="false"`，并移除误用的 `BIND_JOB_SERVICE` 权限声明
- **清理**：RadioPlayer 删除不可达的 MediaPlayer 分支，统一使用 ExoPlayer
- **清理**：访问排行、投票排行、最近更新三个列表页的重复实现（视图初始化、加载与错误状态、搜索、损坏电台过滤）合并为公共基类 `FragmentStationListBase`，净减少约 700 行
- **修复**：访问排行与投票排行的错误页此前不显示错误文案、重试按钮无响应，现与最近更新页一致显示具体原因并支持重试
- **清理**：响度均衡实现期用于生成单测基准值的一次性脚本 `tools/loudness_reference.py`（依赖 pyloudnorm）已无任何引用，取消版本跟踪并加入 `.gitignore`，仅保留在本地
- **清理**：合并重复的 `RadioStation` / `DataRadioStation` 双模型，`DataRadioStation` 直接作为 Room 实体并沿用原表名、列名、索引与主键，建表语句与 Room 校验哈希保持不变（数据库版本仍为 15，已有数据库文件、数据库导出/导入与旧版设置备份均完全兼容），同时删除重复实体类与全部双向转换代码
- **重构**：将 3151 行的 `FragmentSettings` 按职责拆分为 `FragmentSettingsBase`（公共字段与文件工具）、`FragmentSettingsWebDav`（WebDAV 与设置/笔记备份恢复）、`FragmentSettingsDatabase`（数据库状态与导入导出）和 `FragmentSettings`（偏好界面组装），仅移动代码与调整可见性，界面、设置导入/恢复及数据库导入导出行为均保持不变
- **修复**：收藏/历史列表及变更监听器改用写时复制（`CopyOnWriteArrayList`），修复播放、导入与界面线程同时读写时偶发的 `ConcurrentModificationException` 崩溃；拖拽排序改为「取出再插入」实现，避免写时复制列表的子列表视图在轮转时抛异常
- **修复**：补齐希腊语缺失的播放、暂停与收听按钮无障碍描述文案
- **测试**：修复收藏页拖拽 UI 测试在 Android 12 及以上无法执行的问题（注入事件 source 不一致被 InputDispatcher 取消、按住期间滚动导致拖拽项被回收、向下拖拽距离不足、横屏可视区较小），并支持目标项不在可视区时自动滚动
- **修复**：导出收藏备份时改用应用级 `FavouriteManager`，不再临时新建实例（避免短暂持有 Activity 并重复触发加载与快捷方式更新任务）
- **改进**：应用设置导入/导出与 WebDAV 设置备份/恢复现在会附带 WebDAV 的服务器地址、服务器目录与账号（密码仍由设备绑定的 Android Keystore 加密、不参与导出）；导入后配置表单会自动回填这些字段，只需补填密码

**性能优化**

- **优化**：电台列表更新改用 DiffUtil 增量刷新，避免 `notifyDataSetChanged` 触发整表重绘
- **优化**：缓存国旗资源 ID 与主题色解析结果，减少列表滚动时的重复资源查找
- **优化**：收藏/历史写盘由 `commit()` 改为 `apply()`，消除主线程 fsync 等待（M3U、设置与 WebDAV 的导入/恢复仍走同步写盘，保留失败回滚）
- **优化**：冷启动时的图标缓存清理、录音迁移与录音列表扫描移至后台线程
- **优化**：重复搜索时主动解绑上一次 LiveData Observer，避免观察者叠加；录音列表更新统一切回主线程

**收藏电台卡片空白行修复**

- **修复**：收藏/历史列表中电台详情或标签字段为空的条目（如旧版 M3U 导入、或保存时只含名称与地址的电台），电台名下方仍保留两行空白导致卡片重心偏移；现详情行与标签行为空时自动收起，标题在卡片内垂直居中
- **修复**：加载收藏/历史时除图标与主页外，同时按 UUID 从本地数据库补全缺失的国家、国家代码、标签、语言、地区、编码与码率并持久化；此类旧条目也能显示分类/标签，详情行前的国旗与本地电台等列表保持一致
- **修复**：电台在数据库中重建后 UUID 会变化，导致收藏/历史条目按 UUID 查不到详情而一片空白；现依次按名称、流地址回查本地数据库补全（流地址匹配时校验名称相似度，避免同一路流被其他电台复用时填错国家/标签）
- **修复**：数据库重建导致电台 UUID 变化时，依赖 UUID 的备注、收听统计、曲目历史、逐台均衡器、闹钟随收藏/历史条目一并自愈迁移：识别到新 UUID 后记录新旧别名并改写全部关联数据（新数据已存在时保留新数据、收听时长累加；迁移前按名称与流地址校验，避免迁移到错误电台）
- **修复**：快捷方式、媒体会话与 M3U 导入等以 UUID 定位电台的入口统一按别名解析，数据库重建后仍能正确定位原电台；收藏/历史按别名去重，避免同一电台的新旧 UUID 各存一份
- **修复**：备注备份在 UUID 已失效、别名尚未建立时被导入流程丢弃；现导入时优先按备注携带的名称/流地址和别名解析到当前电台，仍无法匹配的条目保留原 UUID 照常写入，待后续自愈迁移，不再丢失用户备份的备注
- **修复**：备注导出文件升级为 v2，附带电台名称与流地址（旧版本会忽略该字段，旧格式文件仍可导入），换机恢复后备注仍能对应到重建后的电台
- **修复**：启动自愈不再只遍历收藏和历史，同时检查有备注的电台、收听统计与闹钟中保存的旧 UUID——备注新增身份记录，统计与闹钟用其保存的名称/流地址回查当前数据库，匹配成功即迁移备注、统计、曲目历史、逐台音效与闹钟

**通知栏 / 媒体卡片电台图标修复**

- **修复**：Android 13+ 通知栏媒体卡片的封面取自 MediaSession 的 `DISPLAY_ICON` / `ALBUM_ART`，而此前只在进入播放状态时写入一次——图标异步加载完成、切台或曲目变化后都不刷新，导致卡片长期显示占位图或上一电台信息；现图标加载成功、切台、曲目变化时均同步刷新卡片封面、电台名与曲目
- **修复**：通知栏图标此前只读 Picasso 缓存、从不联网重试电台的主图标地址，缓存未命中后仅在各回退地址间尝试；现按「本地文件缓存 → 复用列表侧 Picasso 缓存 → 主图标地址 / 官网 apple-touch-icon、android-chrome、favicon / Google favicon 联网回退 → 6 秒后补试」的顺序加载，并在所有渠道失败后仍保留占位图
- **修复**：深色底（黑色背景 + 浅色图案）的合法电台图标被截断检测误判为「下载截断的半截黑图」，导致拒绝写入图标缓存、通知栏只能显示占位图；现截断判定要求底部近黑且紧邻上方区域明显有内容，避免误伤深色图标
- **优化**：图标从列表侧 Picasso 缓存复用后顺手写入文件缓存，后续通知栏、列表、迷你播放器与 Android Auto 车机使用同一张图标

**修复收藏列表切换列表/图标模式时崩溃**

- **现象**：在收藏页点击工具栏的视图切换按钮，应用立即闪退；旋转屏幕、切换主题等触发界面重建的操作同样会崩溃
- **原因**：全屏播放器的「本台曲目」「曲目历史」使用 Paging3 分页，其 LiveData 由 `PagingLiveData.getLiveData()` 创建且未做缓存；界面重建后 LiveData 会把上一次的 `PagingData` 重新下发给新的观察者，同一个 `PagingData` 被第二次 `submitData` 收集时抛出 `IllegalStateException: Attempt to collect twice from pageEventFlow`
- **修复**：分页数据改用 `PagingLiveData.cachedIn(..., viewModel)` 以 ViewModel 为作用域缓存（两个列表均已处理），缓存后的 `PagingData` 可被界面重建后的新观察者安全地再次收集

## v1.14

*2026-11-03*

**版本发布**

- **变更**：应用版本号升级至 1.14（versionCode 123）

**全屏播放器控制条新增「定时」与「换台」按钮**

- **新增**：控制条由 录音 · 播放 · 收藏 三键扩展为 定时 · 录音 · 播放 · 收藏 · 换台 五键，横向均匀分布、首尾键贴屏幕两侧；「定时」复用工具栏的睡眠定时器（「在选定的分钟后停止播放」对话框），置于录音按钮左方；「换台」置于收藏按钮右方
- **新增**：点击「换台」弹出底部弹层，提供「我的收藏 / 最近收听」双页签，分别列出收藏电台与播放历史中的电台，点击条目即换台直接播放（不弹播放方式确认框）；右上角「显示全部」跳转到应用对应的收藏 / 历史界面
- **兼容**：换台弹窗背景与文字颜色跟随应用明暗主题；新增文案同步补齐 8 种语言资源
- **修复**：换台弹窗图标加载对齐主电台列表的兜底逻辑——图标 URL 缺失但主页地址有效的电台，此前在弹窗中一律显示占位图，现与主列表一致经主页回退路径加载并命中按 UUID 键控的图标缓存，已在收藏/历史列表获取到图标的电台弹窗内同步显示真实图标
- **优化**：两个新按钮图标改用独立 drawable（`ic_sleep_timer_24dp` 圆钟、`ic_station_queue_24dp` 方框列表），避免改动被工具栏菜单与底部导航共用的 `ic_hourglass_empty_black_24dp`、`ic_list_24dp`；图标颜色取主题强调色，明暗主题自动适配，内容框按 20dp 见方对齐以保证五个按钮视觉等高

**修复上一台/下一台仍按播放历史切换（Issue #57）**

- **修复**：v1.13 的修复未覆盖收藏与历史共享同一电台对象的场景——收藏列表中的电台对象可能因收藏来源不同仍绑定播放历史列表，从收藏页点播后方向键仍按历史顺序切换；现点播收藏/历史页面的电台时按当前列表重新绑定切台队列，确保方向键始终沿该列表顺序切换
- **修复**：车机/Android Auto 的媒体浏览条目未区分收藏与历史文件夹，两处点播共用同一份解析结果，可能取到另一列表的电台对象；现媒体条目标记所属文件夹，点播时按该文件夹精确解析并重新绑定切台队列
- **修复**：开机自动续播、耳机/蓝牙重连续播直接取播放历史第一条，会把上次收藏点播的来源覆盖为历史，导致之后方向键退化为历史顺序；现与重启恢复共用同一来源判断，续播后仍保持上次点播列表顺序

**缩小全屏播放器定时/换台按钮图标**

- **调整**：控制条「定时」圆钟由直径 18dp 缩至 14dp、「换台」方框由 19×18dp 缩至 15×14dp，与录音按钮的实心圆（直径 14dp）视觉大小一致，五键观感更均衡

**修复导出数据库后换台/播放崩溃**

- **修复**：设置页导出数据库时会先关闭共享数据库再重建，但播放服务仍持有旧数据库实例的引用；导出后切换电台写播放历史时触发 "connection pool has been closed" 崩溃闪退。现导出不再关闭数据库，仅做 WAL checkpoint 合并后拷贝主文件，与正在运行的播放服务安全共存
- **加固**：曲目历史仓库改为动态获取数据库访问对象，恢复数据库/WebDAV 恢复等关闭重建数据库的流程完成后，播放历史写入自动使用新实例，不再崩溃

**优化电台图标加载速度**

- **优化**：图标缓存新增内存层（LruCache，约 8MB）：电台图标缓存路径与解码后的位图常驻内存，电台列表、收藏、播放历史、迷你/全屏播放器、通知栏、Android Auto 等所有显示图标的位置，二次加载时直接命中内存，零磁盘 IO、零解码
- **优化**：缓存文件的截断损坏检测由「每次读取都全量解码校验」改为「每个文件仅首次读取时校验一次」，此前列表滚动时同一收藏电台图标会被反复完整解码校验，是缓存命中路径的最大开销；收藏/取消收藏/覆盖缓存等操作均同步维护内存缓存一致性
- **优化**：Android Auto 电台列表加载图标时去除重复的缓存查询与解码（此前同一图标被读取解码两次）

## v1.13

*2026-10-23*

**版本发布**

- **变更**：应用版本号升级至 1.13（versionCode 122）

**修复关闭「显示损坏电台」后排行榜仍出现损坏电台**

- **修复**：「访问排行」「投票排行」及其搜索结果未按开关过滤，关闭设置项后仍会显示标记为损坏的电台；现已与本地电台、最近更新等列表保持一致，关闭时隐藏损坏电台
- **修复**：从设置页返回后，本地电台、访问排行、投票排行、最近更新及搜索列表不会刷新，导致仍沿用旧过滤结果；现在会检测开关状态变化并自动重新加载

**修复重启后上一台/下一台按播放历史切换（Issue #57）**

- **修复**：服务重启（被系统回收、车机/Android Auto 拉起等）后恢复的「上次播放电台」绑定的是播放历史列表，导致通知栏与车机方向键按历史顺序切换，而非用户点播时的收藏列表顺序；现记录最近一次实际播放的电台与来源列表，重启后回退到对应列表中的同一台电台，切台顺序与上次点播来源一致，冷/热启动表现统一
- **修复**：从高级搜索、本地电台、最近更新、排行榜等页面直接点播的电台未绑定切台列表，按上一台/下一台会因空指针崩溃；现自动回退到包含该电台的收藏/历史列表
- **修复**：服务被媒体键或车机重新拉起时，同一次「上一台/下一台」请求会经 MediaSession 回调与媒体键广播两条路径重复投递，导致一次按键连跳两台；现对切换请求做短时去抖

**修复 Free 版露出死投屏图标（Issue #56）**

- **修复**：Free 版不含 Google Cast SDK，无法把电台投屏到 Chromecast 设备，但 AndroidX MediaRouter 的路由发现仍可能在工具栏注入投屏图标（取决于系统），点击无任何效果；现按 flavor 在 Free 版彻底隐藏该菜单项，Play 版正常显示
- **修复**：设置页 → 外观 → 工具栏按钮分组里的「投屏 / Transmitir」开关项在 Free 版同步隐藏，避免露出打开也无效果的空开关
- 在 productFlavors 中新增 `HAS_CAST_SUPPORT` 构建常量，Play 版为 true、Free 版为 false，ActivityMain 的菜单可见性判断与 FragmentSettings 的设置项移除都以此为准

**修复导入设置后提示对话框白底白字（Issue #56）**

- **修复**：导入设置会立即写入新的主题偏好，但 Activity 尚未重建，原逻辑按偏好选择对话框主题，导致浅色界面叠加深色对话框主题后白底白字、提示完全不可见；对话框主题现改为跟随当前界面实际主题
- **修复**：备注导入等后续提示使用同一主题选择逻辑，同步恢复可见

**默认主题改为「自动」**

- **变更**：未设置主题时默认跟随系统深浅色，不再固定为浅色

**其他主题相关问题排查与修复**

- **修复**：主题偏好改用与语言无关的稳定标识存储，并自动迁移旧值；切换应用语言后不再丢失已选主题，旧备份中的本地化主题名称也能正确识别
- **修复**：闹钟时间选择、数据库更新进度、搜索按钮文字、播放器渐变、设置页状态色、配色预览等处改为按当前界面实际主题取色，避免主题偏好与界面暂时不一致时配色错误或文字不可见

**其他偏好项语言相关问题排查与修复**

- **修复**：「启动操作」偏好改用与语言无关的稳定标识存储，并自动迁移旧值（含旧备份中的本地化名称）；切换应用语言后不再出现启动页行为失效、设置项无选中项的情况

**修复 M3U 收藏导入后封面缺失**

- **修复**：导出的 M3U 现附带电台图标地址（`#RADIOBROWSERICON:` 扩展行）。导入时若本地数据库尚未同步、查不到该电台，也会用文件内的图标地址恢复封面，不再长期显示「纯色背景 + 电台名」占位图（Issue #56）
- **修复**：收藏/历史列表加载时，对缺少图标地址且 UUID 有效的电台，自动按 UUID 从本地数据库补全图标与主页地址并保存；导入旧版 M3U 后即使数据库稍后才同步完成，下次启动也会自动恢复封面，无需重新导入
- **兼容**：旧版本 M3U 文件（无该扩展行）仍可正常导入，旧版播放器也会忽略该扩展行

**显示安装版本与变体，统计页新增收藏数（Issue #56）**

- **新增**：「设置 → 其他」新增只读的「版本」信息行，显示版本号与变体（如 1.13 Free / 1.13 Play）；「关于」页的版本号同步标明变体，便于用户反馈时注明安装包（Issue #56）
- **新增**：统计页在全部/未损坏/损坏电台数之后新增「收藏电台数」，显示用户当前收藏的电台数量（Issue #56）
- **修复**：统计页三个统计标签此前仅有中文与默认英文资源，西班牙文、俄文、德文、法文、意大利文、希腊文均缺失，界面回退显示英文；现补齐 8 种语言资源（Issue #56）

**修复搜索国家筛选下拉出现重复国家**

- **修复**：radio-browser 数据中同一国家存在大小写两种代码（如 "BR" 与 "br"），筛选下拉按原始代码分组被拆成两组，本地化后显示为重复项（如"巴西（1846）"与"巴西（1）"）；分组查询现按归一化代码合并，且国家筛选匹配改为大小写不敏感，选中后可同时命中两种写法的电台
- **变更**：应用打开数据库时自动将存量电台的国家代码归一为大写，避免同类数据再次引发分组异常

**设计令牌覆盖率补全**

- **变更**：全屏播放器信息页、电台详情列表项、播放器主界面、MPD 服务器列表、歌词面板共 5 个布局中 49 处与现有间距令牌等值的硬编码内边距/外边距（4/8/12/16/24/32dp）统一替换为令牌引用；视觉无任何变化，后续调整留白时一处生效、全局一致

**清理无引用资源与 lint 基线**

- **变更**：删除经 lint 标记且经全源码（含 play/free flavor、清单、构建脚本）复核确认零引用的 51 组字符串（覆盖各语言目录）、2 个颜色、1 个尺寸、1 组数组及 22 个图标/布局文件
- **保留**：被 play 版 Cast 组件引用的 `app_id`；`menu_station_detail` 菜单本身虽未被引用，但其定义的 `action_share` 等菜单 ID 为播放页代码所用；SearchPreference 库的本地化覆盖串；gradle 动态生成的 `BUILD_DATE`/`GIT_HASH`
- **变更**：lint 基线修剪 90 条失效记录（对应资源已删除或已被重新引用），总数 946 → 856；保留 257 条国旗图标误报记录（按国家码动态引用，无法静态判定）

## v1.12

*2026-10-11*

**版本发布**

- **变更**：应用版本号升级至 1.12（versionCode 121）

**录音列表显示所属电台图标**

- **新增**：全屏播放器「录音列表」每条录音前显示该录音所属电台的图标，尺寸与位置和「本台曲目 / 曲目历史」一致（56dp，图标加载策略同步）；新录音在录制时记录电台身份，已有录音按录制时间与曲目历史反查，并用文件名中的电台名做一致性校验，无法确定时显示通用占位图标，避免显示成错误电台

**数据库更新失败提示本地化（Issue #53）**

- **修复**：网络检查失败时，更新进度提示曾出现"本地化文案 + 中文异常信息"混杂显示的问题（外语用户可见半中文提示）；现已统一使用本地化字符串，并让增量更新失败提示同样走错误关键字映射，不再把原始异常信息直接透出
- **多语言**：补齐数据库更新失败相关 7 条文案缺失的英、德、法、意、希腊语翻译，覆盖中、英、俄、西、德、法、意、希 8 种语言（Issue #53）

**本地数据库状态数字排版统一**

- **修复**：设置 →「本地数据库更新」→「本地数据库状态」摘要中，最后更新时间、本地电台数量、远程电台数量三行数字观感大小不一的问题；经真机像素级排查确认数字本体字体字号完全一致，实际根源是系统字体默认使用比例数字——"1"的字宽仅约为其他数字的一半，含 1 的数字（如 61516）比纯宽数字（如 60976）看起来稀疏显小、易被误读为字号不一致；现对所有数字段施加 tnum（等宽数字）排版特性，每个数字占据相同水平宽度，各行数字观感完全统一

**Last.fm API 密钥设置说明修正**

- **修复**：设置 →「其他」中的 Last.fm API 密钥说明仍写着「在全屏播放器中启用专辑封面」，而全屏播放器改版后独立的专辑封面页已并入「电台信息」页——专辑封面作为 92dp 图标显示并同时作为模糊背景，曲目历史详情中也显示 180dp 封面；说明与现状不符、易被误认为功能失效，现改为准确描述封面实际显示位置
- **安全**：Last.fm 曲目元数据请求地址由 `http://` 改为 `https://`，用户填写的 API 密钥不再以明文传输
- **多语言**：更新密钥说明文案，覆盖中、英、俄、西、德、法、意、希 8 种语言（意大利语、希腊语此前缺少该条目，本次一并补齐）
- **兼容性**：HTTPS 请求在 minSdk 16 起的全部版本均可发出；若设备 TLS 协商失败或请求出错，封面获取会回退到电台图标，不影响播放与设置保存

**全屏播放器「电台信息」页沉浸式改版**

- **优化**：全屏播放器「电台信息」页升级为整页沉浸式 Hero——原先纯色背景、整页滚动的平铺布局，改为分段条之下到控制条之上全部为电台图标放大模糊背景（无图标电台用主题色渐变兜底，上下渐隐压暗保证白字可读），页面改为固定布局（图标中心对齐 Hero 高度 25%、中段信息组中心对齐 55%、组内行距统一 12dp，随屏幕高度自适应），不再内部滚动，下滑手势直达收起播放器
- **优化**：电台图标原先以独立的整页「专辑封面」展示（圆角大图、翻页查看），现并入「电台信息」页为 92dp 无衬底图标——不再使用白色卡片、白描边与投影，图标以 centerCrop 填满，形状跟随「设置 → 外观 → 圆形图标」开关显示为圆形或方形（以形状遮罩实现，各系统版本一致），图标中心对齐 Hero 区高度的 25% 处（随屏幕高度自适应），适配大小不一或无图标的电台
- **优化**：原先位于页面滚动区顶部的电台综合信息行（自适应字号、右侧连接状态图标）拆分重构——展开态顶栏常显电台图标、电台名、连接状态图标（WiFi/流量，位于 ⋮ 收纳按钮前）与 ⋮ 菜单；电台名独立以自适应字号（20 至 28sp）最多 3 行平衡折行居中展现；曲目信息由 Hero 中新增的「正在播放」行展示（强调色圆点 + 曲目信息居中显示）——停止/暂停后该行隐藏，避免最后缓存的曲目元数据让用户误解电台仍在播出
- **优化**：播放状态显示重构——原先的四行小字（本次收听/累计收听/缓冲时长/流量）精简为两枚与元数据胶囊完全统一的状态胶囊（缓冲时长/流量：同底色、同圆角、同字号、无描边，高度精确对齐 20sp），保留时钟/流量行首图标辅助辨识，数值使用等宽数字每秒刷新不跳动；未播放时胶囊只显示标签名不显示数值；「本次收听/累计收听」两项不再显示
- **优化**：原先「信息」页展示的电台风格标签取消，信息聚焦电台身份与播放状态；新增贴底居中的「添加备注」轻量文字行（有备注时显示备注全文，颜色随配色方案联动）（Issue #53：旧滚动布局下标签过多会裁剪备注入口，固定布局重构后备注贴底常显，问题不再存在）
- **新增**：录音进行时「正在播放」行下方显示「正在录音」行——行首红色圆点 + 当前录音文件名（沿用现行录音文件命名规则），格式与正在播放行一致、整行居中；点击录音按钮停留在当前页以录音行呈现；录音行与录音列表页的录音块同显同隐、按标签互斥呈现（信息页显示行、录音列表页显示块，切换标签即切换视图）
- **优化**：录音状态栏从分隔线夹持的行内文本改为浮层卡片样式（圆角半透明深底 + 强调色细描边，白字文件名/大小），浮于页面底部，与录音列表条目视觉呼应
- **优化**：控制条从五按钮（录音/上一曲/播放/下一曲/收藏，播放 64dp）精简为三按钮（录音/播放/收藏）——播放（72dp）、录音与收藏居中对称排布，播放按钮增加按压缩放与触感反馈
- **新增**：播放器四页支持无限循环拖动——「电台信息」继续右滑直接到「录音列表」、「录音列表」继续左滑直接回「电台信息」，循环处画面不变、无回卷闪烁，分段高亮与录音状态块全程同步
- **修复**：未播放状态下打开全屏播放器时信息页图标区域整页空白；现回退显示最后播放电台的图标，与同屏标题、曲目历史保持一致
- **修复**：部分电台（如平壤广播 FM）流服务器返回仅含空格的曲目元数据，被 TextUtils.isEmpty 判为非空绕过所有兜底，「正在播放」行、顶栏与曲目历史出现空白显示——现源头上将纯空白元数据归一为空（空白标题不再写入曲目历史），播放中无有效元数据时统一显示「未知艺术家 - 未知曲目」占位，曲目历史列表与详情中的存量空白条目同样显示未知占位
- **清理**：播放页背景动画的历次实现（取色色斑、全屏流体色彩场、虚化图标平流、频谱条带等）均已移除，最终背景固定为静态虚化图标；随动画一并删除的自绘控件、离屏逐帧绘制链路、裁切释放与频谱外扩逻辑，以及低版本兼容代码（Android 9 及以下的 ObjectAnimator 双属性 Path、PathMeasure 逐帧取点、GradientDrawable 双参 setColors 等分支）不再保留——原先针对色斑动画的 Android 9 崩溃修复随之失效，最终版本中不存在该动画与对应崩溃路径
- **多语言**：新增状态网格与正在播放/正在录音相关文案，覆盖中、英、俄、西、德、法、意、希 8 种语言

**UI 界面审查修复**

- **优化**：全屏播放器两行页签合并为单行四段分段控件「电台信息 | 本台曲目 | 曲目历史 | 录音列表」，原「专辑封面」与「信息」两页合并为「电台信息」页（电台本无专辑概念，播放曲目的专辑封面也会加载到该页图标处）；选中段为配色方案强调色胶囊、文字按 WCAG 亮度自动取黑/白，未选中段用次要文字色（同时解决暗色主题下原页签未选中项对比度过低的问题）；四个页面统一并入同一内容 pager，全部支持页内横滑翻页与分段高亮双向联动
- **优化**：播放状态信息（缓冲时长/流量胶囊）仅随「电台信息」段显示，不再占用曲目列表页空间；录音显示仅随相关段出现——「电台信息」段为「正在录音」行、「录音列表」段为录音状态栏，本台曲目与曲目历史页不再显示；省下的页签行与状态行空间让曲目列表等内容区显示更多行
- **优化**：「录音」段更名为「录音列表」，中文界面下四个标签名统一为四字等宽，标签间隔更均匀；其余语言同步改用相近视觉宽度的命名（俄语 Список записей、新挪威语 Opptaksliste 等），优化多语言下的标签显示
- **优化**：录音列表条目统一单行显示，超长文件名以省略号截断并自动走马灯循环滚动（与「本台曲目/曲目历史」列表一致），长文件名完整内容可随时查看，列表行高保持整齐
- **修复**：同一分钟内重复录制同一曲目会产生同名录音文件并静默覆盖旧录音，录音列表条目数不增反丢（表现为"列表最多只能显示 8 个录音"）；现检测到同名文件时自动在扩展名前追加序号（_1、_2…），每次录音独立保存
- **修复**：超长名称的电台（如整段流派列表作名字）无法开始录音、提示"无法开始录音，请重试"——录音文件名由 电台_艺术家_曲目_日期_时间 拼接，超长电台名会把文件名组件撑破存储层 255 字节上限导致文件创建失败；现对电台/艺术家/曲目各分组件按字节限长并整体兜底截断，任何电台均可正常录音
- **优化**：全屏播放器展开态顶栏电台名恒定单行显示，过长时自动走马灯循环滚动（原多行折行会把顶栏撑高挤压内容区）；「正在播放」「正在录音」两行中引导词（行首圆点与冒号前的标签）固定不滚动，仅冒号后的内容在超宽时走马灯循环滚动，行保持整体居中不受影响
- **修复**：录音列表、曲目历史等页内列表滚动到中部后，向下拖动回滚会被 BottomSheet 误判为收起手势而收起播放器，列表"只能上拖、不能下拖"，排在列表顶部的最新录音无法查看；现列表自身仍可滚动时嵌套滚动就地终止（pre-scroll 与 fling 均不向上转发），列表滚回顶部后继续下拖仍可正常收起播放器
- **新增**：电台列表展开卡片中的 8 个操作图标（主页/分享/收藏/闹钟/缓冲/均衡器/转播/刷新）下方显示文字标签，图标含义一目了然，不再需要猜测
- **新增**：收藏列表为空时显示空态提示（星形图标 + 「还没有收藏的电台」标题 + 引导文案），不再静默空白
- **优化**：收藏网格模式下电台名称标签固定两行高度，相邻行图标基线对齐，不再高低错落
- **优化**：设置 →「外观」→「底部导航」开关补充摘要说明「关闭后将改用侧边抽屉导航」
- **清理**：删除无引用的死资源（icon_button_ripple 及 13 个废弃颜色值），加载圈动画颜色改中性灰兜底并保留浅色主题覆盖
- **多语言**：新增图标标签、底栏摘要、收藏空态相关文案，覆盖中、英、俄、西、德、法、意、希 8 种语言

**全屏播放器 Hero 最终视觉与交互修复**

- **调整**：播放态 Hero 呼吸动画关闭——播放、暂停、停止时 Hero 背景均保持静止，不再缩放、明灭或显示光晕；呼吸实现代码保留并注释，便于后续恢复。此前实现过程中的色斑涌动、流体色彩场、虚化图标平流、频谱条带等背景动画方案均已移除
- **调整**：Hero 背景虚化最终强度约 75%——采样宽度 128px、盒式模糊半径 6、模糊 2 次、背景不透明度 0.75；毛玻璃质感下电台图标的明暗层次与色块轮廓仍清晰可辨
- **新增/优化**：无图标电台的占位图标改为「同色系对角双色渐变底 + 极淡同心圆环」——本色分别向白、黑按 0.38 / 0.34 混合出亮调与暗调，沿左上到右下铺开；其上叠白色 13% 不透明度的同心圆环（圆心偏左上 28%/24%、线宽占边长 3.0%、环距 11.5%），半径按边长等比取值，故同一电台在 56dp 列表图、72dp 网格图与 256px 通知大图上呈现一致的纹理密度；Hero 背景放大后不再是均匀色块
- **优化**：信息组区域保留中央椭圆软渐变「文字护盾层」——无论背景图标明暗如何，中段信息组区域背景亮度恒定，白字始终可读
- **修复**：从全屏播放器收起回列表时，偶发主内容区（收藏列表）整片空白、再收起一次又正常——BottomSheet 回调只在 oldState == STATE_EXPANDED 时才 show(containerView)，而真实拖拽收起会先经过 STATE_DRAGGING / STATE_SETTLING 两个中间态把 oldState 覆盖掉，真正落到 STATE_COLLAPSED 时该判断失效，主内容区就一直停在被隐藏状态；现改为收起态在同一个事务里无条件 show(containerView)（幂等操作）；另在 FragmentStarred.onHiddenChanged 中补一次 RefreshListGui()，回到列表页时按当前数据重绘，避免隐藏期间数据变化导致的空列表
- **修复**：展开方向与收起方向同病——拖拽上滑展开时 STATE_DRAGGING / STATE_SETTLING 会覆盖 oldState，真正落到 STATE_EXPANDED 时 oldState == STATE_COLLAPSED 判定失效，fullPlayerFragment 既不 show 也不 init；现于 STATE_EXPANDED 分支无条件（幂等）补 show(fullPlayerFragment) 与 init()
- **多语言**：本轮未涉及新增界面文案，8 语言资源无需同步（项目规则第 1 条不触发）；play 与 free 两个 flavor 均已构建（项目规则第 2 条）

**应用更新下载完成后无法安装（Issue #55）**

- **修复**：更新下载完成后点击通知无任何反应——应用未声明 `REQUEST_INSTALL_PACKAGES` 权限，Android 8.0+ 无法拉起系统安装器；现已补充该权限，并为 APK 的 `content://` 链接附加 `ClipData` 读权限，确保安装器能读取安装包（Issue #55）
- **修复**：下载完成通知静默无提示——更新通知渠道原为 `IMPORTANCE_LOW`，完成通知即使设置高优先级也不会弹出横幅；现更新可用与下载完成改用高重要性渠道，下载进度单独使用低重要性渠道，并删除旧渠道（Issue #55）
- **修复**：Android 13+ 上更新通知完全不显示——应用以 targetSdk 33 运行但从未申请 `POST_NOTIFICATIONS` 运行时权限；现于用户点击「下载」前申请通知权限，未授权也不影响下载（Issue #55）
- **修复**：下载进度通知刷新过快（每 1% 一次）触发系统通知限流，导致「下载完成」通知被系统丢弃、进度条永久停在某个百分比；现限制进度通知最多每秒 1 次，确保完成通知必达（Issue #55）
- **新增**：下载开始即弹出「正在下载更新」提示；下载完成后在应用内直接弹出「立即安装 / 稍后」对话框，不再只能依赖通知栏；若系统未授予「安装未知应用」权限则跳转对应设置页并提示，下载失败也会弹出提示（Issue #55）
- **多语言**：新增更新下载相关 8 条文案，覆盖中、英、俄、西、德、法、意、希 8 种语言

## v1.11

*2026-09-29*

**版本发布**

- **变更**：应用版本号升级至 1.11（versionCode 120）

**播放性能优化：硬件解码优先 + 音频卸载（Issue #51）**

- **新增**：播放时默认优先选用硬件音频解码器（设备支持时），降低播放 CPU 占用与耗电；硬件解码器初始化失败时自动回退软件解码，保证正常播放。可在 设置 →「播放器」→「优先使用硬件解码器」关闭，恢复系统默认的解码器选择顺序
- **新增**：设置 →「播放器」新增「音频卸载（实验性）」开关。应用自动检测本机是否支持音频卸载（需 Android 10 及以上且设备硬件支持）：支持时可手动开启，把解码交由 DSP 处理以进一步降低 CPU 占用与耗电（开启后均衡器等音效不可用）；不支持时该开关显示为禁用并说明原因
- **优化**：低内存机型（老/入门设备）自动将最大缓冲上限压缩至 15 秒，降低内存占用与 OOM 风险；不改变最小缓冲，普通设备缓冲基准保持不变
- **多语言**：新增硬件解码与音频卸载相关文案，覆盖中、英、俄、西、德、法、意、希 8 种语言

**界面细节**

- **优化**：全屏播放器「本台曲目 / 曲目历史」列表行高由约 50dp 放大到约 56dp（行内电台图标同步统一为 56dp，与电台列表一致），「录音」列表行高由约 51dp 放大到约 59dp，两行文字的条目不再显得拥挤。（Issue #47 反馈）
- **修复**：电台列表（大图标模式）的电台图标由 56dp 恢复到改版前的 70dp，行高同步由 80dp 回到 88dp，「正在播放」高亮框容器放大到 80dp，图标不再显得偏小（Issue #50 反馈）。「本台曲目 / 曲目历史」的行内小图标改用独立的 56dp 令牌，不随电台列表图标一起放大。
- **优化**：失效 / 已删除电台的标记底色在两种主题下对调深浅——亮色主题加深、加饱和（仍配深色文字），暗色主题提亮（仍配浅色文字），两种主题下的标记底色都更容易与普通卡片区分（Issue #50 反馈）。
- **优化**：暗色主题下 8 套预设的强调色整体上调一档（300→200、200→100），缓解暗色主题整体偏暗、需调高屏幕亮度才看得清的问题（Issue #50 反馈）。
- **修复**：迷你播放器的播放 / 暂停按钮恢复为与行高同高的正方形（此前被固定为 48dp，显得偏小）；全屏播放器的播放 / 暂停按钮由 64dp 放大到 72dp，与放大后的封面维持改版前的相对比例（Issue #50 反馈）。
- **优化**：「正在播放」高亮框改为直角方框（不再圆角），描边由 3dp 收细到 2dp，并与电台图标边缘留出约 3dp 空隙，不再紧贴图标；同时恢复图标上约 30% 强调色的淡遮盖，找回改版前的高亮观感（Issue #50 反馈）。
- **优化**：播放 / 暂停按钮图标重绘为「实心圆盘 + 镂空图形」的经典媒体按钮样式（按钮尺寸不变）：强调色实心圆盘上以负形呈现播放三角 / 暂停双竖线，取代原先「细描边圆环 + 实心图形」的组合，视觉重量天然平衡、更醒目精致。

- **修复**：网格图标模式（小图标）下电台图标底色与界面背景不一致的问题——图标直接放在窗口背景上，底色此前硬编码（暗色近黑 #121214 / 浅色纯白）后又误用卡片表面色，与窗口背景（暗色 #121214、浅色 #F4F5F7）形成可见方框；现改为与窗口背景同源（主题属性），亮 / 暗 / 纯黑等配色方案自动一致。列表模式图标底色同步改为跟随卡片表面色，迷你播放器封面跟随播放条背景，各自与所在表面融合

**电台图标显示修复**

- **修复**：修复收藏页电台图标偶发「只显示上半截、下半截为黑色」的问题——截断下载的坏图此前只在写入缓存前做校验，联网加载成功后会先直接显示到界面上，于是每次进入列表都重新下载、重新显示半截黑图；现改为显示前即校验，判定为截断的图既不显示也不缓存，立即改用下一个回退图标（备用图标均失败时显示占位图）
- **修复**：截断坏图的判定此前仅匹配精确的纯黑 `0xFF000000`，无法识别解码填充出的近黑色/深灰色块，导致坏图被当作正常图标长期缓存并反复显示；现改为「底部 1/4 区域超过 90% 为不透明近黑」即判定为截断，并收窄到只统计不透明像素，避免把底部透明的合法 Logo 误判
- **修复**：修复切换电台后通知栏大图标仍显示上一电台的问题——图标为异步加载，缓冲中切台时先发出的请求返回更晚，会把旧电台图标盖到当前正在播放的电台通知上；现为每次图标加载记录所属电台并在回调时校验，过期结果直接丢弃，同时切台瞬间先用新电台的占位图替换通知图标，避免加载期间残留旧图标
- **修复**：修复列表快速滚动时图标可能写错缓存的问题——电台卡片被复用给另一电台后，先发出的图标请求返回时会把新电台的图按旧电台的 UUID 写进缓存，造成该电台图标长期显示错误；现写入缓存前校验图标控件当前绑定的电台，不一致则丢弃

**HLS 电台录音修复**

- **修复**：修复 HLS（.m3u8）电台录音文件损坏、无法正常播放的问题——此前 HLS 播放列表与音频分片共用同一数据源，`IcyDataSource` 会把播放列表（m3u8 纯文本）也转发给录音监听器并写入文件，导致录音被文本污染（对播放列表较大、每隔数秒整份重载的电台尤为严重）；现按 Content-Type（含 `mpegurl`）与 `.m3u8` 路径后缀识别播放列表请求，并将其排除在录音字节流之外（Issue #53）
- **修复**：HLS 录音文件扩展名改为按实际分片容器格式命名——此前一律使用 `.ts`，而部分 HLS 电台使用 fMP4（`.m4s`/`.mp4`）分片，扩展名与容器不符会导致录音在部分播放器中无法打开；现依据分片响应类型与分片地址后缀推断扩展名（`.ts` / `.mp4` / `.aac` / `.mp3`），无法判断时回退 `.ts`
- **优化**：HLS 录音起点对齐到分片边界——此前开始录音时会从当前正在下载的分片中间接入，录音文件以残缺分片开头；现在开始录音时丢弃当前分片的残余字节，从下一个完整分片起点开始录制（Issue #53）

**录音存储修复与新特性（Issue #53）**

- **修复**：修复 Android 11 及以上系统无法录音的问题——此前录音直接写入公共「音乐」目录，而分区存储会拒绝该写入（应用以 Android 11 为目标平台后 `requestLegacyExternalStorage` 被系统忽略），导致录音一开始就失败并提示存储访问错误；现改为写入应用专属外部目录，全系统版本均无需任何存储权限即可录音
- **变更**：录音文件位置由公共「音乐/Recordings」改为应用专属目录。升级后首次启动会自动迁移旧目录中的录音（受系统限制无法移动的文件保留在原处，不影响使用）
- **新增**：录音列表长按菜单新增「导出」与「分享」。可直接把录音另存到用户选择的位置（如「下载」目录），或一键分享到微信、网盘、邮件等应用，不再依赖文件管理器浏览录音目录（Issue #53）
- **多语言**：新增录音导出 / 分享相关文案，覆盖中、英、俄、西、德、法、意、希 8 种语言

**电台自定义备注（Issue #54）**

- **新增**：可为每台电台添加一条自定义备注，标记个人收听偏好（如「爵士」「晚间听」「音质纯净」），随电台显示在列表中，弥补官方标签无法承载主观收听体验的不足
- **新增**：备注编辑入口两处——电台列表展开详情区点击「备注」行，或全屏播放器信息页的备注行；支持保存与清除，输入按实际显示宽度自动截断，不会在备注行内换行
- **新增**：设置 →「界面」新增「电台备注」显示开关（默认关闭）：开启后标准模式电台卡片统一增高显示备注行，搜索同时匹配电台备注；关闭时保持现状，搜索不匹配备注。紧凑模式与网格图标模式始终不显示备注
- **新增**：设置 →「备份和恢复」→「应用设置备份」分组新增「导出设置 / 导入设置」，并将「导出电台备注 / 导入电台备注」提取到独立的「电台备注备份」分组（JSON 文件，与收藏 / 数据库 / 设置互不混合）：无备注导出前有确认提示，导入空文件为无操作并提示，格式无效时本地备注保持不变
- **新增**：WebDAV 备份 / 恢复新增「电台备注」独立分项（远端文件名 `station_notes.json`），「全部」操作同时包含备注；恢复采用覆盖合并（远端已有的电台备注覆盖本地，本地其余备注保留）；备份 / 恢复结果弹窗按分项显示备注状态
- **修复**：修复 WebDAV 备份 / 恢复「电台备注」始终失败并提示「数据无效」的问题——远端文件名白名单遗漏了 `station_notes.json`，备注文件在上传 / 下载前即被判定为非法文件名（与本地是否有备注无关）；现将该文件加入白名单，备份与恢复均可正常执行
- **优化**：备注行视觉重设计——去掉斜体，正文备注与行首备注小图标统一使用配色方案强调色（沿用主题属性，随配色联动，亮 / 暗主题对比度均达标），在列表中一眼可辨；无备注时的占位提示仍用次要色弱化
- **优化**：设置 →「界面」中勾选「紧凑模式」时，「电台备注」开关自动灰色禁用（紧凑模式始终不显示备注行），取消勾选后恢复可点
- **多语言**：新增电台备注相关文案，覆盖中、英、俄、西、德、法、意、希 8 种语言

**搜索结果排序（新增）**

- **新增**：多条件搜索页工具栏新增「排序」按钮，可对搜索结果按默认（相关度）、名称、热度（点击量）、投票、最近变更排序；再次选择当前排序方式可切换升 / 降序，排序偏好自动记忆，下次进入搜索页仍然生效
- **修复**：修复「电台」页视图重建后（如从收藏页返回），工具栏排序等针对当前标签页的操作可能落在未显示的页面实例上而不生效的问题，现始终定位真正显示中的标签页实例
- **优化**：搜索备注补全命中的电台与数据库查询结果合并后统一参与排序，不再固定追加在结果末尾
- **多语言**：新增「默认排序」文案，覆盖中、英、俄、西、德、法、意、希 8 种语言

## v1.10

*2026-09-25*

**应用设置导入/导出 与 WebDAV「设置」备份（新功能）**

- **新增**：设置 →「备份和恢复」新增「应用设置备份」分组，提供「导出设置 / 导入设置」两项，可像导出/导入数据库一样单独操作设置项：导出把应用全部设置（排除本地数据库状态缓存、增量更新水位及导航/计数等运行时临时项）写入 JSON 备份文件，导入将备份文件写回并提示重启应用，使主题、语言、紧凑模式等设置立即生效；导入后自动重新注册闹钟（否则恢复的闹钟需等设备重启或手动开关一次才会触发）
- **新增**：WebDAV「备份 / 恢复」选项由 3 项（收藏 / 数据库 / 两者）调整为 4 项：收藏电台 / 本地数据库 / 应用设置 / **全部（三者皆有）**；「应用设置」与「全部」复用本机导入/导出的同一套设置序列化代码，远程文件名为 `settings.json`
- **新增**：WebDAV 恢复设置成功后，结果弹窗关闭时提示"是否重启应用"，确认后自动重启以应用恢复的设置
- **多语言**：新增设置备份分组、导入/导出结果与重启提示等文案，并移除原「两者」文案，覆盖中、英、俄、西、德、法、意、希 8 种语言

**预设配色方案（Issue #50）**

- **新增**：设置 →「主题」新增「配色方案」下拉项，提供 8 套预设配色：经典蓝（默认）、湖光青、森林绿、紫罗兰、玫瑰粉、日落橙、石墨灰、纯黑
- **新增**：每套预设**同时适配亮色与暗色主题**——同一套预设为两种主题各准备一组色值，色相保持一致，明暗与饱和度分别调优，保证亮色下不刺眼、暗色下不糊成一团，切换系统主题后仍清晰可读
- **新增**：配色切换后整体生效，覆盖顶栏、状态栏、播放条、按钮、滑块、选中文字、标签页下划线、列表「正在播放」高亮等所有由主色/强调色派生的界面元素；「纯黑」预设的暗色主题下窗口与内容面板切换为纯黑系（纯黑底 + 近黑面板），适合 OLED 屏幕省电与夜间使用
- **优化**：原散落在布局与适配器中的硬编码颜色（列表高亮、详情页分隔线、计时器说明文字等）统一迁移到主题属性，随预设配色联动变化
- **修复**：修复列表「正在播放」高亮方框缺边、显示不完整的问题（图标容器非正方形 + 描边宽度单位错误）
- **修复**：播放条补上底部 1dp 分隔线，与列表内容明确分层
- **修复**：修复大图标模式下停止播放后电台名称残留强调色（原「正在播放」高亮色）的问题——列表项复用时会带入上一首的标题颜色，现退出播放状态时还原为默认次要文字颜色
- **修复**：排查并修复同类「列表项复用残留」问题——列表页与曲目历史页的电台图标、电台详情里的收藏按钮均只在「隐藏」分支设置过可见性，复用后会残留隐藏状态（电台图标开关来回切换、不同收藏状态的电台交错滚动时可见），现补齐「显示」分支的还原
- **多语言**：新增「配色方案」标题与 8 套预设名称文案，覆盖中、英、俄、西、德、法、意、希 8 种语言

**按名称播放匹配优化（Issue #49）**

- **优化**：`playFromSearch` 按名称播放增加精确匹配优先（忽略大小写、忽略首尾空白），命中即播放，未命中才退回余弦相似度模糊匹配，避免近似匹配选错电台；空查询不再误播任意电台

**WebDAV 恢复收藏无后续动作修复（Issue #48，根治）**

- **修复**：恢复收藏时"覆盖 / 合并"确认弹窗无法操作、页面没有后续动作的问题——根因为 `AlertDialog` 同时调用 `setMessage()` 与 `setItems()` 时，AppCompat 的 `AlertController` 在 message 非空时只渲染 message 文本、**不会把列表项加入布局**，导致"覆盖 / 合并"两个选项从未显示，用户只看到一段说明和一个"取消"按钮（v1.08 引入、v1.09 未触及该代码故问题依旧）；现改为三个可见按钮（覆盖 / 合并 / 取消），说明文案保留
- **修复**：备份操作或打开「备份和恢复」页时，不再自动弹出与当前操作无关的"要用 WebDAV 服务器保存的数据库替换本地数据库吗？"弹窗——此前进入页面即无条件检查残留的待确认数据库恢复状态（用户点过取消后长期保留），现改为**仅在用户主动点击「恢复」时**提示"继续替换 / 取消"，取消后仍保留该状态以便下次继续
- **健壮性**：上述自动弹窗路径同时会以错误的「备份」作为结果弹窗标题（`restore` 参数被写死为 `false`），移除该路径后不再出现标题与操作不符的结果提示
- **多语言**：新增待确认数据库恢复提示文案，覆盖中、英、俄、西、德、法、意、希 8 种语言

**界面美化（整体视觉优化）**

在不改动页面结构、导航与操作方式的前提下，对界面做了一轮系统性的视觉优化：

- **新增**：建立全项目设计令牌——统一间距（4dp 基准）、圆角（8/12/16dp）、控件尺寸、触摸目标（≥48dp）与 7 级字号字阶，替换原先散落的手写 dp/sp，解决同类控件尺寸与留白参差的问题
- **新增**：新增文字颜色角色与表面颜色角色（主/次/辅助文字、卡片面、浮起面、涟漪、分隔线），布局与样式一律引用角色而非色值
- **优化**：原散落在布局与适配器中的硬编码颜色（含原「旧血统」的 colorPrimary/colorAccent/菜单色等）统一收敛到主题属性，随亮暗主题与 8 套预设配色联动，消除「换配色后部分元素不变色」
- **优化**：主外壳——标签栏由主色底改为表面底 + 强调色选中态 + 加粗圆角下划线（原先选中与未选中文字色都被写死为白色，选中态几乎不可辨，仅靠一根细下划线区分）；抽屉与底部导航的文字/图标色改为跟随配色；内容区与卡片分层，窗口背景与卡片面拉开层次；状态栏/导航栏配色随主题适配
- **优化**：电台列表项卡片化——12dp 圆角、无阴影、以留白替代原直角实线分隔线；补齐图标模式列表项缺失的点击反馈；统一行高与图标尺寸；文字改为标题/副标题/标签三级层级
- **优化**：播放器——迷你播放条高度统一 64dp、封面 48dp 圆角 + 底部分隔线；全屏播放器封面统一圆角与柔和阴影，控制按钮改圆形并保证 48dp 触摸目标，曲名/艺术家/时间信息重排层级
- **优化**：设置页与对话框——设置分组标题走强调色与统一字阶，每行标题/摘要比例统一；对话框统一 16dp 圆角与 Material 文字按钮风格；文本框与下拉框替换为 TextInputLayout / Material 控件（仅替换外观容器，筛选与校验逻辑不变）
- **优化**：图标体系——可着色矢量图标替换写死黑/白的旧图标，操作图标统一 24dp 且走 colorControlNormal；新增空态插画图标；操作按钮触摸目标统一 ≥48dp（修正原 24–36dp 偏小点击区）
- **新增**：动效与反馈——列表卡片按下轻微抬升 + 微缩（stateListAnimator），迷你播放条与全屏播放器切换补 150ms 淡入淡出；过渡统一 ≤200ms，并尊重系统「关闭动画」设置（动画时长缩放为 0 时跳过装饰性过渡，避免硬切与空白过渡帧）
- **新增**：空/加载/错误三态统一——列表空态与错误态改为居中矢量图标 + 主文案 + 操作按钮（保留原有控件 id，行为不变）；多条件搜索与收藏搜索补居中加载态，加载态与空态互斥，避免结果返回前误闪空态
- **多语言**：新增列表加载态文案，覆盖中、英、俄、西、德、法、意、希 8 种语言

**界面美化（遗留补齐与空态修复）**

- **优化**：WebDAV 服务器配置弹窗改用 `TextInputLayout` 外描边表单（浮动标签、密码可见性切换、URI 输入类型），替换原先程序化拼装的裸 `EditText`，与设置页其它表单外观统一；`http://` 明文传输警告文案与「密码留空则保留原密码」逻辑保留
- **新增**：录音列表、曲目历史列表纳入统一空态——列表为空时显示居中矢量图标（72dp）+ 提示文案（「暂无录音」/「暂无播放记录」），与闹钟、收藏等页面空态一致
- **修复**：修复全屏播放器内「曲目历史 / 录音」空态图标与文案被裁切、不可见的问题——根因为运行时把分页容器高度设置为整个可滚动视口高度，页内容超出可视区、中心点落到屏幕之外；现改为按「上方内容底部到可视区底部」的剩余距离计算，剩余空间不足（横屏）时退化为与视口等高、由外层滚动查看，保持原有行为
- **多语言**：新增录音 / 曲目历史空态文案，并补齐「未找到符合条件的电台」搜索空态在德、法、意、希 4 种语言下的译文（此前缺失，会回退显示英文）

**界面美化（分割线 / 失效电台配色 / 色卡预览 / 系统栏）**

- **修复**：修复全屏播放器内「本台曲目 / 曲目历史 / 录音」三个列表在亮色主题下条目粘连、没有分割线的问题——三个列表统一补齐 1dp 行间分割线，取 `colorSeparator` 主题角色，亮暗主题下均可辨
- **修复**：修复失效电台底色在暗色主题下与电台名撞色、文字看不清的问题——原先「当前不可用」用纯黄（#FFFF00）、「已被服务器删除」用纯红（#FF0000）硬编码底色，暗色主题的浅色文字落在亮黄底上几乎不可读；现改用主题属性 `colorStationUnavailable` / `colorStationDeleted`，亮色主题取浅底（配深色文字）、暗色主题取深底（配浅色文字），电台名与副标题在两种主题下均清晰可读
- **新增**：设置 →「主题」→「配色方案」为每套预设增加实时色卡缩略图——「顶栏主色块 + 强调色点 + 选中标记」，色值直接解析各预设覆盖样式，与主题实际生效的颜色保持一致（无需在 Java 中另维护一份色值表），亮暗主题下分别预览对应主题的那组色值
- **修复**：修复应用内切换配色方案、或旋转屏幕触发 Activity 重建后状态栏 / 导航栏回落成默认经典蓝的问题——Activity 重建时会复用已存在的窗口装饰，仅靠主题里声明 `android:statusBarColor` 无法生效；现于 `onCreate` 中把预设主色显式同步到状态栏与导航栏

**界面细节修正与闹钟设置修复**

- **修复（重大）**：修复闹钟页新建闹钟后设置项全部丢失、只剩时间选择器、闹钟无法正常设置的问题——根因为时间选择器的保存回调 `onTimeSet` 用 `mFragmentManager.getFragments().get(size - 2)` 取「当前页」，而该列表还包含先加入的迷你 / 全屏播放器 Fragment，实际取到的是播放器 Fragment，`instanceof FragmentAlarm` 判断不成立即提前 return，闹钟静默不入库（列表始终为空，点进编辑页自然也看不到任何设置项）；现改为通过 `findFragmentById(R.id.containerView)` 取容器内真正的当前顶层 Fragment
- **优化**：闹钟页工具条「+」新建闹钟改为**直接进入闹钟设置界面**（电台、时间、音量渐增等设置项齐全，与点击已有闹钟条目进入的是同一个界面，时间在界面内点时间按钮再选），不再像原先那样只弹一个时间选择器；在设置界面点「取消」会自动撤销刚创建的闹钟，不会留下未确认的默认闹钟
- **修复**：修复暗色主题下全屏播放器内「本台曲目 / 曲目历史 / 录音」三个列表的行间分割线与「正在播放」行下方分割线深浅不一致的问题——三个列表改用与播放器一致的分隔色 `colorPlayerShadow`（原先取 `colorSeparator`，暗色下比播放器分隔线偏浅）
- **优化**：修复大图标模式（未勾选「紧凑模式」）下电台卡片偏高、卡片上下留白过多的问题——卡片行高由 88dp 收紧到 80dp（图标 56dp + 标题/详情/标签三行文字），卡片上下外边距由 4dp 减为 2dp，列表更紧凑、同屏可见更多电台
- **修复**：修复大图标模式与紧凑模式外观几乎无差别的问题——两种模式的电台卡片尺寸（行高、图标、图标容器）此前只在紧凑模式下显式设置，未勾选紧凑模式时没有任何恢复逻辑，条目复用（或来回切换模式）后会残留紧凑模式的尺寸，导致大图标模式也变得又矮又小；现补齐大图标模式的尺寸设置分支，行高按 80dp、图标 56dp，并显式恢复「电台详情行」的显示，确保两种模式差异稳定可辨（紧凑模式为 60dp、图标 40dp、不显示详情行）
- **修复**：修复设置 →「外观」页分类标题「工具栏按钮」字号偏小的问题——分类标题改用与其他设置项一致的 16sp 标题字阶（原先为 11sp Label 字阶）

**列表播放高亮与 WebDAV 确认弹窗修复**

- **修复**：修复电台列表「正在播放」高亮方框丢失、只剩电台名高亮的问题——描边画在图标容器背景上、位于子视图之下，而容器此前与图标同为 56dp，边框被图标完全遮住；现「正在播放」边框容器放大到 64dp（图标仍 56dp），按当前配色（预设强调色）在图标外围绘制 3dp 圆角高亮框，大图标与紧凑两种模式均可见
- **修复**：修复 WebDAV 恢复收藏确认弹窗说明文案不换行、挤成一长段的问题——Android 字符串资源中的字面换行会被资源编译器折叠为空格，现改用 `\n` 转义保留换行，标题「恢复」下的多行说明与两个要点分行显示（中、英、俄、西、德、法、意、希 8 种语言同步）
- **优化**：重排 WebDAV 恢复收藏确认弹窗的按钮——顺序调整为「覆盖 / 合并 / 取消」，三键等宽且间距相等；原先由 AlertDialog 自带按钮栏承载（顺序固定为中性/否定/肯定且间距不均），现改由自定义内容区布局承载

**WebDAV 待确认恢复取消失效与播放器图标刷新**

- **修复**：修复 WebDAV 恢复流程「取消」后陷入死循环的问题——用户点「恢复」并选定备份项后，在"要用服务器上保存的数据库替换本地数据库吗？"提示处点取消时，待确认状态（含已下载的临时数据库文件）仍被保留，此后每次点「恢复」都会先弹出"检测到上次未完成的数据库恢复"提示，用户只能选「替换」而无法真正取消；现改为点「取消」或返回键即**丢弃**上次未完成的恢复（清除记录并删除临时文件），点「替换」则照常完成本地数据库替换
- **多语言**：待确认恢复提示文案同步改为"选择「取消」将放弃上次未完成的恢复"，覆盖中、英、俄、西、德、法、意、希 8 种语言
- **修复**：修复迷你播放器电台图标与全屏播放器专辑封面始终停留在占位图、不随图标加载完成而更新的问题——这两个控件原先只在播放开始时请求一次图标，若该次请求未命中且失败（或图标随后由后台重试、回退图标升级等路径写入缓存），控件便一直显示占位图；现在图标文件缓存写入新图标后会主动刷新仍绑定该电台的图标控件（迷你播放器、全屏播放器专辑封面、列表与曲目历史），并同步各控件持有的电台标识，避免条目复用后按上一电台刷新或覆盖专辑封面

**收藏图标模式高亮框与圆形图标修复**

- **修复**：修复收藏页「图标模式」（网格）正在播放高亮框不可见的问题——网格项的图标容器此前与图标同为 72dp，描边框画在容器背景上、位于子视图之下，被图标完全盖住；现容器放大到 80dp（图标仍 72dp），高亮框在图标外围可见
- **修复**：修复上述高亮框「左右窄、上下宽」比例不对称的问题——网格列数按「屏宽 ÷ 80dp」计算、列宽略大于 80dp，而网格项左右各带 4dp 内边距，容器可用宽度只剩约 74dp，宽度被压缩而高度仍为 80dp；现改为网格项填满列宽并去掉左右内边距，容器稳定为 80dp × 80dp 正方形，高亮框四周留白均匀
- **修复**：修复选择「圆形图标」后背景仍露出近黑色方形边框的问题——原先用「透明圆环遮罩」叠在图标上裁圆，遮罩按窗口底色着色，与卡片底色不一致，圆形图标四周便露出方形色差；现改为 Android 5.0+ 直接用 `setClipToOutline` 配合椭圆轮廓把图标（含背景与位图）真正裁成圆形，与所在容器底色无关，低版本仍回退遮罩方案；列表项、网格项与迷你播放器统一使用同一套裁剪工具
- **修复**：圆形图标下「正在播放」的半透明高亮蒙层也跟随裁成圆形，不再在圆形图标四周露出方形色块
- **变更**：全新安装的默认值改为「主题：自动」「配色方案：湖光青」（原先默认配色为经典蓝）

**版本发布**

- **变更**：应用版本号升级至 1.10（versionCode 119）

## v1.09

*2026-09-21*

**曲目详情弹窗信息展示（Issue #47）**

- **新增**：曲目详情面板显示曲目名与艺术家——弹窗原仅显示专辑封面、日期与操作按钮，现参照全屏播放器「正在播放」行的样式，在封面右侧展示曲名（加粗主色）与艺术家（次要色），过长文本以跑马灯滚动，艺术家为空时自动隐藏对应行
- **优化**：弹窗内日期与播放时长改为次要文字样式并与封面底部对齐，整体风格与播放器标签页统一
- **多语言**：补齐德语、希腊语缺失的「歌词」「复制信息」按钮文案，并为 8 种语言补齐「未知艺术家」「未知曲目」显示文案

**WebDAV 恢复收藏无响应修复（Issue #48）**

- **修复**：WebDAV 恢复「收藏 / 两者」时弹出覆盖、追加对话框后页面无后续动作的问题——用户发起的备份/恢复改用 `REPLACE` 策略入队，避免上一次因网络约束排队或重试退避中的同名任务被 `KEEP` 静默丢弃，导致新请求实际未执行
- **修复**：任务状态观测不再假定 WorkInfo 列表首元素即当前任务，改为遍历列表，只要存在 `ENQUEUED`/`RUNNING` 即显示「任务进行中」，全部结束后才读取结果，修复历史残留记录遮挡新任务进度与结果呈现的问题
- **健壮性**：进入 WebDAV 备份恢复页时补做一次结果呈现，防止任务在离开该页期间完成而结果弹窗丢失（结果按 SharedPreferences 消费一次即清除，不会重复弹出）

**官方数据库导入与收藏界面改进（Issue #48）**

- **修复**：导入数据库时新增 `radio_stations` 非空校验，空表在替换前即被拦截为「导入失败 / 文件为空」，替换后电台数统计为 0 时同样明确报错，消除「导入成功但零电台」的假成功（官方库 schema 不匹配被自动迁移清空、或工具导出的空表均会被提前拒绝）
- **修复**：收藏夹标签页「切换网格 / 列表视图」图标不再依赖「仅收藏图标」或「加载图标」设置——只要开启「显示切换视图」即始终显示切换图标，并提升为工具栏固定项 `always`，避免在 Android 11 等密集工具条上被挤入三点溢出菜单而「图标消失」
- **本地化**：西班牙语文案「紧凑模式」改为更自然的表述：“Adoptar…” → “Mostrar iconos grandes/pequeños…”
- **本地化**：补齐英语、德语、法语、意大利语、希腊语缺失的数据库导入/导出结果与错误提示（导入成功/失败、空库/无效文件、数据库损坏、导出错误等 12 项），此前这些语言回退显示英文

**歌词匹配严格化（Issue #48）**

- **修复**：电台未提供可用元信息（曲目/歌手显示为「未知曲目」「未知艺术家」或空值）时不再发起任何歌词搜索，直接显示「无歌词」，消除此类情况下仍能搜出无关歌词的问题
- **修复**：歌词来源改为严格精确匹配，凡不能确认与当前歌曲一致的歌词一律丢弃并显示「无歌词」——LRCLIB 的模糊搜索候选需曲目与歌手均一致才采纳（并移除通用关键词兜底）；LrcAPI 返回结果必须带 `[ar:]` 署名且与请求歌手一致（`[ti:]` 存在时亦须一致）；网易云搜索结果需曲目名与演唱者均精确一致
- **修复**：歌词缓存键加入版本前缀，使旧策略下已缓存的错误歌词立即失效，避免修复后仍命中历史错误结果

**外部自动化控制打通（MediaSession / MediaBrowser）（Issue #49）**

- **新增**：打通并启用既有 MediaSession/MediaBrowser 对外控制——`PlayerService` 的 MediaSession 增加 `FLAG_HANDLES_MEDIA_BUTTONS | FLAG_HANDLES_TRANSPORT_CONTROLS`，使外部控制器可经系统媒体路由驱动播放（Tasker「媒体控制」、`cmd media_session dispatch`、车机蓝牙、语音助手等均走此标准通道）
- **优化**：停止播放后仍保持 MediaSession 激活（只要存在可续播电台），外部/车机/助手可在停止状态下触发「续播」；无任何电台时才停用会话
- **健壮性**：`MediaBrowser` 按 mediaId 播放增加收藏/历史 Uuid 兜底查询，外部控制器直接凭 mediaId 播放不再依赖先浏览加载 children

**版本发布**

- **变更**：应用版本号升级至 1.09（versionCode 118）

## v1.08

*2026-09-17*

**电台搜索与多语言兼容（Issue #44）**

- **修复**：综合搜索、分页搜索和多条件搜索加入 `state` 地域字段，解决搜索中文名或相关电台时漏检的问题
- **修复**：非 ASCII 查询改用转义后的 `LIKE` 子串搜索，避免 Android SQLite FTS4 对中文、西里尔字母、希腊字母及带重音拉丁字母分词不可靠导致无结果；纯 ASCII 字母、数字和空格查询继续使用 FTS，保留前缀检索性能
- **优化**：ASCII 综合快速搜索合并 FTS 结果与 `state LIKE` 结果，兼顾快速检索和地域字段召回；使用 `UNION` 避免旧版 SQLite 中 FTS `MATCH` 与普通字段条件混用的兼容问题
- **优化**：为搜索查询增加 LRU 结果缓存（容量 32，按访问序淘汰），同一查询复用同一 LiveData，数据库更新时由 Room 自动失效，避免逐键输入或重复请求时反复扫描数据库；确认逐键搜索入口（多条件搜索、搜索对话框）已具备输入防抖
- **优化**：国家、语言搜索改为前缀优先、包含兜底的排序方式，与名称搜索的加权排序保持一致
- **健壮性**：对 `LIKE` 查询中的 `%`、`_` 和反斜杠进行转义，防止用户输入被误解为 SQL 通配符
- **测试**：增加中文、英语、俄语、西班牙语、德语、法语、意大利语和希腊语代表性查询的搜索策略测试，并覆盖 FTS 清洗与 `LIKE` 转义

**简体中文资源整合**

- **变更**：合并 `values-zh` 与 `values-zh-rCN` 的简体中文资源，保留双方独有及较新的翻译、品牌文案、数组和格式转义，取消简体中文资源双轨

**构建与兼容性**

- **修复**：缩短 Chromecast 不可用状态的日志标签，解决 Play Debug 的 4 条 `LongLogTag` Lint 错误，兼容 Android 7.1 及以下的日志标签长度限制

**本地电台智能显示（修复随缘多国混合）（Issue #42）**

- **修复**：本地分类的国家匹配增加**回退链**——优先取系统 `Locale` 国家代码，未设置国家（返回空串）时依次回退到 **SIM 卡国家**、**运营商网络注册国家**（`getSimCountryIso`/`getNetworkCountryIso`，无需权限），并新增两字母国名校验；国家代码确实缺失时跳过 `WHERE countrycode = ''` 的空查询、直接走语言降级，避免「Locale 无国家 → 国家查询恒空 → 静默降级到全球电台」导致的随机多国混合
- **修复**：系统语言降级改为**先映射再匹配**——将系统语言 ISO 码（如 `en`/`zh`）转换为 radio-browser 的 `language` 英文全名（`english`/`chinese`…，新增约 90 个 ISO 639-1 映射，含 Android 旧码 `iw`/`in`/`ji`），并按逗号分词做包含匹配（`LIKE` 命中 `english`/`german,english` 等任一写法），替代原「ISO 码 = 英文全名」精确等值查询；此前 `en` = `english,german` 恒不匹配导致语言降级失效而跳至全球电台
- **修复**：闹钟「无播放历史自动选台」的兜底链路（按国家→按语言→全部）改用与本地列表页一致的 `getSystemCountryCode`/`getRadioBrowserLanguageName` 与逗号分词 `LIKE` 查询，保证各入口选台口径一致
- **健壮性**：SQL 语言查询由精确等值改为分词包含匹配，其模式与 tags 既有分词查询保持一致，同时支持单语言 `english` 与多语言 `english,german` 两种库内格式

- **优化**：搜索界面打开时默认显示本地数据库全部电台，恢复旧版"打开即显示全部、输入关键词或选择国家/语言/标签后在其基础上筛选"的行为，不再默认空白

**数据库更新与中文电台恢复（Issue #44）**

- **修复**：远程服务器目录列表端点 `/json/stations` 已结构性丢失非拉丁（中文等）命名电台——下载代码自 v1.04 起未变（v1.04→v1.05 仅改播放器/均衡器相关文件），但同样代码 8 月可下到约 2,281 个中国电台、9 月仅剩 351 个，列表端点任意分页均搜不到「湖南」等中文台，而 search 端点可返回 2,325 个中国电台；全量更新改为**按国家分批下载**——先拉取 `/json/countries` 国家列表，对每国调用 `/json/stations/search?countrycode=X&limit=100000` 一次拉全，并补充无国家代码的电台，恢复中文电台的完整下载与本地搜索
- **健壮性**：沿用「失败不静默跳过」策略——下载失败的国家串行补充重试（每国 3 次），仍有失败则中止更新并保留现有数据库，杜绝用残缺数据替换主库；resume 模式统一先清空临时库再全量下载，避免重复插入
- **修复**：`/json/countries` 中同一国家可能存在大小写不同的重复条目（如 `US` 与 `us`），统一转大写后美国被重复下载、下载计数虚高（显示 73,221，实际全部电台约 65,036）；现按大写码去重，下载计数与实际一致
- **变更**：本地数据库状态页「本地电台数量」统一为**未损坏电台口径**（原本地为全部含损坏、远程为未损坏，两数无法直接比对），现与「远程电台数量」可直接对照；损坏电台数量移至统计页查看
- **变更**：统计页改为显示三个本地化数字——全部电台数（含损坏）、未损坏电台数、损坏电台数（原直接显示 `stations_total`/`stations_working`/`stations_broken` 英文键名），并直接读取本地数据库统计

**应用更新检查（新增）（Issue #43）**

- **新增**：设置「其他」中新增「检查更新」入口，通过 GitHub Releases API 获取最新版本并与当前版本比对，发现新版本时弹窗显示版本号、大小与更新说明，可一键下载；下载过程显示进度通知，完成后通过系统安装器安装，全程无需静默安装权限
- **新增**：设置中新增「自动检查更新」开关（默认关闭）——应用启动时静默检查，每天最多一次，发现新版本仅发通知提示，点击后开始下载；另提供「仅在 Wi-Fi 下检查」开关，避免移动网络流量消耗
- **实现**：`updater` 包新增 `UpdateChecker`（版本查询/解析/数值逐段比较/按 flavor 匹配 APK asset）、`UpdateDownloader`（流式下载 + 进度通知 + 文件提供器唤起安装）、`UpdateReceiver`；`RadioDroidApp` 新增 `maybeAutoCheckUpdate()` 沿用自动增量更新模式的节流与网络判断
- **兼容性**：下载 APK 存放于应用缓存目录经 FileProvider 分享（新增 `cache-path`），复用已有 OkHttp/Gson/通知渠道等依赖，无新增依赖与权限
- **测试**：新增 `UpdateCheckerVersionTest`（版本比较，含 `v` 前缀、三段版本、`1.10 > 1.9` 数值比较）、`UpdateCheckerAssetTest`（按 flavor 匹配 APK asset）

**播放页本台曲目标签（新增）（Issue #41）**

- **新增**：播放页（大播放器）新增「本台曲目」标签页并置于「曲目历史」之前，默认显示该标签——顶部为当前播放内容（电台图标、曲目名、艺术家，随播放元数据实时更新），下方为当前电台过滤的曲目历史列表（数据库按 `station_uuid` 过滤，支持分页；切换电台时自动刷新，新增条目时列表自动滚回顶部）；原「曲目历史」标签内容不变，仍显示所有电台的全部曲目历史
- **变更**：顶部正在播放内容新增点击事件，点击弹出与历史列表条目一致的曲目详情面板（含查看歌词、复制曲目信息）；正在播放曲目随播放持续写入曲目历史，两个标签页（本台曲目 / 曲目历史）均能查看并弹出歌词
- **实现**：Room DAO 新增按电台过滤的 `DataSource.Factory` 查询，ViewModel 通过 `switchMap` 实现按电台动态切换数据源；「本台曲目」标签名支持中文、英文、俄语、西班牙语、德语、法语、意大利语、希腊语 8 种语言
- **变更**：两个曲目历史标签的列表项新增播放日期时间显示——置于列表项最右方并垂直居中，组合串较短时单行显示，过长时自动分两行（日期一行、时间一行），曲目名/艺术家文本自动避让

**缓冲时长显示修复**

- **修复**：收听电台时缓冲时长出现「00:-30」等异常负数时间——ExoPlayer 模式下缓冲时长按「缓冲位置 − 播放位置」计算，缓冲位置落后于播放位置（网络波动、缓冲下落后播放继续）时产生负值，`DateUtils.formatElapsedTime` 对负数输出异常；现对缓冲毫秒数进行负值钳制（底层 `getBufferedMs` 与 `getBufferedSeconds` 双层保护），缓冲显示最低为「0:00」

**收听时长标签调整（Issue #40）**

- **变更**：播放页收听时长标签「Current/Total」更名为「Session/Total」——网络电台为连续音频流、不具备可靠的逐曲进度，原「Current」标签（本次连续收听时长，开始播放/恢复/缓冲结束/切台时重新累计）易被误解为当前歌曲时长，产生「一直累加、与 Total 相同」的困惑；现「Session」（mm:ss）表示本次连续收听时长、「Total」（hh:mm:ss）表示自播放器完全停止以来的累计收听时长，标签文案本地化中文、英文、西班牙语、俄语

**内置歌词获取与展示（新增）（Issue #33、Issue #45）**

- **新增**：曲目历史详情的「查看歌词」不再依赖 QuickLyric（其已从 Google Play 与 F-Droid 双渠道下架，v1.05 修复中的下载页已成死链）——默认改为应用内置歌词面板（BottomSheet），提供加载中 / 歌词内容 / 无结果三态显示并标注来源；纯音乐曲目显示「纯音乐（无歌词）」；同步歌词（LRC）自动剥离元数据标签与时间戳后按纯文本展示
- **新增**：歌词来源默认接入 **LRCLIB**（开源公开歌词 API）——精确匹配（artist+track+duration）失败时依次降级到 artist+track 搜索与通用关键词搜索，并按同步歌词优先、时长接近度、曲名匹配度综合打分选优；设置中支持自定义 LRCLIB 实例地址（留空使用官方 lrclib.net）
- **新增**：**LrcAPI** 聚合歌词来源（[HisAtri/LrcApi](https://github.com/HisAtri/LrcApi)，公共实例 api.lrc.cx）作为第二回退源——`/lyrics` 端点按 title/artist 查询、直接返回 LRC 文本，自动按时间标签判定同步/纯文本歌词；设置中支持自建实例地址（留空使用公共实例）
- **变更**：**网易云**歌词来源改为默认开启，作为 LRCLIB 和 LrcAPI 之后的第三回退源，提升中文曲目命中率；搜索与歌词接口均为非官方公开 API（请求带 Referer），可在设置中手动关闭
- **新增**：歌词 Room 缓存——新增 `lyrics_cache` 表（数据库 v14→v15 显式迁移保护用户数据），按「艺术家+曲目」为键缓存 30 天，减少重复网络请求
- **新增**：设置「播放」下方新增「歌词」分类——来源模式（内置来源 / 外部歌词应用，默认内置）、LRCLIB 实例地址、LrcAPI 实例地址、网易云开关（默认开启）；保留「外部歌词应用」模式兼容原 QuickLyric Intent 调用协议，未安装兼容应用时给出明确提示，不再引导到已下架的死链下载页
- **变更**：选择「外部歌词应用」模式后，内置来源的 LRCLIB/LrcAPI 实例地址与网易云开关自动禁用（进入设置页与切换模式时均实时生效），避免无效配置误导用户
- **新增**：歌词设置页顶部新增说明文案，向用户介绍内置来源降级顺序（LRCLIB → LrcAPI → 网易云，首个命中者生效）、自建实例配置方式（填完整 URL 如 https://host:port/path，留空使用公共默认接口）与外部模式行为；LRCLIB/LrcAPI 实例地址的说明同步补充 URL 格式与默认值提示；文案适配中文、英文、俄语、西班牙语、德语、法语、意大利语、希腊语 8 种语言
- **优化**：针对电台元数据常带「歌手 - 歌名 (Live)」式括号污染，获取歌词前做多查询组合（剥离括号、按「 - 」拆分）提升命中率并降低误匹配；歌词结果含时长与曲名相似度打分
- **变更**：清理 11 个语言文件中已失效的 `alert_install_lyrics_app` 死键；新增歌词界面与设置文案适配应用支持的中文、英文、俄语、西班牙语、德语、法语、意大利语、希腊语 8 种语言
- **实现**：新增 `lyrics` 包（`LyricsResult` / `LyricsProvider` / `LrclibProvider` / `LrcApiProvider` / `NetEaseProvider` / `LyricsRepository` / `LyricsSheetDialog`），内置来源降级链为 **LRCLIB → LrcAPI → 网易云**，任一来源失败自动尝试下一来源；复用应用级 OkHttp 客户端与 Gson，无新增第三方依赖与权限

**WebDAV 备份与恢复改进（Issue #36）**

- **改进**：「服务器目录」确认为选填项并支持自动创建 —— 连通性检测由单纯 PROPFIND 升级为 `ensureConnection`：检测遇 404/409（目录不存在）时自动逐级 MKCOL 创建目录后重试，不再误报「资源未找到」；仅当自动创建并重试后仍不可达时才报错
- **改进**：连通性检测失败显示具体原因 —— 按认证失败/权限不足/目录或文件不存在/协议错误/网络错误等分类提示（新增 `webdav_connectivity_failed_reason`），替代笼统的「连接失败」，便于区分是配置错误还是服务器端问题
- **改进**：「资源未找到」错误文案更具体 —— 明确为「服务器上的目录或文件不存在，请先执行一次备份」（`webdav_error_not_found`），避免恢复收藏前被误导去改目录配置
- **新增**：收藏恢复增加「覆盖 / 合并」选择 —— 恢复收藏前弹出确认对话框（新增 `webdav_restore_favourites_confirm`/`webdav_restore_overwrite`/`webdav_restore_merge`）：覆盖则本地列表与服务器完全一致；合并则保留全部本地电台并按 UUID 去重追加服务器独有电台、保持本地顺序；数据库恢复流程不变
- **新增**：恢复操作前的本地快照保护 —— 覆盖或合并收藏前，先将当前收藏导出为本地快照（缓存目录 `favourites_local_backup.m3u`），误操作后可手动恢复，防止丢失收藏
- **实现**：`StationSaveManager` 新增 `mergeMultiple()` 合并导入（与整体替换语义的 `addMultiple()` 区分，M3U/OPML/JSON 文件导入行为不变）；`WebDavBackupWorker` 通过任务参数传递恢复模式
- **测试**：WebDAV 单元测试迁移至 `ensureConnection` 语义并扩充 —— 覆盖「404/409 → 逐级 MKCOL → PROPFIND 重试」成功路径、多级目录逐段创建、创建后仍缺失报 NOT_FOUND、创建期间认证失败报 AUTHENTICATION 等分支
- **多语言**：上述界面与提示文案覆盖中文、英文、俄语、西班牙语、德语、法语、意大利语、希腊语 8 种语言

**版本更新**

- 版本号升级至 v1.08 (versionCode 117)

## v1.07

*2026-09-09*

**WebDAV 备份和恢复（新增）**

- **新增**：设置中新增「备份和恢复」子页，包含 WebDAV 配置、备份、恢复三个入口；配置页提供服务器地址、服务器目录、账号、密码四行输入与删除/保存按钮，服务器地址填写服务器根地址（如 `https://host/dav/`），服务器目录填写远端存放子目录（可留空表示根目录，如 `radiodroid`），备份文件即存放于 `服务器地址/目录/` 下，目录不存在时上传自动逐级创建（MKCOL）；已有配置密码留空表示沿用原密码
- **新增**：备份/恢复均支持三种模式 — 收藏电台（M3U）、离线数据库（SQLite）、两者；远端使用固定文件名 `favourites.m3u` 与 `radio_droid_database.db`，备份覆盖同名远端文件；收藏恢复为覆盖式（与 M3U 导入一致）；`两者` 模式下两项独立执行并分项报告结果
- **新增**：连通性状态灯 — 保存配置后与每次打开备份恢复页时自动检测（PROPFIND）；未配置或检测中显示灰色（检测中灰色/绿色交替闪烁），检测成功绿色，失败红色；删除配置恢复未配置状态，旧检测结果不会覆盖新配置状态
- **新增**：任务状态反馈 — 任务进行中时备份/恢复条目显示进行中提示，完成后弹窗展示收藏/数据库分项结果（成功/失败/等待确认）
- **新增**：上传时远端目录不存在会逐级自动创建（MKCOL）后重试；配置 URL 使用 HTTP 时在配置页显示明文传输风险提示
- **安全**：WebDAV 密码使用 Android Keystore RSA 加密存储，Keystore 不可用时拒绝保存明文；仅支持 Basic 认证，禁止自动跟随重定向；URL 校验拒绝非 HTTP/HTTPS、userinfo、query/fragment、路径穿越、控制字符与非法语法
- **安全**：数据库恢复采用「下载 → 校验（SQLite 文件头、PRAGMA integrity_check、必要表结构）→ 持久化待确认状态 → 前台确认 → 关闭 Room → 备份原库 → 替换 → 失败回滚」流程，后台任务不会绕过前台确认直接替换数据库；用户取消或界面暂不可用时保留待确认状态，稍后可继续处理
- **健壮性**：M3U 解析失败不修改本地收藏；数据库备份先关闭 Room 复制一致快照再上传；下载响应大小上限 64MB；网络错误自动重试（WorkManager，最多 5 次），认证/权限/数据错误直接失败；重复点击通过 WorkManager 唯一任务去重；`两者` 模式下收藏与数据库独立执行、独立反馈，一项失败不回滚另一项
- **修复**：恢复收藏时若服务器上的 `favourites.m3u` 为空（备份时本地收藏为空），此前会静默执行清空本地收藏并提示「恢复成功」，造成「恢复成功但列表为空」的误导；现改为明确报错「服务器上的收藏文件为空」，本地收藏保持不变，并新增该提示的 8 种语言文案
- **修复**：数据库备份在真机上始终失败并提示「本地数据库不可用」— 排查定位两个根因并修复：① `PRAGMA wal_checkpoint(TRUNCATE)` 返回结果集，原先用 `execSQL` 执行会抛 `SQLiteException`（Queries can be performed using query or rawQuery methods only），改用 `rawQuery` 执行并消费游标；② 备份前完整性校验（`PRAGMA integrity_check`）以只读模式打开临时库时，FTS4 虚表校验倒排索引需要写入临时校验页，报 `attempt to write a readonly database`，改用 `OPEN_READWRITE` 打开临时文件校验。修复后数据库备份/恢复全流程（备份、收藏备份/恢复、数据库恢复）验证通过
- **修复**：恢复本地数据库时弹窗顺序不对 — 此前工作完成后先弹「分项结果弹窗」（数据库显示「等待确认」），关闭后才弹「是否替换本地数据库」确认弹窗，再以 Toast 提示恢复成功；现改为需要前台确认时**先**弹「是否用备份文件替换本地数据库」确认弹窗，确认完成替换后**再**弹出分项结果弹窗（不再先弹「等待确认」结果弹窗、不再用 Toast 报告结果）
- **变更**：数据库替换确认后的分项结果如实反馈四种情形 — 用户点「确定」且替换成功显示「恢复成功」；替换过程中校验/数据类异常显示具体「恢复错误」；本地替换失败已回滚显示「恢复失败，已保留原数据库」（`webdav_restore_failed`）；用户点「取消」或返回时显示「已取消」（新增 `webdav_result_canceled` 文案，保留待确认状态以便稍后重新确认）。覆盖 8 种语言
- **变更**：WebDAV 数据库恢复的确认弹窗按钮由「恢复」改为「替换」（新增 `webdav_database_replace`），确认文案由「要用下载的数据库替换本地数据库吗？」改为「要用 WebDAV 服务器保存的数据库替换本地数据库吗？」（`webdav_database_restore_confirm`），更准确表述数据来源；并同步 zh-rCN / 英文两个附加语言文件保持一致
- **新增**：WebDAV 数据库恢复在后台替换数据库期间用 Toast 提示「数据库替换中，请稍等…」（新增 `webdav_database_restoring`），避免用户等待结果弹窗时误以为无响应
- **变更**：WebDAV 备份/恢复完成后的分项结果成功文案按操作区分 — 备份显示「备份成功」、恢复显示「恢复成功」，替换原先统一的「成功」文案（`webdav_result_success` 拆分为 `webdav_result_backup_success`/`webdav_result_restore_success`）；同步全 8 种语言并与全文一致
- **多语言**：全部新增界面、状态与提示文案支持中文、英文、俄语、西班牙语、德语、法语、意大利语、希腊语 8 种语言

**收藏夹与数据库导入导出健壮性修复**

- **修复**：非法、空、损坏或不兼容的收藏夹文件导入不再导致应用闪退；导入失败时显示错误提示，并保留已有收藏
- **修复**：收藏夹导入数据缺少名称、标签或 UUID 时的异常；无效条目会被安全跳过，重复电台按 UUID 去重
- **修复**：收藏夹保存失败或导入监听器异常时的状态不一致，避免误提示导入成功
- **修复**：非法、空、损坏或非 SQLite 数据库文件导入时的错误处理；导入前检查文件大小、SQLite 文件头、完整性和必要数据表
- **修复**：数据库导入替换失败可能导致主数据库被删除或截断的问题；改为临时文件验证、备份、替换和失败恢复，保留原数据库
- **修复**：导出主数据库时报「导出失败 / 导入的数据库无法正常访问，可能文件已损坏」— 根因为 Room 使用 WAL 模式，校验时 `SQLiteDatabase.openDatabase(OPEN_READONLY)` 后执行 `PRAGMA integrity_check`，FTS4 虚表校验需写入临时页，只读打开报「attempt to write a readonly database」被误判为损坏；现改用它为先 `PRAGMA wal_checkpoint(TRUNCATE)` 将 WAL 数据合并回主库文件（保证导出的 `.db` 完整自包含），校验改用 `OPEN_READWRITE`（同 WebDAV 备份恢复逻辑）
- **修复**：导出主数据库失败时的错误文案误用「导入…」措辞 — `validateDatabaseFile` 校验源库与导入文件共用，现按流程区分：导出用新增 `export_database_corrupted`（「主数据库无法正常访问，可能文件已损坏」）与 `export_database_empty`（「主数据库文件为空，无法导出」），导入仍用原有「导入…」文案；新增文案覆盖 8 种语言（中文/英语/俄语/西班牙语/德语/法语/意大利语/希腊语）
- **修复**：数据库导入导出过程中 WAL、SHM、journal 旁文件处理不完整，以及后台任务与界面生命周期变化导致的异常
- **修复**：更新任务取消时未持有锁仍释放锁并清理共享数据的问题
- **优化**：修复 Android 低版本 API、VectorDrawableCompat、RTL 属性和 MediaRouter RestrictedApi 相关 Lint 错误

**Issue #39 收藏夹电台下拉拖拽排序修复**

- **修复**：收藏夹中电台无法向下拖拽排序 — 根因为 `ItemTouchHelper` 回调未按规范实现：`onMove()` 返回 `true` 却未真正移动数据，且自定义覆盖了 `onMoved()` 而未调用父类默认实现，导致 `LinearLayoutManager.prepareForDrop()` 不执行，首项锚定（SO 27992427）使列表在 `notifyItemMoved` 后回弹，表现为「能向上拖、不能向下拖」
- **变更**：改为在 `onMove()` 中直接执行数据移动并返回 `true`，删除自定义 `onMoved()` 覆盖，让默认实现触发 `prepareForDrop()`，向上/向下拖拽排序均正常
- **测试**：启用收藏夹拖拽排序回归测试并新增「向下拖拽」用例，覆盖上拖、下拖、左滑、右滑等操作，校验列表项顺序、删除结果与数据源一致
- **修复**：上述修复后拖拽排序在两种场景下仍然失效，重新排查确认真实根因并修复：
  - **排序模式覆盖拖拽**：按名称/热度/投票/最近排序时，列表展示的是排序副本，拖拽只移动了底层数据，松手后刷新即被重新排序覆盖，视觉与数据「双双弹回」；且排序对话框缺少「无排序」出口，一旦选择排序便永远无法回到手动顺序。现任意排序状态下长按拖拽均可用：拖拽发生时自动将当前显示顺序固化为底层收藏数据并切换为「自定义顺序」，拖拽即时生效、结果持久保留，其余电台保持原排序相对顺序；排序对话框新增「自定义顺序（Custom Order）」选项用于主动切回手动顺序，「自定义顺序」不显示升降序箭头、重复点击不切换方向
  - **仅图标收藏夹模式长按冲突**：网格模式下长按会同时触发上下文菜单（PopupMenu）与拖拽，菜单接管触摸事件导致拖拽立即终止；现拖拽开始时抑制长按菜单并在拖拽结束后恢复，两种交互不再互相打断
  - **拖拽中数据与视图同步**：排序状态下固化显示顺序时改用引用赋值（非副本），使拖拽途中的每次移动同步作用于适配器显示列表；此前副本方案在长距离拖拽触发列表滚动时，滚动回拖过的区域会出现短暂顺序错位，松手全量刷新后才纠正；向上与向下拖拽共用同一回调路径（`onMove` 不区分方向，`Collections.rotate` 对两方向数学对称），修复后两方向拖拽全程显示一致
  - **下拉刷新与向下拖拽手势冲突（修复方案二次更正）**：收藏夹列表原被 `SwipeRefreshLayout` 包裹，长按电台后向下拖动时刷新容器先拦截手势触发列表刷新、拖拽被取消（向上拖拽正常）；此前尝试在拖拽开始时对 RecyclerView 调用 `requestDisallowInterceptTouchEvent(true)` 阻止父级拦截，但经源码验证该方案错误：`RecyclerView.requestDisallowInterceptTouchEvent(true)` 会遍历自身 `OnItemTouchListener` 并回调 `ItemTouchHelper.onRequestDisallowInterceptTouchEvent(true)`，而 ItemTouchHelper 收到该回调会立即执行 `select(null, ACTION_STATE_IDLE)` **取消当前拖拽**，导致拖拽刚开始即被自身取消，上拉、下拉全部失效。现改为从根上移除冲突源：收藏夹为本地数据无需下拉刷新，改用无 `SwipeRefreshLayout` 容器的专用布局 `fragment_stations_starred.xml`（仅含 RecyclerView 与回顶按钮），并移除上述两处 `requestDisallowInterceptTouchEvent` 调用，长按后上拉、下拉拖拽排序均恢复正常
  - **测试**：新增「排序状态下拖拽自动固化自定义顺序」仪器测试用例，校验排序生效、拖拽后列表与数据源顺序一致、其余电台保持排序相对顺序、排序模式自动切换为自定义顺序、自定义顺序下继续拖拽正常；同一用例覆盖排序状态向下拖拽、自定义顺序向下拖拽（0→2）与向上拖拽（2→0 跨两项），两方向行为一致

**录音错误提示多语言适配**

- **变更**：录音开始失败、写入失败、当前音频流不支持录音等错误提示，完整支持中文、英文、俄语、西班牙语、德语、法语、意大利语、希腊语 8 种语言

**Issue #35 反馈修复（自动增量更新默认值与文案、Android 5.x 均衡器）**

- **修复**：自动增量更新被意外自动开启 — 代码内默认值为开启（true），与设置界面声明的「默认关闭」（false）不一致，导致从未手动设置该开关的用户升级后仍会自动执行增量同步；现统一为默认关闭，行为与设置界面声明一致
- **修复**：恢复 Android 5.x 上对应用内均衡器的系统限制。实测实验性开关会在切换电台时造成短暂出声后静音或播放中断，因此移除该开关并继续禁用 Android 5.x 均衡器入口
- **变更**：重写「自动增量更新」开/关状态说明文案（8 种语言）— 原文案「距上次更新 24 小时后自动同步」未说明触发时机，易被误解为存在后台定时任务；现按实际代码逻辑改为「启动应用时，若距最后一次更新超过 24 小时，自动同步变更」，关闭态改为「不自动更新；点击上方“增量更新”手动同步」，明确指向设置页中的手动更新入口

**版本更新**

- 版本号升级至 v1.07 (versionCode 116)

## v1.06

*2026-08-25*

- **新增**：闹钟无播放历史时自动选台 — 首次安装未播放任何电台时，新建闹钟不再静默失败；自动从「本地电台」列表（尊重用户当前排序与无效电台过滤）选择第一个可播放电台作为闹钟电台，并提示用户自行更换；闹钟可正常保存与按时播放，提示文案支持全部 8 种语言
- **新增**：播放点击上报 radio-browser.info 社区（`json/url/<uuid>`）— 播放成功时异步上报，保持点击热度排名新鲜；5 秒冷却防刷、防双计（覆盖本地链接解析/闹钟等全部路径）、失败静默、本地 clickcount 即时 +1；「设置 → 互动」提供隐私开关（默认开，关闭后不发任何网络请求）
- **新增**：镜像服务器级联容错 — 最近成功服务器持久化并跨启动复用；请求失败自动级联 DNS 镜像与官方静态兜底（de1/de2/fi1/at1）；级联短超时 5s；持久化服务器 7 天自动重测
- **新增**：国家选项本地化与电台计数— 国家选项标注本地电台数量（如「中国 (3821)」），按 ISO 代码分组统计、同名变体自动合并；国名按系统 Locale 本地化显示（中文界面「中国/日本」而非 "China/Japan"），8 种语言自动支持，countries.json 英文表兜底
- **变更**：国家筛选按 `countrycode` 精确匹配（选项值与显示值解耦），对话框搜索框输「中国」或 "China" 均可命中；列表按本地化名排序（Collator 中文拼音序）

**Android 5.x 实验性均衡器开关**

- **新增**：设置中新增「Android 5 实验性均衡器」开关 — 默认关闭（保持 v1.05 的无爆音播放），手动开启后恢复 Android 5.x 内置均衡器（Equalizer/BassBoost）能力，兼顾无爆音与均衡器可用
- **修复**：开启实验开关后，均衡器仍保留音频会话复用、静音后附着、幂等保护机制，避免效果链挂载/卸载引发瞬态爆音
- **适配**：开关仅在 Android 5.x 设备显示；切换开关即时联动「使用内置均衡器」入口的置灰与说明文案
- **翻译**：开关标题与说明完整支持全部 8 种语言（中文、英文、俄语、西班牙语、德语、法语、意大利语、希腊语）

**数据库更新（增量端点重写 + 边界加固）**

- **新增**：增量数据库更新 — 基于 `json/stations/lastchange` 端点仅拉取变更电台（uuid 水位 + REPLACE 主库直写 + 断点续传）；设置页新增「增量更新」入口 +「自动增量更新」（默认关闭；开启后距上次更新 24h 静默执行，可限制仅 Wi-Fi）
- **修复**：90 秒看门狗导致"积压大+网络慢"每轮超时、永不收敛 — 放宽为 10 分钟兜底 + 600 页上限 + offset 未前进检测；水位仅整轮成功后推进，中断后幂等重放不丢数据
- **修复**：取消更新主线程 ANR 风险 — `cancelUpdate` 改为有界 tryLock(3s)
- **修复**：增量失败原因被覆盖丢失 — 现显示具体错误（网络不可用/超时等）；取消显示"已取消"而非"更新失败"
- **修复**：全量更新运行中触发增量抢锁失败，误清全量更新运行状态导致 UI 脱节
- **修复**：库空但增量水位残留的"假成功" — 清除水位并要求先执行全量更新
- **修复**：FTS 索引失步 — 全量/增量更新后自动重建 `radio_stations_fts`，新入库电台 FTS 搜索不到的问题
- **优化**：离线点击增量更新立即报错（原先无限期排队停在"准备中"）；进度对话框临时库探测移至后台线程避免锁阻塞；无变更时跳过 FTS 重建

**播放与搜索体验**

- **新增**：Ogg Vorbis/Opus 流元数据支持 — 接入 ExoPlayer `VorbisComment`（TITLE/ARTIST）解析，曲目名/艺术家/通知/曲目历史全面覆盖，同值去重防刷屏
- **新增**：搜索加权排序 — 前缀匹配 > 词边界匹配 > 包含匹配（LIKE 与 FTS 两通道统一），clickcount 次级排序；关键词 `%`/`_` 通配符转义
- **新增**：过滤下拉可搜索 — 国家/语言/标签下拉改为可输入过滤对话框（500ms 防抖 + 前缀优先 + 选中高亮）；标签拆分为单标签并按出现次数排序（热门优先）
- **新增**：过滤下拉「重置筛选」按钮 — 国家/语言/标签下拉选项单底部新增重置按钮，一键恢复「全部」选项，免去长列表手动滚动回顶部
- **修复**：标签下拉数据源错误 — 原返回 "rock,pop" 逗号组合串，改为拆分后的单标签列表

**无图标电台占位图（动态生成 + 关键词化）**

- **新增**：动态电台占位符 — 无图标电台显示「首字符 + UUID 稳定 7 色」占位图，列表/图标兜底/通知大图标三处一致，内存缓存零开销
- **修复**：无图标电台占位误导 — 原用应用图标 ic_launcher 充当电台占位，改为按电台生成的动态占位符
- **变更**：占位图文字由「首字符」升级为「关键词/首词」，改为提取名称关键词：跳过 FM/Radio/The 等噪声词与频率数字（"BBC Radio 1"→"BBC"、"100.3 The Sound"→"Sound"），中文剥离「广播/电台/频率/台」等通用后缀后取前 4 字保留区分度（"济南新闻广播"→"济南新闻" vs "济南交通广播"→"济南交通"）；三级降级链：关键词 → 首词 → ♪
- **优化**：字号按词长自适应收缩（可读下限内截断兜底），任何长度关键词都能放进列表图标与通知大图标；提取器 `StationWordExtractor` 为纯 Java 实现，附 13 个 JVM 单测
- **修复**：README 导航栏与标语块居中 — 修复 CRLF 伪空行截断 HTML 块导致的左对齐渲染
- **变更**：移除 README 中桌面快捷方式功能介绍（功能已移除）；同步占位图与国家下拉框新行为介绍

**版本更新**

- 版本号升级至 v1.06 (versionCode 115)

## v1.05

*2026-08-23*

**继续修复安卓 5.x 播放爆音问题**

- **修复**：Android 5.x 设备彻底禁用均衡器效果 — Equalizer/BassBoost 不再附着到播放会话，从根源消除效果链挂载/卸载引发的瞬间爆音
- **修复**：缓冲抖动期间不再反复收发音频效果会话广播 — 避免部分机型（如三星 SoundAlive）的系统音效随广播反复挂载/卸载产生全幅瞬态噪声；换台时正确补发旧会话的关闭广播
- **修复**：播放中缓冲抖动不再将音量硬性截断为 0 — 消除数字音频阶跃产生的"咔哒"声，仅在真正停止播放时静音
- **优化**：启动音量渐入由指数曲线改为线性增益渐入 — 消除起始瞬间的增益跳变，出声更平滑自然

**QuickLyric not found error 修复**

- **修复**：点击"查看歌词"时若未安装 QuickLyric（或其兼容应用）不再报错 — 改为弹窗询问，可选择前往 F-Droid 下载页安装

**版本更新**

- 版本号升级至 v1.05 (versionCode 114)

## v1.04

*2026-08-15*

**低版本 Android（5.x）播放兼容性修复**

- **修复**：多个电台"无法播放"（缓冲完成却静音不发声）— ExoPlayer 的 STATE_READY 回调在旧设备上可能延迟/丢失，新增轮询兜底在真正 READY 后补发 Playing 通知（不会提前渐入、不引入爆音）
- **优化**：低版本启动缓冲延迟缩短（2500ms → 1000ms），点击播放后更快出声

**低版本爆音修复（均衡器场景）**

- **修复**：Android 5.x 打开均衡器或播放瞬间爆音 — 低版本（API < 23）不再在正在播放的 audio session 上 attach Equalizer/BassBoost（改用临时 session 探测能力），消除 AudioFlinger 效果链瞬态爆音；设置保存后下次播放生效
- **修复**：BUFFERING 抖动时均衡器反复 attach/detach 引发的爆音 — 均衡器按 session 复用，仅停止（Idle）时释放

**收藏夹导入修复**

- **修复**：收藏夹跨版本导入失败 — M3U 导入改为纯本地流程（本地数据库查询 → M3U 内 URL 兜底），不再依赖联网查询 UUID，断网也能导入
- **修复**：M3U 导入显式指定 UTF-8 编码，兼容 Android 5.1.1 等旧设备导出的文件

**时间选择器界面重做**

- **重做**：时间选择器由系统 TimePickerDialog 改为自定义双滚轮对话框 — 小时/分钟两个可循环滚轮（00-23 / 00-59、两位补零、禁止键盘输入、长按连续滚动）
- **新增**：`CompactNumberPicker` 完全自绘滚轮 — 选中行放大加粗（44sp）、相邻行缩小半透明（26sp），突出当前选中值；支持拖动跟手、松手惯性吸附
- **美化**：对话框新增标题、圆角卡片容器、居中按钮区，布局与闹钟编辑页风格统一
- **适配**：滚轮数字、分割线、卡片背景、按钮文字颜色全部由主题属性控制，亮色/暗色主题下均显示正常

**闹钟功能增强**

- **修复**：闹钟起始音量允许 0% 导致渐增无效 — 起始音量下限改为 1%（应用永不将系统音量设为 0），旧数据加载时自动归一化到 [1,100]
- **修复**：一次性（非重复）闹钟错过触发后仍显示"已开启" — 记录实际触发时间，应用启动/重注册时检测到已错过则自动禁用，避免跨天补响
- **新增**：渐增参数实时校验 — 渐增开启时起始音量必须低于目标音量，否则禁用保存按钮并显示提示
- **新增**：系统媒体音量为 0 时保存闹钟弹窗警告（闹钟可能无声）
- **适配**：闹钟编辑对话框暗色主题下滑块、时间按钮颜色统一为白色，不再与深色背景混为一体

**其他修复**

- **修复**：录音播放完毕后再次点击播放无响应 — STATE_ENDED 状态下先 seek 回开头再播放
- **优化**：Chromecast 投屏按钮始终显示在工具栏（无投屏设备时置灰），受"显示投屏按钮"设置控制，避免按钮消失误导用户
- **优化**：电台列表 图标/列表 切换按钮改为"有空间才显示"，避免窄屏工具栏溢出

**版本更新**

- 版本号升级至 v1.04 (versionCode 113)

## v1.03

*2026-08-09*

- **新增**：录音按钮提示，帮助用户识别录音操作
- **修复**：低版本 Android 播放时的爆音问题
- **新增**：德语、法语、意大利语、希腊语界面语言支持

**闹钟播放时"扬声器零音量暂停"失效修复**

- **修复**：闹钟触发的播放中，将系统音量调至 0 不再暂停播放（v1.01 引入闹钟音量渐增时，`alarmVolumeOverride` 期间整个跳过了零音量暂停检查，渐增完成后仍不生效）
- **方案**：闹钟期间 app 永不将系统音量设为 0（起始音量强制 ≥ 1），因此任何 volume=0 必定是用户手动操作，零音量暂停在闹钟播放的任何阶段（含长渐增期间）均即时生效；暂停后系统音量自动恢复至闹钟响铃前水平

**闹钟音量渐增跳变修复**

- **修复**：渐增过程中音量按大步长突变而非平滑过渡 — 原步数上限仅 60 且步进间隔无上限（大音量范围设备每步跳 2-3 档，小音量范围设备每 2 秒才跳一步）
- **方案**：步数上限提升至 200（每步不超过 1 个系统档位），步进间隔限制在 200ms 以内，实现平滑线性渐增

**闹钟时间设置暗色主题显示修复**

- **修复**：暗色主题下闹钟时间设置对话框时间数字为深灰色几乎不可见，部分区域残留白色背景
- **方案**：`DialogTheme.Dark` 补全文字颜色（白色）与深色背景，与 `AlertTheme.Dark` 保持一致

## v1.02

*2026-07-31*

**首次安装默认设置调整**

- **优化**：外观 → 主题默认选项为「自动」，新安装用户首次启动即适配系统主题
- **优化**：启动行为 → 启动时默认「显示所有电台」
- **优化**：互动页「点击收藏」「自动收藏」「无效电台」「热度图标」默认不选中
- **优化**：播放器页「显示网络类型指示器」「扬声器零音量暂停」「手机耳机断开暂停」「音量映射增强」默认选中
- **说明**：以上均为首次安装时的默认值；用户若已修改设置，覆盖/升级安装不会覆盖用户设置

**Android 5.1 播放兼容性修复（Let's Encrypt 证书）**

- **新增**：`CompositeX509TrustManager` 组合式信任管理器 — 系统 CA 优先验证，失败后回退到内置的 ISRG Root X1
- **新增**：打包 ISRG Root X1（Let's Encrypt 根证书）到 `res/raw`，解决 Android 5.1 手机系统 TrustStore 不含该证书导致使用 Let's Encrypt 证书的电台（如 rautemusik、radiohost、zeno.fm 等）SSL 握手失败、静音无声音的问题
- **优化**：`RadioDroidApp.newHttpClient()` / `newHttpClientWithoutProxy()` 统一注入 ISRG Root X1；在有该证书的设备（Android 6+）上由系统直接验证，不影响原有行为

**播放器与均衡器爆音修复**

- **修复**：应用均衡器附着到音频会话前先静音应用层音量，消除 Android 5.1 等低版本上 DSP 管线重配置瞬间的爆音

**播放错误提示**

- **修复**：`ExoPlayerWrapper.onPlayerErrorChanged` 无条件停止并报告错误，不再因服务器返回错误码或 TLS 握手失败而静默停留在错误状态、无提示无声音

**语言资源补全**

- **新增**：清除图标缓存设置项的西班牙语、俄语翻译（此前显示英文）

**收藏导入 M3U 文件选择修复**

- **修复**：从播放列表导入收藏时，文件管理器中 `.m3u` 播放列表文件变灰不可选 — 原 `intent.setType("audio/x-mpegurl")` 按单一 MIME 过滤过窄，Android 各版本/各厂商文件管理器对 `.m3u` 的 MIME 映射不统一（`audio/x-mpegurl` / `application/octet-stream` / `application/vnd.apple.mpegurl` 等），导致文件被置灰无法选择
- **修复方案**：改为 `intent.setType("*/*")` 且不设置 `EXTRA_MIME_TYPES`，确保所有文件可选；文件有效性由 `LoadM3U` 解析阶段保证（无效行自动跳过）

**代码审查 — Critical（崩溃/数据丢失）**

- **修复**：`StationSaveManager.addMultiple` 空/Null 列表前置防御 — 误导入空 M3U 不再清空已有数据
- **修复**：`StationSaveManager.addMultiple` 导入电台未设置 `queue` 字段，播放切换时补 `station_new.queue`，避免 NPE
- **修复**：`PlayState` Parcelable 反序列化序号越界 — `ordinal < 0` 或越界时返回 `Idle`，避免损坏 Parcel 崩溃
- **修复**：`MediaPlayerWrapper` proxy 为 null 时 NPE — 增加 `proxy != null` 防御，`getExtension()` 返回 `"mp3"` 默认值
- **修复**：`PlaylistM3U.getBasePath` 无分隔符路径 `substring(0, -1)` 抛 `StringIndexOutOfBoundsException` — 分隔符为 -1 时返回空串

**Major（功能异常）**

- **修复**：`PlayerService.foundLiveStreamInfo` 子线程竞态 — 回调统一 `handler.post()` 主线程串行化，null 安全比较标题变化
- **修复**：`RadioPlayer.playState` 无 `volatile` 可见性 + `play()` 旧链接解析任务污染 — 加 `volatile` 并在 `play()` 开头 `cancelStationLinkRetrieval()`
- **修复**：`StreamProxy.isStopped` 无 `volatile` ，JIT 缓存导致代理线程退出延迟 — 改 `volatile`，`stop()` 后及时释放 socket 与带宽
- **修复**：`DatabaseUpdateWorker.cancelUpdate` 锁机制错误 — 改 `sLock.lock()` + try/finally unlock，取消失效问题
- **修复**：`RadioBrowserServerManager.constructEndpoint` HTTP 明文传输 — 改为 `https://` 强制加密
- **修复**：`PlayerService` 重复调用 `setMediaPlaybackState()` 及 `unregisterReceiver` 未注册抛异常 — 删除重复行、加 try-catch 保护
- **修复**：`ConnectivityChecker` 未实现 `onLost()/onUnavailable()` — 网络断开后 UI 网络类型图标卡旧状态
- **修复**：`NetworkCallback` 网络丢失未通知 UI

**Minor（健壮性/体验）**

- **修复**：`FragmentPlayerSmall.onDestroy` 用 `requireActivity()` — 改为 `getActivity()` + null 检查，避免 detach 后崩溃
- **修复**：`AlarmReceiver` `WifiLock.acquire()` 带超时参数编译错误 — 去除超时重载
- **修复**：values-zh-rCN `update_confirm_replace_message` 多占位符非位置格式 — 改为 `%1$d/%2$d`
- **修复**：`PlaylistM3U` 单行解析失败中断整个列表 — 增加 `catch (RuntimeException)` 跳过异常行
- **修复**：`ActivityMain` 广播接收器注册/反注册配对，避免泄漏
- **新增**：`FragmentSettings` 图标缓存清除功能及 es/ru/zh 翻译
- **修复**：`RadioDroidApp` 初始化异常保护与日志记录
- **修复**：`BootReceiver` 主线程耗时处理 — 改异步线程避免 ANR
- **修复**：`Utils` 缓存文件处理增强 — try-with-resources 与详细错误日志

**版本更新**

- 版本号升级至 v1.02 (versionCode 111)

## v1.01

*2026-07-27*

**网络类型指示器（替代 Wi-Fi 警告弹窗）**

- **新增**：迷你播放栏和完整播放界面显示 Wi-Fi 或移动数据图标，直观了解当前网络类型
- **新增**：`ic_network_wifi` / `ic_network_mobile` 矢量图标资源
- **重构**：移除计量连接警告对话框、提示音、自动暂停逻辑，改为非打断式信息展示
- **重构**：设置项"未使用 Wi-Fi 时警告"更名为"显示网络类型指示器"，语义从警告变为指示
- **新增**：`PLAYER_SERVICE_CONNECTION_TYPE_CHANGED` 广播，实时通知网络类型变化
- **新增**：`ConnectivityChecker.ConnectionType.NONE` 枚举值，标识无网络状态
- **修复**：`PauseReason` 反序列化增加序号越界保护，防止旧版本跨进程数据导致 `ArrayIndexOutOfBoundsException`

**闹钟音量渐增**

- **新增**：闹钟响铃时系统媒体音量从起始音量线性渐增至目标音量（默认 0%→50%，30 秒），不再突然全音量播放
- **新增**：闹钟编辑对话框 — 点击闹钟列表项可编辑时间、起始音量、目标音量、渐增时长
- **新增**：闹钟列表项显示渐增参数摘要（如"0% → 50% / 30 s"）
- **新增**：`PlayerService.setAlarmFade()` / `startAlarmVolumeOverride()` / `startSystemVolumeFade()` / `stopAlarmVolumeOverride()` 闹钟音量控制系统
- **新增**：闹钟结束后自动恢复响铃前的系统媒体音量
- **优化**：闹钟播放期间跳过应用层音量映射和零音量自动暂停，避免干扰渐增
- **优化**：闹钟播放期间不受短暂音频焦点丢失影响（不 duck、不暂停）
- **优化**：ExoPlayer / MediaPlayer 音频流统一使用 `STREAM_MUSIC`，覆盖扬声器/有线/蓝牙所有输出
- **优化**：`ExoPlayerWrapper` 新增 `volumeHandedOff` 标志，防止播放器内部逻辑重置 PlayerService 设定的音量

**睡眠定时器重定位**

- **重构**：睡眠定时器从"闹钟"设置页移至"播放器"设置页，不再依赖外部闹钟应用开关
- **重构**：字符串 key 从 `settings_alarm_sleep_timer` 重命名为 `settings_sleep_timer`
- **优化**：描述从"Stop playing after"改为"Stop current playback after"，更准确

**扬声器零音量暂停**

- **新增**：设置 → 播放器 → 扬声器零音量暂停开关 — 未连接耳机时，扬声器音量调至 0 自动暂停

**导入/导出兼容性修复（Android 4.x）**

- **修复**：Android 4.x (API 16-18) 设备上数据库导入/导出无法选择文件 — 低于 API 19 时回退到传统文件对话框（`OpenFileDialog` / `SaveFileDialog`）+ 运行时权限申请
- **新增**：权限被拒绝时显示提示

**收藏导入去重**

- **修复**：从 M3U 文件导入收藏时，M3U 内部相同 UUID 的电台不再产生重复条目

**播放器 Bug 修复**

- **修复**：`RadioPlayer` HTTP 客户端丢失 User-Agent 拦截器，导致部分流媒体服务器拒绝请求 — 改用 `getHttpClient().newBuilder()` 保留全局拦截器
- **修复**：HLS 流检测增强 — 增加 null 检查、`/hls/` 路径和 `.hls` 扩展名匹配、大小写不敏感
- **修复**：取消收藏后 Snackbar 被底部播放面板遮挡 — 锚定到播放面板上方
- **修复**：电台列表向右滑动背景边界错误 — 修正 `RecyclerItemSwipeHelper` bounds 计算
- **修复**：电台列表滑动方向运算符错误 — `LEFT + RIGHT`（算术加=8）改为 `LEFT | RIGHT`（位或=12）
- **修复**：全屏播放器取消收藏时 Snackbar 无锚点 — 传入实际 View 而非 null
- **修复**：`RadioDroidBrowserService` 内存泄漏 — `onDestroy()` 注销广播接收器
- **修复**：`AndroidManifest.xml` 恢复 `RadioDroidBrowserService` 声明（支持 Android Auto / 媒体浏览器）

**翻译与清理**

- **新增**：清除图标缓存功能的中英德繁翻译
- **新增**：权限被拒绝提示的多语言字符串
- **清理**：删除所有语言中不再使用的 `notify_metered_connection` 字符串资源
- **清理**：删除 `Utils.playAndWarnIfMetered()` / `MeteredWarningCallback` 及所有调用点

**版本更新**

- 版本号升级至 v1.01 (versionCode 110)

## v1.00

*2026-07-08*

**PLS 播放列表支持**

- **新增**：`PlaylistParser` 播放列表解析工具类，支持 PLS 与 M3U 格式识别与解析
- **新增**：播放流程（`PlayerService`、`PlayStationTask`）自动检测 `.pls/.m3u` 流地址，下载并解析为真实音频流 URL 后再播放，解决大量 PLS 格式电台无法播放的问题

**播放音量控制重构**

- **重构**：RadioPlayer 音量映射改为以 50% 为对称点的指数曲线，低音量端降低 1 倍、高音量端提升 1 倍，人耳听感更均匀
- **重构**：PlayerService 系统音量补偿区间调整为 <35% / 35%-65% / >65% 三段式，低音量更安静、高音量在嘈杂环境更易听清
- **新增**：设置 → 播放器 → 音量映射增强开关，默认开启；关闭后恢复原始线性音量控制

**收藏交互修复**

- **修复**：列表项展开状态下的收藏/撤销收藏按钮状态与点击逻辑，避免撤销收藏按钮失效或状态不刷新

**主题与显示**

- **新增**：设置 → 外观 → 主题增加「自动」模式，可跟随系统暗色/亮色状态自动切换
- **优化**：主题默认选项改为「自动」，新安装用户首次启动即可适配系统主题

**音频设备控制**

- **新增**：设置 → 播放器 → 有线耳机零音量暂停开关
- **新增**：设置 → 播放器 → 蓝牙耳机零音量暂停开关
- **优化**：AudioDeviceMonitor 耳机连接检测方法暴露给 PlayerService，音量变化监听中实现零音量自动暂停逻辑

**老版本兼容性修复**

- **修复**：数据库初始化流程增加用户设置备份/恢复机制，重建数据库时保留原有偏好设置，避免老版本升级后配置丢失

**版本更新**

- 版本号升级至 v1.00 (versionCode 109)

## v0.99

*2026-06-02*

**均衡器爆音修复**

- **修复**：均衡器频段参数在全部配置完成后再启用（`setEnabled(true)`），避免中间态频段配置导致 Android 音频管道产生脉冲爆音
- **修复**：BassBoost 增强器在设置强度值后再启用，与均衡器同理
- **修复**：淡入渐入任务改用 `pendingFadeInTasks` 队列管理，50ms 延迟执行；每次新渐入前取消上一次未完成的任务，防止任务重叠引发音量突变爆音

**播放电台高亮修复**

- **修复**：`highlightCurrentStation()` 遍历查找前将 `playingStationPosition` 重置为 -1，确保列表变更（拖拽排序、取消收藏）后播放电台高亮始终绑定电台 UUID 而非列表位置
- **修复**：`updateList()` 小变化分支在 `notifyDataSetChanged()` 前先调用 `highlightCurrentStation()`，确保高亮位置实时同步

**电台图标显示优化**

- **新增**：HD 图标发现机制 — 对仅有主页 URL 但无图标 URL 的电台，自动解析主页 HTML 查找 Apple Touch Icon 等高分辨率图标，成功后自动替换缓存和显示
- **新增**：`applySmartDisplayLogic()` 图标智能显示逻辑，根据图标实际尺寸优化 ImageView 适配
- **新增**：图标回退 URL 自动构建系统，根据主页域名自动构造 `favicon.ico` 和 `apple-touch-icon.png` 路径
- **优化**：后台重试机制增强，回退图标缓存 4 小时后静默重试主图标

**文档修复**

- **修复**：README.md 目录锚点链接跳转错误

## v0.98

*2026-05-30*

**播放爆音修复**

- **修复**：采用播放会话代际标记（Session ID）机制，防止旧播放器延迟回调污染新播放器，消除快速切换电台时的爆音
- **修复**：旧播放器停止前先静音再延迟释放（100ms），消除 AudioTrack 硬件瞬态脉冲导致的爆音
- **修复**：允许 Playing→Playing 重入通知，确保淡入正确触发

**播放时长修复**

- **修复**：暂停不再计入总播放时长，跨会话累计
- **修复**：播放起始时间在音频实际渲染后才开始计时，消除缓冲等待时间的虚增
- **修复**：大播放器总时长不再显示 00:00

**UI 界面优化**

- **优化**：回到顶部按钮位置调整 — 水平方向右移至电台详情箭头附近不重叠，垂直方向下移至与最后一行电台详情按钮平行
- **优化**：小播放器播放/暂停按钮放大 — Vector drawable 从 36dp 增至 48dp，使用 1:1 宽高比约束填满控制条高度
- **优化**：收藏页切换视图按钮不再折叠到溢出菜单，始终显示在工具栏
- **优化**：电台列表当前播放电台视觉标识（播放中指示覆盖层）
- **优化**：大播放器"时长-缓冲-数据"三栏布局，修复部分语言文字与数字重叠问题

**工具栏按钮自定义**

- **新增**：设置 → 外观 → 工具栏按钮，6 个开关项可分别控制搜索、排序、定时关闭、随机播放、切换视图、投屏按钮的显示/隐藏
- **新增**：多语言字符串支持（简体中文、English、Русский、Español）

**功能增强**

- **新增**：收藏夹网格/列表视图切换
- **新增**：播放缓冲策略设置界面（轻度/增强/极限缓冲）
- **删除**：移除电台详情/弹窗菜单中的"添加到桌面快捷方式"按钮及相关代码

**版本更新**

- 版本号升级至 v0.98 (versionCode 107)

## v0.97

*2026-05-23*

**播放爆音修复**

- **修复**：RadioPlayer 音量控制改用指数曲线映射（ratio²），低音量端变化更精细，避免爆音
- **新增**：`setMaxGain()` 动态增益控制 — PlayerService 根据系统音量动态调整播放增益系数（0.1~4.0），低系统音量更安静，高系统音量可超增益提升响度

**电台图标文件缓存系统**

- **重构**：PlayerServiceUtil 图标加载流程重构为三级缓存：文件缓存 → Picasso 内存/磁盘缓存 → 网络加载
- **新增**：`StationIconCache` 文件缓存层 — 收藏电台图标永久缓存，其他电台图标7天过期
- **优化**：打开页面时优先从文件缓存加载图标，保证第一眼看到图标
- **新增**：后台静默升级机制 — 缓存为回退图标的电台，500ms 延迟批量执行后台主图标重试，成功后自动替换显示
- **优化**：网络加载失败后立即尝试回退 URL，不再等待重试延迟

**电台个性化均衡器**

- **新增**：EqualizerActivity 支持电台级别均衡器设置 — 每个电台可单独配置开关、预设、频段级别、低音增强
- **新增**：`hasStationEqualizer()` / `getStationEqEnabledKey()` 等静态方法，支持 PlayerService 按电台切换均衡器参数
- **优化**：均衡器标题栏显示电台名称，区分全局和电台专属设置

**播放器界面优化**

- **优化**：大播放器信息栏统一样式 — 播放时长、数据用量、缓冲时间三栏布局，添加标签前缀（Duration/Data/Buffered），统一字号和颜色
- **优化**：缓冲时间显示位置调整，与播放时长和数据用量水平排列

**播放服务增强**

- **重构**：PlayerService 大幅增强（+254 行）— 均衡器与播放联动、音量控制优化、电台 UUID 传递
- **重构**：PlayerServiceUtil 图标缓存系统重构（+411 行）
- **新增**：`PlayerWrapper.playRemote()` 支持 stationUuid 参数传递
- **新增**：RadioPlayer 记录当前电台 UUID，支持按电台切换均衡器

**多语言更新**

- **新增**：缓冲策略、均衡器设置相关中英文字符串
- **优化**：电台图标设置描述更准确（"下载并显示电台图标" / "不下载图标，节省存储空间"）
- **更新**：西班牙语、俄语翻译同步

**代码质量与清理**

- **清理**：移除 ExoPlayerWrapper 中 80+ 处调试日志（Log.d/Log.i），保留必要的运行状态日志
- **清理**：移除 BufferSettingsDialog 中 6 处调试日志
- **清理**：移除 PlayerService 中 rawMetadata 遍历调试日志
- **修复**：12 处 `e.printStackTrace()` 替换为 `Log.e(TAG, message, e)`，统一异常日志输出
- **删除**：废弃文件 `dialogs/DatabaseUpdateProgressDialog.java`（与 `ui.DatabaseUpdateProgressDialog` 重复）
- **删除**：调试残留文档 `GRADLE_INSTALLATION_GUIDE.md`
- **优化**：ExoPlayerWrapper 从 2864 行精简至 2596 行，功能逻辑不变

## v0.96

*2025-05-18*

**电台图标增强**

- **新增**：电台图标多级回退获取机制 — 优先使用服务器提供的 `IconUrl`，失败后回退到网站通用图标（`favicon.ico` / `apple-touch-icon.png`），最终使用 Google Favicons 服务兜底
- **优化**：Picasso 图片库重试机制（最多 3 次，间隔 1s/3s/5s）
- **修复**：收藏电台列表（FragmentStarred）使用图标仅显示适配器（`ItemAdapterIconOnlyStation`），统一图标展示风格

**音频体验增强**

- **新增**：音频均衡器功能 — `EqualizerActivity` 提供完整均衡器控制界面
- **新增**：双套预设方案 — 系统原生预设（各厂商效果不同）+ 应用内置预设（「人声」适合新闻/访谈/脱口秀，「音乐」适合音乐类电台）
- **新增**：PlayerService 服务端均衡器实现，支持预设设置和频段级别控制

**闹钟系统现代化**

- **重构**：闹钟播放器选择器（`PlayerSelectorDialog`）现代化改造，优化应用和设备选择交互逻辑
- **优化**：`AlarmReceiver` 闹钟触发和播放逻辑
- **优化**：`ItemAdapterRadioAlarm` 闹钟列表适配器

**音频设备管理**

- **新增**：`AudioDeviceMonitor` 音频设备监控系统，自动检测耳机插拔、蓝牙 A2DP 连接/断开等音频输出设备变更
- **新增**：`HeadsetConnectionReceiver` 增强的音频设备连接状态管理 — 支持蓝牙耳机(A2DP/Headset 协议)和有线耳机的连接/断开检测，防抖处理（2秒窗口），`isAudioBluetoothDevice` 智能识别音频类蓝牙设备
- **新增**：`BecomingNoisyReceiver` 音频噪声事件处理 — 拔出耳机或蓝牙断开时自动暂停播放，支持「暂停」和「关闭应用」两种策略（设置中配置）
- **新增**：有线耳机重连后自动恢复播放（设置开关）
- **新增**：蓝牙断开可配置为暂停或关闭应用
- **新增**：蓝牙重连后自动恢复播放（设置开关）

**播放历史修复**

- **修复**：`TrackHistoryAdapter` 中图标 URL 处理逻辑，提升曲目历史图标显示成功率
- **修复**：`TrackHistoryInfoDialog` 对话框显示问题

**排序功能**

- **新增**：电台列表排序功能（`FragmentLocalStations`）— 支持按名称/点击量/投票数/最近变更四种模式排序
- **新增**：排序方向切换（升序/降序），点击相同模式切换方向，偏好持久化保存

**录音播放器**

- **新增**：录音功能完整实现 — `RecordingsManager` 管理录音列表和排序
- **新增**：`RecordingsAdapter` 录音列表显示、播放、详情和删除功能
- **新增**：`RadioPlayer` 录音管理接口，PlayerService 录音控制
- **新增**：大小播放器界面录音控制按钮（开始/停止录音）

**多语言和界面优化**

- **优化**：FragmentSettings 设置界面多语言同步和代码重构（546 行变更）
- **优化**：ApplicationSelectorDialog 应用选择器对话框现代化（162 行变更）
- **优化**：FragmentAbout 关于页面内容更新
- **优化**：FragmentHistory 历史记录界面优化
- **优化**：FragmentPlayerFull/FragmentPlayerSmall 大小播放器界面优化
- **优化**：FragmentStarred 收藏界面重构（171 行变更）
- **优化**：FragmentTabs 标签页逻辑优化
- **优化**：ActivityMain 主界面逻辑优化（250 行变更）
- **优化**：RadioDroidApp 应用初始化逻辑优化
- **优化**：Utils 工具类更新

**数据库和导出修复**

- **修复**：导出数据库报错信息截断问题 — `exportDatabase` 数据库查询操作移至后台线程，避免主线程访问导致 `IllegalStateException`
- **新增**：缺失的中文翻译（导出成功/失败提示、进度条文本等）
- **修复**：`e.getMessage()` 为 null 时的显示问题
- **新增**：`getDisplayPathFromUri` 方法，将 content URI 转换为友好的文件路径显示
- **修复**：英文 `strings.xml` 中 `warning_low_external_storage` 混入中文问题

**数据库结构更新**

- **更新**：`RadioDroidDatabase` 数据库结构
- **更新**：`RadioStationDao` 数据访问对象，新增查询方法
- **更新**：`RadioStationRepository` 数据仓库重构（207 行变更）
- **更新**：`IPlayerService.aidl` 接口定义

**其他修复**

- **优化**：ExoPlayerWrapper ExoPlayer 封装层更新（50 行变更）
- **优化**：IcyDataSource ICY 数据源简化（137 行变更，减少冗余代码）
- **优化**：RadioDataSourceFactory 数据源工厂
- **优化**：StreamProxy 流代理元数据解析增强
- **更新**：AndroidManifest.xml 权限和组件声明
- **更新**：.gitignore 忽略规则

## v0.95

*2025-05*

- **修复**：Android 13+/15/16 上文件管理器无法打开 — `OpenDocument` 替换 `GetContent`，`CreateDocument` 替换直接文件写入，移除过时存储权限检查
- **修复**：数据库导入数据丢失风险 — 先复制到临时文件验证后再替换正式文件
- **修复**：`replaceMainFromTemp` 数据丢失风险 — 先读取临时数据库验证后再删除主库
- **修复**：`cancelUpdate` 中危险的 `SharedPreferences` 直接文件操作
- **修复**：数据库导入中无意义的 `Thread.sleep(1100ms)` 延迟
- **优化**：数据库更新进度写入 — `commit` 改为 `apply`，减少磁盘 I/O
- **优化**：批量插入大小从 1000 提升至 2000

## v0.94

*2025-05*

- **修复**：HTTP/SOCKS 代理认证失败 — 修正 OkHttp 认证器调用错误（`authenticator` → `proxyAuthenticator`）
- **新增**：SOCKS5 代理认证支持和无限重试保护
- **修复**：`StreamProxy` 元数据解析缺少 EOF 检查导致的流结束崩溃
- **修复**：`StationSaveManager` 导出 M3U 时 `BufferedWriter` 资源泄漏
- **修复**：`ActivityMain` 广播接收器重复注册导致的内存泄漏
- **修复**：历史记录列表 `subList` 视图引发的并发修改异常
- **新增**：临时数据库文件（`.db`/`-wal`/`-shm`/`-journal`）自动清理
- **修复**：`WakeLock`/`WifiLock` 释放时缺少异常保护导致的潜在崩溃
- **修复**：`FragmentSettings` 对话框显示时缺少 Fragment 生命周期检查
- **优化**：数据库更新失败时的资源回收逻辑

## v0.93

*2025-04*

- **新增**：随机播放功能 — 电台界面 Toolbar 随机播放按钮，从本地数据库随机选取电台
- **优化**：搜索算法 — 支持部分匹配和近似模糊匹配，支持标签组合搜索
- **修复**：界面硬编码 — 基本消除中英文混杂的界面显示
- **新增**：俄语语言支持
- **修复**：暗色主题下部分界面和字体颜色错误
- **修复**：均衡器和统计页面显示问题

## v0.92

*2025-04*

- **优化**：电台播放逻辑 — 优先使用本地电台地址，降低远程服务器依赖
- **降级**：Kotlin 版本以解决兼容性问题
- **更新**：一批过时 API，适配新版 Android

## v0.91

*2025-03*

- **国际化**：所有新增代码中中文硬编码改为中英文双语显示
- **优化**：本地电台显示逻辑 — 手机系统国家电台 > 手机系统语言电台 > 全部电台
- **修复**：服务器数据库地址硬编码 — 改为 DNS 获取，解决服务器变更引发崩溃
- **新增**：设置 → 外观目录下界面语言选项
- **更新**：关于页面内容
- **修复**：关键代码中的数组越界、空指针等问题

## v0.90

*2025-03*

- **重构**：整合国家、语言、标签、搜索界面，全新设计高级搜索
- **优化**：本地数据库更新逻辑 — 多线程并行下载，耗时缩短 50%+
- 搭配欧洲代理时更新时间可缩短至 **1 分钟以内**
- **修复**：若干小 Bug

## v0.89

*2025-02*

- **修复**：数据库更新、导入、导出各类 Bug
- **修复**：数据库状态显示错误
- **修复**：睡眠定时器失效
- **修复**：收藏导入导出异常
- **修复**：大播放器按钮图标不切换
- **修复**：曲目历史中文乱码和英文字段截取错误

## v0.88

*2025-02*

- **新增**：更新本地数据库时可切换后台运行
- **优化**：更新逻辑和用户提示
- **调整**：数据库导出导入功能

## v0.87

*2025-01*

> **里程碑版本** — 架构级重构

- **核心重构**：引入本地离线数据库模式，所有电台操作基于 SQLite 本地数据库
- **新增**：服务器连接测试 — 网络不佳时提示不宜更新
- **新增**：本地数据库导入/导出 — 换机或重装免除再次下载
- ⚠️ 首次全量下载 5 万+ 电台约需 10-60 分钟（视网络）
- 功能初步跑通，后续持续完善

## v0.86 修改版

*2025-01*

- **修复**：App 无法中文搜索节目
- **修复**：部分英文搜索结果不显示
- RadioDroid v0.86 原版有多个影响使用的 Bug，自 2023 年无人维护，开启本分支


## [0.86] - 2023-09-28
### Added
- Auto stop support for auto start-play

### Changed
- Enabled android tv again
- Distribute package as AAB on play store from now on
- Sorting of entries from loaded files is now the same as the file

## [0.85] - 2023-09-27
### Fixed
- Building works again
- File dialog on android 13 uses system dialog and works now

### Added
- Translations: norwegian(nb), basque(eu)

### Changed
- Server fallback should work now even when the server return 502

## [0.84] - 2020-12-28
### Added
- Refreshable favorites and history lists
- Mark removed stations red, and broken stations yellow
- Translation updates
- Adaptive launcher icon
- Testing framework
- Stop button to MPD
- Very basic android TV support
- LastFM Api key changeable by user in settings menu

### Fixed
- Recording in android 10
- Correctly display audio players in list of external play
- Play audio warnings as music and not as alarm
- False negatives in hls stream detection

## [0.83] - 2020-04-15
### Changed
- "Remove from favorites" usability
- Track history with icons disabled (#774)

### Fixed
- Added fallback if dns resolve does not return anything
- Fix state updating of record button (#785)
- Show previously picked time when editing alarm's time (#784)
- Start recording after storage permissions are granted (#783)

## [0.82] - 2020-03-07
### Fixed
- Audio focus on pause
- Sudden stop of playback after it beeing resumed after connection loss

### Changed
- Swap station name and track name in full screen player

## [0.81] - 2020-03-03
### Added
- Export history to m3u

### Fixed
- Make sure all.api.radio-browser.info is not used directly
- Play time in fullscreen player
- Some crashes
- Stop notification relaunch after stop
- External player interactions
- Autostart of notification

### Changed
- Library: material 1.2.0-alpha05
- Library: gson 2.8.6
- Library: cast 18.1.0
- Library: lifecycle 2.2.0
- Library: searchpreference 2.0.0

## [0.80] - 2020-02-10
### Added
- Fullscreen player
- Password support for MPD
- Show warning for use of metered connections
- Flag symbols in countries tab
- History of the played tracks
- Stations search now shows results as you type
- Option to resume on wired or bluetooth device reconnection

### Fixed
- Connection issues with android 4 for most people

### Changed
- Library: OKhttp 3.12.8
- Library: Cast 18.0.0
- Use countrycode field from API instead of country field
- Reworked user interface for MPD which now allows explicit management of several servers
- Improved user interface of recordings

### Removed
- Server selection from settings. There is an automatic fallback now.
- Old main server is not used anymore (www.radio-browser.info/webservice)
