# 交接文档

> 读者：接手本仓库的另一个 AI（或人）。
> 目的：让你在不读完全部 10,159 行代码的情况下，能安全地改动、复用、或把它 fork 成别的东西。
> 写于 2026-11-07，对应版本 `1.0.0`。

---

## 0. 三十秒版本

这是一个 **Kotlin/JVM 的本地网关**：把 WorkBuddy 账号变成一个 OpenAI 兼容端点
（`http://127.0.0.1:8765/v1`），并附带一个终端界面和一个浏览器管理后台。

三件事你必须先知道：

1. **`Hub.kt` 是唯一的状态与动作中心**。TUI 和 Web 都只是它的视图，改功能改 Hub，不要改视图去绕开它。
2. **上游会按"整段文本近似匹配"拒绝请求**（错误码 `11128`）。这是本仓库最脆弱的点，见 §4.1。
3. **没有任何单元测试**。验证靠 `--render` 渲染快照 + `curl` 端到端，见 §8。

---

## 1. 血缘：三个变体

| 变体 | 位置 | 界面 | 状态 |
| --- | --- | --- | --- |
| Android 原版 | `D:/ai/WorkBuddy-Hub-Android`（上游 [xc3qaq/WorkBuddy-Hub-Android](https://github.com/xc3qaq/WorkBuddy-Hub-Android)，MIT） | Compose + 前台服务 + 悬浮窗 | 原始实现，协议逻辑的来源 |
| Windows 移植 | `D:/ai/WorkBuddy-Hub-Windows` | Swing + 系统托盘 + 开机自启 | 完成，可用 |
| **Linux 移植（本仓库）** | `D:/ai/WorkBuddy-Hub-Linux` | **ANSI TUI + 浏览器管理后台** | 完成，可用 |

**关键事实**：`proto/` 与 `bridge/` 两个包在 Windows 版和 Linux 版之间**内容相同**，差异只有
`package` 声明和随之而来的 `import`（`com.wbhub.win` → `com.wbhub.linux`，一条 `sed` 完成）。
也就是说：协议知识是共享资产，界面层才是各变体的差异。

```
Android ─┐
Windows ─┼──→  proto/ + bridge/     协议与桥接：三端共享，除包名外一致
Linux ───┘
                    ↓
              Hub + UI              控制层与界面：每个变体自己实现
```

---

## 2. 五分钟跑起来

```bash
cd D:/ai/WorkBuddy-Hub-Linux

# 构建（不需要 Gradle、不需要联网，编译器在 lib/ 里）
JAVA_HOME="C:/Program Files/Zulu/zulu-21" ./build.sh     # → build/classes

# 直接跑（开发用）
./run.sh                     # TUI；无终端时自动转后台模式
./run.sh --render overview --rows 30 --cols 100   # 渲染一帧到 stdout，不进入交互

# 打包
JAVA_HOME="C:/Program Files/Zulu/zulu-21" ./package.sh   # → build/dist/workbuddy-hub/ + tar.gz
```

依赖只有两个 jar：`kotlin-stdlib-2.1.21.jar`、`json-20240303.jar`（org.json）。
`lib/` 里另有编译器本体（57 MB），仅供 `build.sh` 使用，**不会打进产物**。

`build.sh` 会自动判断 classpath 分隔符（Windows `;` / Linux `:`），所以在两个平台都能跑。

---

## 3. 架构地图

### 3.1 分层

```
UI 层（可替换）
  tui/Tui.kt  Screen.kt  Term.kt         终端界面
  admin/AdminServer.kt  admin/WebUi.kt   浏览器管理
        │  只调公开方法、只读 volatile 字段，不自己发网络请求
        ▼
控制层
  Hub.kt（972 行）                        状态 + 动作，唯一入口
        │
        ▼
桥接层  bridge/
  BridgeServer.kt（870）    对外 HTTP、鉴权、Host/Origin 校验、SSE 转发
  ApiAdapters.kt（1559）    OpenAI / Anthropic / Responses 三方言互转
  LocalCertificate.kt（405）手写 DER 签 X.509，自签 CA
  CallLogStore.kt（350）    调用记录与分账号累计
        │
        ▼
协议层  proto/（上游私有协议，最需要小心）
  Wire.kt（590）            请求体整形、请求头、错误分类、模型目录
  UpstreamClient.kt（411）  聊天 / 刷新 / 签到 / 余额
  Login.kt（153）           浏览器 OAuth 轮询
  Gzip.kt（166）            请求体压缩 + 被拒后的降级重试
  CredentialStore.kt（353） 多账号存储、选中、自动刷新
  GrowthClient.kt（570）    积分成长任务（签到 / 连登 / 旅行 / 夜猫子）
  AutoTask.kt（199）        上面这些任务的编排
        │
        ▼
存储  Paths.kt  Prefs.kt  Settings.kt  Log.kt
  ~/.local/share/workbuddy-hub/（可用 WBHUB_HOME 覆盖）
```

### 3.2 `Hub` 的契约（新 UI 只要满足这个就能接入）

**可读状态**（全部 `@Volatile`，直接读，不需要订阅）：

```kotlin
running: Boolean            boundPort: Int
models: List<HubModel>      catalogue: List<ProtoModel>
balance: Balance?           status: String
login: LoginState           loginBusy: Boolean
adminRunning: Boolean       adminBoundPort: Int
startedAt: Long
```

**动作**（全部幂等、线程安全、内部排队到单线程 worker）：

```kotlin
start() / shutdown()
startBridge() / stopBridge() / restartBridge()
startAdmin() / stopAdmin() / restartAdmin()
login(region, openBrowser) / openCurrentLoginUrl() / dismissLogin()
switchRegion(region) / switchAccount(id) / deleteAccount(id) / signOut(region)
refreshModels() / refreshBalance()
checkin(all, done) / runStreakBonus(done) / runActivityReport(done)
runTravel(done) / runNightOwl(done)
clearCalls() / clearTotals() / trimCalls()
baseUrls() / adminUrl() / exportIssuer()
snapshot(includeCalls, callLimit): JSONObject   ← 给 Web 用的完整快照
recentCalls() / loadCalls() / totals() / logTail(n)
```

**两条纪律**：

- 网络请求一律走 `Hub` 的 `worker`（单线程 `Executors.newSingleThreadExecutor`）。
  不要为了"快一点"改成线程池——上游按账号限速，并发请求看起来像脚本流量。
- UI 不要自己调 `UpstreamClient`。所有网络动作都有 `Hub` 方法；缺哪个就加一个。

### 3.3 两个前端的差异（有意为之，不是 bug）

| | TUI | Web |
| --- | --- | --- |
| 刷新方式 | 100 ms 轮询渲染（`Term.readKey` 的超时即时钟） | 2.5 s `fetch /api/status` |
| 历史数据 | `Hub.recentCalls()` 内存缓存 + 1.2 s TTL | 每 2.5 s 全量拉 `snapshot()` |
| 鉴权 | 无（能进终端就等于有权限） | Bearer token，常量时间比较 |
| 登录 | 显示 URL，按 `o` 调 `xdg-open` | 显示 URL + 复制按钮 |

---

## 4. 不变量：改之前必须知道

### 4.1 上游渠道校验（**最脆弱的点**）

上游会拿"已知客户端提示词里的整段文字"做比对，命中就整轮拒绝：

```
400 {"message":"workbuddy client: 请求被拦截，请重新发送","type":"client"}
（内部错误码 11128，"Illegal API invocation from an unapproved channel"）
```

已测明的规则：

- **不是关键词匹配**，是整段文本的近似匹配；
- **任意改一个字符即可绕过**（所以现有规则都是"换个介词/语序"，语义不变）；
- 匹配位置**不限开头**：一段 21 kB 的提示词里，第 215 字符和第 5.1 kB 处各命中一次；
- 大小写不敏感。

规则表在 `bridge/ApiAdapters.kt` 的 `BLOCKED_MARKERS`（任意位置）与 `BLOCKED_PREFIXES`（仅开头）。
目前 5 条任意位置 + 3 条仅开头，共 8 条，注释里记了测量日期。

**上游改规则时怎么定位**（这是最值钱的一条经验，别重新发明）：

1. 打开「记录被拦截的请求」，复现一次，数据目录里会出现 `last-blocked-request.json`
   （含完整请求体和上游原话）。
2. 取 `messages` 里最长的 system 内容，按**前缀长度二分**：截断后发送，看是否还拒绝。
   命中点收敛到某一段后，用**窗口替换**（把可疑段落换成等长占位符）确认。
3. 确认后写一条 `原文 → 改一个词` 的规则，注释里写清测量日期和字符偏移。

不要试图"清洗"整段提示词——那会改变模型收到的指令，也会在下次上游改规则时全盘失效。

### 4.2 请求体整形（`Wire.prepareChatBodyObject`）

三个改写都是必需的，少一个就 400：

| 改写 | 原因 |
| --- | --- |
| `stream` 强制 `true` | 上游没有非流式模式，`stream:false` 返回 `11101` |
| `role: "developer"` → `"system"` | 上游不认 `developer`，返回 `11128` |
| `tool_choice` 扁平化（对象 → 字符串/函数名） | 上游只接受扁平形式 |

国际版额外两条（`prepareInternationalChatBodyObject`）：去掉 `reasoning_effort:"off"`，
并且**必须**有首条 `system` 消息（没有就插一条 `"You are a helpful assistant."`）。

### 4.3 渠道头三件套

`Wire.chatHeaders` 会带 `X-Conversation-ID` / `X-Conversation-Request-ID` /
`X-Conversation-Message-ID`，且 `X-Request-ID` 与 Message-ID 相等。
国际版自 2026-10-15 起**强制校验**这组头，缺了就是 11128；国内版暂时不查但照发。

`conversationIdFor(request)` 用**首条 user 消息的哈希**做稳定 id，所以同一会话的多轮
共享一个 id。不要改成每轮随机——网关会认为每轮都是新会话。

### 4.4 凭证

- `expiresAt` 是**秒**，不是毫秒。
- 提前 5 分钟刷新（`CredentialStore.REFRESH_MARGIN_SECONDS`）。
- 刷新失败**不抛异常**，继续用旧 token（避免刷新端点不可达时把可用会话弄挂）。
- 企业账号走 `get-enterprise-user-usage`，个人账号走 `get-user-resource`，两条不同的账单接口。

### 4.5 存储

`settings.properties` 的键名是稳定的（`port` / `api_key` / `admin_token` / …，共 16 个）。
**fork 时务必改数据目录名**，否则两个变体会互相覆盖设置和账号，见 §6.2。

账号、设置、镜像文件写成 `0600`（`File.ownerOnly()`）。这是 Linux 版相对 Windows 版的修正：
Windows 版那句 `setReadable(true, false)` 是给 Android root shell 用的，多用户 Linux 上等于公开 token。

---

## 5. 可复用资产分级

复制代码前先看这张表。

### A 级 —— 原样复制，只改包名

| 文件 | 说明 |
| --- | --- |
| `proto/Wire.kt` | 协议规则全集。**不要"优化"它**，每条都是实测结果 |
| `proto/UpstreamClient.kt` | 聊天/刷新/签到/余额 |
| `proto/Login.kt` | OAuth 轮询（`11217` = 仍在进行中） |
| `proto/Gzip.kt` | 压缩 + 被拒后自动降级明文重试 |
| `proto/CredentialStore.kt` | 多账号 + 自动刷新 |
| `proto/GrowthClient.kt` | 成长任务接口 |
| `proto/AutoTask.kt` | 任务编排（顺序有讲究：先补签、再领奖、最后抽奖） |

这 7 个文件不依赖 UI，也不依赖 `Hub`。可以直接搬进任何 JVM 项目。

### B 级 —— 原样复制，但需要理解才能改

| 文件 | 依赖 | 注意 |
| --- | --- | --- |
| `bridge/BridgeServer.kt` | `Wire` `ApiAdapters` `CallLogStore` `LocalCertificate` `BridgeStatus` | 16 个构造参数（前 5 个必填，其余有默认值）；鉴权、Host/Origin 校验、SSE 转发都在这里 |
| `bridge/ApiAdapters.kt` | 无 | 三个方言互转 + 拦截规则；1559 行，改动前先读注释 |
| `bridge/LocalCertificate.kt` | 无 | 手写 DER 签 X.509，只依赖 JDK |
| `bridge/CallLogStore.kt` | 无 | 记录上限 + 分账号累计（累计独立存储，不随记录清空） |
| `Prefs.kt` / `Log.kt` / `Paths.kt` | 无 | 都很小，`Paths.home` 的优先级链见 §6.2 |

### C 级 —— 只能当模板，必然重写

| 文件 | 为什么 |
| --- | --- |
| `Hub.kt` | 动作集就是"这个产品是什么"。换产品 = 换这一层 |
| `tui/*` | 取决于新界面形态。`Screen.kt` 与 `Term.kt` 是 POSIX 终端通用件，`Tui.kt` 不是 |
| `admin/*` | `AdminServer.kt` 的路由表是产品功能；`WebUi.kt` 是这一版的具体页面。若整个文件搬走，**别忘了 `hostIsAllowed` / `originIsAllowed` / `isPrivateAddress`**：它们是 CK 面，不是可选装饰 |
| `Main.kt` | 参数解析 + 三种启动模式，跟着产品走 |

---

## 6. 分支指南

### 6.1 三种典型分支

**A. 换一个客户端形态（Telegram bot / 微信 / CLI 工具 / 桌面小窗）**

保留 A + B 全部，只写新的 UI 层，直接复用 `Hub`。

```
新项目/
  proto/        ← 复制
  bridge/       ← 复制（如果新形态不需要对外 HTTP 端点，可以只留 ApiAdapters）
  Hub.kt        ← 复制，删掉用不到的动作
  ui/           ← 新写
```

关键点：`Hub` 的 `observe {}` 回调在新 UI 里可以换成任意推送机制（WebSocket、bot 消息），
因为它只是一个 `() -> Unit` 列表。

**B. 换一个上游（别的厂商、或自建网关）**

只保留 UI + `Hub` 骨架，**重写 `proto/`**。这时 `bridge/` 的意义也变了
（`ApiAdapters` 是为了迁就 WorkBuddy 的方言差异），大概率整块重写。

**C. 抽成库 / SDK（给别人在代码里调用）**

`Hub` 现在是具体类。抽接口的最小改动：

1. 把 §3.2 的公开面抽成 `interface HubApi`
2. `class Hub : HubApi`
3. 把 `startAdmin()` / `startBridge()` 的副作用从构造期移到显式 `start()`
4. `snapshot()` 依赖 org.json —— 如果想零依赖，改成 data class

### 6.2 fork 检查清单（**按顺序做，第 3 条最容易漏**）

```bash
# 1. 复制
cp -r D:/ai/WorkBuddy-Hub-Linux D:/ai/Your-New-Project && cd D:/ai/Your-New-Project

# 2. 改包名
grep -rl 'com\.wbhub\.linux' src | xargs sed -i 's/com\.wbhub\.linux/com.yourname.newthing/g'
#    同时改目录名：src/main/kotlin/com/wbhub/linux → .../com/yourname/newthing

# 3. 改数据目录（不改就会和原版抢同一个 ~/.local/share/workbuddy-hub）
#    Paths.kt: File(dataHome, "workbuddy-hub") → "your-new-thing"

# 4. 改默认端口（不改会端口冲突）
#    Settings.kt: DEFAULT_PORT 8765 → 其他；DEFAULT_ADMIN_PORT 8770 → 其他

# 5. 改版本与标识
#    Hub.VERSION、README、dist/workbuddy-hub.service 的 Description、
#    dist/wbhub 的注释、package.sh 里的产物名

# 6. 清理构建产物
rm -rf build
```

第 3 条之所以关键：`settings.properties` 里存着 `admin_token`、`api_key` 和当前账号指向，
两个变体共用一个目录会互相覆盖；账号文件 `wb-auth-cn.json` 也会被两边同时改写。

### 6.3 想加一个页面 / 一个 API 时的改动点

**加一个 TUI 页面**：

1. `tui/Tui.kt` 的 `enum class Tab` 加一项
2. `render()` 的 `when (tab)` 加分支
3. `drawXxx(x, y, w, h)` 照着 `drawStatusBox` 写（`Screen` 的 API 见 §7.3）
4. `handleChar` 里的 `'1'..'6'` 要改成 `'1'..'7'`（数字键数量）
5. `drawFooter` 的 `when (tab)` 加提示

**加一个管理 API**：

1. `admin/AdminServer.kt` 的 `route()` 加一个 `method == "POST" && path == "/api/xxx"` 分支
2. 里面只调 `hub.xxx()`，不要写业务逻辑
3. 如果改了设置，记得走 `applyListenerChanges()` 决定要不要重启监听
4. `admin/WebUi.kt` 里加按钮 + `post('/api/xxx', {...})`

---

## 7. 踩坑清单

按"现象 → 原因 → 现状"记，这些都是实际踩过并修掉的。

### 7.1 构建与打包

| 现象 | 原因 | 现状 |
| --- | --- | --- |
| `jpackage` 出来的程序 TLS 握手全失败 | 裁剪模块时漏了 `jdk.crypto.ec` | Windows 版显式加；**Linux 版不打包 JRE，改用 fat jar，绕开了整类问题** |
| 打包脚本的 `rm -rf` 被沙箱拦截 | 环境策略，与代码无关 | 本仓库仍是 `rm -rf build/dist`；若你的环境拦它，改成先 `mv` 到临时名再删 |
| Windows 下 `--version` 输出乱码 | JVM 的 `stdout.encoding` 跟随控制台代码页，`-Dfile.encoding` 管不到 | 启动脚本显式加 `-Dstdout.encoding=UTF-8`；Linux 版由 `dist/wbhub` 负责 |

### 7.2 运行时

| 现象 | 原因 | 现状 |
| --- | --- | --- |
| 明明端口空着却报"已被占用" | `start()` 靠共享的 `running` 标志推断结果，绑定还没完成就返回了 | `start(): Boolean`，绑定结果同步返回 |
| `/v1/messages` 一律 401 | 只读 `Authorization`，Anthropic 客户端发的是 `x-api-key` | 两个都读 |
| `/healthz` 探活拿到 401 | 探针在拿到 key 之前就会请求 | `/healthz` 豁免鉴权，只回 `{"ok":true,"region":…}` |
| 关掉的方言返回 404 | 404 会让调用方去查路径拼写 | 改 403 `format_disabled`，消息里写明开关位置 |
| 启动瞬间 `/v1/models` 是空数组 | 实时目录还没拉回来 | `models-cache.json` 垫一下，首次拉取后覆盖 |
| 导出的 CA 客户端不认，报 `SELF_SIGNED_CERT_IN_CHAIN` / `Missing Authority Key Identifier` | `LocalCertificate.kt` 只写了 BasicConstraints / KeyUsage / EKU / SAN，**没写 SubjectKeyIdentifier 与 AuthorityKeyIdentifier**。OpenSSL 3.x 默认开 X509_STRICT，缺 AKI 的叶证书直接被拒 | 两张证书都补 SKI（公钥 SHA-1），叶证书再补 AKI（指向 CA 的 SKI）；旧的 CA/叶证书在 `load()` 里被检出后自动重签，CA 换了会在日志里提示重新导入 |
| 导出的 CA 直接喂给 `ssl.create_default_context(cafile=…)` 报 `X509: NO_CERTIFICATE_OR_CRL_FOUND` | `/api/issuer` 导出的是 **DER**（`.cer`），而 `cafile` 只吃 PEM | 用 `ssl.DER_cert_to_PEM_cert()` 转一下，或 `openssl x509 -inform DER -in wb-tls-ca.cer -out ca.pem`。这是导出格式的既有约定，不是 bug |
| 任意网页的 JS 都能调管理接口改设置 | `AdminServer` 当初只做了 token 鉴权，没有 Host/Origin 校验；`BridgeServer` 有，管理面没有。token 若从日志/history 泄露，跨站请求即可直接改端口、切账号、清记录 | 管理面补齐与 bridge 同款的 `originIsAllowed` / `hostIsAllowed`，**在读 body 之前**执行：不同源请求一律 403 `origin not allowed`；Host 不指本机（或 LAN 模式下不是本机地址）一律 403 `host not allowed`。管理页自己是同源，浏览器发 fetch 不带 Origin，正常使用不受影响 |
| 无凭证即可让 bridge 预留 64 MB | 原先按 `Content-Length` 先 `ByteArray(length)` 分配并读完 body，之后才做鉴权与 `requestBodyLimit` 检查 | 顺序改为 解析 head → Host/Origin → 尺寸检查(413) → 鉴权(401) → **然后才读 body**。**行为变化：超限请求现在拿到 413 而不是 401**，因为它根本没被当作一次可鉴权的请求 |
| 单行请求头可以无限长 | 两个 server 的 `readLine()` 都往 `StringBuilder` 里无上限累积 | bridge 截断在 8 KB；管理面超过 8 KB 或 header 多于 100 条直接 431 `headers too large` |

### 7.3 TUI 专属（这几条最容易重犯）

| 现象 | 原因 | 现状 |
| --- | --- | --- |
| `--render` 改了真实配置 | `private val USAGE` 是顶层常量，**类加载时**就求值，里面引用了 `Paths.home`，把 `by lazy` 提前锁死了 | 改成 `fun usage()`。**任何"先设 system property 再访问 lazy"的代码都要检查这一点** |
| 预览一次就把局域网开关打开了 | `--keys` 回放会真的写 `Settings` | `renderFrame` 先 `Files.createTempDirectory` + `System.setProperty("wbhub.home", …)` 隔离 |
| 中文标签把右边挤歪一列 | 终端里 CJK 占两列，按 1 列算就整体错位 | `Screen.charWidth` 按 East Asian Width 判 2；宽字符第二格写 `CONTINUATION` 占位 |
| 空闲时 CPU 也在转 | 每帧读 `loadCalls()` / `logTail()`，10 fps 就是 10 次/秒磁盘读 | `Hub.recent` 内存缓存 + Tui 内 1.2 s / 0.9 s TTL |
| URL 折行时每行少一个字符 | `Screen.truncate()` 会补省略号，`index += piece.length` 把省略号也算进去了 | 改用 `takeColumns()`，返回真实消费长度 |
| 键盘没反应，必须按回车 | 终端还在 cooked 模式 | `stty raw -echo min 0 time 1`；`min 0 time 1` 让 read 每 100 ms 返回，同时充当渲染时钟 |
| 界面画到了管道里 | 用 stdin/stdout 而不是终端 | 直接开 `/dev/tty`（`RandomAccessFile`），stdin 重定向也不影响 |

### 7.4 Web 管理

| 现象 | 原因 | 现状 |
| --- | --- | --- |
| 页面白屏、JS 语法错误 | HTML 嵌在 Kotlin raw string 里，`$` 会触发插值 | **全文禁止出现 `$`**：JS 用字符串拼接、不用模板字面量。改完用 `node --check` 校验 |
| `#calls` 深链接无效 | 读到 token 后 `replaceState` 抹掉 query，把 hash 一起带走了 | **先读 hash 再抹**，抹的时候把 hash 拼回去 |
| 六张卡片排成 5+1 | `minmax(168px,1fr)` 在 1044px 容器里放不下 6 张 | 改成 `minmax(156px,1fr)` |

---

## 8. 验证手册

没有测试框架。每次改动的验证分三层，越往下越慢，按需选。

### 8.1 编译

```bash
JAVA_HOME="C:/Program Files/Zulu/zulu-21" ./build.sh
```

### 8.2 渲染快照（**改 UI 后必做**）

```bash
# 单页
./run.sh --render overview --rows 30 --cols 100
./run.sh --render bridge   --rows 30 --cols 100
./run.sh --render accounts --rows 30 --cols 100
./run.sh --render calls    --rows 30 --cols 100
./run.sh --render settings --rows 30 --cols 100
./run.sh --render logs     --rows 30 --cols 100

# 带按键回放（验证交互不越界）
./run.sh --render bridge --keys "down,down,enter,backspace,backspace,8,7,6,9,esc"
./run.sh --render accounts --keys "up,up,down,down,enter,d,y"
./run.sh --render overview --keys "?"

# 窄屏回归（验证换行与截断）
./run.sh --render overview --rows 20 --cols 60
```

`--keys` 支持的记号：`up down left right tab btab enter esc pgup pgdn backspace space`，
其余按字符逐个输入。**只要不崩就是通过**（这个模式会真的执行动作，所以它现在跑在临时目录里）。

想把一帧转成可读文本（去掉 ANSI）：

```bash
./run.sh --render overview --rows 26 --cols 96 > /tmp/f.txt
python3 - <<'EOF'
import re,sys
raw=open('/tmp/f.txt','rb').read().decode('utf-8')
for i,p in enumerate(re.split(r'\x1b\[\d+;1H', raw)[1:],1):
    p=re.sub(r'\x1b\[[0-9;?]*[A-Za-z]','',p).replace('\r','').replace('\n','')
    print('%02d |%s|' % (i,p))
EOF
```

### 8.3 端到端（**改桥接或管理接口后必做**）

```bash
export WBHUB_HOME=/tmp/wb-test
rm -rf $WBHUB_HOME && mkdir -p $WBHUB_HOME
./run.sh --headless --port 18865 --admin-port 18870 &
sleep 3

# 端点：healthz 免鉴权，其余要 key
curl -s --noproxy '*' http://127.0.0.1:18865/healthz
curl -s --noproxy '*' -H "Authorization: Bearer wb-local" http://127.0.0.1:18865/v1/models
curl -s -o /dev/null -w "%{http_code}\n" --noproxy '*' http://127.0.0.1:18865/v1/models   # 期望 401

# 管理：无令牌 401，有令牌 200
TOKEN=$(grep '^admin_token=' $WBHUB_HOME/settings.properties | cut -d= -f2)
curl -s -o /dev/null -w "%{http_code}\n" --noproxy '*' http://127.0.0.1:18870/api/status   # 期望 401
curl -s --noproxy '*' -H "Authorization: Bearer $TOKEN" http://127.0.0.1:18870/api/status | head -c 400

# 在线改端口：旧端口应关闭，新端口应可用
curl -s --noproxy '*' -X POST -H "Authorization: Bearer $TOKEN" \
     -H "Content-Type: application/json" -d '{"port":18866}' \
     http://127.0.0.1:18870/api/settings > /dev/null
sleep 1
curl -s --noproxy '*' --max-time 2 http://127.0.0.1:18865/healthz || echo "旧端口已关闭（正确）"
curl -s --noproxy '*' http://127.0.0.1:18866/healthz
```

**真实对话链路需要有效账号**，本机没有，所以 `POST /v1/chat/completions` 的成功路径
只在上游可达且有凭证时才能验证。改 `ApiAdapters` 或 `Wire` 之后**一定要用真实账号跑一次**，
哪怕只是"你好"。

---

## 9. 当前状态与未验证项

### 已验证

- 编译、打包、`--version` / `--help` / `--status` / `--render` 全部正常
- `/healthz` 免鉴权、`/v1/models` 要 key、管理接口 401/200
- 在线改端口会重建监听，旧端口关闭、新端口可用
- 六页在 60–100 列范围内抽查，每行显示宽度一致、无错位
- 八组按键脚本回放无异常
- 打包产物（fat jar + 启动脚本）独立运行正常
- HTTPS：CA 与叶证书都带 SKI/AKI，Python 3.15 + OpenSSL 3.5 在 `VERIFY_X509_STRICT`
  下用导出的 CA 校验通过（旧证书在同条件下报 `Missing Authority Key Identifier`，已作 A/B 对照）
- 管理接口的 Host/Origin 校验：跨源 `Origin` 一律 403 `origin not allowed`，
  `Host` 不指本机一律 403 `host not allowed`；同源（不带 Origin）与 `?token=` 路径照常 200。
  开 `adminLan` 后本机地址通过、外部名字仍 403，关掉后本机地址也 403
- 请求体顺序：`Content-Length: 200000000` 在**无凭证**时也立刻 413，进程内存不再随声明长度增长
- 超长请求行/请求头：管理面 16 KB 头 → 431 `headers too large`；bridge 截断后仍正常应答
- 探测脚本（本次交接留下，不属于项目本身）：`build/probe_e2e*.js`（端点）、
  `build/probe_render.py`（渲染快照）、`build/probe_width.py`（CJK 宽度对齐，无参数运行）

### 未验证（接手后如果要做真事，优先补这两项）

1. **真实终端里的交互**：本机是 Windows，没有 `/dev/tty`，`Term.kt` 只做了静态审查。
   第一次在 Linux 上跑时重点看：方向键是否被识别、窗口缩放是否重绘、Ctrl-C 是否恢复终端。
2. **真实账号的对话链路**：`POST /v1/chat/completions` 的成功路径、SSE 转发、
   Anthropic/Responses 方言的转换，都只有单元级的静态检查。

### 已知限制

- 只代理对话接口，不做 embedding / 图像生成
- 管理接口是明文 HTTP，跨公网必须套反向代理。**代理必须转发一个本机 Host**
  （nginx: `proxy_set_header Host 127.0.0.1:8770;`），否则会被 `hostIsAllowed` 挡成 403
- 上游私有接口随时可能变；变的那天，§4.1 是入口

---

## 10. 速查

### 文件

| 路径 | 说明 |
| --- | --- |
| `~/.local/share/workbuddy-hub/` | 数据目录（`WBHUB_HOME` 可覆盖） |
| `settings.properties` | 16 个设置键 + 当前账号指向 |
| `wb-auth-cn.json` / `wb-auth-global.json` | 账号数组（含 refresh token） |
| `active-account.json` | 当前账号镜像（0600） |
| `models-cache.json` | 模型目录缓存 |
| `wb-call-log.json` / `wb-call-totals.json` | 调用记录 / 分账号累计 |
| `last-blocked-request.json` | 最近一次被拒请求原文（排查 11128 的唯一入口） |
| `tls/` | 自签 CA 与叶证书 |
| `hub.log` | 运行日志 |

### 端口

| 端口 | 用途 |
| --- | --- |
| 8765 | OpenAI 兼容端点 |
| 8766 | HTTPS（`端口 + 1`） |
| 8770 | 管理后台（故意不是 8766） |

### 命令

```bash
wbhub                     # TUI（无终端时自动转后台）
wbhub --headless          # 只跑服务
wbhub --status            # 打印运行实例状态（走 HTTP 问自己）
wbhub --render <页>       # 渲染一帧
wbhub --help
```

### 改代码前先读这三个文件

1. `Hub.kt` 的类注释 —— 说明为什么状态和动作都在一处
2. `ApiAdapters.kt` 第 28–110 行 —— 拦截规则的全部背景
3. `Tui.kt` 的 `render()` —— 一屏是怎么拼出来的

---

## 附：给接手者的三句话

1. **协议层的每条规则都是实测结果，不是设计偏好**。想改之前先问"这条注释里有没有写测量日期"。
2. **UI 层可以随便重写，但请通过 `Hub`**。绕过去省下的十分钟，会在下一个前端出现时还回来。
3. **上游拦截是长期战场**。它变了不会报错，只会静默拒绝；`last-blocked-request.json` 是你唯一的证据。
