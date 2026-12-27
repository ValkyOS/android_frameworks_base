// SPDX-License-Identifier: Apache-2.0
package com.android.systemui.volume.dialog.sliders.ui

import android.content.Context
import android.database.ContentObserver
import android.os.UserHandle
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember

internal data class AtelierSlider(val style: Int, val color: Int, val percent: Boolean)

@Composable
internal fun atelierSlider(context: Context, brightness: Boolean): AtelierSlider {
    val cr = context.contentResolver
    val prefix = if (brightness) "valky_atelier_brightness" else "valky_atelier_volume"
    val link = "valky_atelier_prism_link"
    val shared = "valky_atelier_prism_shared"
    fun read(): AtelierSlider {
        val user = android.app.ActivityManager.getCurrentUser()
        fun setting(key: String, fallback: Int) = Settings.Secure.getIntForUser(cr, key, fallback, user)
        val linked = setting(link, 0) == 1
        val style = if (linked) setting(shared, 1) else setting(prefix + "_pillar", 0)
        return AtelierSlider(style.takeIf { it in 1..8 } ?: 0,
            setting(prefix + "_color", 0xffadcaff.toInt()) or 0xff000000.toInt(),
            setting(prefix + "_percent", 1) != 0)
    }
    val current = remember(context, brightness) { mutableStateOf(read()) }
    DisposableEffect(context, brightness) {
        val observer = object : ContentObserver(android.os.Handler(android.os.Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { current.value = read() }
        }
        val receiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(c: Context, intent: android.content.Intent) {
                current.value = read()
            }
        }
        context.registerReceiver(receiver, android.content.IntentFilter(
            android.content.Intent.ACTION_USER_SWITCHED), Context.RECEIVER_NOT_EXPORTED)
        for (key in listOf(link, shared, prefix + "_pillar", prefix + "_color", prefix + "_percent")) {
            cr.registerContentObserver(Settings.Secure.getUriFor(key), false, observer, UserHandle.USER_ALL)
        }
        current.value = read()
        onDispose {
            cr.unregisterContentObserver(observer)
            context.unregisterReceiver(receiver)
        }
    }
    return current.value
}
