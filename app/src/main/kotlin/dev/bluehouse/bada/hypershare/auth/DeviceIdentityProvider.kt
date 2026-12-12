package dev.bluehouse.bada.hypershare.auth

import android.content.Context
import android.os.Build
import dev.bluehouse.bada.service.receiver.AdvertisedDeviceNames

/**
 * Extracts the device display name once and caches it in process memory
 * and local session storage so every share uses it without repeated IPC/settings lookups.
 */
class DeviceIdentityProvider(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Volatile
    private var cachedDeviceName: String? = null

    fun getDeviceName(): String {
        cachedDeviceName?.let { return it }
        synchronized(this) {
            cachedDeviceName?.let { return it }
            val persisted = prefs.getString(KEY_DEVICE_NAME, null)?.takeIf { it.isNotBlank() }
            val resolved =
                persisted ?: resolveOnce().also { name ->
                    prefs.edit().putString(KEY_DEVICE_NAME, name).apply()
                }
            cachedDeviceName = resolved
            return resolved
        }
    }

    fun updateDeviceName(customName: String): String {
        val sanitized = customName.trim().take(MAX_DEVICE_NAME_LENGTH)
        val finalName = sanitized.ifBlank { resolveOnce() }
        synchronized(this) {
            cachedDeviceName = finalName
            prefs.edit().putString(KEY_DEVICE_NAME, finalName).apply()
        }
        return finalName
    }

    fun clearSessionCache() {
        synchronized(this) {
            cachedDeviceName = null
        }
    }

    private fun resolveOnce(): String {
        val resolved =
            runCatching { AdvertisedDeviceNames.resolve(appContext) }
                .getOrNull()
                ?.trim()
                ?.takeIf { it.isNotBlank() }
                ?: Build.MODEL?.trim()?.takeIf { it.isNotBlank() }
                ?: "Android Device"
        return resolved.take(MAX_DEVICE_NAME_LENGTH)
    }

    private companion object {
        const val PREFS_NAME = "hypershare_session_identity"
        const val KEY_DEVICE_NAME = "cached_device_name"
        const val MAX_DEVICE_NAME_LENGTH = 120
    }
}
