package io.udin.adinize

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Looper
import com.android.installreferrer.api.InstallReferrerClient
import com.android.installreferrer.api.InstallReferrerStateListener
import java.io.IOException
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Opens your app on the screen a smart link names, both when the app is
 * already installed and on its first launch after install.
 *
 * Every call does network work: run it off the main thread. A call on the
 * main thread throws [IllegalStateException].
 *
 * ```kotlin
 * val adinize = Adinize(context, linkDomain = "go.example.com")
 *
 * // For an App Link the app was opened with:
 * adinize.link(intent.data)?.let { router.open(it.path) }
 *
 * // At first launch:
 * adinize.firstLaunchLink(trackingAllowed = allowed)?.let { router.open(it.path) }
 * ```
 *
 * Google Play hands the app the click's token through its install referrer,
 * so the first launch names its click exactly.
 */
class Adinize(context: Context, linkDomain: String) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("adinize", Context.MODE_PRIVATE)
    private val client = AdinizeClient(linkDomain)
    private val firstLaunchLock = Any()

    /**
     * A random id for this install, kept until the app is deleted. Send it as
     * `anon_id` and `visitor_id` with the events your backend sends to
     * Adinize, so they keep the campaign of the link that brought the install.
     */
    val installId: String
        @Synchronized get() =
            prefs.getString(INSTALL_ID, null) ?: UUID.randomUUID().toString().also {
                prefs.edit().putString(INSTALL_ID, it).commit()
            }

    /**
     * Tells Adinize that the person signed up, so the sign-up counts for the
     * ad that brought the install. Call it once, when the account exists.
     *
     * Pass the person's own answer about ad tracking: `true` when they allowed
     * it, `false` when they said no, and `null` when your app never asked.
     * After one `false`, Adinize sends the ad platforms no sign-up, trial or
     * payment that this library reports for the install, also when a later
     * call says `true`. It still counts them in its own reports. The
     * events your own backend sends for the ad platforms are still passed on.
     *
     * [firstLaunchLink] ties the install to its ad, so it comes first: until it
     * has its answer this throws [AdinizeFirstLaunchException]. That, or a
     * failed call (offline, a busy server), needs a call again later. The same
     * sign-up sent twice counts once.
     */
    @Throws(IOException::class)
    fun signedUp(trackingAllowed: Boolean?) {
        report("sign_up", null, trackingAllowed)
    }

    /**
     * Tells Adinize about a purchase, a subscription or the start of a free
     * trial. [purchaseToken] is `Purchase.getPurchaseToken()` of Google Play's
     * billing library. Adinize asks Google Play what was paid, so the app
     * sends no price.
     *
     * Start each purchase with [installId] as its obfuscated account id, and
     * Google Play itself then tells Adinize which install paid.
     *
     * [trackingAllowed] and an exception work as in [signedUp]. The same
     * token sent twice counts once, and a test purchase never counts.
     */
    @Throws(IOException::class)
    fun purchased(purchaseToken: String, trackingAllowed: Boolean?) {
        report("purchase", purchaseToken, trackingAllowed)
    }

    /** The link a tapped URL names, or null when it is not on the link domain. */
    fun link(uri: Uri?): AdinizeLink? {
        offMainThread()
        return uri?.let { client.link(it.toString()) }
    }

    /**
     * The link that brought this install. It runs until it gets a final
     * answer, then answers null without a network call: a failed call
     * (offline, a busy server, Google Play not ready) throws or returns null
     * and tries again at the next launch.
     *
     * Pass the person's own answer about ad tracking, as in [signedUp]. Leave
     * it out when your app never asked: the install then still counts for its
     * ad on the ad platforms. After a `false` they get the install without the
     * ad that brought it.
     */
    fun firstLaunchLink(trackingAllowed: Boolean? = null): AdinizeLink? {
        offMainThread()
        // Its own lock: `installId` must stay readable on the main thread
        // while a first launch waits on Google Play or the network.
        return synchronized(firstLaunchLock) { firstLaunch(trackingAllowed) }
    }

    private fun firstLaunch(trackingAllowed: Boolean?): AdinizeLink? {
        if (prefs.getBoolean(FIRST_LAUNCH_CHECKED, false)) return null

        val referrer = when (val read = readInstallReferrer()) {
            is Referrer.Read -> read.value
            Referrer.Unsupported -> null
            Referrer.NotReady -> return null
        }

        val token = referrer?.let(client::clickToken)
        val link = if (token == null) {
            null
        } else {
            try {
                client.install(installId, token, appData(osVersion, trackingAllowed))
            } catch (e: AdinizeHttpException) {
                if (e.status != 400) throw e
                null
            }
        }

        prefs.edit().putBoolean(FIRST_LAUNCH_CHECKED, true).commit()
        return link
    }

    private fun report(event: String, proof: String?, trackingAllowed: Boolean?) {
        offMainThread()
        val checked = prefs.getBoolean(FIRST_LAUNCH_CHECKED, false)
        client.event(installId, event, proof, appData(osVersion, trackingAllowed), checked)
    }

    private val osVersion: String get() = Build.VERSION.RELEASE ?: ""

    private fun offMainThread() =
        check(Looper.myLooper() != Looper.getMainLooper()) { "Call Adinize off the main thread" }

    private sealed interface Referrer {
        data class Read(val value: String?) : Referrer
        object Unsupported : Referrer
        object NotReady : Referrer
    }

    private fun readInstallReferrer(): Referrer {
        val referrerClient = InstallReferrerClient.newBuilder(appContext).build()
        val done = CountDownLatch(1)
        var result: Referrer = Referrer.NotReady

        val started = runCatching {
            referrerClient.startConnection(object : InstallReferrerStateListener {
                override fun onInstallReferrerSetupFinished(responseCode: Int) {
                    result = when (responseCode) {
                        InstallReferrerClient.InstallReferrerResponse.OK ->
                            runCatching { Referrer.Read(referrerClient.installReferrer.installReferrer) }
                                .getOrDefault(Referrer.NotReady)
                        InstallReferrerClient.InstallReferrerResponse.FEATURE_NOT_SUPPORTED ->
                            Referrer.Unsupported
                        else -> Referrer.NotReady
                    }
                    done.countDown()
                }

                override fun onInstallReferrerServiceDisconnected() {
                    done.countDown()
                }
            })
        }.isSuccess

        if (started) done.await(10, TimeUnit.SECONDS)
        runCatching { referrerClient.endConnection() }
        return result
    }

    private companion object {
        const val INSTALL_ID = "install_id"
        const val FIRST_LAUNCH_CHECKED = "first_launch_checked"
    }
}
