package com.example.compat

import android.app.Activity
import android.os.Bundle
import android.util.Log
import io.udin.adinize.Adinize
import io.udin.adinize.AdinizeHttpException
import io.udin.adinize.AdinizeLink
import kotlin.concurrent.thread

/** Calls everything the library offers, from Kotlin. */
class KotlinActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val adinize = Adinize(this, linkDomain = "go.example.com")
        Log.i("compat", "install ${adinize.installId}")
        thread {
            try {
                adinize.link(intent.data)?.let(::open)
                adinize.firstLaunchLink()?.let(::open)
                adinize.firstLaunchLink(trackingAllowed = true)?.let(::open)
                adinize.signedUp(trackingAllowed = false)
                adinize.purchased("purchase-token", trackingAllowed = true)
            } catch (e: AdinizeHttpException) {
                Log.w("compat", "status ${e.status}", e)
            }
        }
    }

    private fun open(link: AdinizeLink) {
        val (slug, path, campaign) = link.copy(slug = link.slug)
        Log.i("compat", "$slug $path ${campaign["utm_source"]}")
    }
}
