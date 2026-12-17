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
class Edge private constructor(val profile: String, private val process: Process?, val port: Int, /** The browser it runs (null: not known). */ val exe: File? = null) {
    /** The browser's own process: often not the one started (Edge's launcher starts it and leaves). */
    @Volatile private var realPid: Long = process?.pid() ?: 0L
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
                if (info.optString("type") == "page") { process?.let(HiddenWindows::hide); HiddenWindows.track(realPid); Pages.popup(this, info) }
            }
        }
        browser.fire("Target.setDiscoverTargets", json("discover" to true))
        // The browser's real process (it may not be the one started), for hiding its windows.
        runCatching {
            browser.callSync("SystemInfo.getProcessInfo", JSONObject()).optJSONArray("processInfo")?.let { list ->
                for (i in 0 until list.length()) list.getJSONObject(i).takeIf { it.optString("type") == "browser" }?.let { realPid = it.optLong("id"); HiddenWindows.track(realPid) }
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

    val alive: Boolean get() = process?.isAlive == true || ProcessHandle.of(realPid).map { it.isAlive }.orElse(false)

    /** A new page (a tab in its own hidden window), ready to drive. */
    fun newTarget(): String {
        val r = browser.callSync("Target.createTarget", json("url" to "about:blank", "newWindow" to true, "background" to true))
        process?.let(HiddenWindows::hide); HiddenWindows.track(realPid)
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
        runCatching { process?.waitFor(3, TimeUnit.SECONDS) }
        runCatching { process?.toHandle()?.descendants()?.forEach { it.destroy() } }
        runCatching { process?.destroy() }
        runCatching { ProcessHandle.of(realPid).ifPresent { h -> h.descendants().forEach { it.destroy() }; h.destroy() } }
    }

    companion object {
        private val running = ConcurrentHashMap<String, Edge>()
        private val starting = ConcurrentHashMap<String, Any>()
        const val DEFAULT = "Default"

        fun profileDir(profile: String): File = File(Desk.dataDir, "web/" + profile.replace(Regex("[^A-Za-z0-9._-]"), "_"))
        /**
         * The folder [exe] keeps [profile] in: Edge and Chrome share Jam's usual one (as before); any other
         * browser has its own (a profile written by a newer browser is refused by an older one).
         */
        private fun dirFor(exe: File, profile: String): File {
            val family = exe.nameWithoutExtension.lowercase()
            val main = profileDir(profile)
            // The usual folder is the browser's that used it last (or anyone's while it is new): a profile
            // written by one browser is not given to another (it may refuse it, or ask about it).
            val owner = lastBrowserOf(main)?.nameWithoutExtension?.lowercase()
            return if (owner == null || owner == family) main
            else File(Desk.dataDir, "web-$family/" + profile.replace(Regex("[^A-Za-z0-9._-]"), "_"))
        }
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
            } else listOf(
                "/usr/bin/microsoft-edge", "/usr/bin/microsoft-edge-stable", "/usr/bin/google-chrome",
                "/usr/bin/google-chrome-stable", "/usr/bin/chromium", "/usr/bin/chromium-browser", "/usr/bin/brave-browser",
            ).forEach(::add)
            // In this order always: an Edge or Chrome installed later is used again (Spotify gives the
            // leftover Edge core and the others no audio licences on some PCs).
            val bad = unlicensed()
            return found.filter { it.path.lowercase() !in bad } + found.filter { it.path.lowercase() in bad }
        }
        private val lastFile get() = File(Desk.dataDir, "browser.txt")

        /** The browser that last ran on [dir] (Chromium writes it down), or null. */
        private fun lastBrowserOf(dir: File): File? = runCatching {
            val raw = File(dir, "Last Browser").readBytes()
            String(raw, if (raw.size > 1 && raw[1] == 0.toByte()) Charsets.UTF_16LE else Charsets.UTF_8).trim('\u0000', ' ', '\r', '\n')
        }.getOrNull()?.takeIf { it.isNotEmpty() }?.let(::File)

        // ---- Spotify's audio licences: a browser Spotify refuses them to is left for the next one.
        private val unlicensedFile get() = File(Desk.dataDir, "browser-no-licences.txt")
        private fun unlicensed(): Set<String> = runCatching { unlicensedFile.readLines().map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet() }.getOrDefault(emptySet())
        private val carryFile get() = File(Desk.dataDir, "carry-cookies.json")
        @Volatile private var switching = false

        /**
         * Spotify refused the audio licences to the browser [profile] runs in: it is marked, and when
         * another browser is on the PC Jam starts again on it, the sign-in carried over (its cookies).
         * Returns the next browser's name, or null when there is none to try.
         */
        fun noLicences(profile: String = DEFAULT): String? {
            if (switching) return "another browser"
            val e = running[profile] ?: return null
            val exe = e.exe ?: runCatching { File(lastFile.readText().trim()) }.getOrNull() ?: return null
            // Its other versions too (Edge's core keeps two side by side): Spotify answers them alike.
            val family = exe.absoluteFile.parentFile?.parentFile
            val bad = unlicensed() + exe.path.lowercase() + all().filter { family != null && it.name.equals(exe.name, true) && it.absoluteFile.parentFile?.parentFile == family }.map { it.path.lowercase() }
            runCatching { unlicensedFile.writeText(bad.joinToString("\n")) }
            val next = all().firstOrNull { it.path.lowercase() !in bad && !it.name.startsWith("msedgewebview2", true) } ?: return null
            switching = true
            runCatching { carryFile.writeText(e.cookies().toString()) }
            Desk.log('W', "Edge", "$profile: Spotify refuses audio licences to ${exe.path}: Jam starts again on ${next.path}", null)
            return when (next.nameWithoutExtension.lowercase()) { "brave" -> "Brave"; "chrome" -> "Google Chrome"; "msedge" -> "Microsoft Edge"; "vivaldi" -> "Vivaldi"; else -> next.nameWithoutExtension }
        }

        /** Cookies carried over from the browser before (a switch after refused licences): set once. */
        private fun carryCookies(e: Edge) {
            val f = carryFile.takeIf { it.isFile } ?: return
            runCatching {
                val list = JSONArray(f.readText()); val out = JSONArray()
                for (i in 0 until list.length()) list.getJSONObject(i).let { c ->
                    out.put(JSONObject().apply { for (k in listOf("name", "value", "domain", "path", "secure", "httpOnly", "sameSite")) if (c.has(k)) put(k, c.get(k))
                        c.optDouble("expires", -1.0).takeIf { it > 0 }?.let { put("expires", it) } })
                }
                e.setCookies(out)
                Desk.log('I', "Edge", "${e.profile}: ${out.length()} cookies carried over from the browser before", null)
            }.onFailure { Desk.log('W', "Edge", "carrying cookies: $it", null) }
            f.delete()
        }

        /** Brave keeps Widevine in its own data: the PC's Brave already has it, so it is not downloaded again. */
        private fun copyWidevine(exe: File, dir: File) {
            if (!exe.name.startsWith("brave", true) || File(dir, "WidevineCdm").isDirectory) return
            val mine = File(System.getenv("LOCALAPPDATA").orEmpty(), "BraveSoftware\\Brave-Browser\\User Data\\WidevineCdm")
            if (mine.isDirectory) runCatching { mine.copyRecursively(File(dir, "WidevineCdm"), overwrite = false) }
        }
        @Volatile private var told = false

        private fun start(profile: String): Edge {
            val list = all()
            if (list.isEmpty()) {
                if (!told) { told = true; app.jam.desktop.shim.Notices.alert("Jam needs a browser engine",
                    "Jam signs in to Spotify and plays it through a Chromium browser running hidden in the background (Microsoft Edge, Google Chrome or Brave), and none was found on this PC.\n\nInstall Microsoft Edge (microsoft.com/edge) or Google Chrome, then open Jam again. It stays out of sight: Jam never shows its windows.") }
                throw IllegalStateException("no browser was found (Edge, Chrome, Brave, Vivaldi or Chromium)")
            }
            policies()
            for (d in (listOf(profileDir(profile)) + list.map { dirFor(it, profile) }).distinct()) leftover(profile, d)?.let { return it }
            var error: Throwable? = null
            for (exe in list) {
                val dir = dirFor(exe, profile)
                try { return launch(exe, profile, dir).also { runCatching { lastFile.writeText(exe.path) }; carryCookies(it) } }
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
                if (brave.optBoolean("widevine_opted_in")) return@runCatching
                brave.put("widevine_opted_in", true)
                f.writeText(o.toString())
            }
            runCatching {
                val f = File(dir, "Default/Preferences").apply { parentFile.mkdirs() }
                val o = runCatching { JSONObject(f.readText()) }.getOrDefault(JSONObject())
                val brave = o.optJSONObject("brave") ?: JSONObject().also { o.put("brave", it) }
                brave.put("widevine_opted_in", true)
                // Shields down in Jam's own profile: Spotify's page is left as it is (ads included: a free
                // account's ads must play out, or its player waits on them).
                val profilePrefs = o.optJSONObject("profile") ?: JSONObject().also { o.put("profile", it) }
                val defaults = profilePrefs.optJSONObject("default_content_setting_values") ?: JSONObject().also { profilePrefs.put("default_content_setting_values", it) }
                defaults.put("braveShields", 2)
                f.writeText(o.toString())
            }
        }

        /** True when a running browser has the folder (its lockfile cannot be removed). */
        private fun held(dir: File): Boolean = Desk.isWindows && File(dir, "lockfile").let { it.exists() && !it.delete() }

        private fun launch(exe: File, profile: String, dir: File): Edge {
            val port = ServerSocket(0).use { it.localPort }
            dir.mkdirs()
            // A browser holds the folder and Jam cannot drive it (no DevTools port): closed, or every new
            // browser would only hand over to it and close at once.
            if (held(dir)) { closeHolders(dir, "it holds the folder without a DevTools port"); Thread.sleep(800) }
            allowWidevine(exe, dir); copyWidevine(exe, dir)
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
            val started = System.currentTimeMillis()
            val process = ProcessBuilder(args).redirectErrorStream(true).redirectOutput(log).start()
            val end = started + 30_000
            var gone = 0L
            while (System.currentTimeMillis() < end) {
                // Our port, or the one the browser wrote down (a launcher that handed over to the real
                // browser, which keeps the arguments).
                val ports = listOfNotNull(port, activePort(dir, started))
                ports.firstOrNull(::answers)?.let { p ->
                    HiddenWindows.hide(process)
                    return Edge(profile, process, p, exe).also { Desk.log('I', "Edge", "$profile: ${it.version} on port $p (${exe.name})", null) }
                }
                if (!process.isAlive) {
                    if (gone == 0L) gone = System.currentTimeMillis()
                    // Gone and nothing answering after a while: it did not start (or handed over to a
                    // browser that is not Jam's).
                    if (System.currentTimeMillis() - gone > 8_000) {
                        closeHolders(dir, "it was started from ${exe.name} without the DevTools port")
                        throw IllegalStateException("the browser closed at once (code ${runCatching { process.exitValue() }.getOrNull()}; see ${log.name})")
                    }
                }
                Thread.sleep(200)
            }
            process.destroy(); throw IllegalStateException("the browser did not open its DevTools port")
        }

        /** Processes whose command line names [dir] (the browser and its helpers), with that command line. */
        private fun holders(dir: File): List<Pair<Long, String>> {
            if (!Desk.isWindows) return emptyList()
            return runCatching {
                val p = ProcessBuilder("powershell", "-NoProfile", "-NonInteractive", "-Command",
                    "Get-CimInstance Win32_Process | Where-Object { \$_.CommandLine -like '*--user-data-dir=*' } | ForEach-Object { [string]\$_.ProcessId + [char]9 + \$_.CommandLine }")
                    .redirectErrorStream(true).start()
                val out = p.inputStream.bufferedReader().readText()
                p.waitFor(20, TimeUnit.SECONDS)
                out.lines().mapNotNull { l ->
                    val pid = l.substringBefore('\t').trim().toLongOrNull() ?: return@mapNotNull null
                    val cmd = l.substringAfter('\t')
                    if (cmd.contains(dir.absolutePath, ignoreCase = true)) pid to cmd else null
                }
            }.getOrDefault(emptyList())
        }
        private fun closeHolders(dir: File, why: String) {
            val found = holders(dir)
            found.firstOrNull { !it.second.contains("--type=") }?.let { Desk.log('W', "Edge", "closing the browser on ${dir.name} ($why): pid ${it.first}: ${it.second.take(600)}", null) }
            for ((pid, _) in found) runCatching { ProcessHandle.of(pid).ifPresent { it.destroyForcibly() } }
            if (found.isNotEmpty()) { val end = System.currentTimeMillis() + 5_000; while (held(dir) && System.currentTimeMillis() < end) Thread.sleep(200) }
        }
        /** Browser policies that turn DevTools off (some "debloat" tools set them): logged, they explain a refusal. */
        @Volatile private var policiesLogged = false
        private fun policies() {
            if (policiesLogged || !Desk.isWindows) return
            policiesLogged = true
            for (hive in listOf(com.sun.jna.platform.win32.WinReg.HKEY_LOCAL_MACHINE, com.sun.jna.platform.win32.WinReg.HKEY_CURRENT_USER))
                for (key in listOf("Microsoft\\Edge", "Google\\Chrome", "BraveSoftware\\Brave"))
                    for (v in listOf("DeveloperToolsAvailability", "RemoteDebuggingAllowed")) runCatching {
                        val value = com.sun.jna.platform.win32.Advapi32Util.registryGetIntValue(hive, "SOFTWARE\\Policies\\$key", v)
                        Desk.log('W', "Edge", "policy $key $v = $value", null)
                    }
        }

        private fun answers(p: Int) = runCatching { Cdp.http.newCall(Request.Builder().url("http://127.0.0.1:$p/json/version").build()).execute().use { it.isSuccessful } }.getOrDefault(false)
        /** The port in the profile's DevToolsActivePort file (written by a browser running with remote debugging). */
        private fun activePort(dir: File, since: Long = 0): Int? = File(dir, "DevToolsActivePort").takeIf { it.isFile && it.lastModified() >= since - 2_000 }
            ?.let { runCatching { it.readLines().firstOrNull()?.trim()?.toInt() }.getOrNull() }

        /**
         * A browser still running on [dir] from an earlier Jam (one that closed without it, or a launcher's
         * hand-over): used as it is. A new one on the same folder would only hand over to it and close.
         */
        private fun leftover(profile: String, dir: File): Edge? {
            val p = activePort(dir) ?: return null
            if (!answers(p)) return null
            val exe = lastBrowserOf(dir)
            if (exe != null && unlicensed().contains(exe.path.lowercase())) {
                closeHolders(dir, "Spotify gives it no audio licences"); return null
            }
            return Edge(profile, null, p, exe).also { Desk.log('I', "Edge", "$profile: reusing the browser left running (${it.version} on port $p)", null) }
        }

        init { Runtime.getRuntime().addShutdownHook(Thread { stopAll() }) }
    }
}
