package dev.slate.ime.ui

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.Configuration
import android.os.PowerManager
import android.provider.Settings

data class GlassTheme(
    val dark: Boolean,
    val opaque: Boolean,
    val panel: Int,
    val key: Int,
    val actionKey: Int,
    val text: Int,
    val secondaryText: Int,
    val accent: Int,
    val onAccent: Int,
    val hairline: Int,
    val trail: Int
) {
    val rimLight = if (dark) 0x53ffffff else 0xcbffffff.toInt()
    val rimDark = if (dark) 0x75313539 else 0x5353595c
    val shadow = if (dark) 0x44000000 else 0x2321262a
    val faceSheen = if (dark) 0x20ffffff else 0x50ffffff
    val touchSheen = if (dark) 0x45ffffff else 0x29ffffff
    val lensTop = if (dark) 0xff51565a.toInt() else 0xfffafbfb.toInt()
    val lensBody = if (dark) 0xff404448.toInt() else 0xfff0f2f3.toInt()
    val lensFoot = if (dark) 0xff393d40.toInt() else 0xffe9ecee.toInt()

    companion object {
        fun resolve(context: Context, darkOverride: Boolean? = null): GlassTheme {
            val dark = darkOverride ?: (
                context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
                    Configuration.UI_MODE_NIGHT_YES
                )
            val resolver = context.contentResolver
            val highContrast = try {
                Settings.Secure.getInt(resolver, "high_text_contrast_enabled", 0) != 0
            } catch (_: SecurityException) {
                // Some vendor builds restrict the secure setting. Prefer the legible material.
                true
            }
            val animationsDisabled = !ValueAnimator.areAnimatorsEnabled() || try {
                Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
            } catch (_: SecurityException) {
                false
            }
            val opaque = highContrast || animationsDisabled ||
                context.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true
            return if (dark) {
                GlassTheme(
                    true, opaque,
                    if (opaque) 0xff181a1c.toInt() else 0xdf202326.toInt(),
                    if (opaque) 0xff303336.toInt() else 0xde3a3d40.toInt(),
                    if (opaque) 0xff424649.toInt() else 0xdb45494c.toInt(),
                    0xfff5f6f6.toInt(), 0xffc1c5c7.toInt(), 0xffaec6b6.toInt(),
                    0xff17231d.toInt(), 0x3dffffff, 0xbde9ecec.toInt()
                )
            } else {
                GlassTheme(
                    false, opaque,
                    if (opaque) 0xffe3e5e6.toInt() else 0xdbdddfe1.toInt(),
                    if (opaque) 0xfffafafa.toInt() else 0xdcfafbfb.toInt(),
                    if (opaque) 0xffd6d8da.toInt() else 0xdfd2d5d7.toInt(),
                    0xff202427.toInt(), 0xff474d50.toInt(), 0xff486656.toInt(),
                    0xfffafcfb.toInt(), 0x43282c2e, 0x914c5356.toInt()
                )
            }
        }
    }
}
