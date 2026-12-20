package com.streamy.app

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import java.io.File

/**
 * The "Hard rules" in AGENTS.md that a file on disk can decide, as tests instead of prose.
 * Each test reads the real config, so a failure names the rule and the file that broke it.
 * Rules about judgement, history or environment (which docs to read, why a protocol quirk
 * exists, how to run lint) stay in AGENTS.md: nothing here can check those.
 *
 * These files are not Gradle inputs of the test task. After editing only one of them,
 * `testDebugUnitTest` can be UP-TO-DATE and re-serve the previous result: use --rerun-tasks
 * locally, same as when counting tests. CI always runs cold.
 *
 * Working directory is the app module under Gradle's unit-test task.
 */
class RepoRulesTest {
    private val module = File(".").canonicalFile.also { check(it.name == "app") { "cwd ${it.path}" } }
    private val root = module.parentFile!!
    private fun src(path: String) = File(module, "src/$path").readText()
    private fun sources(dir: String): List<File> = File(module, "src/$dir").walkTopDown().filter { it.extension == "kt" }.toList()

    /** CI must install the NDK/CMake the Gradle build asks for; a mismatch fails the build on CI only. */
    @Test
    fun `ci toolchain versions match build gradle kts`() {
        val ci = File(root, ".github/workflows/android.yml").readText()
        val gradle = File(module, "build.gradle.kts").readText()
        val ndk = Regex("""ndkVersion\s*=\s*"([^"]+)"""").find(gradle)!!.groupValues[1]
        val cmake = Regex("""version\s*=\s*"([^"]+)"""").find(gradle)!!.groupValues[1]
        assertWithMessage("NDK_VERSION in android.yml").that(ci).contains("NDK_VERSION: \"$ndk\"")
        assertWithMessage("CMAKE_VERSION in android.yml").that(ci).contains("CMAKE_VERSION: \"$cmake\"")
    }

    /** The LGPL (LAME) and MIT/Apache-2.0 (DeepFilterNet) notices must ship in the APK.
     *  A missing file is a licence breach. */
    @Test
    fun `licence notice resources exist`() {
        val raw = File(module, "src/main/res/raw").list()!!.toSet()
        assertThat(raw).containsAtLeast("lame_notice.txt", "deepfilternet_notice.txt")
    }

    /** Play builds never self-update (Play policy). */
    @Test
    fun `play build strips self update`() {
        val manifest = src("play/AndroidManifest.xml")
        assertThat(manifest).contains("android.permission.REQUEST_INSTALL_PACKAGES")
        assertThat(manifest).contains("tools:node=\"remove\"")
        val gradle = File(module, "build.gradle.kts").readText()
        val playBlock = gradle.substringAfter("create(\"play\")").substringBefore("\n    }")
        assertThat(playBlock).contains("IN_APP_UPDATE\", \"false\"")
    }

    /** Cleartext HTTP is off for release; on only in the debug overlay (LAN dev servers). */
    @Test
    fun `cleartext http is debug only`() {
        assertThat(src("main/res/xml/network_security_config.xml"))
            .contains("cleartextTrafficPermitted=\"false\"")
        assertThat(src("main/AndroidManifest.xml")).doesNotContain("usesCleartextTraffic=\"true\"")
        assertThat(src("play/AndroidManifest.xml")).doesNotContain("usesCleartextTraffic")
        assertThat(src("debug/AndroidManifest.xml")).contains("usesCleartextTraffic=\"true\"")
    }

    /** Indonesian is a full translation. Lint already fails the build on a string missing
     *  from values-in (MissingTranslation is an Error, measured). It does not flag the reverse:
     *  a stale or misspelled name in values-in that values/ never declared. That is this test. */
    @Test
    fun `indonesian strings have full parity`() {
        val names = { p: String ->
            Regex("""<string name="([^"]+)"""").findAll(src(p)).map { it.groupValues[1] }.toSet()
        }
        val en = names("main/res/values/strings.xml")
        val id = names("main/res/values-in/strings.xml")
        assertWithMessage("in values-in but not values").that(id - en).isEmpty()
    }

    /** Control bytes make grep treat a .kt file as binary and skip it. Happened once. */
    @Test
    fun `kotlin sources are greppable`() {
        val bad = Regex("""[\x00-\x08\x0B\x0C\x0E-\x1F]""")
        val offenders = (sources("main") + sources("test") + sources("androidTest"))
            .filter { bad.containsMatchIn(it.readText()) }.map { it.path }
        assertThat(offenders).isEmpty()
    }

    /** HttpURLConnection is only the HTTPS updater; title updates go over a raw socket because
     *  release forbids cleartext for that stack. */
    @Test
    fun `only the update checker uses http url connection`() {
        val users = File(module, "src/main/java/com/streamy/app/net").walkTopDown()
            .filter { it.extension == "kt" && it.readText().contains("import java.net.HttpURLConnection") }
            .map { it.name }.toList()
        assertThat(users).containsExactly("UpdateChecker.kt")
    }

    /** AAC is UI-disabled pending a re-verification against a real DNAS2. */
    @Test
    fun `aac is disabled at every bitrate chooser call site`() {
        val call = Regex("""(?<!fun )BitrateChooser\(""")
        // Args run to the matching ')': call sites span many lines.
        fun argsOf(text: String, open: Int): String {
            var depth = 0
            for (i in open until text.length) {
                when (text[i]) { '(' -> depth++; ')' -> { depth--; if (depth == 0) return text.substring(open, i) } }
            }
            return text.substring(open)
        }
        val callSites = sources("main/java/com/streamy/app/ui").flatMap { f ->
            val text = f.readText()
            call.findAll(text).map { f.name to argsOf(text, it.range.first + "BitrateChooser".length) }.toList()
        }
        assertWithMessage("expected BitrateChooser call sites").that(callSites).isNotEmpty()
        assertWithMessage("BitrateChooser call sites without allowAac = false")
            .that(callSites.filter { !it.second.contains("allowAac = false") }.map { it.first }).isEmpty()
    }

    /** A stream or recording cannot resume after a process kill, so services are START_NOT_STICKY.
     *  Scoped to each onStartCommand body: START_NOT_STICKY contains START_STICKY as a substring. */
    @Test
    fun `services are not sticky`() {
        val services = sources("main/java/com/streamy/app/service")
            .filter { it.readText().contains("override fun onStartCommand") }
        assertThat(services.map { it.name }).containsAtLeast("StreamService.kt", "RecordService.kt")
        services.forEach { f ->
            val body = f.readText().substringAfter("override fun onStartCommand").substringBefore("\n    }")
            val returns = Regex("""return (START_\w+)""").findAll(body).map { it.groupValues[1] }.toList()
            // Two legitimate returns (null-intent guard + fall-through): every one must be NOT_STICKY.
            assertWithMessage("${f.name} onStartCommand returns").that(returns).isNotEmpty()
            assertWithMessage("${f.name} onStartCommand returns").that(returns.none { it != "START_NOT_STICKY" }).isTrue()
            // A bare `return` or a sticky constant spelled indirectly would dodge the regex.
            assertWithMessage("${f.name} onStartCommand return count").that(Regex("""\breturn\b""").findAll(body).count())
                .isEqualTo(returns.size)
        }
    }

    /** applicationId and namespace: the Play listing, the update.json URL check and the JNI
     *  method signatures all key off these two strings. */
    @Test
    fun `app identity is pinned`() {
        val gradle = File(module, "build.gradle.kts").readText()
        assertThat(gradle).contains("namespace = \"com.streamy.app\"")
        assertThat(gradle).contains("applicationId = \"dev.pages.streamy\"")
    }

    /** The release keystore is gitignored so it can sit in the repo root without being staged. */
    @Test
    fun `release keystore is gitignored`() {
        assertThat(File(root, ".gitignore").readLines().map { it.trim() }).contains("streamy-release.jks")
    }

    /** Two test gates. JVM live tests read env vars and
     *  must never learn about local.properties (that file holds the release keystore password
     *  too). The instrumented test reads BuildConfig.TEST_* (filled from local.properties by the
     *  debug build type) and must never read the env: a device has no shell to set it. */
    @Test
    fun `live tests use env vars and the instrumented test uses build config`() {
        val jvmLive = sources("test/java/com/streamy/app/net")
            .filter { it.name.endsWith("LiveTest.kt") || it.name == "ListenProbeTest.kt" }
        assertWithMessage("expected JVM live tests").that(jvmLive.map { it.name })
            .containsAtLeast("UvoxClientLiveTest.kt", "ListenProbeTest.kt")
        jvmLive.forEach { f ->
            val text = f.readText()
            assertWithMessage("${f.name} reads STREAMY_* env vars").that(text).contains("System.getenv(\"STREAMY_")
            assertWithMessage("${f.name} must not read local.properties").that(text).doesNotContain("local.properties")
        }
        val instrumented = File(module, "src/androidTest/java/com/streamy/app/IntegrationTest.kt").readText()
        assertThat(instrumented).contains("BuildConfig.TEST_HOST")
        assertThat(instrumented).doesNotContain("System.getenv")
    }

    /** Release is not minified (no mapping.txt). proguard-rules.pro holds the JNI keep rules for
     *  when that flips; pin both halves so flipping minify without the keeps fails here first. */
    @Test
    fun `release is unminified and the jni keep rules are in place`() {
        val gradle = File(module, "build.gradle.kts").readText()
        // Bounded by the next build type: the release block has nested `signingConfig { }` braces.
        val release = gradle.substringAfter("\n        release {").substringBefore("\n        create(\"play\")")
        assertWithMessage("release block").that(release).contains("isMinifyEnabled = false")
        assertThat(gradle).doesNotContain("isMinifyEnabled = true")
        val keeps = File(module, "proguard-rules.pro").readText()
        assertThat(keeps).contains("native <methods>;")
        assertThat(keeps).contains("class com.streamy.app.audio.Mp3Encoder")
        assertThat(keeps).contains("class com.streamy.app.audio.DeepFilterDenoiser")
        assertThat(keeps).contains("class com.rikorose.deepfilternet.NativeDeepFilterNet")
    }

    /** UI goes through ServiceController, never sockets. A java.net import in ui/ is a socket in
     *  the UI; a net/ client import is the same by proxy. UpdateChecker is allowed: HTTPS, no
     *  stream state. */
    @Test
    fun `ui never imports sockets or source clients`() {
        val banned = Regex("""^import (java\.net\.|com\.streamy\.app\.net\.(?!UpdateChecker))""", RegexOption.MULTILINE)
        val offenders = sources("main/java/com/streamy/app/ui")
            .flatMap { f -> banned.findAll(f.readText()).map { "${f.name}: ${it.value.trim()}" } }.toList()
        assertWithMessage("socket or source-client imports under ui/").that(offenders).isEmpty()
    }

    /** No hard-coded user-facing strings in Compose screens. Pinned to Text() whose first
     *  argument is a string literal with no `$`: the shape that renders words to the screen.
     *  Templates ("$index") are numbers, animation labels and the format placeholders (djlogin,
     *  /stream) are not Text() calls; none of those are matched. */
    @Test
    fun `compose screens have no hard coded text`() {
        val literal = Regex("""\bText\(\s*"[^"$]*"\s*[,)]""")
        val offenders = sources("main/java/com/streamy/app/ui")
            .flatMap { f -> literal.findAll(f.readText()).map { "${f.name}: ${it.value.trim()}" } }.toList()
        assertWithMessage("Text() with a string literal under ui/").that(offenders).isEmpty()
    }
}
