package com.openlane.vpn

import com.openlane.vpn.data.KeyValueStore
import platform.Foundation.NSUserDefaults

class IosStore : KeyValueStore {
    private val d = NSUserDefaults.standardUserDefaults
    override fun get(key: String): String? = d.stringForKey(key)
    override fun put(key: String, value: String?) {
        if (value == null) d.removeObjectForKey(key) else d.setObject(value, forKey = key)
    }
}
