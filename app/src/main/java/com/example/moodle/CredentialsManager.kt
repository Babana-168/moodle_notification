import android.content.Context
import android.content.SharedPreferences

object CredentialsManager {
    private const val PREFS_NAME = "moodle_widget_prefs"
    private const val KEY_USERNAME = "username"
    private const val KEY_PASSWORD = "password"
    private const val KEY_UPDATE_INTERVAL = "update_interval_hours"
    private fun getPreferences(context: Context): SharedPreferences {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    fun saveCredentials(context: Context, username: String, password: String, intervalHours: Long) {
        val editor = getPreferences(context).edit()
        editor.putString(KEY_USERNAME, username)
        editor.putString(KEY_PASSWORD, password)
        // ▼▼▼ この行を追加 ▼▼▼
        editor.putLong(KEY_UPDATE_INTERVAL, intervalHours)
        editor.apply()
    }

    fun loadCredentials(context: Context): Pair<String?, String?> {
        val prefs = getPreferences(context)
        val username = prefs.getString(KEY_USERNAME, null)
        val password = prefs.getString(KEY_PASSWORD, null)
        return Pair(username, password)
    }
    fun loadUpdateInterval(context: Context): Long {
        val prefs = getPreferences(context)
        // デフォルト値を 6 時間にする
        return prefs.getLong(KEY_UPDATE_INTERVAL, 6L)
    }
}