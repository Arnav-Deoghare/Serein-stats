package com.serein.stats.ui

import android.content.Context
import android.content.pm.ApplicationInfo
import com.serein.stats.R

enum class Category(val label: String, val icon: Int) {
    SOCIAL("Social", R.drawable.ic_category_social),
    WORK("Productivity and finance", R.drawable.ic_category_work),
    SHOPPING("Shopping and food", R.drawable.ic_category_shopping),
    ENTERTAINMENT("Entertainment", R.drawable.ic_category_entertainment),
    GAMES("Games", R.drawable.ic_category_games),
    HEALTH("Health and fitness", R.drawable.ic_category_health),
    TRAVEL("Travel", R.drawable.ic_category_travel),
    READING("News and reading", R.drawable.ic_category_reading),
    OTHER("Other", R.drawable.ic_category_other),
}

private val KNOWN = mapOf(
    Category.SOCIAL to listOf("com.whatsapp", "com.whatsapp.w4b", "com.instagram.android", "com.instagram.barcelona",
        "com.twitter.android", "com.facebook.katana", "com.facebook.orca", "com.snapchat.android", "com.telegram.messenger",
        "org.telegram.messenger", "org.thoughtcrime.securesms", "com.discord", "com.linkedin.android", "com.reddit.frontpage",
        "com.pinterest", "com.google.android.apps.messaging", "com.samsung.android.messaging", "com.samsung.android.dialer",
        "com.google.android.dialer", "com.google.android.apps.tachyon"),
    Category.WORK to listOf("com.google.android.gm", "com.microsoft.teams", "com.microsoft.office.outlook", "com.slack", "com.Slack",
        "us.zoom.videomeetings", "com.google.android.apps.meetings", "com.notion.id", "notion.id", "com.todoist",
        "com.google.android.calendar", "com.samsung.android.calendar", "com.google.android.keep", "com.samsung.android.app.notes",
        "com.google.android.apps.docs", "com.google.android.apps.docs.editors.docs", "com.google.android.apps.docs.editors.sheets",
        "com.android.chrome", "com.sec.android.app.sbrowser", "org.mozilla.firefox", "com.brave.browser", "com.microsoft.emmx",
        "com.openai.chatgpt", "com.anthropic.claude", "com.google.android.apps.bard", "com.github.android",
        "com.phonepe.app", "net.one97.paytm", "com.google.android.apps.nbu.paisa.user", "in.org.npci.upiapp", "com.dreamplug.androidapp",
        "com.zerodha.kite3", "com.nextbillion.groww"),
    Category.SHOPPING to listOf("com.application.zomato", "in.swiggy.android", "com.grofers.customerapp", "com.zeptoconsumerapp",
        "com.bigbasket.mobileapp", "in.amazon.mShop.android.shopping", "com.amazon.mShop.android.shopping", "com.flipkart.android",
        "com.myntra.android", "com.meesho.supply", "com.ril.ajio", "com.dominospizza"),
    Category.ENTERTAINMENT to listOf("com.google.android.youtube", "com.netflix.mediaclient", "com.amazon.avod.thirdpartyclient",
        "in.startv.hotstar", "com.jio.media.ondemand", "com.sonyliv", "tv.twitch.android.app", "com.spotify.music",
        "com.google.android.apps.youtube.music", "com.google.android.music", "com.jio.media.jiobeats", "com.soundcloud.android",
        "com.apple.android.music", "com.bt.bms"),
    Category.HEALTH to listOf("com.google.android.apps.fitness", "com.sec.android.app.shealth", "com.samsung.android.shealth",
        "com.headspace.android", "com.calm.android", "com.strava", "com.hevy"),
    Category.TRAVEL to listOf("com.google.android.apps.maps", "com.waze", "com.ubercab", "com.olacabs.customer", "com.rapido.passenger",
        "com.makemytrip", "cris.org.in.prs.ima", "com.ixigo.train.ixitrain", "com.airbnb.android", "com.booking"),
    Category.READING to listOf("com.amazon.kindle", "com.google.android.apps.books", "com.medium.reader", "com.getpocket.queryandroid",
        "com.google.android.apps.magazines"),
).flatMap { (category, names) -> names.map { it to category } }.toMap()

private val found = java.util.concurrent.ConcurrentHashMap<String, Category>()

/** From the list above, or else the category the app itself declares to Android. Many apps declare none. */
fun categoryOf(ctx: Context, packageName: String): Category = KNOWN[packageName] ?: found.getOrPut(packageName) {
    val info = try { ctx.packageManager.getApplicationInfo(packageName, 0) } catch (e: Exception) { null }
    when (info?.category) {
        ApplicationInfo.CATEGORY_SOCIAL -> Category.SOCIAL
        ApplicationInfo.CATEGORY_PRODUCTIVITY -> Category.WORK
        ApplicationInfo.CATEGORY_AUDIO, ApplicationInfo.CATEGORY_VIDEO -> Category.ENTERTAINMENT
        ApplicationInfo.CATEGORY_GAME -> Category.GAMES
        ApplicationInfo.CATEGORY_MAPS -> Category.TRAVEL
        ApplicationInfo.CATEGORY_NEWS -> Category.READING
        else -> Category.OTHER
    }
}
