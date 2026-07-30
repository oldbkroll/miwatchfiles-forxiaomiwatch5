# 真机测试规范

## M5 轻量局域网传输

局域网传输只在用户从文件浏览器主动开启后运行，并只暴露当前文件夹中的普通文件。手表应显示浏览器地址、随机六位访问码及包含完整临时链接的二维码；手机或电脑必须与手表处于同一 Wi-Fi，可扫码直达，或手动输入访问码后下载列表中文件、上传新文件。

上传使用单文件原始 HTTP 请求体，最多 `512 MiB`，不解析 multipart。文件名必须通过现有 `FileNameRules` 校验；同名文件、路径分隔符和不完整请求必须拒绝。接收时先写入同目录 `.watchfiles-upload-*` 临时文件，再以无覆盖移动发布；失败或取消后不得保留临时文件。上传服务不自动发现局域网设备、不扫描网段、不支持 WebDAV、文件夹上传、断点续传或后台恢复。

上传和下载都会向手表页面与低重要性前台通知报告进度。手表页面以单张“正在接收/发送 · 百分比”卡片内的横向进度条显示状态；状态更新按 `128 KiB` 或约 `250 ms` 节流，避免高频界面刷新。二维码仅使用本地 ZXing 生成，不联网；二维码数据为 `http://<watch-ip>:<port>/?code=<六码>`，服务停止后链接立即失效。

本地 JVM 测试已覆盖成功上传与临时文件清理、不安全名称拒绝、同名不覆盖、下载访问码校验、访问码格式、二维码链接拼接，以及上传和下载的首尾进度事件。

### 2026-07-30 Watch 5 局域网传输验证

- 设备为 `M2505W1` / `grasslte` / API 34；已安装当前 Debug APK。测试共享目标仅为 `M1Sandbox`。
- `PASS`：文件浏览器显示“局域网传输”入口；开启页显示当前共享目录。开启后显示局域网浏览器地址、随机六位访问码和低重要性前台通知。
- `PASS`：同网主机使用地址与访问码上传 `m5-lan-upload.txt`，响应为 `201 Created`；手表记录 SHA-256 为 `75618f220994809001e53f1d4eb54730c76a7a995794d99515b4931efa60589a`。同一文件下载响应为 `200 OK`；同名上传被拒绝为 `409 Conflict`，错误访问码下载被拒绝为 `403 Forbidden`。
- `PASS`：手表页面显示“最近接收 m5-lan-upload.txt（共 1 个）”。点击“停止传输”后主机连接关闭，前台通知消失。
- 验证结束后已删除 `m5-lan-upload.txt`、UI 转储和空的 `M5LanTransferSmoke`；M1Sandbox 顶层清单无测试残留，未发现 `.watchfiles-upload-*` 或 `AndroidRuntime` 错误。
- `PASS`：二维码正常生成，手机扫描后可直达含访问码的浏览器传输页。
- `PASS`：受控的 4 MiB 与 6 MiB HTTP 上传均返回 `201 Created`。进行中 UI 显示单张“正在接收 · 31%”卡片，其内的横向进度条位于卡片边界内；不再显示圆形进度或叠加的文件名文本。
- 验证结束后已停止服务，并删除所有 `m5-horizontal-*` 测试文件；未发现 `.watchfiles-upload-*` 临时文件残留。

## M4 ZIP 只读浏览

ZIP 首版仅支持 `.zip` 文件的只读浏览：点击 ZIP 后进入 ZIP 操作页，查看归档信息或虚拟目录；包内普通文件只显示条目详情，不预览、不导出、不交给外部应用。扫描不写设备存储，也不使用前台文件操作服务。

本地 JVM 测试必须覆盖隐含目录、目录优先排序、安全路径拒绝、加密条目拒绝和超过 `5,000` 条目上限。当前固定安全边界为：源 ZIP 不超过 `512 MiB`、ZIP 中央目录条目不超过 `5,000`、声明解压后总大小不超过 `2 GiB`。损坏 ZIP、ZIP64/分卷 ZIP、加密 ZIP，或包含绝对路径、反斜杠、`.`、`..`、空路径段或冒号的条目，均应整体拒绝浏览。

首次真机回归必须使用当次动态发现的 Watch 5，并准备一个普通 ZIP、一个带隐含目录的 ZIP、一个无效 ZIP。验证 ZIP 操作页、内容层级返回、条目详情、失败提示和返回文件浏览器；未完成前统一标记为 `PENDING_DEVICE_UI`。

### 2026-07-30 初次 Watch 5 ZIP 浏览验证

- 当前在线设备为 `192.168.31.60:36991`，属性为 `M2505W1` / `grasslte` / API 34；已安装当前 Debug APK。
- 测试夹具仅写入 `M1Sandbox/M4ZipSmoke`：普通 ZIP `watchfiles-m4-zip-smoke.zip`（263 bytes，中央目录含 `docs/guide.txt` 与 `root.txt`，未显式包含 `docs/`）和无效 ZIP `watchfiles-m4-invalid.zip`（9 bytes）。
- `PASS`：普通 ZIP 点击后直接进入“ZIP 操作”页，显示“浏览内容”和只读提示，以及 `2 个 ZIP 条目`；没有普通文件详情或外部应用入口。
- `PASS`：内容页在根目录显示自动补出的 `docs` 文件夹及 `root.txt`，进入后显示 `guide.txt`；文件条目详情显示名称和 `docs/guide.txt` 路径。系统返回链按“条目详情 → docs → ZIP 根目录 → ZIP 操作页 → 文件夹”工作。
- `PASS`：无效 ZIP 进入同一“ZIP 操作”页，并显示“无法浏览 / 不是有效的 ZIP 文件”。
- 测试完成后已删除 `M1Sandbox/M4ZipSmoke` 和本机临时夹具；M1Sandbox 顶层无该目录，`AndroidRuntime` 审计为空。
- 加密、路径穿越、ZIP64/分卷及大小阈值仍仅由 JVM 测试覆盖；本次不把它们写成已做真机验证。

## M4 ZIP 安全解压

解压固定发布到 ZIP 所在目录的同名文件夹。每次都显示确认页；同名目标存在时提示整体替换。执行由前台文件操作服务完成：先解压到同级临时目录，再将旧目标备份、新目录发布并清理备份。取消或写入失败前必须保留原目标并清理临时目录。

本地 JVM 测试覆盖新目标发布、同名目录替换、运行中取消后的原目录保留与临时目录清理，以及 `16 MiB` 预留空间导致的预检拒绝。解压只接受 ZIP 读取层已验证的普通文件和目录；加密、路径不安全、ZIP64/分卷或非常规条目必须整体拒绝。

### 2026-07-30 Watch 5 成功解压验证

- 当前在线设备为 `192.168.31.60:36991`，属性为 `M2505W1` / `grasslte` / API 34；已安装修复后的 Debug APK。
- 夹具仅写入 `M1Sandbox/M4ExtractSmoke`：`extract-smoke.zip`（253 bytes，含 `docs/new.txt` 和 `root.txt`）及预先存在的 `extract-smoke/old.txt`（`old-content`）。
- `PASS`：ZIP 操作页显示“解压到 extract-smoke/”；确认页显示 2 个 ZIP 条目、预计 23 B 解压大小和“同名文件夹将整体替换”警告。
- `PASS`：用户确认后，新目录包含 `docs/new.txt`（`new-content`）和 `root.txt`（`root-content`），旧 `old.txt` 不存在。未发现 `.watchfiles-extract-*` 或 `.watchfiles-backup-*` 残留。
- `PASS`：`dumpsys notification` 未显示活动文件操作通知，`AndroidRuntime` 审计为空。
- 验证结束后必须删除 `M1Sandbox/M4ExtractSmoke` 与本机临时 ZIP 夹具。

## M4 内置视频播放

视频首版仅使用 Media3/ExoPlayer 播放本地文件，并依赖设备系统解码器；不承诺所有编码、后台音频、熄屏继续、进程恢复或播放进度持久化。进入视频详情时应优先打开内置播放器，文件详情仍保留“用其他应用打开”。

真机回归必须使用当次 `adb devices -l` 动态发现的目标 Watch 5，并用一个已知可解码的小型 H.264/AAC MP4 验证：自动播放、播放/暂停、拖动进度、返回、切到后台后返回，以及解码失败时的外部应用兜底。无在线设备时结果必须标为 `PENDING_DEVICE_UI`，不得将本地 Gradle gate 写成真机通过。

视频测试不需要写入设备文件；若需要准备或替换测试文件，仍只能使用 `/storage/emulated/0/Download/WatchFilesTest/M1Sandbox`。

### 2026-07-30 初次 Watch 5 播放验证

- 当前在线设备为 `M2505W1` / `grasslte` / API 34（直连无线 ADB 条目可用；同一设备的 mDNS 别名 shell 通道无响应）。已安装当前 Debug APK，并重新授予文件权限。
- 临时夹具 `sintel-trailer.mp4` 为 4,372,373 bytes，SHA-256 `b670602fa00934ca27c4351bb0efe7ea7a07fae57284e44226025eeed7c51254`；只写入 `M1Sandbox/M4VideoSmoke`。应用识别为 `video/mp4`，详情页显示“播放视频”和“用其他应用打开”。
- `PASS`：内置播放器自动创建 `c2.qti.avc.decoder` 视频解码器与音频解码器，设备截图确认实际视频帧渲染，且没有应用 `AndroidRuntime` 或播放器错误记录。2026-07-30 随后复测播放、暂停状态和返回：定制圆屏控件仅保留顶部返回、中央播放/暂停和底部进度；默认 Media3 大控件已禁用，控件在播放 3 秒后自动隐藏，轻点视频可重新显示控件。时间文本在底栏中居中显示，不进入左侧圆屏裁切区；视频画面不被遮挡，返回回到文件详情页。
- `PASS`：首屏“设备诊断”下方的“设置”入口可打开“视频播放保持亮屏”开关；默认关闭，真机 UI 已确认可切换为开启、强制停止并重启应用后仍保持开启，最后已恢复为关闭。开启时仅在内置播放器实际播放时请求保持亮屏，暂停、退出或切后台后交还系统熄屏策略。
- `PENDING_DEVICE_UI`：拖动进度、切到后台后返回与外部应用兜底尚未独立完成。自动化 UI 转储会扰动 Activity 生命周期，且本轮在这些步骤完成前由用户离开播放器调整音量。
- 验证结束后已删除临时视频及 `M4VideoSmoke` 目录，并确认 M1Sandbox 无该残留。

## M3 前台文件操作服务与大任务提醒

只使用动态发现的当次在线 ADB serial。先执行 `adb devices -l`，只选择当前状态为
`device` 的目标 Watch 5；不要复用历史无线地址。所有真实写入仍只允许：

`/storage/emulated/0/Download/WatchFilesTest/M1Sandbox`

测试前后记录受控 fixture 的完整文件清单和 SHA-256。M3 验收继续确认 COPY、MOVE、
DELETE 经 `FileOperationCoordinator`、Local Binder 和前台 `FileOperationService`
执行；操作期间检查低重要性持续通知，终态检查通知移除、目录刷新和 logcat。

2026-07-24 的本地 gate 证据：

- `:app:testDebugUnitTest`、`:app:assembleDebug`、`:app:lintDebug`、`git diff --check` 全部成功。
- XML 汇总：`178 tests / 0 failures / 0 errors / 4 skipped`。
- Lint：`0 errors / 2 warnings`，且仅为 `TextTransactionJournal.kt` 第 22、33 行的既有 `ApplySharedPref` warning。
- 当前 Debug APK 构建产物时间：`2026-07-24 12:32:18 +08:00`。
- 当前 Debug APK 大小：`21,224,202 bytes`。
- 当前 Debug APK SHA-256：`A819128CFD68AAC8E76ED55A897C2A957D3D93E7AD990A79DFFE9D36105C69CF`。

2026-07-24 已完成正式 Release 交接：版本 `0.3.1` / versionCode `6`，使用本机 `askey1` 的 `key0` 签名；
keystore 未纳入 Git。Release 构建与 APK 签名验证结果见
`docs/superpowers/checkpoints/2026-07-24-release-handoff.md`。

## M3 启动、内存和目录加载性能收尾

2026-07-24 使用动态发现的 `adb-d87a2e34-S40wiQ._adb-tls-connect._tcp`（`M2505W1` / `grasslte`，Android 14 / API 34）安装当前 Debug APK，执行只读回归。冷启动 5 次为
`3617/3580/3593/3595/3596 ms`，中位数 `3595 ms`；热启动因厂商系统返回 `LaunchState=UNKNOWN (0)`，只保留 `WaitTime=45–125 ms`，不作为可靠 `TotalTime`。

本次主页、内部存储、Download、WatchFilesTest、M1Sandbox、文件详情、UTF-8 文本查看、长按选择、返回取消和
4000×3000 图片低内存预览均通过。图片预览 5 轮 PSS 为 `73095/73179/74671/74699/74735 KiB`，首尾增加约 `1.6 MiB`；退出到详情为 `72699 KiB`，清空日志后的最终导航回到主页为 `57696 KiB`。

清空日志后按应用 PID 审计没有 `AndroidRuntime`、`FATAL EXCEPTION`、`OutOfMemoryError`、`Exception` 或 `Error` 匹配；M1Sandbox 顶层清单未变化。本次没有新增设备文件写入，也没有为凑阈值创建压力夹具。详细表格见
`docs/superpowers/checkpoints/2026-07-24-m3-performance-closeout.md`。

2026-07-24 表冠与触觉兼容增量的本地证据：

- `CrownHapticPolicyTest` 覆盖正常表冠滚动不触觉、顶部/底部到达各触发一次、离开边界后可再次触发，以及选择模式长按策略。
- `RoundList` 继续保持 `rotaryScrollableBehavior = null`；自定义表冠事件改为有界队列和单消费者，正常滚动不请求触觉，边界未消费事件最多请求一次 `VIRTUAL_KEY`。
- 文件卡片非选择模式长按请求一次 `LONG_PRESS`；选择模式不重复请求，触觉失败不阻止选择状态切换。
- 表冠连续滚动不请求触觉；到达顶部或底部时仅请求一次 `VIRTUAL_KEY` 短反馈，同一边界持续输入不重复请求。
- 当前设备会话动态发现 `adb-d87a2e34-S40wiQ._adb-tls-connect._tcp`，属性为 `model=M2505W1`、`device=grasslte`；当前 Debug APK 已安装，SHA-256 为 `00BE0ED679BA9886EAD42DC0DB26F590E80CCDD830F3ED3A08B400CA64B8D8EB`。
- 使用 `input rotaryencoder scroll --axis SCROLL,-100` 和反向 `100` 验证列表从顶部项目滚动到中部项目并返回顶部；快速重复事件后仍能滚动，顶部/底部继续输入没有崩溃或异常状态。
- 对当前列表文件长按后 UI 显示 `已选 1 项`、`复制`、`移动`、`删除`；选择模式内再次长按同一文件仍显示勾选和单项选择，没有变为 `已选 2 项`。
- 新 Debug APK 的 Watch 5 边界触觉记录为两次 `Primitive=TICK`，持续 `17–18 ms`：一次到达底部、一次反向到达顶部；同一边界继续输入未增加触觉记录。安装后未出现新的 `TEXTURE_TICK` 长触觉请求。
- 设备 `vibrator_manager list` 返回 1 个 vibrator；`cmd vibrator_manager feedback 4`（`CLOCK_TICK`）和 `feedback 0`（`LONG_PRESS`）均 exit 0，平台接受两种标准触觉常量。触觉强度属于物理主观感受，本记录不量化强度。
- 交互期间应用进程仍在前台，`AndroidRuntime` 为空；M1Sandbox 没有新增任务临时残留，现有 `CopyTarget/notes.part` 与 `DeleteFile/notes.part` 为用户既有文件，未被修改。

大任务提醒语义必须按当前实现和测试记录：

- 阈值固定为递归 `itemCount >= 100`，或已知 `totalBytes >= 52,428,800` bytes（50 MiB）。
- `itemCount` 沿用 Scanner 的递归统计，包含顶层项目、目录、普通文件和符号链接本身。
- `totalBytes` 只在全部大小可得时参与阈值判断；任一项目大小不可得时记录为 `null`，UI 显示“大小未知”，不得按 0 bytes 伪造。
- COPY/MOVE 在提醒确认前不得调用 Engine；DELETE 通过提醒后仍必须经过现有“永久删除”二次确认。
- 提醒阶段取消或返回直接回到 `Idle`，不产生终态结果、不刷新目录、不调用 Engine。
- 本任务不构造以凑阈值为目的的 `100 项`、`50 MiB` 或 `5000 项` 真机压力夹具；这些边界不能写成已做真机验证。

结果必须明确标为：

- `PASS`：有可复核的 UI、文件系统或 logcat 证据。
- `FAIL`：实际结果不符合预期，附日志或复现步骤。
- `PENDING_DEVICE_UI`：未执行或证据不足，不得写成“已验证”。

已有用户确认的真实 Watch 5 M3 证据已覆盖普通 COPY/MOVE/DELETE、冲突取消、替换全部和运行中 COPY 取消。

2026-07-24 大任务提醒增量的 Debug APK 受限真机回归（历史 PASS 证据）：

- `adb devices -l` 仅发现 `192.168.31.60:38935`，属性为 `model=M2505W1`、`device=grasslte`；用户确认该设备就是目标 Watch 5。
- 当前 APK 已安装成功并运行：`com.example.watchfiles.debug`，APK SHA-256 为上文记录值。
- 真实写入和审计均限制在 `/storage/emulated/0/Download/WatchFilesTest/M1Sandbox`。
- 使用既有 `M3RunningCancel20260721/src/large.bin`（256.0 MiB）触发已知大小阈值；递归扫描 UI 显示 `共 2 项 · 总计 256.0 MiB`，未为凑阈值新建压力夹具。
- COPY：真实显示“文件较多”和亮屏风险文案；点击“取消”及系统返回均回到选择页，无终态结果、无文件变更。
- MOVE：真实显示同一提醒；点击“取消”回到选择页，无文件变更。
- DELETE：真实显示同一提醒；点击“继续操作”后进入既有“确认永久删除”页，随后取消，无文件变更。
- 普通小任务：29 B 的 `known.txt` 在小 COPY、小 MOVE 中直接进入既有同名冲突页，在小 DELETE 中直接进入既有永久删除确认页，均未出现新的“文件较多”提醒；所有后续操作均取消。
- 结束审计：M3 源/目标 SHA-256 均保持 `a6d72ac7…06484`，小任务源/目标 SHA-256 均保持 `6d6ce506…f7eff0`；未发现新 `.part-dir`、`.backup`、`.watchfiles*`、应用通知记录或 `AndroidRuntime` 错误，Activity 仍在前台。

本次真机证据不扩展为以下能力：熄屏后继续、进程回收后的恢复、任务持久化、自动重试，以及为凑阈值而构造的 `100 项`、`50 MiB` 或 `5000 项` 压力测试。这些仍应标为 `PENDING_DEVICE_UI` 或明确的非目标。

表冠与触觉兼容的设备验收必须使用当次动态发现的 Watch 5 serial；若后续无法发现设备，只能记录 `PENDING_DEVICE_UI`，不得复用本次或历史地址。

## 常用命令

```powershell
adb devices -l
adb -s <serial> shell find /storage/emulated/0/Download/WatchFilesTest/M1Sandbox -maxdepth 3 -type f -print
adb -s <serial> shell sha256sum <fixture-file>
adb -s <serial> shell dumpsys notification
adb -s <serial> logcat -d AndroidRuntime:E *:S
```

文本覆盖与另存为也必须遵守同一 M1Sandbox 边界；不得修改 `SafeTextWriteRepository` 的安全写入路径以配合测试。
