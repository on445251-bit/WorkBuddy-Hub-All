# WorkBuddy Hub · Linux

把 WorkBuddy 账号变成一个**本机 OpenAI 兼容端点**，并且给它配了两套操作界面：

- **终端界面（TUI）**：全屏、纯 ANSI、不依赖 ncurses，SSH 上去就能用；
- **在线管理（Web）**：同一份状态、同一套操作，浏览器打开即可，也可以从局域网访问。

两者不是两个程序：它们调用的是同一个控制器，所以终端里点的「启动服务」和网页上点的
「启动服务」是同一件事，状态永远一致。

这是 [WorkBuddy-Hub-Android](https://github.com/xc3qaq/WorkBuddy-Hub-Android)（MIT）的 Linux 移植。
协议层（登录、请求体整形、SSE 转发、积分与签到逻辑）沿用原项目；Android 的界面与前台服务
换成终端界面 + 独立管理端口。

> 要在这个仓库上继续开发、或 fork 出去做别的东西，先读 [HANDOFF.md](HANDOFF.md)：
> 里面写了分层边界、不可改的协议不变量、可复用资产分级，以及踩过的坑。

---

## 端口布局

```
外部客户端 / 局域网
      │  8765   ← 计量网关（wbllm，子 KEY 按量计费）
      ▼
 18765  本仓库端点（内部，OpenAI/Anthropic/Responses 三方言）
 18770  本仓库管理后台
      │
      ▼  WorkBuddy 上游
```

本仓库是**内层**：它只管把账号变成兼容端点，不管计费和分发。对外暴露的 8765 归
计量网关，从 18765 取流再按子 KEY 结算——所以这一层默认听着 18765，而不是和网关
抢 8765。升级上来的老安装会自动从 8765/8770 迁到 18765/18770；手改过的端口不会被
覆盖。

只把这一层直接用、不在前面挂网关也可以：那时把客户端指向
`http://<本机IP>:18765/v1` 即可，但要自己记住 key 就是 `wb-local`，没有按子 KEY
隔离的额度。

---

## 功能

- **本机端点**：`http://127.0.0.1:18765/v1`，实现 `/v1/chat/completions`、`/v1/models`、
  `/v1/messages`（Anthropic 方言）、`/v1/responses`（Responses 方言），流式与非流式都在。
- **终端界面**：六个页面（概览 / 账号 / 端点 / 记录 / 设置 / 日志），方向键选择、Enter 编辑、
  开关直接切换；中英混排按显示宽度对齐，不会错位。
- **在线管理**：`http://127.0.0.1:18770/?token=…`，同样的六个能力，外加历史表格；
  默认只绑本机，打开「局域网管理」后可从别的机器访问。
- **账号登录**：国内版 / 国际版两套独立账号体系，走 WorkBuddy 自己的 OAuth 授权页；
  终端里直接给出授权链接（服务器上按 `o` 用本机浏览器打开，或复制走），支持多账号切换。
- **局域网共享**：打开后端点绑定所有网卡，局域网设备用独立的 LAN Key 访问，可与本机 Key 分开轮换。
- **HTTPS**：本地自签 CA 签发叶证书，监听 `端口 + 1`（默认 8766），CA 可一键导出给客户端信任。
- **调用记录**：每次调用的模型、Tokens、积分、来源，另有累计统计；记录条数可限制。
- **积分**：每日签到、全部账号连签，以及连登管家 / 活跃上报 / 猫猫旅行 / 夜猫子四个自动任务。
- **常驻**：`--headless` 配合 systemd 用户单元，没有终端也能跑。

---

## 环境

| 用途 | 要求 |
| --- | --- |
| 运行 | Linux，**JRE 21 或更新**（`apt install openjdk-21-jre-headless` 之类） |
| 从源码构建 | JDK 21+；不需要 Gradle，也不需要联网 |

`lib/` 里已经放好编译器与依赖（Kotlin 2.1.21、org.json 20240303），构建脚本直接调用它们。

终端需要能处理 UTF-8 与 256 色（绝大多数终端都行）。用 `LANG=zh_CN.UTF-8` 或
`LANG=C.UTF-8` 启动，中文才不会变成问号。

---

## 构建

```bash
./build.sh        # 编译 → build/classes
./run.sh          # 直接跑（开发用）
./package.sh      # 编译 + 单文件 jar + 启动脚本 + systemd 单元 + tar.gz
```

产物：

```
build/dist/workbuddy-hub/                  目录，拷走即用
build/dist/workbuddy-hub-1.0.0.tar.gz      同样内容的压缩包
```

安装到本机（不需要 sudo，全部在 `$HOME` 内）：

```bash
tar xzf workbuddy-hub-1.0.0.tar.gz
cd workbuddy-hub
./install.sh              # 装到 ~/.local/opt/workbuddy-hub，软链到 ~/.local/bin
./install.sh --service    # 再装一个 systemd 用户单元并立刻启动
```

---

## 使用

### 终端界面

```bash
wbhub
```

第一次进来是空的：按 `2` 到「账号」页，`l` 登录国内版（`L` 国际版），
终端会显示授权链接；在浏览器里完成后回到终端，它会自己继续。

然后按 `3` 到「端点」页，`s` 启动服务，把下面两行填进你的客户端：

```
Base URL   http://127.0.0.1:18765/v1
API Key    wb-local          （可在端点页改）
```

按键：

| 键 | 作用 |
| --- | --- |
| `1`–`6` | 切换页面 |
| `Tab` / `Shift-Tab` | 下一页 / 上一页 |
| `↑` `↓` | 移动选择 |
| `Enter` | 编辑当前项 / 切换开关 / 执行按钮 |
| `空格` | 切换开关 |
| `s` / `R` | 启动或停止 / 重启服务 |
| `r` | 刷新模型与余额 |
| `l` / `L` | 登录国内版 / 国际版 |
| `c` | 当前账号签到 |
| `o` | 导出 CA 证书 |
| `x` | 清空调用记录（在「记录」页） |
| `d` | 删除选中账号（在「账号」页） |
| `?` | 快捷键帮助 |
| `q` | 退出（服务同时停止） |

### 在线管理

```bash
wbhub --headless        # 或者直接用 TUI 跑着，管理端口也一直在
```

启动时会把管理地址打印出来：

```
管理界面  http://127.0.0.1:18770/?token=3f9a…
```

浏览器打开这个链接即可，令牌会存进 localStorage 并从地址栏抹掉。也可以只带
`http://127.0.0.1:18770/` 进去，页面上点右上角「令牌」填。

页面里的操作全部即时生效：改端口会重建监听、开方言立刻可用、切账号下一次请求就换人。

打开「局域网管理」后，用 `http://<本机IP>:18770/` 访问。**这等于把能读账号列表、
能启停服务的接口放到网络上**，只在信任的网络里开，并且换掉默认令牌（令牌本来就是随机生成的）。

### 后台常驻

```bash
systemctl --user enable --now workbuddy-hub
systemctl --user status workbuddy-hub
journalctl --user -u workbuddy-hub -f
```

希望未登录时也运行：`sudo loginctl enable-linger $USER`。

### 客户端示例

OpenAI SDK：

```python
from openai import OpenAI

client = OpenAI(base_url="http://127.0.0.1:18765/v1", api_key="wb-local")
print(client.chat.completions.create(
    model="deepseek-v4.1-flash",
    messages=[{"role": "user", "content": "你好"}],
).choices[0].message.content)
```

curl：

```bash
curl http://127.0.0.1:18765/v1/chat/completions \
  -H "Authorization: Bearer wb-local" -H "Content-Type: application/json" \
  -d '{"model":"deepseek-v4.1-flash","messages":[{"role":"user","content":"你好"}],"stream":true}'
```

Claude Code 一类 Anthropic 客户端：先在「端点」页打开 Anthropic 方言，
再设 `ANTHROPIC_BASE_URL=http://127.0.0.1:18765` 与 `ANTHROPIC_AUTH_TOKEN=wb-local`。

---

## 管理 API

管理页面用的就是这套接口，脚本里可以直接调。除 `/` 与 `/api/*` 的鉴权外，还会校验
请求的 `Origin` 与 `Host`：`Origin` 指向别处 → `403 origin not allowed`，`Host` 不指
本机地址（开了局域网管理时指本机或同网段地址）→ `403 host not allowed`。同源页面自己
发的请求不带 `Origin`，不受影响。鉴权头：`Authorization: Bearer <adminToken>`。

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/api/status` | 状态、账号、模型、余额、最近调用、设置 |
| GET | `/api/calls?limit=150` | 调用记录（含 `calls` 数组） |
| GET | `/api/logs?lines=200` | 日志尾部 |
| POST | `/api/bridge` | `{"action":"start\|stop\|restart"}` |
| POST | `/api/login` | `{"region":"CN\|GLOBAL"}` 开始登录 |
| POST | `/api/login/open` · `/api/login/dismiss` | 打开当前授权链接 / 关闭提示 |
| POST | `/api/accounts/switch` | `{"region":"CN","id":"CN:abc12345"}` |
| POST | `/api/accounts/delete` | `{"id":"…"}` |
| POST | `/api/checkin` | `{"all":true}` |
| POST | `/api/routine` | `{"kind":"streak\|activity\|travel\|night"}` |
| POST | `/api/refresh` | `{"what":"models\|balance\|all"}` |
| POST | `/api/settings` | `{"port":18765,"formatAnthropic":true,…}` |
| POST | `/api/admin/rotate` | 重新生成管理令牌 |
| POST | `/api/calls/clear` · `/api/calls/totals/clear` | 清空记录 / 重置累计 |
| POST | `/api/issuer` | 导出 CA 证书到数据目录 |

```bash
TOKEN=$(grep '^admin_token=' ~/.local/share/workbuddy-hub/settings.properties | cut -d= -f2)
curl -s -H "Authorization: Bearer $TOKEN" http://127.0.0.1:18770/api/status | jq .bridge
```

---

## 设置项

| 设置 | 默认 | 说明 |
| --- | --- | --- |
| 端口 | 18765 | HTTPS 用 `端口 + 1` |
| API Key | `wb-local` | 本机请求的凭据 |
| 局域网 | 关 | 打开后绑定 `0.0.0.0`，局域网设备改用 LAN Key |
| LAN Key | `wb-lan` | 只对非本机来源生效 |
| HTTPS | 关 | 自签 CA 签发，CA 证书可导出 |
| Anthropic 方言 | 关 | `/v1/messages`，关着时返回 403 并提示开关位置 |
| Responses 方言 | 关 | `/v1/responses`，同上 |
| 伪装身份 | **开** | 改写客户端自报身份的系统提示，否则上游会直接拒绝 |
| 聚合非流式 | 关 | 上游只有流式；打开后由本机收集完整回答再返回，首字会变慢 |
| 记录被拦截的请求 | 开 | 上游拒绝时把该次请求存到数据目录，只留最近一次 |
| 管理服务 | 开 | 浏览器管理界面的开关 |
| 管理端口 | 18770 | 故意不等于 `端口 + 1`（那是 HTTPS 的） |
| 局域网管理 | 关 | 允许从别的机器打开管理界面 |
| 管理令牌 | 随机 | 首次启动生成 24 位十六进制，可在两处界面里轮换 |
| 自动启动 | 开 | 进程启动时自动开端点服务 |
| 保留记录 | 500 | 超出后丢最旧的 |

---

## 数据目录

`$WBHUB_HOME`，否则 `$XDG_DATA_HOME/workbuddy-hub`，否则 `~/.local/share/workbuddy-hub`。

| 文件 | 内容 |
| --- | --- |
| `settings.properties` | 所有设置与当前账号指向 |
| `active-account.json`、`wb-auth-cn.json`、`wb-auth-global.json` | 账号与令牌（含 refresh token，**不要外传**） |
| `wb-call-log.json`、`wb-call-totals.json` | 调用明细与累计 |
| `models-cache.json` | 上次成功拉到的模型目录，用于启动瞬间就能应答 `/v1/models` |
| `last-blocked-request.json` | 最近一次被上游拒绝的请求原文（可关掉） |
| `tls/` | 本地 CA 与叶证书 |
| `hub.log` | 运行日志，出问题先看这里 |

删掉整个目录等于恢复出厂：设置、账号、记录、证书全部重置。

账号文件、设置文件、镜像的当前账号都会写成 `0600`（仅本人可读）——里面是 refresh token
和管理令牌，默认的 `0644` 在多用户机器上等于公开。目录本身没有收紧，方便你自己备份。

---

## 端点行为

- `GET /healthz` **免鉴权**，只回 `{"ok":true,"region":"CN|GLOBAL|none"}`，给探活用。
- 其余路径都要 key：本机来源校验 `API Key`，局域网来源校验 `LAN Key`；key 也可写在 `x-api-key` 头里。
- 只接受本机 Host 与白名单 Origin，请求体必须是 JSON。
- 模型列表来自上游 `/v3/config`，启动时用缓存垫一下，随后每 5 分钟刷新。
- 上游没有非流式模式，客户端要非流式时由本机聚合，行为见「聚合非流式」。

---

## 已知限制

- 只做 Linux。终端界面依赖 `/dev/tty` 与 `stty`；在 Windows 上只能用 `--headless`。
- 依赖 WorkBuddy 的私有接口（`copilot.tencent.com` / `www.codebuddy.cn` / `www.workbuddy.ai`），
  上游一改就可能失效，届时需要跟进。
- 只代理对话接口，不代理 embedding、图像生成等其它能力。
- **渠道校验是长期战场**：上游会拿「已知客户端提示词里的整段文字」做比对，命中就整轮拒绝
  （错误码 `11128`，提示「请求被拦截，请重新发送」）。程序已改写目前已知的几段，上游改规则
  就需要跟进；被拒绝的请求会存到数据目录，是定位下一次改动最快的入口。
- HTTPS 证书是本机自签的，客户端要么导入导出的 CA，要么跳过校验。CA 与叶证书都带
  SubjectKeyIdentifier / AuthorityKeyIdentifier，OpenSSL 3.x 的严格校验（`VERIFY_X509_STRICT`）
  也能通过；从旧版本升级时会自动重签一次 CA，**客户端需要重新导入一次导出的 CA**。
  导出的 `.cer` 是 **DER**，`ssl.create_default_context(cafile=…)` 只吃 PEM，先
  `ssl.DER_cert_to_PEM_cert()` 或 `openssl x509 -inform DER -in wb-tls-ca.cer -out ca.pem`。
- 管理接口走明文 HTTP。局域网管理只适合在信任网络里开；跨公网请套一层反向代理并加 TLS。
  接口本身会拒绝跨源请求（`Origin` 指向别处 → 403 `origin not allowed`）以及指向非本机
  地址的 `Host`（→ 403 `host not allowed`），所以网页里粘个 token 并不能让别人替你的浏览器
  发号施令；但 token 本身仍是唯一的凭据，别贴进聊天记录。
  **用反向代理时要转发一个本机 Host**，例如 nginx 里写
  `proxy_set_header Host 127.0.0.1:18770;`——保留公网域名的默认做法会被这条校验挡住。

---

## 许可与署名

MIT，见 [LICENSE](LICENSE)。

协议与业务逻辑来自 [xc3qaq/WorkBuddy-Hub-Android](https://github.com/xc3qaq/WorkBuddy-Hub-Android)（MIT），
Linux 移植部分同样以 MIT 发布。仅供个人自用，请自行遵守上游服务条款。
