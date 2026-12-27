// SPDX-License-Identifier: Apache-2.0
package com.android.systemui

import android.app.ActivityManager
import android.content.*
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.os.UserHandle
import android.provider.Settings
import kotlinx.coroutines.flow.MutableStateFlow

/** One snapshot for all tiles, refreshed on changes and user switches. */
object Atelier135 {
    val state = MutableStateFlow<Map<String, Int>>(emptyMap())
    private val listeners = mutableSetOf<Runnable>()
    @JvmStatic fun watch(listener: Runnable) { listeners.add(listener) }
    @JvmStatic fun forget(listener: Runnable) { listeners.remove(listener) }
    @JvmStatic fun option(key: String, fallback: Int) = state.value[key] ?: fallback
    @JvmStatic fun start(context: Context) {
        val keys = listOf("shape","cols","intensity","opacity","mute","player","noseek","cell","count","fp_silent")
        val cr = context.contentResolver
        fun reload() {
            val user = ActivityManager.getCurrentUser()
            val next = keys.mapNotNull { k ->
                Settings.Secure.getStringForUser(cr,"va135_" + k,user)?.toIntOrNull()?.let { k to it }
            }.toMap()
            if (next == state.value) return
            state.value = next
            listeners.toList().forEach { it.run() }
        }
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) = reload()
        }
        keys.forEach { cr.registerContentObserver(Settings.Secure.getUriFor("va135_" + it),
                false, observer, UserHandle.USER_ALL) }
        context.registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) = reload()
        }, IntentFilter(Intent.ACTION_USER_SWITCHED), Context.RECEIVER_NOT_EXPORTED)
        reload()
    }
}
