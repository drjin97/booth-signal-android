package com.drjin.boothsignal

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings

object BatteryOptimizationHelper {
    fun isExempt(context: Context): Boolean =
        (context.getSystemService(Context.POWER_SERVICE) as PowerManager)
            .isIgnoringBatteryOptimizations(context.packageName)

    /** Opens the system list; requesting a package exemption is optional and
     * requires a Play-policy-sensitive permission, so the app does not gate use
     * on it or declare that permission. */
    @Suppress("UNUSED_PARAMETER")
    fun exemptionRequest(context: Context): Intent = optimizationSettings()

    fun optimizationSettings(): Intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)

    fun appDetails(context: Context): Intent = Intent(
        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
        Uri.parse("package:${context.packageName}")
    )
}
