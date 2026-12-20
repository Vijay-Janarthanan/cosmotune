package com.cosmotune

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The README's download links point at `releases/latest/download/<name>`, which only works for a file the Release
 * workflow actually publishes under that exact name. This reads `.github/workflows/release.yml` the way the jobs build
 * names (the `dist/...` copies, `$abi` from the Android splits, `$arch` from the macOS matrix, and the publish job's
 * rule that drops the version from `Cosmotune-<version>-<platform>-...`) and checks every README link against it. It
 * also keeps the Windows jar checks for the native libraries in both workflows, the signing-secret check and the
 * release body taken from `docs/releases/<version>.md`.
 */
class ReleaseWorkflowTest {

    private val root: File = generateSequence(File("").absoluteFile) { it.parentFile }
        .first { File(it, "settings.gradle.kts").isFile }

    private fun read(path: String) = File(root, path).readText()

    private val release = read(".github/workflows/release.yml")

    private fun abis(module: String): List<String> {
        val include = Regex("""include\(([^)]*)\)""").find(read("$module/build.gradle.kts").substringAfter("splits {"))
            ?: error("no ABI splits in $module")
        return Regex("\"([^\"]+)\"").findAll(include.groupValues[1]).map { it.groupValues[1] }.toList() + "universal"
    }

    /** Every file name the workflow writes into a `dist` folder, with the version left as `$v`. */
    private fun published(): Set<String> {
        val text = release.replace("\${{ steps.version.outputs.value }}", "\$v")
        val arches = Regex("""arch: (\S+)""").findAll(text).map { it.groupValues[1] }.toList()
        val abis = (abis("app") + abis("tv")).distinct()
        val raw = Regex("""dist/((?:Cosmotune)[A-Za-z]*[-.][^"\s`]+)""").findAll(text).map { it.groupValues[1] }.toSet()
        val expanded = raw.flatMap { name ->
            when {
                "\$abi" in name -> abis.map { name.replace("\$abi", it) }
                "\$arch" in name -> arches.map { name.replace("\$arch", it) }
                else -> listOf(name)
            }
        }.toMutableSet()
        // The publish job's stable names: Cosmotune-<version>-(android|windows|linux|macos)-rest -> Cosmotune-<platform>-rest.
        assertTrue("""s/^Cosmotune-.*-(android|windows|linux|macos)-/Cosmotune-\1-/""" in release, "the stable-name rule changed")
        expanded += expanded.mapNotNull { name ->
            Regex("""^Cosmotune-\${'$'}v-(android|windows|linux|macos)-(.+)$""").find(name)
                ?.let { "Cosmotune-${it.groupValues[1]}-${it.groupValues[2]}" }
        }
        return expanded
    }

    @Test
    fun theReleaseNoLongerBuildsForIntelMacs() {
        val published = published()
        assertTrue(published.none { "macos-x64" in it }, "the release still publishes an Intel Mac build: $published")
        assertTrue("macos-15-intel" !in read(".github/workflows/release.yml"))
    }

    @Test
    fun everyReadmeDownloadLinkIsAFileTheReleasePublishes() {
        val links = Regex("""releases/latest/download/([^)\s"]+)""").findAll(read("README.md"))
            .map { it.groupValues[1] }.toSet()
        assertTrue(links.size >= 15, "expected the phone, watch, TV, desktop and browser links, found $links")
        // One download per desktop platform: the installer, the Apple silicon disk image (no Intel Mac build after 1.0.43), the
        // AppImage (the msi and the macOS zip are update files).
        assertEquals(
            setOf("Cosmotune-windows-x64-setup.exe", "Cosmotune-macos-arm64.dmg", "Cosmotune-linux-x86_64.AppImage"),
            links.filter { Regex("-(windows|macos|linux)-").containsMatchIn(it) }.toSet(),
        )
        val published = published()
        assertEquals(emptySet(), links - published, "README links the Release workflow does not publish")
        for (name in listOf("CosmotuneWear.apk", "CosmotuneTV-android-universal.apk", "Cosmotune-helper-chrome.zip",
            "Cosmotune-helper-firefox.zip", "Cosmotune-web.zip")) {
            assertTrue(name in links, "README should offer $name")
        }
    }

    @Test
    fun bothWorkflowsRequireTheWindowsNativeLibrariesInTheJar() {
        for (workflow in listOf(".github/workflows/release.yml", ".github/workflows/check.yml")) {
            val text = read(workflow)
            for (library in listOf("cosmotune_analysis.dll", "cosmotune_smtc.dll", "cosmotune_window.dll")) {
                assertTrue("grep -q 'native/$library'" in text, "$workflow does not check $library")
            }
        }
    }

    /**
     * The in-app update dialogs show the GitHub release body, so the Publish job must use `docs/releases/<version>.md`
     * of the tagged commit when it exists (GitHub's generated notes only when it does not), with the notes' relative
     * links made absolute. The workflow cannot run here, so this pins the wiring and checks that the current version's
     * notes exist and that every relative link in them is one the rewrite covers and points at a file that exists.
     */
    @Test
    fun thePublishJobUsesTheNotesFileForTheTagAsTheReleaseBody() {
        val job = release.substringAfter("\n  release:")
        val checkout = job.indexOf("name: Check out the release notes")
        val choose = job.indexOf("name: Choose the release body")
        val stable = job.indexOf("name: Add file names that stay the same from one version to the next")
        val publish = job.indexOf("name: Publish the release")
        assertTrue(checkout >= 0 && choose > checkout && stable >= 0 && publish > choose && publish > stable,
            "the Publish job must check out the notes, choose the body and keep the stable names before publishing")

        val checkoutStep = job.substring(checkout, job.indexOf("\n      - ", checkout))
        for (line in listOf("uses: actions/checkout@v4", "path: notes", "sparse-checkout: docs/releases", "persist-credentials: false")) {
            assertTrue(line in checkoutStep, "the notes checkout lost `$line`")
        }
        val chooseStep = job.substring(choose, publish)
        for (line in listOf("id: notes", "TAG: \${{ github.ref_name }}", "notes=\"notes/docs/releases/\${TAG#v}.md\"",
            "if [ -f \"\$notes\" ]; then", "echo \"path=\$RUNNER_TEMP/release-body.md\" >> \"\$GITHUB_OUTPUT\"",
            "echo \"generated=false\" >> \"\$GITHUB_OUTPUT\"", "echo \"generated=true\" >> \"\$GITHUB_OUTPUT\"")) {
            assertTrue(line in chooseStep, "the body step lost `$line`")
        }
        val rewrites = listOf("../../" to "", "../" to "docs/")
        for ((from, to) in rewrites) {
            val sed = "-e \"s#](${from.replace(".", "\\.")}#](\$base/$to#g\""
            assertTrue(sed in chooseStep, "the body step no longer rewrites `$from` links: $sed")
        }

        val publishStep = job.substring(publish)
        assertTrue("body_path: \${{ steps.notes.outputs.path }}" in publishStep, "the release body is not the notes file")
        assertTrue("generate_release_notes: \${{ steps.notes.outputs.generated == 'true' }}" in publishStep,
            "generated notes must only be the fallback")
        assertTrue("generate_release_notes: true" !in publishStep, "generated notes would be appended to the notes file")
        assertTrue("files: dist/*" in publishStep, "the release files are no longer published")

        val version = Regex("""cosmotuneVersionName"] = providers\.gradleProperty\("cosmotune\.version"\)\.getOrElse\("([^"]+)"\)""")
            .find(read("build.gradle.kts"))?.groupValues?.get(1) ?: error("No cosmotuneVersionName default in build.gradle.kts")
        val notes = File(root, "docs/releases/$version.md")
        assertTrue(notes.isFile, "docs/releases/$version.md is missing, so the $version release would get generated notes")
        val targets = Regex("""\]\(([^)\s]+)\)""").findAll(notes.readText()).map { it.groupValues[1] }
            .filterNot { it.startsWith("http://") || it.startsWith("https://") || it.startsWith("#") }
            .toList()
        assertTrue(targets.isNotEmpty(), "expected relative links in the notes")
        for (target in targets) {
            val (from, to) = rewrites.firstOrNull { target.startsWith(it.first) }
                ?: error("`$target` in the notes is relative but not ../ or ../../, so it breaks on the release page")
            val path = to + target.removePrefix(from).substringBefore('#')
            assertTrue(File(root, path).isFile, "`$target` in the notes points at $path, which does not exist")
        }
    }

    /**
     * The apps show only a release's `## Highlights` (see [ReleaseHighlights] and docs/releases/README.md), so the current
     * release must have them, and every notes file that has them must keep the format: one to five items, each naming a known
     * icon in its comment, a bold title of two to four words and one plain sentence after the dash, short enough (48 characters) for one phone line.
     */
    @Test
    fun theReleaseNotesLeadWithHighlightsTheAppsCanShow() {
        val version = Regex("""cosmotuneVersionName"] = providers\.gradleProperty\("cosmotune\.version"\)\.getOrElse\("([^"]+)"\)""")
            .find(read("build.gradle.kts"))?.groupValues?.get(1) ?: error("No cosmotuneVersionName default in build.gradle.kts")
        val current = File(root, "docs/releases/$version.md").readText()
        assertTrue(ReleaseHighlights.highlights(current) != null, "docs/releases/$version.md has no ## Highlights section")

        val item = Regex("""^- <!-- icon: ([a-z-]+) --> \*\*([^*]+)\*\* — (.+)$""")
        val checked = File(root, "docs/releases").listFiles { f -> f.name.matches(Regex("""\d+(\.\d+)+\.md""")) }.orEmpty().sortedBy { it.name }.mapNotNull { file ->
            val text = file.readText().replace("\r\n", "\n")
            val parsed = ReleaseHighlights.highlights(text) ?: return@mapNotNull null
            val name = file.name
            assertTrue(parsed.size in 1..ReleaseHighlights.MAX, "$name: ${parsed.size} highlights, expected 1 to ${ReleaseHighlights.MAX}")
            val raw = text.substringAfter("## Highlights").substringBefore("\n#").lines().filter { it.startsWith("- ") }
            assertEquals(parsed.size, raw.size, "$name: every Highlights line is one item")
            for (line in raw) {
                val match = item.matchEntire(line) ?: error("$name: `$line` is not `- <!-- icon: keyword --> **Title** — Sentence.`")
                val (icon, title, sentence) = match.destructured
                assertTrue(HighlightIcon.of(icon) != null, "$name: `$icon` is not a HighlightIcon keyword")
                assertTrue(title.trim().split(' ').filter(String::isNotBlank).size in 2..4, "$name: `$title` is not two to four words")
                assertTrue(sentence.endsWith(".") && sentence.length <= 48, "$name: `$sentence` is not one short sentence")
                assertTrue("](" !in sentence && "`" !in sentence && "**" !in sentence, "$name: `$sentence` carries Markdown")
            }
            name
        }
        assertTrue("$version.md" in checked && "1.0.17.md" in checked, "Highlights checked in $checked")
    }

    @Test
    fun theAndroidBuildJobsStopWhenASigningSecretIsMissing() {
        for ((start, end) in listOf("  android-phone:" to "\n  android-tv:", "  android-tv:" to "\n  android:\n")) {
            val job = release.substringAfter(start).substringBefore(end)
            val check = job.indexOf("The signing secrets are set")
            assertTrue(check >= 0 && check < job.indexOf("Build the signed"), "$start: no secret check before the signed build")
            for (secret in listOf("KEYSTORE_BASE64", "KEYSTORE_PASSWORD", "KEY_ALIAS", "KEY_PASSWORD")) {
                assertTrue("$secret: \${{ secrets.$secret }}" in job, "$start: $secret is not checked")
            }
        }
    }

    @Test
    fun theAndroidPackagesAreBuiltInParallelAndVerifiedTogether() {
        val verify = release.substringAfter("\n  android:\n").substringBefore("\n  web:")
        assertTrue("needs: [android-phone, android-tv]" in verify, "the verify job waits for both builds")
        assertTrue("needs: [tests, linux, windows, macos, android, web, webos]" in release,
            "publishing waits for tests, Android verification and the LG package")
        val lg = release.substringAfter("\n  webos:\n").substringBefore("\n  release:")
        assertTrue("node --test webos/test/*.test.cjs" in lg)
        assertTrue("ares-package --no-minify -o dist webos/app webos/service" in lg)
        assertTrue("name: webos-artifacts" in lg && "path: dist/Cosmotune-webOS.ipk" in lg)
        for (job in listOf("android-phone", "android-tv")) assertTrue("\n  $job:" in release, "$job is its own job")
        val handedOver = Regex("""name: (android-[a-z]+-build)""").findAll(release).map { it.groupValues[1] }.toSet()
        assertEquals(setOf("android-phone-build", "android-watch-build", "android-tv-build"), handedOver)
        // The publish job collects every artifact named *-artifacts: the hand-over artifacts must not match that.
        assertTrue(handedOver.none { it.endsWith("-artifacts") })
        for (script in listOf("verify-wear-packaging.py", "verify-tv-packaging.py", "verify-opencanvas-import.py")) {
            assertTrue(script in verify, "$script runs in the verify job, after both builds")
        }
    }
}
