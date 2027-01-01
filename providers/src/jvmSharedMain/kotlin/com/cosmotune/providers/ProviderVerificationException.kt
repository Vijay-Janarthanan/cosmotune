package com.cosmotune.providers

/** Only controlled protocol metadata; never includes an operator response body, URL or grant. */
class ProviderVerificationException(val httpStatus: Int, val operatorCode: String?) :
    IllegalArgumentException("Provider verification request failed (HTTP $httpStatus${operatorCode?.let { ": $it" }.orEmpty()})")

/** Access state is actionable even when the operator could not mint a challenge URL. */
class ProviderAccessRequiredException : IllegalStateException("Provider sign-in or verification required")

/** The provider's bounded error category and HTTP status, without its message or signed address. */
class ProviderResolutionException(val errorType: String?, val httpStatus: Int?, val hostApi: String? = null,
    val hostFailureKind: String? = null, retrySeconds: Long = 0) :
    IllegalArgumentException("Provider could not resolve this recording${errorType?.let { " ($it)" }.orEmpty()}${httpStatus?.let { ", HTTP $it" }.orEmpty()}"),
    com.cosmotune.music.data.sources.SourceRetry {
    internal val retryAfterMs = when {
        // A bare 503 may concern a single recording. Only a throttle or an
        // explicit retry delay should put unrelated catalogue lookups on hold.
        httpStatus == 429 || errorType in setOf("server_busy", "rate_limited", "rate_limit") ||
            (httpStatus == 503 || errorType == "provider_unavailable") && retrySeconds > 0 ->
            retrySeconds.coerceIn(30L, 86_400L) * 1000L
        else -> 0L
    }
    override var retryAtMs: Long? = retryAfterMs.takeIf { it > 0 }?.let { System.currentTimeMillis() + it }
        internal set
}

/** The package has no track search method (`searchTracks`, `customSearch` or `search`). */
class ProviderSearchUnsupportedException : IllegalStateException("This provider does not offer search")

/** Whether a failed provider request needs the listener's sign-in or human verification before it can succeed. */
internal fun Throwable.needsProviderAccess(): Boolean =
    this is ProviderAccessRequiredException || this is ProviderVerificationException && httpStatus in setOf(401, 403, 428)
