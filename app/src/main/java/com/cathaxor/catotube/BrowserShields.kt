package com.cathaxor.catotube

import okhttp3.HttpUrl

internal object BrowserShields {
    private val blockedDomains = setOf(
        "2mdn.net", "adform.net", "adgrx.com", "adnxs.com", "adroll.com", "adsafeprotected.com",
        "adsrvr.org", "adsymptotic.com", "adtechus.com", "advertising.com", "amazon-adsystem.com",
        "app-measurement.com", "appnexus.com", "atdmt.com", "bidswitch.net", "branch.io",
        "casalemedia.com", "chartbeat.com", "clarity.ms", "company-target.com", "contextweb.com",
        "criteo.com", "criteo.net", "demdex.net", "doubleclick.net", "doubleverify.com",
        "exelator.com", "eyeota.net", "facebook.net", "flashtalking.com", "gemius.pl",
        "google-analytics.com", "googleadservices.com", "googlesyndication.com", "googletagservices.com",
        "hotjar.com", "hotjar.io", "imrworldwide.com", "indexww.com", "krxd.net", "lijit.com",
        "mathtag.com", "media.net", "mixpanel.com", "moatads.com", "mxptint.net", "narrative.io",
        "openx.net", "outbrain.com", "parsely.com", "permutive.com", "pubmatic.com", "quantserve.com",
        "rlcdn.com", "rubiconproject.com", "scorecardresearch.com", "segment.io", "sharethrough.com",
        "simpli.fi", "smartadserver.com", "sonobi.com", "spotxchange.com", "taboola.com", "tapad.com",
        "teads.tv", "thetradedesk.com", "tribalfusion.com", "turn.com", "undertone.com", "yieldmo.com",
        "yldbt.com", "zemanta.com",
    )
    private val thirdPartyPaths = setOf("adserver", "ads", "advertising", "beacon", "pixels", "trackers")

    fun site(url: HttpUrl) = url.topPrivateDomain() ?: url.host

    fun blocks(url: HttpUrl, pageSite: String?): Boolean {
        val host = url.host
        if (site(url) == pageSite) return false
        if (host == "adservice.google.com" || host == "analytics.google.com" ||
            host == "securepubads.g.doubleclick.net") return true
        if (blockedDomains.any { host == it || host.endsWith(".$it") }) return true
        return pageSite != null && mediaExtension(url.toString()) == null &&
            url.pathSegments.any { it.lowercase() in thirdPartyPaths }
    }
}
