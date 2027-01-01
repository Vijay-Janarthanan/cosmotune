package com.cosmotune.providers

import java.io.File
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*

/**
 * Host-only device verification for the reviewed zarz-v2 catalogue. A receipt is
 * presented to the same issuer for a new session. No provider receives the
 * receipt, device key material, or any other provider's credentials.
 */
internal class ProviderDeviceVerification private constructor(
    private val store: ProviderStore,
    private val key: PrivateKey,
    val publicKey: String,
    private val receipt: String,
) {
    val receiptTime: Long get() = timestamp(receipt) ?: 0L

    private fun sign(vararg fields: String): String {
        require(fields.none { '\n' in it || '\r' in it })
        return encode(Signature.getInstance("Ed25519").run {
            initSign(key)
            update((listOf("MORNYE-V2-DEVICE-V1") + fields).joinToString("\n").toByteArray())
            sign()
        })
    }

    fun bootstrap(app: String, installId: String, now: Long): Map<String, String> {
        val time = now.toString().also { require(it.length == 13 && now > 0) }
        val nonce = ByteArray(16).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) }
        return mapOf(
            "X-Mornye-Device-Key" to publicKey, "X-Mornye-Device-Platform" to "extension",
            "X-Mornye-Device-Time" to time, "X-Mornye-Device-Nonce" to nonce,
            "X-Mornye-Device-Receipt" to receipt,
            "X-Mornye-Device-Proof" to sign("bootstrap", app, installId, "extension", time, nonce, receipt)
        )
    }

    fun exchange(app: String, installId: String, grant: String): String {
        require(grant.matches(Regex("gr_[A-Za-z0-9_-]{20,64}")))
        return sign("exchange", app, installId, "extension", grant)
    }

    /** Called in the same store transaction as a successfully validated session. */
    fun accept(state: ProviderState, answer: JsonObject): ProviderState {
        val next = (answer["device_receipt"] as? JsonPrimitive)?.contentOrNull ?: return state
        val time = timestamp(next) ?: return state
        val current = state.deviceVerification?.let { read(store, it) } ?: return state
        if (current.publicKey != publicKey || time < current.receiptTime || next == current.receipt) return state
        return state.copy(deviceVerification = protect(store, publicKey, key, next))
    }

    companion object {
        private const val BASE = "https://api.zarz.moe/v2"
        private const val CATALOGUE = "https://api.zarz.moe/.well-known/mornye-device-catalog.json"
        private val receiptPattern = Regex("""([0-9]{13})\.sess_[a-zA-Z0-9]{20}\.[A-Za-z0-9_-]{43}""")
        private fun timestamp(value: String) = receiptPattern.matchEntire(value)?.groupValues?.get(1)?.toLongOrNull()
        private fun encode(value: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(value)
        private fun JsonObject.value(name: String) = (this[name] as? JsonPrimitive)?.contentOrNull.orEmpty()

        internal fun approved(raw: JsonObject, pkg: ProviderInstall): Boolean {
            if (raw["version"] != JsonPrimitive(1)) return false
            val pin = MornyeCatalogue.reviewed[pkg.manifest.name] ?: return false
            if (pin.version != pkg.manifest.version || pin.sha256 != pkg.sha256) return false
            return (raw["scopes"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().any { scope ->
                scope.value("basePath") == "/v2" && scope.value("namespace") == "zarz-v2" &&
                    (scope["packages"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().any {
                        it.value("id") == pin.identity && it.value("version") == pin.version && it.value("sha256") == pin.sha256
                    }
            }
        }

        private fun allowed(install: ProviderInstall, store: ProviderStore, network: ProviderNetwork): Boolean {
            val config = install.manifest.signedSession ?: return false
            if (!install.enabled || !install.manifest.permissions.storage ||
                config.value("baseUrl") != BASE || config.value("namespace") != "zarz-v2" ||
                config.value("platform") != "extension" || config["sharedDeviceVerification"] != JsonPrimitive(true)) return false
            val pin = MornyeCatalogue.reviewed[install.manifest.name] ?: return false
            if (pin.sha256 != install.sha256 || pin.version != install.manifest.version) return false
            val archive = File(store.root, "packages/${pin.sha256}.sflx")
            if (!archive.isFile || ProviderPackages.digest(archive) != pin.sha256) return false
            val reply = network.request(CATALOGUE, JsonObject(emptyMap()), followRedirects = false, responseTimeoutSeconds = 5)
            val body = reply.value("body")
            if (reply["status"] != JsonPrimitive(200) || body.length !in 1..262144) return false
            return approved(Json.parseToJsonElement(body).jsonObject, install)
        }

        private fun protect(store: ProviderStore, pub: String, key: PrivateKey, receipt: String): String {
            val encoded = requireNotNull(key.encoded)
            val payload = try {
                buildJsonObject {
                    put("issuer", BASE); put("public", pub); put("private", encode(encoded)); put("receipt", receipt)
                }.toString().toByteArray()
            } finally { encoded.fill(0) }
            return try { encode(store.protection.seal(payload)) } finally { payload.fill(0) }
        }

        private fun read(store: ProviderStore, sealed: String): ProviderDeviceVerification {
            val bytes = store.protection.open(Base64.getUrlDecoder().decode(sealed))
            val data = try { Json.parseToJsonElement(bytes.decodeToString()).jsonObject } finally { bytes.fill(0) }
            require(data.value("issuer") == BASE)
            val pub = data.value("public")
            val receipt = data.value("receipt")
            require(pub.matches(Regex("[A-Za-z0-9_-]{43}")) && (receipt.isEmpty() || timestamp(receipt) != null))
            val encoded = Base64.getUrlDecoder().decode(data.value("private"))
            val key = try { KeyFactory.getInstance("Ed25519").generatePrivate(PKCS8EncodedKeySpec(encoded)) }
                finally { encoded.fill(0) }
            return ProviderDeviceVerification(store, key, pub, receipt)
        }

        /** Enrolment is reserved for the native Verify button. Missing protected
         * storage, unsupported key providers or an unavailable catalogue preserve
         * individual provider verification. Never sign for a redirect or a mirror. */
        fun open(install: ProviderInstall, store: ProviderStore, network: ProviderNetwork,
                 enroll: Boolean, stillCurrent: () -> Unit): ProviderDeviceVerification? {
            if (store.protection === UnsealedProviderFiles || (!enroll && store.state.value.deviceVerification == null)) return null
            return try {
                if (!allowed(install, store, network)) return null
                stillCurrent()
                if (enroll && store.state.value.deviceVerification == null) {
                    val pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
                    val spki = requireNotNull(pair.public.encoded)
                    require(spki.size == 44 && spki.take(12).toByteArray().contentEquals(
                        byteArrayOf(48,42,48,5,6,3,43,101,112,3,33,0)))
                    val value = protect(store, encode(spki.copyOfRange(12,44)), pair.private, "")
                    runBlocking { store.update { state ->
                        stillCurrent()
                        if (state.deviceVerification == null) state.copy(deviceVerification = value) else state
                    } }
                }
                store.state.value.deviceVerification?.let { read(store, it) }
            } catch (e: CancellationException) { throw e }
            catch (e: InterruptedException) { Thread.currentThread().interrupt(); throw e }
            catch (_: Exception) { stillCurrent(); null }
        }
    }
}
