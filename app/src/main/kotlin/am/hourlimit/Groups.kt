package am.hourlimit

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Группа приложений: название, лимит на скользящий час, дневной лимит (0 — выключен) и набор пакетов. */
data class Group(
    val id: String,
    val name: String,
    val minutes: Int,
    val dailyMinutes: Int = 0,
    val enabled: Boolean = true,
    val packages: Set<String> = emptySet(),
    /** Дни режима «Выходной» (Calendar.DAY_OF_WEEK): лимиты не действуют, только перерывы. */
    val weekendDays: Set<Int> = emptySet(),
) {
    val limitMs get() = minutes * Usage.MIN
    val dailyLimitMs get() = dailyMinutes * Usage.MIN

    fun weekendOn(t: Long): Boolean {
        if (weekendDays.isEmpty()) return false
        val c = java.util.Calendar.getInstance()
        c.timeInMillis = t
        return c.get(java.util.Calendar.DAY_OF_WEEK) in weekendDays
    }
}

object Groups {
    private const val FILE = "settings"
    private const val KEY = "groups"
    private var cachedJson: String? = null
    private var cached: List<Group> = emptyList()

    private fun sp(c: Context) = c.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** Все группы. Если групп ещё нет — одна группа «Соцсети» из старых настроек (или по умолчанию). */
    @Synchronized fun load(c: Context): List<Group> {
        var json = sp(c).getString(KEY, null)
        if (json == null) {
            save(c, listOf(Group("g1", c.getString(R.string.default_group), Prefs.legacyMinutes(c),
                packages = Prefs.legacyPackages(c).toSet())))
            json = sp(c).getString(KEY, "[]") ?: "[]"
        }
        if (json == cachedJson) return cached
        val out = ArrayList<Group>()
        try {
            val a = JSONArray(json)
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                val p = o.optJSONArray("packages")
                val pk = LinkedHashSet<String>()
                if (p != null) for (j in 0 until p.length()) pk.add(p.getString(j))
                val w = o.optJSONArray("weekend")
                val wd = LinkedHashSet<Int>()
                if (w != null) for (j in 0 until w.length()) wd.add(w.getInt(j))
                out.add(Group(
                    id = o.getString("id"),
                    name = o.optString("name", "Group"),
                    minutes = o.optInt("minutes", 5),
                    dailyMinutes = o.optInt("daily", 0),
                    enabled = o.optBoolean("enabled", true),
                    packages = pk,
                    weekendDays = wd,
                ))
            }
        } catch (e: Exception) {
            FileLog.e("groups parse failed", e)
        }
        cachedJson = json
        cached = out
        return out
    }

    @Synchronized fun save(c: Context, groups: List<Group>) {
        val a = JSONArray()
        for (g in groups) {
            a.put(JSONObject().apply {
                put("id", g.id)
                put("name", g.name)
                put("minutes", g.minutes)
                put("daily", g.dailyMinutes)
                put("enabled", g.enabled)
                put("packages", JSONArray().apply { g.packages.forEach { put(it) } })
                put("weekend", JSONArray().apply { g.weekendDays.forEach { put(it) } })
            })
        }
        sp(c).edit().putString(KEY, a.toString()).commit()
    }

    /** Изменить одну группу. */
    fun update(c: Context, id: String, f: (Group) -> Group) = save(c, load(c).map { if (it.id == id) f(it) else it })

    fun newId(groups: List<Group>): String {
        var n = 1
        while (groups.any { it.id == "g$n" }) n++
        return "g$n"
    }

    /** Все пакеты из всех групп (включённых и выключенных). */
    fun allPackages(groups: List<Group>): Set<String> = groups.flatMapTo(LinkedHashSet()) { it.packages }
}
