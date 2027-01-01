package com.cosmotune.reading.ui

import com.cosmotune.manga.ui.ReadTextButton
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingPanel
import com.cosmotune.ui.components.NativeWindowFrame
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.dp
import com.cosmotune.reading.data.*
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import java.io.InputStream
import java.util.concurrent.CompletableFuture
import javafx.application.Platform
import javafx.concurrent.Worker
import javafx.embed.swing.JFXPanel
import javafx.scene.Scene
import javafx.scene.web.WebView
import javafx.scene.input.KeyCode
import javax.swing.SwingUtilities
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.apache.pdfbox.Loader
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.rendering.PDFRenderer
import org.apache.pdfbox.text.PDFTextStripper
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** The desktop's book page is a native view the window's taps do not cross; its tools keep their button. */
internal actual val readingCenterTap: Boolean = false

@Composable actual fun ReadingDocumentView(document: ReadingDocument, locator: ReadingLocator,
    preferences: ReadingPreferences, searchQuery: String, onLocatorChanged: (ReadingLocator) -> Unit,
    onError: (String) -> Unit, modifier: Modifier, onCenterTap: () -> Unit, control: ReadingPageControl?) {
    when (document) {
        is ReadingDocument.Pdf -> ReadingPdfView(document, locator, searchQuery, onLocatorChanged, onError, modifier, onCenterTap, preferences)
        is ReadingDocument.Epub -> DesktopReadingEpub(document, locator, preferences, searchQuery, onLocatorChanged, onError, modifier, control)
    }
}

@Composable private fun DesktopReadingEpub(document: ReadingDocument.Epub, locator: ReadingLocator,
    preferences: ReadingPreferences, searchQuery: String, onLocatorChanged: (ReadingLocator) -> Unit,
    onError: (String) -> Unit, modifier: Modifier, control: ReadingPageControl?) {
    val dark = isSystemInDarkTheme()
    val latestLocator by rememberUpdatedState(onLocatorChanged)
    val latestError by rememberUpdatedState(onError)
    val latestPrefs by rememberUpdatedState(preferences)
    val latestSearch by rememberUpdatedState(searchQuery)
    val latestDark by rememberUpdatedState(dark)
    val scope = rememberCoroutineScope()
    val controller = remember(document) { DesktopEpubController(document, control) }
    var ready by remember(controller) { mutableStateOf(false) }
    var loaded by remember(controller) { mutableStateOf(false) }
    var matches by remember(controller) { mutableStateOf(0) }
    var loadedHref by remember(controller) { mutableStateOf<String?>(null) }
    var lastEmitted by remember(controller) { mutableStateOf<ReadingLocator?>(null) }
    var requested by remember(controller) { mutableStateOf(locator) }
    DisposableEffect(controller) { onDispose { controller.close() } }
    DisposableEffect(controller, control) {
        control?.evaluator = { script -> if (!ready || !loaded) null else controller.fx { engine.executeScript(script) }?.toString()?.takeIf { it != "undefined" } }
        onDispose { control?.evaluator = null }
    }
    LaunchedEffect(controller) {
        try {
            controller.awaitReady()
            controller.fx {
                engine.loadWorker.stateProperty().addListener { _, _, state ->
                    if (state == Worker.State.SUCCEEDED) {
                        scope.launch {
                            val actual = controller.content.href(controller.engine.location)
                            loadedHref = actual?.substringBefore('#')
                            val desired = requested.resourceHref?.substringBefore('#') ?: document.spine.first().href
                            if (actual != null && desired != loadedHref) requested = ReadingLocator(actual)
                            loaded = false
                            controller.fx { engine.executeScript(ReadingEpubScripts.preferences(latestPrefs, latestDark, controller.content.origin)); engine.executeScript(ReadingEpubScripts.restore(requested)) }
                            delay(200)
                            if (actual == null || loadedHref != actual.substringBefore('#')) return@launch
                            controller.fx { engine.executeScript(ReadingEpubScripts.restore(requested)) }
                            ready = true
                            loaded = true
                            control?.loaded(loadedHref)
                            matches = (controller.fx { engine.executeScript(ReadingEpubScripts.search(latestSearch)) } as? Number)?.toInt() ?: 0
                        }
                    } else if (state == Worker.State.SCHEDULED) loaded = false
                    else if (state == Worker.State.FAILED) scope.launch { latestError("Cannot display this EPUB section") }
                }
                engine.locationProperty().addListener { _, _, location ->
                    val internal = controller.content.href(location)
                    if (location.isNotBlank() && internal == null) engine.loadWorker.cancel()
                    else if (internal != null && loaded) requested = ReadingLocator(internal)
                }
            }
            ready = true
        } catch (e: Exception) { latestError(e.message ?: "Cannot start desktop book reader") }
    }
    LaunchedEffect(controller, ready, locator) {
        if (!ready || locator == lastEmitted) return@LaunchedEffect
        requested = locator
        val href = locator.resourceHref?.substringBefore('#')?.takeIf { it in document.resources } ?: document.spine.first().href
        if (href != loadedHref) {
            loaded = false
            loadedHref = href
            controller.fx { engine.load(controller.content.url(locator.resourceHref?.takeIf { it.substringBefore('#') == href } ?: href)) }
        } else controller.fx { engine.executeScript(ReadingEpubScripts.restore(locator)) }
    }
    LaunchedEffect(controller, preferences, dark) { if (ready && loaded) controller.fx { engine.executeScript(ReadingEpubScripts.preferences(preferences, dark, controller.content.origin)); engine.executeScript(ReadingEpubScripts.restore(lastEmitted?.takeIf { it.resourceHref == loadedHref } ?: requested, reflow = true)) } }
    LaunchedEffect(controller, searchQuery) { if (ready && loadedHref != null) matches = (controller.fx { engine.executeScript(ReadingEpubScripts.search(searchQuery)) } as? Number)?.toInt() ?: 0 }
    LaunchedEffect(controller) {
        while (isActive) {
            delay(650)
            if (!ready || !loaded || loadedHref == null || control?.applyingMarks == true) continue
            val chapter = loadedHref
            runCatching {
                val result = controller.fx { engine.executeScript(ReadingEpubScripts.position)?.toString() }
                val values = Json.parseToJsonElement(result ?: "{}").jsonObject
                val currentHref = controller.content.href(controller.fx { engine.location })?.substringBefore('#') ?: return@runCatching
                if (!loaded || chapter != currentHref || chapter != loadedHref || control?.applyingMarks == true) return@runCatching
                val next = ReadingLocator(currentHref, values["progression"]?.jsonPrimitive?.doubleOrNull?.coerceIn(0.0, 1.0) ?: 0.0,
                    scrollOffset = values["scrollOffset"]?.jsonPrimitive?.doubleOrNull ?: 0.0,
                    textOffset = values["textOffset"]?.jsonPrimitive?.contentOrNull?.toIntOrNull(),
                    highlightId = values["highlightId"]?.jsonPrimitive?.contentOrNull)
                loadedHref = currentHref
                if (next != lastEmitted) { lastEmitted = next; latestLocator(next) }
            }
        }
    }
    Column(modifier) {
        if (searchQuery.isNotBlank()) Text("$matches matches in this section", Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.labelMedium)
        if (!preferences.scrollMode) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            ReadTextButton("Previous screen", { scope.launch { controller.fx { engine.executeScript(ReadingEpubScripts.page(false, preferences.slideTurn && !preferences.eInk, preferences.curlTurn && !preferences.eInk)) } } })
            ReadTextButton("Next screen", { scope.launch { controller.fx { engine.executeScript(ReadingEpubScripts.page(true, preferences.slideTurn && !preferences.eInk, preferences.curlTurn && !preferences.eInk)) } } })
        }
        NativeWindowFrame(Modifier.fillMaxSize()) { frame ->
            SwingPanel(factory = { controller.panel }, modifier = frame)
        }
    }
}

private class DesktopEpubController(document: ReadingDocument.Epub, private val control: ReadingPageControl?) : AutoCloseable {
    val server = ReadingEpubServer(document)
    val content get() = server.content
    val panel = JFXPanel()
    private val started = CompletableFuture<Unit>()
    lateinit var web: WebView
    val engine get() = web.engine
    init {
        Platform.setImplicitExit(false)
        Platform.runLater {
            try {
                web = WebView()
                web.isContextMenuEnabled = false
                web.engine.isJavaScriptEnabled = true // Sanitized content; only app executeScript calls run.
                web.engine.createPopupHandler = javafx.util.Callback { null }
                web.engine.setOnAlert { }
                web.engine.confirmHandler = javafx.util.Callback { false }
                // Page Down, Page Up, space and the side arrows turn a screen (a page of two columns sideways), as a page-turn pedal sends them.
                web.addEventFilter(javafx.scene.input.KeyEvent.ANY) { key ->
                    if (key.isShiftDown || key.isAltDown || key.isControlDown || key.isMetaDown) return@addEventFilter
                    control?.onReaderKey?.let { dispatch ->
                        val command = when (key.code) {
                            KeyCode.ENTER -> ReaderKey.TOOLS
                            KeyCode.LEFT -> ReaderKey.PREVIOUS
                            KeyCode.RIGHT -> ReaderKey.NEXT
                            KeyCode.UP, KeyCode.PAGE_UP -> ReaderKey.UP
                            KeyCode.DOWN, KeyCode.PAGE_DOWN, KeyCode.SPACE -> ReaderKey.DOWN
                            else -> return@addEventFilter
                        }
                        if (key.eventType == (if (command == ReaderKey.TOOLS) javafx.scene.input.KeyEvent.KEY_RELEASED
                            else javafx.scene.input.KeyEvent.KEY_PRESSED)) dispatch(command)
                        key.consume()
                        return@addEventFilter
                    }
                    if (key.eventType != javafx.scene.input.KeyEvent.KEY_PRESSED) return@addEventFilter
                    val forward = when (key.code) {
                        javafx.scene.input.KeyCode.PAGE_DOWN, javafx.scene.input.KeyCode.RIGHT, javafx.scene.input.KeyCode.SPACE -> true
                        javafx.scene.input.KeyCode.PAGE_UP, javafx.scene.input.KeyCode.LEFT -> false
                        else -> null
                    }
                    if (forward != null && !key.isShiftDown) { web.engine.executeScript(ReadingEpubScripts.page(forward, control?.slide == true, control?.curl == true)); key.consume() }
                }
                panel.scene = Scene(web)
                started.complete(Unit)
            } catch (e: Throwable) { started.completeExceptionally(e) }
        }
    }
    suspend fun awaitReady() = withContext(Dispatchers.IO) { started.get() }
    suspend fun <T> fx(action: DesktopEpubController.() -> T): T = suspendCancellableCoroutine { continuation ->
        Platform.runLater { if (continuation.isActive) try { continuation.resume(action()) } catch (e: Throwable) { continuation.resumeWithException(e) } }
    }
    override fun close() {
        server.close()
        Platform.runLater { if (::web.isInitialized) { engine.loadWorker.cancel(); engine.load(null); panel.scene = null } }
    }
}

internal actual fun openReadingPdf(file: File): ReadingPdfEngine = DesktopReadingPdf(file)
internal actual fun supportsReadingPdfSearch(): Boolean = true
/** The text of each page of [file], read by PDFBox. */
internal actual fun readingPdfText(file: File): List<String>? = Loader.loadPDF(file, org.apache.pdfbox.io.IOUtils.createTempFileOnlyStreamCache()).use { pdf ->
    val stripper = PDFTextStripper()
    (1..pdf.numberOfPages).map { page -> stripper.startPage = page; stripper.endPage = page; stripper.getText(pdf) }
}

internal class DesktopReadingPdf(file: File) : ReadingPdfEngine {
    private val pdf: PDDocument = Loader.loadPDF(file, org.apache.pdfbox.io.IOUtils.createTempFileOnlyStreamCache())
    private val renderer = PDFRenderer(pdf).apply { isSubsamplingAllowed = true }
    override val pageCount: Int = pdf.numberOfPages
    override val supportsSearch = supportsReadingPdfSearch()
    @Synchronized override fun render(page: Int, width: Int): ImageBitmap {
        val bounds = pdf.getPage(page).cropBox
        val rotated = pdf.getPage(page).rotation % 180 != 0
        val pageWidth = if (rotated) bounds.height else bounds.width
        val pageHeight = if (rotated) bounds.width else bounds.height
        require(pageWidth.isFinite() && pageHeight.isFinite() && pageWidth > 0 && pageHeight > 0) { "Invalid PDF page dimensions" }
        val scale = minOf(width.coerceIn(320, 2400).toDouble() / pageWidth,
            kotlin.math.sqrt(8_000_000.0 / (pageWidth.toDouble() * pageHeight))).toFloat()
        return renderer.renderImage(page, scale, org.apache.pdfbox.rendering.ImageType.RGB).toComposeImageBitmap()
    }
    @Synchronized override fun find(query: String, afterPage: Int): Int? {
        val stripper = PDFTextStripper()
        for (offset in 0 until pageCount) {
            val page = (afterPage + offset).mod(pageCount)
            stripper.startPage = page + 1; stripper.endPage = page + 1
            if (stripper.getText(pdf).contains(query, ignoreCase = true)) return page
        }
        return null
    }
    @Synchronized override fun close() { pdf.close() }
}

@Composable actual fun rememberReadingSave(onError: (String) -> Unit): (String, String, ByteArray) -> Unit {
    val scope = rememberCoroutineScope()
    val latestError by rememberUpdatedState(onError)
    return remember(scope) { { name, _, bytes -> scope.launch {
        val target = withContext(Dispatchers.IO) {
            var chosen: File? = null
            SwingUtilities.invokeAndWait {
                val picker = FileDialog(null as Frame?, "Save", FileDialog.SAVE)
                try { picker.file = name; picker.isVisible = true; picker.file?.let { chosen = File(picker.directory, it) } } finally { picker.dispose() }
            }
            chosen
        } ?: return@launch
        try { withContext(Dispatchers.IO) { target.writeBytes(bytes) } } catch (_: Exception) { latestError("The file could not be saved there.") }
    } } }
}

@Composable actual fun rememberReadingImport(kind: ReadingPick, onPicked: (String, () -> InputStream) -> Unit): () -> Unit {
    val scope = rememberCoroutineScope()
    val latest by rememberUpdatedState(onPicked)
    return remember(scope) { { scope.launch {
        val selected = withContext(Dispatchers.IO) {
            var chosen: File? = null
            SwingUtilities.invokeAndWait {
                val picker = FileDialog(null as Frame?, kind.title, FileDialog.LOAD)
                try {
                    picker.setFilenameFilter { _, name -> name.substringAfterLast('.').lowercase() in kind.extensions || (kind == ReadingPick.BOOK && ReadingConvert.kindOf(name) != null) }
                    picker.isVisible = true
                    picker.file?.let { chosen = File(picker.directory, it) }
                } finally { picker.dispose() }
            }
            chosen
        }
        selected?.let { latest(it.name) { it.inputStream() } }
    } } }
}
