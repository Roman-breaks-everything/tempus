package am.hourlimit

import android.content.Context

/**
 * Режим «Выходной»: в отмеченные дни часовой и дневной лимиты группы не действуют.
 * Вместо них — после каждых 30 минут в приложениях группы перерыв на 5 минут.
 * Счёт 30 минут идёт с конца последнего перерыва (или с полуночи).
 */
object Weekend {
    const val PLAY = 30 * Usage.MIN
    const val BREAK = 5 * Usage.MIN

    class State(val breakEnd: Long, val played: Long, now: Long) {
        val onBreak = now < breakEnd
        /** Сколько ещё можно до перерыва. */
        val left get() = maxOf(0L, PLAY - played)
    }

    private fun sp(c: Context) = c.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun breakEnd(c: Context, groupId: String) = sp(c).getLong("break_$groupId", 0L)

    fun startBreak(c: Context, groupId: String, now: Long): Long {
        val end = now + BREAK
        sp(c).edit().putLong("break_$groupId", end).apply()
        return end
    }

    /** Состояние группы: идёт ли перерыв и сколько наиграно с конца прошлого перерыва. */
    fun state(c: Context, g: Group, raw: Usage.Raw, excluded: List<LongArray>?, now: Long, day: Usage.Day?): State {
        val end = breakEnd(c, g.id)
        val from = maxOf(day?.dayStart ?: Usage.dayStarts(1)[0], end)
        val played = if (now < end) 0L else Usage.usedSince(raw, g.packages, from, now, excluded, day)
        return State(end, played, now)
    }
}
