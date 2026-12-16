package app.jam.desktop.web

import app.jam.desktop.shim.Desk
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.ServerSocket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * The browser the app's web views run in, out of sight: Microsoft Edge (on every Windows 10/11 PC; it
 * plays Spotify's protected audio), else Google Chrome or Chromium. One browser per web profile (an
 * account's own cookies, as Android's WebView profiles), each in its own folder under Jam's data. Its
 * windows never show: they are created off screen and taken off the taskbar and Alt+Tab
 * ([HiddenWindows]); what a web view shows is drawn inside Jam's window from the page's screencast.
 */
class Edge private constructor(val profile: String, private val process: Process, val port: Int) {
    val browser: Cdp
    /** The browser's own user agent (its real version), for the app's HTTP calls that go with the page's. */
    val userAgent: String
    val version: String

    init {
        val v = JSONObject(Cdp.http.newCall(Request.Builder().url("http://127.0.0.1:$port/json/version").build()).execute().use { it.body.string() })
        userAgent = v.optString("User-Agent"); version = v.optString("Browser")
        browser = Cdp(v.getString("webSocketDebuggerUrl"), "browser-$profile")
        browser.awaitOpen()
        // New windows (a page's popup, window.open) are found here and hidden like the others.
        browser.onEvent = { method, params, _ ->
            if (method == "Target.targetCreated") {
                val info = params.getJSONObject("targetInfo")
                if (info.optString("type") == "page") { HiddenWindows.hide(process); Pages.popup(this, info) }
            }
        }
        browser.fire("Target.setDiscoverTargets", json("discover" to true))
        // The browser's real process (it may not be the one started), for hiding its windows.
        runCatching {
            browser.callSync("SystemInfo.getProcessInfo", JSONObject()).optJSONArray("processInfo")?.let { list ->
                for (i in 0 until list.length()) list.getJSONObject(i).takeIf { it.optString("type") == "browser" }?.let { HiddenWindows.track(it.optLong("id")) }
            }
        }
        // Tabs restored from an earlier run (the browser was closed with them open): not Jam's pages now.
        runCatching {
            val targets = browser.callSync("Target.getTargets", JSONObject()).optJSONArray("targetInfos")
            for (i in 0 until (targets?.length() ?: 0)) {
                val t = targets!!.getJSONObject(i)
                if (t.optString("type") == "page" && t.optString("url") != "about:blank") closeTarget(t.getString("targetId"))
            }
        }
    }

    val alive: Boolean get() = process.isAlive

    /** A new page (a tab in its own hidden window), ready to drive. */
    fun newTarget(): String {
        val r = browser.callSync("Target.createTarget", json("url" to "about:blank", "newWindow" to true, "background" to true))
        HiddenWindows.hide(process)
        return r.getString("targetId")
    }
    fun pageSocketUrl(targetId: String) = "ws://127.0.0.1:$port/devtools/page/$targetId"
    fun closeTarget(id: String) = browser.fire("Target.closeTarget", json("targetId" to id))

    // ---- cookies (the whole profile's, as CookieManager)
    fun cookies(): JSONArray = browser.callSync("Storage.getCookies").optJSONArray("cookies") ?: JSONArray()
    fun setCookies(list: JSONArray) { browser.callSync("Storage.setCookies", json("cookies" to list)) }
    fun clearCookies() { browser.callSync("Storage.clearCookies") }
    fun clearData() {
        runCatching { clearCookies() }
        // Each origin the browser stored something for: cleared (local storage, IndexedDB, caches...).
        runCatching {
            val origins = cookies().let { a -> (0 until a.length()).map { a.getJSONObject(it).optString("domain").trimStart('.') } }.toSet()
            for (o in origins) browser.fire("Storage.clearDataForOrigin", json("origin" to "https://$o", "storageTypes" to "all"))
        }
    }

    fun quit() {
        runCatching { browser.callSync("Browser.close", ms = 3000) }
        runCatching { process.waitFor(3, TimeUnit.SECONDS) }
        runCatching { process.toHandle().descendants().forEach { it.destroy() } }
        runCatching { process.destroy() }
    }

    companion object {
        private val running = ConcurrentHashMap<String, Edge>()
        private val starting = ConcurrentHashMap<String, Any>()
        const val DEFAULT = "Default"

        fun profileDir(profile: String): File = File(Desk.dataDir, "web/" + profile.replace(Regex("[^A-Za-z0-9._-]"), "_"))
        fun profiles(): List<String> = File(Desk.dataDir, "web").listFiles()?.filter { it.isDirectory }?.map { it.name }.orEmpty().ifEmpty { listOf(DEFAULT) }

        /** The browser of [profile], started if need be (blocks up to 30 s: never on the UI thread for a cold start). */
        fun of(profile: String = DEFAULT): Edge {
            running[profile]?.takeIf { it.alive && !it.browser.closed }?.let { return it }
            synchronized(starting.getOrPut(profile) { Any() }) {
                running[profile]?.takeIf { it.alive && !it.browser.closed }?.let { return it }
                return start(profile).also { running[profile] = it }
            }
        }
        fun runningOrNull(profile: String): Edge? = running[profile]
        fun stop(profile: String) { running.remove(profile)?.quit() }
        fun stopAll() { running.keys.toList().forEach { stop(it) } }

        /** The first browser Jam can run on this PC, or null. */
        fun find(): File? = all().firstOrNull()

        /**
         * Every Chromium browser Jam can run on this PC, best first: Edge, Chrome, then Edge's shared
         * core (still there when Edge itself was removed), Brave, Vivaldi, Chromium, what Windows' App
         * Paths name, and last the WebView2 runtime. The one that last worked comes first.
         */
        fun all(): List<File> {
            (System.getProperty("jam.browser") ?: System.getenv("JAM_BROWSER"))?.let { File(it) }?.takeIf { it.isFile }?.let { return listOf(it) }
            val env = { k: String -> System.getenv(k).orEmpty() }
            val found = LinkedHashSet<File>()
            fun add(path: String) { File(path).takeIf { it.isFile }?.let { found.add(it.absoluteFile) } }
            /** <dir>\<newest version>\<exe>, as Edge's core and WebView2 keep theirs. */
            fun versioned(dir: String, exe: String) {
                File(dir).listFiles()?.filter { it.isDirectory && it.name.first().isDigit() }
                    ?.sortedWith(compareByDescending<File> { f -> f.name.split('.').map { it.toIntOrNull() ?: 0 }.let { v -> v.getOrElse(0) { 0 } * 1_000_000_000L + v.getOrElse(1) { 0 } * 1_000_000L + v.getOrElse(2) { 0 } * 100L + v.getOrElse(3) { 0 } } })
                    ?.forEach { add(File(it, exe).path) }
            }
            if (Desk.isWindows) {
                val pf = env("ProgramFiles"); val pf86 = env("ProgramFiles(x86)"); val local = env("LOCALAPPDATA")
                for (root in listOf(pf86, pf, local)) add("$root\\Microsoft\\Edge\\Application\\msedge.exe")
                for (root in listOf(pf, pf86, local)) add("$root\\Google\\Chrome\\Application\\chrome.exe")
                for (root in listOf(pf86, pf)) versioned("$root\\Microsoft\\EdgeCore", "msedge.exe")
                for (root in listOf(pf, pf86, local)) add("$root\\BraveSoftware\\Brave-Browser\\Application\\brave.exe")
                for (root in listOf(local, pf, pf86)) add("$root\\Vivaldi\\Application\\vivaldi.exe")
                for (root in listOf(local, pf, pf86)) add("$root\\Chromium\\Application\\chrome.exe")
                for (exe in listOf("msedge.exe", "chrome.exe", "brave.exe", "vivaldi.exe")) for (hive in listOf(com.sun.jna.platform.win32.WinReg.HKEY_LOCAL_MACHINE, com.sun.jna.platform.win32.WinReg.HKEY_CURRENT_USER)) runCatching {
                    add(com.sun.jna.platform.win32.Advapi32Util.registryGetStringValue(hive, "SOFTWARE\\Microsoft\\Windows\\CurrentVersion\\App Paths\\$exe", "").trim('"'))
                }
                for (root in listOf(pf86, pf)) versioned("$root\\Microsoft\\EdgeWebView\\Application", "msedgewebview2.exe")
            } else listOf(
                "/usr/bin/microsoft-edge", "/usr/bin/microsoft-edge-stable", "/usr/bin/google-chrome",
                "/usr/bin/google-chrome-stable", "/usr/bin/chromium", "/usr/bin/chromium-browser", "/usr/bin/brave-browser",
            ).forEach(::add)
            val last = runCatching { File(lastFile.readText().trim()) }.getOrNull()?.takeIf { it.isFile }
            return listOfNotNull(last) + found.filter { it != last }
        }
        private val lastFile get() = File(Desk.dataDir, "browser.txt")
        @Volatile private var told = false

        private fun start(profile: String): Edge {
            val list = all()
            if (list.isEmpty()) {
                if (!told) { told = true; app.jam.desktop.shim.Notices.alert("Jam needs a browser engine",
                    "Jam signs in to Spotify and plays it through a Chromium browser running hidden in the background (Microsoft Edge, Google Chrome or Brave), and none was found on this PC.\n\nInstall Microsoft Edge (microsoft.com/edge) or Google Chrome, then open Jam again. It stays out of sight: Jam never shows its windows.") }
                throw IllegalStateException("no browser was found (Edge, Chrome, Brave, Vivaldi or Chromium)")
            }
            var error: Throwable? = null
            for (exe in list) {
                try { return launch(exe, profile).also { runCatching { lastFile.writeText(exe.path) } } }
                catch (t: Throwable) { error = t; Desk.log('W', "Edge", "$profile: ${exe.path} did not start: ${t.message}", null) }
            }
            throw IllegalStateException("no browser on this PC would start: ${error?.message}", error)
        }

        /** Brave plays protected audio (Spotify's) only once Widevine is allowed: allowed in Jam's profile. */
        private fun allowWidevine(exe: File, dir: File) {
            if (!exe.name.equals("brave.exe", true) && !exe.name.startsWith("brave")) return
            runCatching {
                val f = File(dir, "Local State")
                val o = runCatching { JSONObject(f.readText()) }.getOrDefault(JSONObject())
                val brave = o.optJSONObject("brave") ?: JSONObject().also { o.put("brave", it) }
                if (brave.optBoolean("widevine_opted_in")) return
                brave.put("widevine_opted_in", true)
                f.writeText(o.toString())
            }
        }

        private fun launch(exe: File, profile: String): Edge {
            val port = ServerSocket(0).use { it.localPort }
            val dir = profileDir(profile).apply { mkdirs() }
            allowWidevine(exe, dir)
            val headless = System.getProperty("jam.headless") != null || !Desk.isWindows && System.getenv("DISPLAY").isNullOrEmpty()
            val args = mutableListOf(
                exe.absolutePath,
                "--remote-debugging-port=$port",
                "--remote-allow-origins=*",
                "--user-data-dir=${dir.absolutePath}",
                "--no-first-run", "--no-default-browser-check", "--disable-sync", "--disable-extensions",
                "--autoplay-policy=no-user-gesture-required",
                // Scrollbars over the content, as on a phone (the app's pages are made for one).
                "--enable-features=OverlayScrollbar",
                // Out of sight is not paused: no throttling of the hidden windows' pages and timers.
                "--disable-background-timer-throttling", "--disable-backgrounding-occluded-windows", "--disable-renderer-backgrounding",
                "--disable-features=CalculateNativeWinOcclusion,IntensiveWakeUpThrottling,msEdgeSidebarV2,msHubApps,EdgeCollections,msUndersideButton,msShowFirstRunPage,Translate,msEdgeShopping,msImplicitSignin",
                "--window-position=-32000,-32000", "--window-size=1280,800",
                "--hide-crash-restore-bubble", "--noerrdialogs", "--disable-session-crashed-bubble",
                // Never the last run's tabs back, never a browser of its own (Chrome's "continue
                // running in the background").
                "--disable-background-mode", "--no-service-autorun",
                "about:blank",
            )
            if (headless) args.add(1, "--headless=new")
            val log = File(Desk.dataDir, "browser-$profile.log")
            val process = ProcessBuilder(args).redirectErrorStream(true).redirectOutput(log).start()
            val end = System.currentTimeMillis() + 30_000
            while (System.currentTimeMillis() < end) {
                if (!process.isAlive) throw IllegalStateException("the browser closed at once (see ${log.name})")
                val up = runCatching { Cdp.http.newCall(Request.Builder().url("http://127.0.0.1:$port/json/version").build()).execute().use { it.isSuccessful } }.getOrDefault(false)
                if (up) {
                    HiddenWindows.hide(process)
                    // The first window (about:blank) is not a page of the app: closed once a page of ours exists.
                    return Edge(profile, process, port).also { Desk.log('I', "Edge", "$profile: ${it.version} on port $port", null) }
                }
                Thread.sleep(200)
            }
            process.destroy(); throw IllegalStateException("the browser did not open its DevTools port")
        }

        init { Runtime.getRuntime().addShutdownHook(Thread { stopAll() }) }
    }
}
