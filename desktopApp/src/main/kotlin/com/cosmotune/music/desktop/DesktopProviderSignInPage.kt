package com.cosmotune.music.desktop

import com.cosmotune.providers.MornyeCatalogue
import com.cosmotune.providers.ProviderManager
import com.cosmotune.providers.ProviderVerificationTarget
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.awt.Desktop
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URI
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** The operator's browser flow returns to window.opener when it can't use a local redirect.
 * The result stays in memory, goes to the exact pending operation, and never enters a URL. */
internal class DesktopProviderSignInPage private constructor(
    private val manager: ProviderManager, private val provider: String,
    private val target: ProviderVerificationTarget, private val failed: () -> Unit,
) : AutoCloseable {
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 4)
    private val path = "/verify/" + UUID.randomUUID()
    private val nonce = UUID.randomUUID().toString()
    private val authority = "127.0.0.1:${server.address.port}"
    internal val address = URI("http://$authority$path")
    private val executor = Executors.newScheduledThreadPool(2) { r -> Thread(r, "Cosmotune provider verification").apply { isDaemon = true } }
    private val closed = AtomicBoolean()
    private val used = AtomicBoolean()

    private fun current(): Boolean = !closed.get() && System.currentTimeMillis() < target.expiresAt &&
        runCatching { manager.verificationTarget(provider) == target }.getOrDefault(false)

    private fun serve(req: HttpExchange) = req.use {
        fun reply(code: Int, text: String = "") {
            req.responseHeaders.apply {
                set("Content-Type", "text/html; charset=utf-8")
                set("Cache-Control", "no-store")
                set("Referrer-Policy", "no-referrer")
                set("X-Content-Type-Options", "nosniff")
                set("Content-Security-Policy", "default-src 'none'; script-src 'nonce-$nonce'; style-src 'nonce-$nonce'; connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'")
            }
            val bytes = text.toByteArray()
            req.sendResponseHeaders(code, if (bytes.isEmpty()) -1 else bytes.size.toLong())
            if (bytes.isNotEmpty()) req.responseBody.write(bytes)
        }
        val headers = req.requestHeaders
        if (!req.remoteAddress.address.isLoopbackAddress || req.requestURI.toString() != path ||
            headers["Host"]?.singleOrNull() != authority) return@use reply(404)
        if (used.get() || !current()) return@use reply(410, "This verification has ended. Return to Cosmotune.")
        if (req.requestMethod == "GET") return@use reply(200, html())
        if (req.requestMethod != "POST" || headers["Origin"]?.singleOrNull() != "http://$authority" ||
            headers["X-Cosmotune-Verify"]?.singleOrNull() != nonce ||
            headers.containsKey("Transfer-Encoding")) return@use reply(403)
        val length = headers["Content-Length"]?.singleOrNull()?.toIntOrNull() ?: return@use reply(400)
        if (length !in 23..67) return@use reply(400)
        val grant = req.requestBody.readNBytes(length).toString(Charsets.US_ASCII)
        if (grant.length != length || !grant.matches(Regex("gr_[A-Za-z0-9_-]{20,64}"))) return@use reply(400)
        if (!used.compareAndSet(false, true)) return@use reply(409)
        val accepted = runCatching {
            runBlocking { withTimeout(25_000) { manager.completeAuthentication(provider, "grant=$grant", target) } }
        }.isSuccess
        try { reply(if (accepted) 204 else 422) }
        finally {
            if (!accepted) javax.swing.SwingUtilities.invokeLater(failed)
            close()
        }
    }

    private fun html(): String {
        val name = MornyeCatalogue.reviewed.getValue(provider).displayName.orEmpty().filter { it.isLetterOrDigit() || it in " -." }
        val url = java.util.Base64.getEncoder().encodeToString(target.url.toByteArray())
        return """
            <!doctype html><html lang="en"><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
            <title>Cosmotune · $name verification</title>
            <style nonce="$nonce">
            *{box-sizing:border-box}body{margin:0;min-height:100vh;display:grid;place-items:center;background:#181514;color:#fff3e9;font:17px/1.55 system-ui}
            main{width:min(92vw,490px);padding:clamp(24px,5vw,42px);background:#272120;border:1px solid #44352f;border-radius:32px}
            strong{color:#ffb78a}h1{font-size:2rem;line-height:1.14;letter-spacing:-.035em;margin:22px 0 8px}
            p{color:#dfd3cc;margin:14px 0 22px}button{background:#ffba8d;color:#29180e;font:inherit;font-weight:650;border:none;border-radius:50px;padding:14px 24px;cursor:pointer}
            button:focus-visible{outline:3px solid white;outline-offset:5px}small{display:block;color:#c9b7ae;margin-top:22px}
            </style>
            <main><strong>Cosmotune</strong><h1>Connect $name</h1>
            <p role="status">Complete the human check in the next window. Keep this tab open while it returns the result.</p>
            <button type="button">Verify $name</button><small>Verification service · api.zarz.moe</small></main>
            <script nonce="$nonce">
            history.replaceState(null,'','/');
            const label=document.querySelector('p'), button=document.querySelector('button');
            let popup=null, submitted=false;
            button.onclick=()=>{
                if(popup && !popup.closed){popup.focus();return}
                popup=window.open(atob('$url'),'_blank','popup,width=520,height=750');
                label.textContent=popup?'Waiting for the verification window…':'Allow this tab to open the provider window and try again.';
            };
            window.addEventListener('message', async event=>{
                if(submitted || !popup || event.source!==popup || event.origin!=='https://api.zarz.moe' ||
                    !event.data || event.data.type!=='zarz_grant' || typeof event.data.grant!=='string' ||
                    !/^gr_[A-Za-z0-9_-]{20,64}$/.test(event.data.grant))return;
                submitted=true; button.hidden=true; label.textContent='Confirming with the provider…';
                try{
                    const response=await fetch('$path',{method:'POST',headers:{'X-Cosmotune-Verify':'$nonce'},
                        credentials:'omit',redirect:'error',body:event.data.grant});
                    if(response.status!==204)throw Error();
                    label.textContent='$name verified. You can close this tab.';
                }catch{label.textContent='Verification was not accepted. Return to Cosmotune and retry.'}
            });
            </script></html>
        """.trimIndent()
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            executor.execute { try { server.stop(1) } finally { executor.shutdownNow() } }
        }
    }

    companion object {
        fun open(manager: ProviderManager, provider: String, target: ProviderVerificationTarget,
                 failed: () -> Unit, browse: (URI) -> Unit = { Desktop.getDesktop().browse(it) }): DesktopProviderSignInPage? {
            val pin = MornyeCatalogue.reviewed[provider] ?: return null
            val uri = URI(target.url)
            if (!target.signed || target.packageHash != pin.sha256 || uri.scheme != "https" ||
                uri.rawAuthority != "api.zarz.moe" || uri.rawPath != "/v2/challenge" ||
                URI(target.callback).host != "127.0.0.1") return null
            require(manager.verificationTarget(provider) == target)
            val page = DesktopProviderSignInPage(manager, provider, target, failed)
            try {
                page.server.executor = page.executor
                page.server.createContext("/", page::serve)
                page.server.start()
                page.executor.schedule({ page.close() }, (target.expiresAt - System.currentTimeMillis()).coerceAtLeast(1),
                    java.util.concurrent.TimeUnit.MILLISECONDS)
                browse(page.address)
                return page
            } catch (e: Exception) { page.close(); throw e }
        }
    }
}
