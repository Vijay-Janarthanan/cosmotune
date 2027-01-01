package com.cosmotune.ui.providers

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.cosmotune.providers.*
import com.cosmotune.ui.orbit.OrbitErrorText
import com.cosmotune.ui.orbit.OrbitFormField
import com.cosmotune.ui.sheets.CosmoDialogQuietButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** Browser sign-in uses only this package's protected pending state and authorization code. */
@Composable
fun ProviderAuthenticationEntry(manager: ProviderManager, installed: ProviderInstall,
    openBrowser: ((String) -> Unit)? = null) {
    val state by manager.store.state.collectAsState()
    val signedProvider = installed.manifest.signedSession != null
    val auth = state.auth[installed.manifest.name] ?: JsonObject(emptyMap())
    if (!signedProvider && auth.isEmpty()) return
    val signed = auth["signedSession"] as? JsonObject
    var clock by remember(installed.manifest.name) { mutableLongStateOf(System.currentTimeMillis()) }
    val access = providerAccessState(installed.copy(enabled = true), auth, clock)
    val pending = (auth["pending"] as? JsonObject)?.takeUnless { access == ProviderAccessState.CONFIGURATION_CHANGED }
    val authenticated = access == ProviderAccessState.CONNECTED
    val hasCredentials = (auth["access_token"] as? JsonPrimitive)?.contentOrNull?.isNotBlank() == true ||
        (auth["refresh_token"] as? JsonPrimitive)?.contentOrNull?.isNotBlank() == true ||
        (signed?.get("session_id") as? JsonPrimitive)?.contentOrNull?.isNotBlank() == true ||
        (signed?.get("session_secret") as? JsonPrimitive)?.contentOrNull?.isNotBlank() == true
    if (pending == null && !hasCredentials && !signedProvider) return
    var open by remember(installed.manifest.name) { mutableStateOf(false) }
    var callback by remember(installed.manifest.name) { mutableStateOf("") }
    var error by remember { mutableStateOf(false) }
    var browserError by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var automatic by remember(installed.manifest.name) { mutableStateOf(false) }
    var renewalNote by remember(installed.manifest.name) { mutableStateOf<String?>(null) }
    val platformBrowser = rememberProviderAuthOpen(manager, installed) { error = true; browserError = true }
    val launchBrowser = openBrowser ?: platformBrowser
    val scope = rememberCoroutineScope()
    val completedGrant = pending?.get("kind") == JsonPrimitive("signed-grant") && pending["completed"] == JsonPrimitive(true)
    val sessionExpiry = signedProviderExpiry(auth)
    LaunchedEffect(pending, sessionExpiry) {
        while (pending != null || sessionExpiry != null) {
            clock = System.currentTimeMillis()
            kotlinx.coroutines.delay(if (pending != null) 1_000L else 30_000L)
        }
    }
    val expired = pending != null && clock - ((pending["createdAt"] as? JsonPrimitive)?.longOrNull ?: 0L) >=
        if (pending["kind"] == JsonPrimitive("signed-grant")) 180_000L else 600_000L
    LaunchedEffect(pending?.get("completed"), authenticated) {
        if (authenticated || (pending?.get("completed") as? JsonPrimitive)?.booleanOrNull == true) { open = false; callback = "" }
    }
    fun disconnect() { scope.launch {
        busy = true; error = false
        try { manager.clearAuthentication(installed.manifest.name); open = false; callback = "" }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { error = true }
        finally { busy = false }
    } }
    fun beginVerification() {
        if (busy) return
        busy = true
        error = false
        scope.launch {
            try { if (!manager.verifyProviderAccess(installed.manifest.name)) open = true }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { error = true }
            finally { busy = false }
        }
    }
    if (signedProvider) {
        val operator = runCatching { java.net.URI(installed.manifest.signedSession?.get("baseUrl")?.jsonPrimitive?.content).host }.getOrNull()
        ProviderNote("Verification service: ${operator ?: "Configured provider"}")
        val deadline = remember(sessionExpiry) {
            sessionExpiry?.let { DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withZone(ZoneId.systemDefault()).format(it) }
        }
        if (authenticated) ProviderNote(deadline?.let { "Verified until $it" } ?: "Provider access verified")
        val renewSoon = authenticated && sessionExpiry?.toEpochMilli()?.minus(clock)?.let { it in 1L..3_600_000L } == true
        if (renewSoon) ProviderButton("Renew verification", enabled = !busy && installed.enabled, onClick = {
            scope.launch {
                busy = true
                renewalNote = null
                try {
                    val renewed = manager.refreshSignedSessions(installed.manifest.name).isNotEmpty()
                    renewalNote = if (renewed) "Verification renewed." else "Could not renew yet. The saved connection is still valid until its expiry."
                } finally { busy = false }
            }
        })
        renewalNote?.let { ProviderNote(it) }
        if (access == ProviderAccessState.RENEWAL_REQUIRED) deadline?.let { ProviderNote("Verification expired $it") }
        if (!authenticated && (pending == null || expired || completedGrant)) ProviderButton(when {
            expired -> "Restart provider verification"
            completedGrant -> "Finish provider verification"
            hasCredentials -> "Reconnect"
            else -> "Verify provider access"
        },
            enabled = !busy && installed.enabled && installed.manifest.permissions.storage,
            onClick = ::beginVerification)
    }
    if (pending != null && !expired && (pending["completed"] as? JsonPrimitive)?.booleanOrNull != true) {
        ProviderButton("Continue provider sign-in", {
            // A playback lookup can leave an individual challenge. Let the native
            // action try the operator's verified device before opening it.
            if (installed.manifest.signedSession?.get("sharedDeviceVerification") == JsonPrimitive(true) &&
                pending["deviceKey"] == null) beginVerification()
            else open = true
        }, enabled = !busy && installed.enabled && installed.manifest.permissions.storage)
    } else if (pending != null && !expired) ProviderNote(if (pending["kind"] == JsonPrimitive("signed-grant"))
        "Verification received. Finish provider verification to establish the session."
        else "Authorization code received. Use this provider’s sign-in or check action to finish.")
    if (expired) ProviderNote("Provider sign-in expired. Restart verification or cancel it.")
    if (hasCredentials && access == ProviderAccessState.RENEWAL_REQUIRED && pending == null) ProviderNote(
        if (signedProvider) "Session renewal is needed. Verify provider access to check the saved connection; disconnect only if you want to remove it."
        else "Session renewal is needed. Use this provider’s sign-in or check action; its saved connection has been retained.")
    if (access == ProviderAccessState.CONFIGURATION_CHANGED) ProviderNote(
        "This package uses updated connection settings. Verify provider access to establish a compatible session.")
    if (hasCredentials || pending != null) ProviderButton(if (hasCredentials) "Disconnect provider account" else "Cancel provider sign-in", ::disconnect, enabled = !busy)
    if (error && !open) OrbitErrorText(if (completedGrant) "Verification received, but session setup failed. Finish provider verification to retry."
        else "Provider sign-in could not be updated. Check its settings and retry.")
    if (!open) return
    com.cosmotune.ui.sheets.CosmoAlertDialog(
        onDismissRequest = { if (!busy) { open = false; callback = "" } },
        title = "${installed.manifest.title} sign-in",
        content = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(if (signedProvider) "Complete verification with this provider's service. If the browser does not return, use Copy link on its page and paste the callback URL or grant=… text below."
                else if (automatic) "Finish signing in with this provider, then return to Cosmotune. If the browser cannot return the result, paste its complete callback URL below."
                else "Sign in with this provider in your browser. Cosmotune can receive supported local callbacks automatically; otherwise return the complete callback URL here.")
            CosmoDialogQuietButton("Open sign-in page", enabled = !busy, onClick = {
                scope.launch {
                    busy = true; error = false; browserError = false
                    var request: ProviderBrowserAuthentication? = null
                    try { request = manager.prepareBrowserAuthentication(installed.manifest.name)
                        automatic = request.automaticCallback; launchBrowser(request.url) }
                    catch (cancelled: CancellationException) { request?.close(); throw cancelled }
                    catch (_: Exception) { request?.close(); browserError = true; error = true }
                    finally { busy = false }
                }
            })
            OrbitFormField(callback, { if (it.length <= 16_384) callback = it }, if (signedProvider) "Callback URL or grant=…" else "Callback URL",
                enabled = !busy, secret = true)
            if (error) OrbitErrorText(if (browserError) "The sign-in page could not be opened. Restart sign-in or return its complete callback URL here."
                else "The callback was not accepted. Check that it is from this sign-in and has not expired.")
        }
    },
        confirmLabel = "Continue",
        onConfirm = { scope.launch {
        busy = true; error = false; browserError = false
        try { manager.completeAuthentication(installed.manifest.name, callback); callback = ""; open = false }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { error = true }
        finally { busy = false }
    } },
        confirmEnabled = !busy && callback.isNotBlank(),
        dismissLabel = "Close",
        onDismiss = { open = false; callback = "" },
        dismissEnabled = !busy,
    )
}
