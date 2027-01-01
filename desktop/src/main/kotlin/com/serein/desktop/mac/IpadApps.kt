package com.serein.desktop.mac

/**
 * What an iPad app is called. The Mac only gets its id, such as "com.google.ios.youtube", and looking
 * names up would mean going online. So common apps are listed here, and others get a name from their id.
 */
internal fun ipadAppName(id: String): String = NAMES[id.lowercase()] ?: run {
    val parts = id.split('.').filter { it.isNotEmpty() && it.lowercase() !in EMPTY_WORDS }
    val word = parts.lastOrNull() ?: id
    word.replace(Regex("[-_]+"), " ").replace(Regex("(?<=[a-z])(?=[A-Z])"), " ").trim().replaceFirstChar { it.uppercase() }.ifEmpty { id }
}

private val EMPTY_WORDS = setOf("com", "org", "net", "io", "co", "app", "ios", "iphone", "ipad", "mobile", "client", "prod", "production", "release")

private val NAMES = mapOf(
    "com.apple.mobilesafari" to "Safari", "com.apple.mobilemail" to "Mail", "com.apple.mobilenotes" to "Notes",
    "com.apple.mobileslideshow" to "Photos", "com.apple.mobilecal" to "Calendar", "com.apple.mobilesms" to "Messages",
    "com.apple.mobiletimer" to "Clock", "com.apple.mobilephone" to "Phone", "com.apple.mobileaddressbook" to "Contacts",
    "com.apple.mobilestore" to "iTunes Store", "com.apple.appstore" to "App Store", "com.apple.preferences" to "Settings",
    "com.apple.documentsapp" to "Files", "com.apple.ibooks" to "Books", "com.apple.tv" to "TV", "com.apple.camera" to "Camera",
    "com.apple.facetime" to "FaceTime", "com.apple.incallservice" to "Calls", "com.apple.reminders" to "Reminders",
    "com.apple.iwork.pages" to "Pages", "com.apple.iwork.numbers" to "Numbers", "com.apple.iwork.keynote" to "Keynote",
    "com.apple.shortcuts" to "Shortcuts", "com.apple.weather" to "Weather", "com.apple.findmy" to "Find My", "com.apple.maps" to "Maps",
    "com.apple.music" to "Music", "com.apple.podcasts" to "Podcasts", "com.apple.freeform" to "Freeform",
    "com.google.ios.youtube" to "YouTube", "com.google.ios.youtubemusic" to "YouTube Music", "com.google.chrome.ios" to "Chrome",
    "com.google.gmail" to "Gmail", "com.google.drive" to "Google Drive", "com.google.docs" to "Google Docs", "com.google.sheets" to "Google Sheets",
    "com.google.slides" to "Google Slides", "com.google.maps" to "Google Maps", "com.google.photos" to "Google Photos", "com.google.googlemobile" to "Google",
    "com.google.classroom" to "Google Classroom", "com.google.meetings" to "Google Meet", "com.google.calendar" to "Google Calendar",
    "com.netflix.netflix" to "Netflix", "com.amazon.aiv.aivapp" to "Prime Video", "com.amazon.lassen" to "Kindle", "com.disney.disneyplus" to "Disney+",
    "com.spotify.client" to "Spotify", "net.whatsapp.whatsapp" to "WhatsApp", "com.burbn.instagram" to "Instagram", "com.burbn.barcelona" to "Threads",
    "com.facebook.facebook" to "Facebook", "com.facebook.messenger" to "Messenger", "com.zhiliaoapp.musically" to "TikTok",
    "com.toyopagroup.picaboo" to "Snapchat", "com.atebits.tweetie2" to "X", "com.reddit.reddit" to "Reddit", "com.hammerandchisel.discord" to "Discord",
    "ph.telegra.telegraph" to "Telegram", "org.whispersystems.signal" to "Signal", "com.tinyspeck.chatlyio" to "Slack", "us.zoom.videomeetings" to "Zoom",
    "com.linkedin.linkedin" to "LinkedIn", "pinterest" to "Pinterest", "tv.twitch" to "Twitch", "com.microsoft.skype.teams" to "Teams",
    "com.microsoft.office.word" to "Word", "com.microsoft.office.excel" to "Excel", "com.microsoft.office.powerpoint" to "PowerPoint",
    "com.microsoft.onenote" to "OneNote", "com.microsoft.office.outlook" to "Outlook", "com.microsoft.msedge" to "Edge", "com.brave.ios.browser" to "Brave",
    "org.mozilla.ios.firefox" to "Firefox", "com.goodnotesapp.x" to "Goodnotes", "com.gingerlabs.notability" to "Notability", "notion.id" to "Notion",
    "md.obsidian" to "Obsidian", "com.savageinteractive.procreate" to "Procreate", "com.canva.canvaeditor" to "Canva", "com.adobe.adobe-reader" to "Acrobat",
    "com.openai.chat" to "ChatGPT", "com.anthropic.claude" to "Claude", "com.duolingo.duolingomobile" to "Duolingo", "org.videolan.vlc-ios" to "VLC",
    "com.roblox.robloxmobile" to "Roblox",
)
