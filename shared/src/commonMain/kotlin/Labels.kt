package com.cinexdr

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.serialization.json.Json

/**
 * What sources call their rows, categories, filters and choices, in the language of the app. Words that aren't known (and the
 * names of sites and brands) stay as they are written, and what is asked of the source is always its own word.
 */
object Labels {
    /** A label as sources write it, to what it means; and what that is called in the app's language. */
    internal var meant by mutableStateOf<Map<String, String>>(emptyMap())
    internal var called by mutableStateOf<Map<String, String>>(emptyMap())
    var on by mutableStateOf(true)
    private suspend fun read(name: String): Map<String, String> = runCatching { Json.decodeFromString<Map<String, String>>(com.cinexdr.res.Res.readBytes("files/labels/$name.json").decodeToString()) }.getOrDefault(emptyMap())
    suspend fun use(code: String) { if (meant.isEmpty()) meant = read("meant"); called = if (code == "en") emptyMap() else read(code) }
    fun plain(s: String) = s.trim().lowercase().replace(Regex("\\s+"), " ")
}

private val traditional = "電視劇動漫綜藝韓國樂愛懸戰歷臺灣體類別評熱門紀錄連續陸場運動驚災難親兒習產歐員導護記實驗藝術語種區時間師靈異犯傳記勵職鄉軍偵諜紅無職業選單復戀變態養長壽電話語"
private val simplified = "电视剧动漫综艺韩国乐爱悬战历台湾体类别评热门纪录连续陆场运动惊灾难亲儿习产欧员导护记实验艺术语种区时间师灵异传励职乡军侦谍红无业选单复恋变态养长寿话"

/** [label] of a source, for the one who reads it. */
fun said(label: String): String {
    val meant = Labels.meant; val code = Lang.code
    if (!Labels.on || meant.isEmpty() || label.isBlank()) return label
    // In the app's own language already: the site's wording stands.
    val han = label.any { it in '\u4e00'..'\u9fff' }
    if (code == "en" && label.all { it.code < 128 }) return label
    if (code == "zh" && han && label.none { it in 'a'..'z' || it in traditional && it !in simplified }) return label
    if (code == "zh-Hant" && han && label.none { it in 'a'..'z' || it in simplified && it !in traditional }) return label
    fun one(p: String): String? {
        val bare = p.trim().trimStart { !it.isLetterOrDigit() }
        val m = meant[Labels.plain(p)] ?: meant[Labels.plain(bare)] ?: return null
        return p.trim().removeSuffix(bare) + (if (code == "en") m else Labels.called[m] ?: return null)
    }
    one(label)?.let { return it }
    val parts = label.split(Regex("\\s*[·•|]\\s*"))
    return if (parts.size < 2) label else parts.joinToString(" · ") { one(it) ?: it }
}

/** Of one list: where two come out the same, the source's own word tells them apart. */
fun saidAll(labels: List<String>): List<String> {
    val out = labels.map { said(it) }; val twice = out.groupingBy { it }.eachCount()
    return out.mapIndexed { i, x -> if ((twice[x] ?: 0) > 1 && x != labels[i]) "$x (${labels[i]})" else x }
}
