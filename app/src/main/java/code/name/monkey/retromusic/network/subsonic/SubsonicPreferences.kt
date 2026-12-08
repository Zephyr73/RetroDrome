package code.name.monkey.retromusic.network.subsonic

import android.content.Context
import android.content.SharedPreferences
import code.name.monkey.retromusic.App

object SubsonicPreferences {
    private const val PREFS_NAME = "retro_subsonic_prefs"
    private const val KEY_SERVER_URL = "subsonic_server_url"
    private const val KEY_USERNAME = "subsonic_username"
    private const val KEY_PASSWORD = "subsonic_password"
    private const val KEY_ENABLED = "subsonic_enabled"
    private const val KEY_ALLOW_SELF_SIGNED_SSL = "subsonic_allow_self_signed_ssl"
    private const val KEY_LIBRARY_FILTER = "subsonic_library_filter"
    private const val KEY_LAST_SERVER_TYPE = "subsonic_last_server_type"
    private const val KEY_LAST_SERVER_VERSION = "subsonic_last_server_version"

    const val FILTER_ALL = 0
    const val FILTER_LOCAL = 1
    const val FILTER_SERVER = 2

    @Volatile
    private var sharedPreferences: SharedPreferences? = null

    fun init(context: Context) {
        if (sharedPreferences != null) return
        sharedPreferences = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    private fun getPrefs(): SharedPreferences {
        if (sharedPreferences == null) {
            try {
                init(App.getContext())
            } catch (_: Exception) {
            }
        }
        return sharedPreferences ?: throw IllegalStateException("SubsonicPreferences not initialized")
    }

    var serverUrl: String
        get() = getPrefs().getString(KEY_SERVER_URL, "")?.trimEnd('/') ?: ""
        set(value) = getPrefs().edit().putString(KEY_SERVER_URL, value.trim().trimEnd('/')).apply()

    var username: String
        get() = getPrefs().getString(KEY_USERNAME, "") ?: ""
        set(value) = getPrefs().edit().putString(KEY_USERNAME, value.trim()).apply()

    var password: String
        get() = getPrefs().getString(KEY_PASSWORD, "") ?: ""
        set(value) = getPrefs().edit().putString(KEY_PASSWORD, value).apply()

    var isEnabled: Boolean
        get() = getPrefs().getBoolean(KEY_ENABLED, false)
        set(value) = getPrefs().edit().putBoolean(KEY_ENABLED, value).apply()

    var allowSelfSignedSsl: Boolean
        get() = getPrefs().getBoolean(KEY_ALLOW_SELF_SIGNED_SSL, false)
        set(value) = getPrefs().edit().putBoolean(KEY_ALLOW_SELF_SIGNED_SSL, value).apply()

    var libraryFilter: Int
        get() = getPrefs().getInt(KEY_LIBRARY_FILTER, FILTER_ALL)
        set(value) = getPrefs().edit().putInt(KEY_LIBRARY_FILTER, value).apply()

    val isConfigured: Boolean
        get() = serverUrl.isNotBlank() && username.isNotBlank() && password.isNotBlank()

    val isActive: Boolean
        get() = isEnabled && isConfigured

    var lastServerType: String
        get() = getPrefs().getString(KEY_LAST_SERVER_TYPE, "") ?: ""
        set(value) = getPrefs().edit().putString(KEY_LAST_SERVER_TYPE, value).apply()

    var lastServerVersion: String
        get() = getPrefs().getString(KEY_LAST_SERVER_VERSION, "") ?: ""
        set(value) = getPrefs().edit().putString(KEY_LAST_SERVER_VERSION, value).apply()
}
