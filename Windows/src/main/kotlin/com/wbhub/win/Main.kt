package com.wbhub.win

import com.wbhub.win.ui.MainFrame
import com.wbhub.win.ui.NavItem
import com.wbhub.win.ui.Ui
import javax.swing.UIManager
import javax.swing.SwingUtilities

/**
 * Whether the program has started leaving.
 *
 * The shutdown hook and the window's exit both want to stop the endpoint and
 * remove the tray icon; whichever runs second has to stay out of the way.
 */
object Lifecycle {
    @Volatile
    var exited: Boolean = false
}

/** The version the window reports; kept beside the entry point so it cannot drift. */
const val VERSION = "1.0.0"

/**
 * Starts the program.
 *
 * `--tray` is what the autostart entry passes: the endpoint is what matters at
 * sign-in, so the window is left hidden and the tray icon is the only thing that
 * appears.
 */
fun main(args: Array<String>) {
    // Font smoothing and per-monitor scaling: both are off by default on some
    // JDK/Windows combinations, and both are visible immediately when missing.
    System.setProperty("awt.useSystemAAFontSettings", "on")
    System.setProperty("swing.aatext", "true")

    Log.attach(Paths.log)
    Log.i("WBHub", "WorkBuddy Hub $VERSION starting")

    installDefaults()

    val startHidden = args.any { it.equals("--tray", ignoreCase = true) || it == "-tray" }
    val shotPath = valueOf(args, "--shot")
    val shotPage = valueOf(args, "--page")
    val app = App()

    SwingUtilities.invokeLater {
        val frame = MainFrame(app)
        val tray = Tray(app, frame)
        tray.install()
        app.start()
        if (!startHidden) frame.reveal()
        if (shotPath != null) capture(frame, shotPath, shotPage)
        Runtime.getRuntime().addShutdownHook(
            Thread {
                // Only cleans up what an explicit exit did not already stop: a
                // hook that removes the tray icon twice can block the JVM from
                // leaving, which is worse than a stray icon for a moment.
                if (!Lifecycle.exited) {
                    runCatching { tray.remove() }
                    runCatching { app.shutdown() }
                }
            },
        )
    }
}

/**
 * Renders the window into a PNG and exits.
 *
 * A development aid: it produces the exact layout the window has, at its real
 * size, without depending on a screen capture of whatever else is on the
 * desktop.
 */
private fun capture(frame: MainFrame, path: String, page: String?) {
    page?.let { name ->
        runCatching { frame.open(NavItem.valueOf(name.uppercase())) }
    }
    javax.swing.Timer(1400) {
        val target = frame.contentPane
        val image = java.awt.image.BufferedImage(target.width, target.height, java.awt.image.BufferedImage.TYPE_INT_RGB)
        val g = image.createGraphics()
        target.paint(g)
        g.dispose()
        runCatching {
            javax.imageio.ImageIO.write(image, "png", java.io.File(path))
            println("saved ${target.width}x${target.height} to $path")
        }
        frame.exit()
    }.apply { isRepeats = false }.start()
}

/** Reads the value that follows a flag, or null when the flag is absent. */
private fun valueOf(args: Array<String>, flag: String): String? {
    val index = args.indexOfFirst { it.equals(flag, ignoreCase = true) }
    return if (index >= 0) args.getOrNull(index + 1) else null
}

/**
 * Points Swing's own defaults at the UI font.
 *
 * Every component the window builds sets its font explicitly, but dialogs,
 * tooltips and popup menus are built by Swing itself and would otherwise fall
 * back to a font that renders Chinese poorly.
 */
private fun installDefaults() {
    runCatching { UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName()) }
    val font = Ui.body()
    UIManager.put("Label.font", font)
    UIManager.put("Button.font", font)
    UIManager.put("MenuItem.font", font)
    UIManager.put("Menu.font", font)
    UIManager.put("ToolTip.font", Ui.small())
    UIManager.put("OptionPane.messageFont", font)
    UIManager.put("OptionPane.buttonFont", font)
    UIManager.put("TextArea.font", Ui.mono(12))
    UIManager.put("ComboBox.font", Ui.mono(12))
    UIManager.put("PopupMenu.font", font)
}
