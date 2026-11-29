# WorkBuddy Hub · Windows

把 WorkBuddy 账号变成一个**本机 OpenAI 兼容端点**：任何支持自定义 Base URL 的客户端都能用上
WorkBuddy 里的模型，模型目录、积分倍率、用量回执都以上游为准。

这是 [WorkBuddy-Hub-Android](https://github.com/xc3qaq/WorkBuddy-Hub-Android)（MIT）的 Windows 移植。
协议层（登录、请求体整形、SSE 转发、积分与签到逻辑）沿用原项目；Android 的界面、前台服务与悬浮窗
换成 Swing 窗口 + 系统托盘 + 开机自启。

---

## 功能

- **本机端点**：`http://127.0.0.1:8765/v1`，实现 `/v1/chat/completions`、`/v1/models`、
  `/v1/messages`（Anthropic 方言）、`/v1/responses`（Responses 方言），流式与非流式都在。
- **账号登录**：国内版 / 国际版两套独立账号体系，走 WorkBuddy 自己的 OAuth 授权页，
  浏览器点完回到程序即可；支持保存多个账号并随时切换。
- **局域网共享**：打开后绑定所有网卡，局域网设备用独立的 LAN Key 访问，和本机 Key 分开，可单独轮换。
- **HTTPS**：本地自签 CA 签发叶证书，监听 `端口 + 1`（默认 8766），CA 可一键导出给客户端信任。
- **调用记录**：每次调用的模型、Tokens、积分、来源，另有累计统计；记录条数可限制。
- **积分**：每日签到、全部账号连签，以及连签管家 / 活跃上报 / 猫猫旅行 / 夜猫子四个自动任务。
- **常驻**：关闭到托盘、随 Windows 启动，关掉窗口服务照常跑。

---

## 环境

| 用途 | 要求 |
| --- | --- |
| 运行免安装版 | Windows 10/11 x64，**不需要装 Java**（自带裁剪过的运行时） |
| 从源码构建 | JDK 21（`C:\Program Files\Zulu\zulu-21` 已验证），不需要 Gradle，也不需要联网 |

`lib/` 里已经放好编译器与依赖（Kotlin 2.1.21、org.json 20240303），构建脚本直接调用它们。

---

## 构建

```bash
./build.sh          # 编译 → build/wbhub.jar
./run.sh            # 用 dev jar 直接跑
./package.sh        # 编译 + 单文件 jar + 图标 + jpackage → build/dist/WorkBuddyHub/
```

产物是**免安装目录**：`build/dist/WorkBuddyHub/WorkBuddyHub.exe`，整目录约 78 MB，
拷走即用，删掉即卸载（用户数据在 `%APPDATA%`，见下）。

开发期两个参数：`--tray` 启动即最小化到托盘；`--shot <png> --page <BRIDGE|CREDENTIAL|CALLS|REWARDS|CHAT|SETTINGS>`
把某个页面渲染成图片后退出，用来核对布局。

---

## 使用

1. 打开 `WorkBuddyHub.exe`。
2. **凭证** → 选国内版或国际版 → 登录 → 浏览器里完成授权 → 回到程序。
3. **API 平台** → 复制 Base URL 与 API Key，填进你的客户端。

```
Base URL   http://127.0.0.1:8765/v1
API Key    wb-local          （可在 API 平台里改）
```

OpenAI SDK：

```python
from openai import OpenAI

client = OpenAI(base_url="http://127.0.0.1:8765/v1", api_key="wb-local")
print(client.chat.completions.create(
    model="deepseek-v4.1-flash",
    messages=[{"role": "user", "content": "你好"}],
).choices[0].message.content)
```

curl：

```bash
curl http://127.0.0.1:8765/v1/chat/completions \
  -H "Authorization: Bearer wb-local" -H "Content-Type: application/json" \
  -d '{"model":"deepseek-v4.1-flash","messages":[{"role":"user","content":"你好"}],"stream":true}'
```

Claude Code 一类 Anthropic 客户端：先在 **API 平台 → 接入设置** 打开「Anthropic 方言」，
再设 `ANTHROPIC_BASE_URL=http://127.0.0.1:8765` 与 `ANTHROPIC_AUTH_TOKEN=wb-local`。

---

## 设置项

| 设置 | 默认 | 说明 |
| --- | --- | --- |
| 端口 | 8765 | HTTPS 用 `端口 + 1` |
| API Key | `wb-local` | 本机请求的凭据 |
| 局域网 | 关 | 打开后绑定 `0.0.0.0`，局域网设备改用 LAN Key |
| LAN Key | `wb-lan` | 只对非本机来源生效 |
| HTTPS | 关 | 自签 CA 签发，CA 证书可从 API 平台导出 |
| 聚合非流式 | 关 | 上游只有流式；打开后由本机收集完整回答再返回，首字会变慢 |
| Anthropic 方言 | 关 | `/v1/messages`，关着时返回 403 并提示开关位置 |
| Responses 方言 | 关 | `/v1/responses`，同上 |
| 伪装身份 | **开** | 改写客户端自报身份的系统提示，否则上游会直接拒绝 |
| 记录被拦截的请求 | 开 | 上游拒绝时把该次请求存到数据目录，只留最近一次，用来查原因 |
| 关闭到托盘 | 开 | 关窗口不退出，服务继续 |
| 随 Windows 启动 | 关 | 写入 `HKCU\...\CurrentVersion\Run`，登录后直接进托盘 |
| 打开程序时自动启动服务 | 开 | 不开则需要手动点「启动服务」 |
| 保留调用记录条数 | 500 | 超出后丢最旧的 |

---

## 数据目录

`%APPDATA%\WorkBuddyHub`

| 文件 | 内容 |
| --- | --- |
| `settings.properties` | 所有设置与当前账号指向 |
| `active-account.json`、`wb-auth-cn.json` | 账号与令牌（含 refresh token，**不要外传**） |
| `wb-call-log.json`、`wb-call-totals.json` | 调用明细与累计 |
| `models-cache.json` | 上次成功拉到的模型目录，用于启动瞬间就能应答 `/v1/models` |
| `last-blocked-request.json` | 最近一次被上游拒绝的请求原文（可在「接入设置」关掉） |
| `tls/` | 本地 CA 与叶证书 |
| `hub.log` | 运行日志，出问题先看这里 |

删掉整个目录等于恢复出厂：设置、账号、记录、证书全部重置。

---

## 端点行为

- `GET /healthz` **免鉴权**，只回 `{"ok":true,"region":"CN|GLOBAL"}`，给探活用。
- 其余路径都要 key：本机来源校验 `API Key`，局域网来源校验 `LAN Key`；key 也可写在 `x-api-key` 头里。
- 只接受本机 Host 与白名单 Origin，请求体必须是 JSON。
- 模型列表来自上游 `/v3/config`，启动时用缓存垫一下，随后每 5 分钟刷新。
- 上游没有非流式模式，客户端要非流式时由本机聚合，行为见「聚合非流式」。

---

## 已知限制

- 只做 Windows；Linux/macOS 需要另写托盘与自启部分。
- 依赖 WorkBuddy 的私有接口（`copilot.tencent.com` / `www.codebuddy.cn` / `www.workbuddy.ai`），
  上游一改就可能失效，届时需要跟进。
- 只代理对话接口，不代理 embedding、图像生成等其它能力。
- **渠道校验是长期战场**：上游会拿「已知客户端提示词里的整段文字」做比对，命中就整轮拒绝
  （错误码 `11128`，提示「请求被拦截，请重新发送」）。程序已改写目前已知的几段，上游改规则
  就需要跟进；被拒绝的请求会存到数据目录（见下），是定位下一次改动最快的入口。
- HTTPS 证书是本机自签的，客户端要么导入导出的 CA，要么跳过校验。
- 开机自启走注册表当前用户项，不写系统级启动项。

---

## 许可与署名

MIT，见 [LICENSE](LICENSE)。

协议与业务逻辑来自 [xc3qaq/WorkBuddy-Hub-Android](https://github.com/xc3qaq/WorkBuddy-Hub-Android)（MIT），
Windows 移植部分同样以 MIT 发布。仅供个人自用，请自行遵守上游服务条款。
