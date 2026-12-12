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
    private var sent = false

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
        val web = WebView(this).apply {
            settings.javaScriptEnabled = true; settings.domStorageEnabled = true
            // Google turns away pages it knows are in an app's WebView.
            settings.userAgentString = settings.userAgentString.replace("; wv", "")
            jar.setAcceptThirdPartyCookies(this, true)
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) { if (url?.startsWith(music) == true) take(false) }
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
    private fun take(asked: Boolean) {
        val c = CookieManager.getInstance().getCookie(music)
        if (c != null && ("SAPISID=" in c || "__Secure-3PAPISID=" in c)) {
            CookieManager.getInstance().flush()
            sent = true; GoogleSignIn.done(c); finish()
        } else if (asked) android.widget.Toast.makeText(this, "Sign in first", android.widget.Toast.LENGTH_SHORT).show()
    }

    override fun onDestroy() { if (!sent) GoogleSignIn.done(null); super.onDestroy() }
}
