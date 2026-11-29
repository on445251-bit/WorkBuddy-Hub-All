package com.wbhub.linux

import com.wbhub.linux.tui.Tab
import com.wbhub.linux.tui.Tui
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CountDownLatch

/**
 * Entry point.
 *
 * Three ways in, chosen by the environment rather than by a setting:
 *
 *  - a terminal present: the full-screen interface;
 *  - no terminal (a systemd unit, a pipe): serve headless and log the URLs;
 *  - `--status`: print what a running instance reports and exit.
 *
 * The mode is inferred because the same binary is both the thing a person runs
 * and the thing a service runs, and asking the user to pass a flag for the case
 * they are in is one more chance to pass the wrong one.
 */
fun main(args: Array<String>) {
    val options = Options.parse(args)
    if (options.help) {
        print(usage())
        return
    }
    if (options.version) {
        println("WorkBuddy Hub ${Hub.VERSION} · Linux")
        return
    }
    if (options.renderPage != null) {
        renderFrame(options)
        return
    }
    if (options.status) {
        printStatus()
        return
    }

    Log.attach(Paths.log)
    Log.i(TAG, "WorkBuddy Hub ${Hub.VERSION} starting")

    val hub = Hub()
    options.port?.let { hub.settings.port = it }
    options.adminPort?.let { hub.settings.adminPort = it }

    if (!options.headless) {
        // A terminal is tried rather than assumed: `run` reports whether it
        // could take over the screen, and a service has no screen to take.
        if (Tui(hub).run()) return
        println("没有可用的终端，改用后台模式")
    }
    runHeadless(hub)
}

/** Serves until the process is asked to stop. */
private fun runHeadless(hub: Hub) {
    hub.start()
    println()
    println("WorkBuddy Hub ${Hub.VERSION} · 后台模式")
    println("  数据目录  ${Paths.home.absolutePath}")
    hub.baseUrls().forEach { println("  端点      $it") }
    println("  API Key   ${hub.settings.apiKey}")
    if (hub.adminRunning) {
        println("  管理界面  http://127.0.0.1:${hub.adminBoundPort}/?token=${hub.settings.adminToken}")
    } else {
        println("  管理界面  未启用（在设置里打开，或检查端口 ${hub.settings.adminPort}）")
    }
    println()
    println("按 Ctrl-C 停止")
    println()

    val stopped = CountDownLatch(1)
    Runtime.getRuntime().addShutdownHook(
        Thread {
            runCatching { hub.shutdown() }
            stopped.countDown()
        },
    )
    stopped.await()
}

/**
 * Prints what a running instance reports.
 *
 * Read over HTTP rather than from memory: this is a separate process, and the
 * only state it can honestly report about the service is what the service says
 * about itself. When nothing answers, the local configuration is printed with
 * a note saying so, which is still more useful than nothing.
 */
private fun printStatus() {
    val prefs = Prefs(Paths.settings)
    val settings = Settings(prefs)
    val token = settings.adminToken
    val url = "http://127.0.0.1:${settings.adminPort}/api/status"
    val text = runCatching {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 1_500
            readTimeout = 3_000
            setRequestProperty("Authorization", "Bearer $token")
        }
        try {
            val stream = if (connection.responseCode in 200..299) connection.inputStream else connection.errorStream
            stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        } finally {
            connection.disconnect()
        }
    }.getOrNull()

    if (text.isNullOrBlank()) {
        println("管理接口没有响应（$url）")
        println("服务可能没有运行，或管理端口被改过。以下是本机配置：")
        println("  数据目录  ${Paths.home.absolutePath}")
        println("  端点端口  ${settings.port}")
        println("  管理端口  ${settings.adminPort}")
        println("  自动启动  ${if (settings.autoStartBridge) "开" else "关"}")
        return
    }
    println(text)
}

/** Renders one frame to stdout, which is how the layout is checked without a terminal. */
private fun renderFrame(options: Options) {
    val page = runCatching { Tab.valueOf(options.renderPage!!.uppercase()) }.getOrDefault(Tab.OVERVIEW)
    // A preview reads settings to fill its fields, and a replayed key press can
    // write them back. Pointing the whole run at a throwaway directory keeps
    // `--render` from editing the install it is being used to inspect.
    val sandbox = runCatching { java.nio.file.Files.createTempDirectory("wbhub-render").toFile() }
        .getOrNull()
    if (sandbox != null) {
        System.setProperty("wbhub.home", sandbox.absolutePath)
        Runtime.getRuntime().addShutdownHook(Thread { sandbox.deleteRecursively() })
    }
    val hub = Hub()
    val frame = Tui(hub).renderOnce(options.rows, options.cols, page, options.keys)
    print(frame)
    println()
}

/** Parsed command line. */
private class Options(
    val headless: Boolean,
    val status: Boolean,
    val help: Boolean,
    val version: Boolean,
    val port: Int?,
    val adminPort: Int?,
    val renderPage: String?,
    val rows: Int,
    val cols: Int,
    val keys: String,
) {
    companion object {
        fun parse(args: Array<String>): Options {
            var headless = false
            var status = false
            var help = false
            var version = false
            var port: Int? = null
            var adminPort: Int? = null
            var renderPage: String? = null
            var rows = 30
            var cols = 100
            var keys = ""
            var index = 0
            while (index < args.size) {
                when (val arg = args[index]) {
                    "--headless", "--serve", "-d" -> headless = true
                    "--status" -> status = true
                    "--help", "-h" -> help = true
                    "--version", "-v" -> version = true
                    "--port" -> args.getOrNull(++index)?.toIntOrNull()?.let { port = it }
                    "--admin-port" -> args.getOrNull(++index)?.toIntOrNull()?.let { adminPort = it }
                    "--render" -> renderPage = args.getOrNull(++index) ?: "overview"
                    "--keys" -> keys = args.getOrNull(++index) ?: ""
                    "--rows" -> args.getOrNull(++index)?.toIntOrNull()?.let { rows = it.coerceIn(14, 200) }
                    "--cols" -> args.getOrNull(++index)?.toIntOrNull()?.let { cols = it.coerceIn(52, 400) }
                    else -> if (arg.startsWith("--port=")) port = arg.substringAfter('=').toIntOrNull()
                }
                index++
            }
            return Options(headless, status, help, version, port, adminPort, renderPage, rows, cols, keys)
        }
    }
}

private const val TAG = "WBHub"

// A function rather than a top-level val: a val is initialised when this
// file's class loads, which is before --render has had a chance to point the
// data directory somewhere harmless, and building the text reads that path.
private fun usage(): String = """
WorkBuddy Hub ${Hub.VERSION} · Linux

把 WorkBuddy 账号变成一个本机 OpenAI 兼容端点，带终端界面和浏览器管理后台。

用法:
  wbhub                    打开终端界面（没有终端时自动转为后台模式）
  wbhub --headless         只运行服务，不开界面
  wbhub --status           打印正在运行的实例的状态后退出
  wbhub --render <页面>    把某一页渲染到标准输出（overview/accounts/bridge/calls/settings/logs）
  wbhub --version          版本
  wbhub --help             本帮助

选项:
  --port <端口>            端点端口（默认 8765）
  --admin-port <端口>      管理端口（默认 8770）
  --rows <行数> --cols <列数>   配合 --render 指定画布尺寸
  --keys <脚本>            配合 --render 先回放按键，如 "2,down,enter"

数据目录:
  ${Paths.home.absolutePath}
  可用环境变量 WBHUB_HOME 覆盖。

端点:
  http://127.0.0.1:8765/v1         OpenAI 兼容
  http://127.0.0.1:8770/?token=…   浏览器管理界面
""".trimIndent()
