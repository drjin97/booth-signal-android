package com.drjin.boothsignal

import android.app.Activity
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Login is deliberately interactive.  WebView persists its cookie jar on the
 * device; only the minimum booth.pm cookie header is copied into the
 * Keystore-backed store so a later DownloadManager request can authenticate.
 * This is not a browser automation surface and does not expose cookies to the
 * server or to app logs.
 */
class BoothLoginActivity : Activity() {
    private lateinit var webView: WebView
    private lateinit var session: BoothSessionStore
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        session = BoothSessionStore(this)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(TextView(this).apply { text = "BOOTH에 로그인하세요. 이 화면을 닫으면 세션은 이 휴대폰에만 저장됩니다." })
        status = TextView(this).apply { text = "공식 로그인 페이지를 불러오는 중…" }
        root.addView(status)
        webView = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.javaScriptCanOpenWindowsAutomatically = true
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            webChromeClient = WebChromeClient()
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val allowed = BoothUrlValidator.isAllowedLoginUrl(request.url.toString())
                    if (!allowed) status.text = "보안을 위해 외부 주소 이동을 차단했습니다: ${request.url.host}"
                    return !allowed
                }

                override fun onPageFinished(view: WebView, url: String) {
                    if (BoothUrlValidator.isAllowedLoginUrl(url)) {
                        CookieManager.getInstance().getCookie("https://booth.pm")?.let(session::saveCookies)
                        status.text = if (session.hasSession()) "BOOTH 세션이 휴대폰에 저장되었습니다." else "로그인을 완료해주세요."
                    }
                }

                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                    if (request.isForMainFrame) status.text = "로그인 페이지 오류: ${error.description}"
                }
            }
            loadUrl("https://accounts.booth.pm/users/sign_in")
        }
        root.addView(webView, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
    }

    override fun onDestroy() {
        webView.stopLoading()
        webView.destroy()
        super.onDestroy()
    }
}
