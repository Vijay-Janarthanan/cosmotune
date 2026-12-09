package com.cosmotune.providers

import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate

/** An HTTPS repository on localhost: packages are published by version and the registry lists what [list] says. */
class ProviderUpdateFixture(private val root: File) : AutoCloseable {
    private val certificate = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
    private val server = MockWebServer()
    val files = ConcurrentHashMap<String, ByteArray>()
    val registries = ConcurrentHashMap<String, String>()
    val failing = ConcurrentHashMap.newKeySet<String>()
    val downloads = AtomicInteger()
    val client: OkHttpClient

    init {
        server.useHttps(HandshakeCertificates.Builder().heldCertificate(certificate).build().sslSocketFactory(), false)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.requestUrl?.encodedPath.orEmpty()
                if (path in failing) return MockResponse().setResponseCode(500)
                registries[path]?.let { return MockResponse().setBody(it) }
                files[path]?.let { downloads.incrementAndGet(); return MockResponse().setBody(okio.Buffer().write(it)) }
                return MockResponse().setResponseCode(404)
            }
        }
        server.start()
        val tls = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        client = OkHttpClient.Builder().sslSocketFactory(tls.sslSocketFactory(), tls.trustManager).followRedirects(false).build()
    }

    fun url(path: String) = server.url(path).toString()

    fun manager(store: ProviderStore = store()) = ProviderManager(store, repositoryClient = client)
    fun store(dir: File = File(root, "p" + System.nanoTime()).apply { mkdirs() }) = ProviderStore(dir, UnsealedProviderFiles)

    /** Builds a package and serves it at /<name>-<version>-<tag>.sflx; returns its listing entry. */
    fun publish(name: String = "fixture", version: String, hosts: List<String> = listOf("a.example"), http: Boolean = false,
        tag: String = "", grantsNetworkSetting: Boolean = false): ProviderRepositoryEntry {
        val settings = if (grantsNetworkSetting) ""","settings":[{"key":"server","grantsNetwork":true}]""" else ""
        val manifest = """{"name":"$name","version":"$version","type":["metadata_provider"],"permissions":{"network":[${hosts.joinToString(",") { "\"$it\"" }}],"allowHttp":$http}$settings}"""
        val bytes = java.io.ByteArrayOutputStream().use { output ->
            java.util.zip.ZipOutputStream(output).use { zip ->
                listOf("manifest.json" to manifest, "index.js" to "registerExtension({}); // $tag").forEach { (entry, value) ->
                    zip.putNextEntry(java.util.zip.ZipEntry(entry)); zip.write(value.toByteArray()); zip.closeEntry()
                }
            }
            output.toByteArray()
        }
        val path = "/$name-$version-$tag.sflx"
        files[path] = bytes
        return ProviderRepositoryEntry(id = name, version = version, downloadUrl = url(path), sha256 = sha(bytes))
    }

    fun list(path: String = "/registry.json", vararg entries: ProviderRepositoryEntry): String {
        registries[path] = """{"version":1,"extensions":[${entries.joinToString(",") {
            """{"id":"${it.id}","version":"${it.version}","download_url":"${it.downloadUrl}","sha256":"${it.sha256}"}"""
        }}]}"""
        return url(path)
    }

    /** Installs [entry] from the repository at [registry] the way Sources does. */
    suspend fun install(manager: ProviderManager, registry: String, entry: ProviderRepositoryEntry): ProviderInstall {
        manager.refreshRepository(registry)
        return manager.trust(manager.repositories.download(entry), registry)
    }

    override fun close() = server.shutdown()

    companion object {
        fun sha(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}
