package com.quietroute.vpn.data

import android.content.Context
import androidx.core.content.edit

/** Small persistent key-value store. */
interface KeyValueStore {
    fun get(key: String): String?
    fun put(key: String, value: String?)
}

/** [KeyValueStore] on SharedPreferences. */
class PrefsStore(context: Context) : KeyValueStore {
    private val prefs = context.getSharedPreferences("quietroute", Context.MODE_PRIVATE)
    override fun get(key: String): String? = prefs.getString(key, null)
    override fun put(key: String, value: String?) = prefs.edit { if (value == null) remove(key) else putString(key, value) }
}
