package com.cinexdr.app

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.cinexdr.GoogleSignIn

/**
 * Google's own sign-in page, for YouTube Music: the person signs in on accounts.google.com itself (two-step, passkeys
 * and all); once it lands on music.youtube.com signed in, its cookies are taken and the page closes. The password
 * never passes through the app. As BitChord (GPL-3.0) does it.
 */
class GoogleLoginActivity : Activity() {
    private val music = "https://music.youtube.com"
    private val tube = "https://www.youtube.com"
    private var sent = false
    /** Signed in: YouTube's own site is opened once too, so the cookies it sets for a signed-in viewer are there (its feed wants them). */
    private var visited = false
    private var web: WebView? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val jar = CookieManager.getInstance()
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setBackgroundColor(Color.rgb(16, 16, 20)); setPadding(24, 60, 24, 16)
            addView(TextView(context).apply { text = "Sign in with Google"; setTextColor(Color.WHITE); textSize = 17f }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(Button(context).apply { text = "Done"; setOnClickListener { take(true) } })
            addView(Button(context).apply { text = "Cancel"; setOnClickListener { finish() } })
        }
        val web = WebView(this).also { this.web = it }.apply {
            settings.javaScriptEnabled = true; settings.domStorageEnabled = true
            // Google turns away pages it knows are in an app's WebView.
            settings.userAgentString = settings.userAgentString.replace("; wv", "")
            jar.setAcceptThirdPartyCookies(this, true)
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    if (url?.startsWith(music) == true && signed() && !visited) { visited = true; view?.loadUrl("$tube/"); view?.postDelayed({ take(false) }, 8_000) }
                    else if (url?.startsWith(tube) == true && visited) take(false)
                }
            }
            loadUrl("https://accounts.google.com/ServiceLogin?ltmpl=music&service=youtube&prompt=select_account&continue=https%3A%2F%2Fmusic.youtube.com%2F")
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(web, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        })
    }

    /** The cookies, once they hold a signed-in session; [asked] by the Done button. */
    private fun signed() = CookieManager.getInstance().getCookie(music)?.let { "SAPISID=" in it || "__Secure-3PAPISID=" in it } == true
    /** Every cookie of both sites, by name: YouTube's own where both have one. */
    private fun cookies(): String? {
        val jar = CookieManager.getInstance()
        val all = LinkedHashMap<String, String>()
        for (u in listOf(music, tube)) jar.getCookie(u)?.split(';')?.map { it.trim() }?.filter { '=' in it }?.forEach { all[it.substringBefore('=')] = it.substringAfter('=') }
        return all.entries.joinToString("; ") { "${it.key}=${it.value}" }.ifEmpty { null }
    }
    private fun take(asked: Boolean) {
        if (sent) return
        val c = cookies()
        if (c != null && ("SAPISID=" in c || "__Secure-3PAPISID=" in c)) {
            CookieManager.getInstance().flush()
            sent = true; GoogleSignIn.done(c); finish()
        } else if (asked) android.widget.Toast.makeText(this, "Sign in first", android.widget.Toast.LENGTH_SHORT).show()
    }

    override fun onDestroy() { if (!sent) GoogleSignIn.done(null); super.onDestroy() }
}
