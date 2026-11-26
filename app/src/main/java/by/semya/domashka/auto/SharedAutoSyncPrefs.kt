package by.semya.domashka.auto

import android.content.Context

/** Дата последнего подбора учебников по ученику — в SharedPreferences. */
class SharedAutoSyncPrefs(context: Context) : AutoSyncPrefs {
    private val p = context.applicationContext.getSharedPreferences("auto-sync", Context.MODE_PRIVATE)
    override fun lastDaily(pupilId: String): String? = p.getString("daily-$pupilId", null)
    override fun setLastDaily(pupilId: String, dayIso: String) {
        p.edit().putString("daily-$pupilId", dayIso).apply()
    }
}
