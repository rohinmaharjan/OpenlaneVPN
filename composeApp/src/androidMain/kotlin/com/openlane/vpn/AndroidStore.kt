package com.openlane.vpn

import android.content.Context
import com.openlane.vpn.data.KeyValueStore

class AndroidStore(context: Context) : KeyValueStore {
    private val prefs = context.getSharedPreferences("openlane", Context.MODE_PRIVATE)
    override fun get(key: String): String? = prefs.getString(key, null)
    override fun put(key: String, value: String?) {
        prefs.edit().apply { if (value == null) remove(key) else putString(key, value) }.apply()
    }
}
