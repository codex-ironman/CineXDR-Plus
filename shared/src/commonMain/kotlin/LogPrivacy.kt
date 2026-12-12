package com.cinexdr

/** Omit credential-bearing suffixes even if a header contains spaces or multiple cookies. */
private val credentials = Regex("""(?i)\b(?:authorization|(?:set-)?cookie|(?:access|refresh|id|po)[_-]?token|token|api[_-]?key|password|passwd|secret|(?:sa|a)?pisid|(?:__Secure-[13]P)?S(?:APISID|ID(?:TS|CC)?)|x-goog-visitor-id|visitorData|datasync_id|sessionid|oauth|signature)["']?\s*[:=]""")
private val authValue = Regex("""(?i)\b(?:Bearer|Basic|SAPISID(?:1P|3P)?HASH)\s+\S+""")
private val logLink = Regex("""(?i)\b(?:https?|rtsp|ftp|smb|content|file)(?:://|%3a%2f%2f)\S+""")
private val logEmail = Regex("""[\w.+-]+@[\w.-]+\.[A-Za-z]{2,}""")

internal fun safeLogLine(line: String): String {
    val cut = credentials.find(line)?.range?.last
    val safe = if (cut == null) line else line.take(cut + 1) + " [hidden]"
    val clean = authValue.replace(logLink.replace(safe, "[link]"), "[hidden]")
    return if ('@' in clean) logEmail.replace(clean, "[email]") else clean
}
