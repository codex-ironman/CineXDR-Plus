package com.cinexdr

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive

/** A site that wants to see a person before it answers. */
@Immutable data class Check(val site: String, val url: String)

/** The part of an address its owner registers: "a.b.co.uk" is of "b.co.uk". */
fun siteOf(url: String): String? {
    val host = Regex("^https?://(?:[^/@]*@)?([^/:?#]+)", RegexOption.IGNORE_CASE).find(url.trim())?.groupValues?.get(1)?.lowercase()?.trim('.') ?: return null
    if (Regex("[0-9.]+").matches(host)) return host
    val p = host.split('.')
    if (p.size <= 2) return host
    val two = p[p.size - 2] in setOf("co", "com", "net", "org", "gov", "edu", "ac") && p.last().length == 2
    return p.takeLast(if (two) 3 else 2).joinToString(".")
}

/** Whether a page's title is a check's: null is none, true one that only computes, false one that may want a person. */
fun checkOf(title: String): Boolean? {
    val t = title.trim()
    fun of(p: String) = Regex(p, RegexOption.IGNORE_CASE).containsMatchIn(t)
    return when {
        of("^(making sure you('|’|&#39;)re not a bot|проверяем, что вы не бот|vercel security checkpoint|verification\\.\\.\\.$)") -> true
        of("^(just a moment|un instant|einen moment|un momento|um momento|een ogenblik|chwileczkę|один момент|bir dakika|しばらくお待ちください|请稍候|請稍候|잠시만 기다리십시오|performing security verification|checking your browser|security check)|ddos-guard") -> false
        else -> null
    }
}

/** Where something couldn't be reached and a site asks for a person: shows it to them, then [again]. */
@Composable
fun CheckButton(modifier: Modifier = Modifier, again: () -> Unit) {
    val store = LocalStore.current
    val check = store.platform.checks.lastOrNull() ?: return
    val scope = rememberCoroutineScope()
    Button(tr("Open {1}'s check", check.site), null, Look.Primary, modifier) { scope.launch { if (store.platform.openCheck(check)) again() } }
}

/** Whether a source's failure asks for its site in a web view first (Mihon's extensions say so in their words). */
fun wantsSite(error: String?) = error != null && Regex("web ?view", RegexOption.IGNORE_CASE).containsMatchIn(error)

/** Where a manga or anime source asked to be opened in a web view: its page ([t]'s, else the site's) to the person, then [again]. */
@Composable
fun SiteButton(error: String?, sourceId: String?, t: Title?, modifier: Modifier = Modifier, look: Look = Look.Primary, again: () -> Unit) {
    val store = LocalStore.current
    val source = sourceId?.let { store.source(it) }?.takeIf { it.manga != null } ?: return
    if (!wantsSite(error)) return
    val scope = rememberCoroutineScope()
    Button(tr("Open in the browser"), Icons.globe, look, modifier) { scope.launch { if (store.openSite(source, t)) again() } }
}

/**
 * A captcha's box with a plugin's [siteKey], over the site's own page (the key is the site's, and good only there):
 * Turnstile (0x4…, and Cloudflare's test keys 1x…), hCaptcha (a UUID), else reCAPTCHA. Its token is then in `window.__slCap.token`.
 */
fun captchaScript(siteKey: String): String {
    val kind = when {
        Regex("^[0-9]x[0-9A-Za-z_-]+$").matches(siteKey) -> "turnstile"
        Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$", RegexOption.IGNORE_CASE).matches(siteKey) -> "hcaptcha"
        else -> "grecaptcha"
    }
    val src = when (kind) {
        "turnstile" -> "https://challenges.cloudflare.com/turnstile/v0/api.js?onload=__slCapLoad&render=explicit"
        "hcaptcha" -> "https://js.hcaptcha.com/1/api.js?onload=__slCapLoad&render=explicit"
        else -> "https://www.google.com/recaptcha/api.js?onload=__slCapLoad&render=explicit"
    }
    return """
(function(k){ if (window.__slCap) return 1; window.__slCap = { token: null };
  var d = document.createElement('div'); d.style.cssText = 'position:fixed;left:0;top:0;right:0;bottom:0;z-index:2147483647;background:#fff;display:flex;align-items:center;justify-content:center';
  var w = document.createElement('div'); d.appendChild(w); (document.body || document.documentElement).appendChild(d);
  var done = function(t){ if (t) window.__slCap.token = String(t); };
  window.__slCapLoad = function(){ try { window.$kind.render(w, { sitekey: k, callback: done }); } catch (e) { window.__slCap.failed = String(e); } };
  if (window.$kind && window.$kind.render) { window.__slCapLoad(); return 1; }
  var s = document.createElement('script'); s.src = ${JsonPrimitive(src)}; s.async = true;
  s.onerror = function(){ window.__slCap.failed = 'not loaded'; };
  (document.head || document.documentElement).appendChild(s); return 1;
})(${JsonPrimitive(siteKey)})"""
}

/** What a page with [captchaScript] has come to: a token, "!" where the box can't be had there, else null. */
const val CAPTCHA_TOKEN = "(function(){var c=window.__slCap;return !c?null:c.token?c.token:c.failed?'!':null})()"
