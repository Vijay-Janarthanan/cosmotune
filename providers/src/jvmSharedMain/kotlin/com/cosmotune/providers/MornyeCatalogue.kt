package com.cosmotune.providers

/** Resolve the eight reviewed builds against the same immutable revision as their hashes.
 * An upstream withdrawal is respected. Newer releases still follow repository permission review.
 */
object MornyeCatalogue {
    const val address = "https://raw.githubusercontent.com/mornyeapp/Mornye-Extension/refs/heads/main/registry.json"
    private const val root = "https://raw.githubusercontent.com/mornyeapp/Mornye-Extension"
    private const val revision = "317db1b80eb2389e292f0b2264a4efe0332e94d5"
    private fun entry(name: String, title: String, version: String, hash: String, file: String) =
        ProviderRepositoryEntry(id = name, name = name, displayName = title, version = version,
            downloadUrl = "$root/$revision/extensions/$file", sha256 = hash).validate()

    val reviewed = listOf(
        entry("spotify-web", "Spotify Web", "1.10.10", "5122de276335f809999e075b08d797bc5cf860e32f03a1e43f7e974c52c398ef", "spotify-web.sflx"),
        entry("amazon", "Amazon Music", "2.3.28", "4e9cb902b84529b5b46e57ce0a4186220aea8acb4da8f8cd234d132e8f6b4e64", "amzn.sflx"),
        entry("apple-music", "Apple Music", "1.5.12", "38e17d14c4b14ad284976d03491482313affb7b03901cb000da61f7de27cc536", "apple-music.sflx"),
        entry("ytmusic-spotiflac", "YouTube Music", "2.4.11", "ad868415ef0a098f3a3841bf94f79f6cbbac5b59391fe0f85bcfdaa2265b280c", "ytmusic-spotiflac.sflx"),
        entry("deezer", "Deezer", "1.3.15", "f0d41d0ce182f60053b22a1ff919133455c79d73d800a469790a7f67e9ab6c2a", "deezer.sflx"),
        entry("qobuz-web", "Qobuz", "1.2.33", "c2ffd236d1789f8f053fbf1a0a3cc6f8dc517ed223b2ec1be37ccffc7d44da0d", "qobuz-web.sflx"),
        entry("tidal-web", "Tidal", "1.2.26", "9722c792b5e2eb5f32a72db0ffcd83b3d96bab5877d1c6da1e9e1a7cbf61f3e2", "tidal-web.sflx"),
        entry("beatport", "Beatport", "1.0.4", "dcf290d1679ae2c2000f8f987306965bc404c8e5d088c5f63389b944b26c4712", "beatport.sflx"),
    ).associateBy { it.identity }

    internal fun resolve(repository: String, index: ProviderRepositoryIndex): ProviderRepositoryIndex {
        if (repository != address && repository != "$root/main/registry.json") return index
        return index.copy(extensions = index.extensions.map { live ->
            val pin = reviewed[live.identity] ?: return@map live
            if (live.version == pin.version && live.sha256.equals(pin.sha256, true)) {
                live.copy(downloadUrl = pin.downloadUrl)
            } else live
        })
    }
}
