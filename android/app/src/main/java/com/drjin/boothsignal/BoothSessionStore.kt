package com.drjin.boothsignal

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * Device-local BOOTH session material.  The cookie header is never sent to the
 * feed backend and is only read by a BOOTH download request.  Clearing this
 * store does not itself clear WebView's cookie jar; BoothLoginActivity does
 * both operations together.
 */
class BoothSessionStore(context: Context) {
    private val prefs = EncryptedSharedPreferences.create(
        context.applicationContext,
        "booth-session",
        MasterKey.Builder(context.applicationContext)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
    )

    fun saveCookies(cookieHeader: String) {
        if (cookieHeader.isNotBlank()) prefs.edit().putString(KEY_COOKIE, cookieHeader).apply()
    }

    fun cookies(): String? = prefs.getString(KEY_COOKIE, null)?.takeIf { it.isNotBlank() }
    fun hasSession(): Boolean = cookies() != null
    fun clear() = prefs.edit().clear().apply()

    companion object { private const val KEY_COOKIE = "booth_cookie_header" }
}
