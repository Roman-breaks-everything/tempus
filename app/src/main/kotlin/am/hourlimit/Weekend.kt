package am.hourlimit

import android.content.Context

/**
 * Weekend mode: on selected days the group's hourly and daily limits are off.
 * Instead, after every 30 minutes in the group's apps there is a 5-minute break.
 * The 30 minutes are counted from the end of the last break (or from midnight).
 */
object Weekend {
    const val PLAY = 30 * Usage.MIN
    const val BREAK = 5 * Usage.MIN

    class State(val breakEnd: Long, val played: Long, now: Long) {
        val onBreak = now < breakEnd
        /** Time left until the break. */
        val left get() = maxOf(0L, PLAY - played)
    }

    private fun sp(c: Context) = c.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun breakEnd(c: Context, groupId: String) = sp(c).getLong("break_$groupId", 0L)

    fun startBreak(c: Context, groupId: String, now: Long): Long {
        val end = now + BREAK
        sp(c).edit().putLong("break_$groupId", end).apply()
        return end
    }

    /** Group state: whether a break is on and how much was used since the last break. */
    fun state(c: Context, g: Group, raw: Usage.Raw, excluded: List<LongArray>?, now: Long, day: Usage.Day?): State {
        val end = breakEnd(c, g.id)
        val from = maxOf(day?.dayStart ?: Usage.dayStarts(1)[0], end)
        val played = if (now < end) 0L else Usage.usedSince(raw, g.packages, from, now, excluded, day)
        return State(end, played, now)
    }
}
