package io.udin.adinize

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLDecoder
import org.json.JSONObject

/** The screen a smart link opens, and the campaign it carries. */
data class AdinizeLink(
    /** The link's address on the link domain, such as `summer-shoes`. */
    val slug: String,
    /** The screen to open, as a path such as `/product/42`. */
    val path: String,
    /** The link's campaign fields, such as `utm_source` and `utm_campaign`. */
    val campaign: Map<String, String>,
)

/** Adinize answered with an unexpected HTTP status, such as 429. */
class AdinizeHttpException(val status: Int) : IOException("Adinize answered HTTP $status")

/**
 * `firstLaunchLink` has not had its answer yet, so nobody knows the ad this
 * install came from. Call it first, then send the event again.
 */
class AdinizeFirstLaunchException : IOException("Call firstLaunchLink before signedUp or purchased")

/**
 * What each call says of the phone. The person's answer about tracking stays
 * out when nobody asked them, because Adinize reads `false` as their no.
 */
internal fun appData(osVersion: String, trackingAllowed: Boolean?): Map<String, Any> =
    mapOf<String, Any>("os" to "android", "os_version" to osVersion) +
        (trackingAllowed?.let { mapOf<String, Any>("advertiser_tracking_enabled" to it) } ?: emptyMap())

/**
 * The calls to the link domain, in plain Kotlin so they test on the JVM.
 * [Adinize] wraps it with the Android parts: storage and the install referrer.
 */
internal class AdinizeClient(
    linkDomain: String,
    private val baseUrl: String = "https://${linkDomain.lowercase()}",
) {
    val linkDomain: String = linkDomain.lowercase()

    /** The slug a tapped `https://<link domain>/<slug>` names, or null. */
    fun slug(url: String): String? {
        val uri = runCatching { URI(url) }.getOrNull() ?: return null
        if (uri.scheme != "https" || uri.host?.lowercase() != linkDomain) return null
        val slug = uri.rawPath?.trim('/') ?: return null
        return slug.takeIf { SLUG.matches(it) }
    }

    /** The link a tapped URL names, or null when it is not one of ours or not found. */
    fun link(url: String): AdinizeLink? {
        val slug = slug(url) ?: return null
        return send("GET", "/_adinize/v1/links/$slug", null)?.let(::parse)
    }

    /**
     * The link that brought this install, for the click token read from
     * Google Play's install referrer. Null when Adinize knows no such click.
     */
    fun install(installId: String, token: String, appData: Map<String, Any>): AdinizeLink? {
        val body = body(installId, appData).put("click", token)
        return send("POST", "/_adinize/v1/installs", body.toString())?.let(::parse)
    }

    /**
     * Reports what the person did: `sign_up`, or `purchase` with Google Play's
     * purchase token as [proof]. A server from before this call answers 404,
     * and there is then nobody to tell. Before the first launch has its answer
     * ([firstLaunchChecked]) it sends nothing and throws.
     */
    fun event(
        installId: String,
        name: String,
        proof: String?,
        appData: Map<String, Any>,
        firstLaunchChecked: Boolean,
    ) {
        if (!firstLaunchChecked) throw AdinizeFirstLaunchException()
        // JSONObject leaves a null value out.
        val body = body(installId, appData).put("event", name).put("proof", proof)
        send("POST", "/_adinize/v1/events", body.toString())
    }

    private fun body(installId: String, appData: Map<String, Any>): JSONObject =
        JSONObject()
            .put("install_id", installId)
            .put("platform", "android")
            .put("app_data", JSONObject(appData))

    /** The `adz_click` token inside an install referrer string, or null. */
    fun clickToken(referrer: String): String? =
        referrer.split('&').firstNotNullOfOrNull { pair ->
            val parts = pair.split('=', limit = 2)
            if (parts.size == 2 && parts[0] == "adz_click") {
                runCatching { URLDecoder.decode(parts[1], "UTF-8") }.getOrNull()
                    ?.takeIf { TOKEN.matches(it) }
            } else {
                null
            }
        }

    /** The answer's text, or null for 404. */
    private fun send(method: String, path: String, body: String?): String? {
        val connection = URL(baseUrl + path).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = method
            connection.connectTimeout = 10_000
            connection.readTimeout = 10_000
            connection.instanceFollowRedirects = false
            // A fixed agent: the platform default names the phone's model.
            connection.setRequestProperty("User-Agent", USER_AGENT)
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { it.write(body.toByteArray()) }
            }
            return when (val status = connection.responseCode) {
                200, 202 -> connection.inputStream.use { it.readBytes() }.toString(Charsets.UTF_8)
                404 -> null
                else -> throw AdinizeHttpException(status)
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun parse(text: String): AdinizeLink? {
        val json = runCatching { JSONObject(text) }.getOrNull() ?: return null
        val slug = json.optString("link", "")
        val path = json.optString("path", "")
        if (slug.isEmpty() || !path.startsWith("/")) return null
        val campaign = json.optJSONObject("campaign")?.let { obj ->
            obj.keys().asSequence().mapNotNull { key ->
                (obj.opt(key) as? String)?.let { key to it }
            }.toMap()
        } ?: emptyMap()
        return AdinizeLink(slug, path, campaign)
    }

    private companion object {
        val SLUG = Regex("^[a-z0-9][a-z0-9-]{0,63}$")
        val TOKEN = Regex("^[a-z0-9]{16,64}$")
        const val USER_AGENT = "adinize-android/${BuildConfig.VERSION}"
    }
}
