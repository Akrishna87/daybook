package io.github.akrishna87.daybook.model

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale

/** How a due date reads and which colour it gets, like Todoist: red overdue, green today, and so on. */
enum class DueTone { OVERDUE, TODAY, TOMORROW, THIS_WEEK, LATER }

/** Date sums and task ordering shared by every screen, the widget and the reminders. Plain Kotlin, so it is unit tested. */
object Dates {

    fun weekStart(settings: Settings): DayOfWeek = if (settings.weekStartsSunday) DayOfWeek.SUNDAY else DayOfWeek.MONDAY

    /** The first day of the week containing [day]. */
    fun startOfWeek(day: LocalDate, weekStart: DayOfWeek): LocalDate = day.minusDays(((day.dayOfWeek.value - weekStart.value + 7) % 7).toLong())

    /** The month as rows of seven days, with nulls before the 1st and after the last day. */
    fun monthGrid(month: YearMonth, weekStart: DayOfWeek): List<List<LocalDate?>> {
        val lead = (month.atDay(1).dayOfWeek.value - weekStart.value + 7) % 7
        val cells = List<LocalDate?>(lead) { null } + (1..month.lengthOfMonth()).map { month.atDay(it) }
        return (cells + List((7 - cells.size % 7) % 7) { null }).chunked(7)
    }

    fun timeFormatter(is24Hour: Boolean, locale: Locale = Locale.getDefault()): DateTimeFormatter =
        DateTimeFormatter.ofPattern(if (is24Hour) "HH:mm" else "h:mm a", locale)

    /** "Today", "Tomorrow", "Yesterday", a weekday within the next week, otherwise "9 Oct" (with the year if it's another year). */
    fun dayLabel(day: LocalDate, today: LocalDate, locale: Locale = Locale.getDefault()): String {
        val days = ChronoUnit.DAYS.between(today, day)
        return when {
            days == 0L -> "Today"
            days == 1L -> "Tomorrow"
            days == -1L -> "Yesterday"
            days in 2..6 -> day.dayOfWeek.getDisplayName(TextStyle.FULL, locale)
            day.year == today.year -> DateTimeFormatter.ofPattern("d MMM", locale).format(day)
            else -> DateTimeFormatter.ofPattern("d MMM yyyy", locale).format(day)
        }
    }

    /** "Today 09:00", "Friday", "9 Oct"… or null without a due date. */
    fun dueLabel(task: Task, today: LocalDate, is24Hour: Boolean, locale: Locale = Locale.getDefault()): String? {
        val due = task.due ?: return null
        val day = dayLabel(due, today, locale)
        return task.time?.let { "$day ${timeFormatter(is24Hour, locale).format(it)}" } ?: day
    }

    /** A long heading for a day: "Today · Sat 3 Oct". */
    fun dayHeading(day: LocalDate, today: LocalDate, locale: Locale = Locale.getDefault()): String {
        val date = DateTimeFormatter.ofPattern(if (day.year == today.year) "EEE d MMM" else "EEE d MMM yyyy", locale).format(day)
        return when (ChronoUnit.DAYS.between(today, day)) {
            0L -> "Today · $date"
            1L -> "Tomorrow · $date"
            else -> date
        }
    }

    fun tone(task: Task, now: LocalDateTime): DueTone? {
        val due = task.due ?: return null
        val today = now.toLocalDate()
        return when {
            isOverdue(task, now) -> DueTone.OVERDUE
            due == today -> DueTone.TODAY
            due == today.plusDays(1) -> DueTone.TOMORROW
            due.isBefore(today.plusDays(7)) -> DueTone.THIS_WEEK
            else -> DueTone.LATER
        }
    }

    /** Due before today, or due earlier today at a time that has passed. */
    fun isOverdue(task: Task, now: LocalDateTime): Boolean {
        if (task.done) return false
        val due = task.due ?: return false
        val today = now.toLocalDate()
        if (due.isBefore(today)) return true
        val time = task.time ?: return false
        return due == today && time.isBefore(now.toLocalTime())
    }

    /**
     * The next date a repeating task comes round after it's completed: later than its current date and
     * not before today, or null when that would be after its end date (so the series is finished).
     * Counted from the run's start, so putting one occurrence off doesn't change the rhythm, and a
     * monthly task on the 31st goes back to the 31st after a shorter month.
     */
    fun nextOccurrence(task: Task, today: LocalDate): LocalDate? {
        val due = task.due ?: return null
        if (task.repeat == Repeat.NONE) return null
        val next = Agenda.firstOnOrAfter(runStart(task, due), task.repeat, maxOf(due.plusDays(1), today))
        val end = task.repeatEnd
        return if (end != null && next.isAfter(end)) null else next
    }

    /** Where a repeating task's dates are counted from: its start date, or [due] if it has none. */
    fun runStart(task: Task, due: LocalDate): LocalDate = task.repeatStart?.takeIf { !it.isAfter(due) } ?: due

    /**
     * A task given a new date by hand. A repeating one carries on from there ("every Monday" moved to a
     * Wednesday becomes every Wednesday) and keeps its place in the run, so its start and end move too.
     */
    fun moveSeries(task: Task, newDue: LocalDate): Task {
        val old = task.due
        val start = task.repeatStart
        if (task.repeat == Repeat.NONE || old == null || start == null) return task.copy(due = newDue)
        // Every day (or weekday) has no particular day to move: only a date before the start moves the start.
        if (task.repeat == Repeat.DAILY || task.repeat == Repeat.WEEKDAYS) return task.copy(due = newDue, repeatStart = minOf(start, newDue))
        val newStart = if (task.repeat == Repeat.WEEKLY) {
            newDue.minusWeeks(maxOf(0, ChronoUnit.WEEKS.between(start, old)))
        } else {
            // The same number of months or years back, on the new date's day (further back if that month is too short).
            val step = if (task.repeat == Repeat.MONTHLY) 1L else 12L
            val apart = if (task.repeat == Repeat.MONTHLY) ChronoUnit.MONTHS.between(YearMonth.from(start), YearMonth.from(old)) else (old.year - start.year) * 12L
            var month = YearMonth.from(newDue).minusMonths(maxOf(0, apart))
            while (month.lengthOfMonth() < newDue.dayOfMonth) month = month.minusMonths(step)
            month.atDay(newDue.dayOfMonth)
        }
        return task.copy(due = newDue, repeatStart = newStart, repeatEnd = task.repeatEnd?.plusDays(ChronoUnit.DAYS.between(old, newDue)))
    }

    /** Which week of a run [day] falls in, counting the week that starts on [start] as week 1. Null before the start. */
    fun weekNumber(start: LocalDate, day: LocalDate): Int? {
        val days = ChronoUnit.DAYS.between(start, day)
        return if (days < 0) null else (days / 7).toInt() + 1
    }

    /** How many weeks a run from [start] to [end] spans (a partial last week counts). */
    fun totalWeeks(start: LocalDate, end: LocalDate): Int = weekNumber(start, end) ?: 0

    /**
     * "Week 2 of 6" (or "Week 2" without an end date) for a repeating task with a start date, at its
     * due date. Completed copies of an occurrence keep the week they were done in.
     */
    fun weekLabel(task: Task): String? {
        if (task.occurrenceLabel.isNotEmpty()) return task.occurrenceLabel
        if (task.repeat == Repeat.NONE && task.seriesId == null) return null
        val start = task.repeatStart ?: return null
        val day = task.due ?: return null
        val week = weekNumber(start, day) ?: return null
        val end = task.repeatEnd
        return if (end != null && !end.isBefore(start)) "Week $week of ${totalWeeks(start, end)}" else "Week $week"
    }

    /** "Starts 9 Nov · Ends 20 Dec" style summary of a repeating task's run, or null if it has neither. */
    fun runLabel(task: Task, today: LocalDate, locale: Locale = Locale.getDefault()): String? {
        val parts = listOfNotNull(
            task.repeatStart?.let { "Starts ${dayLabel(it, today, locale)}" },
            task.repeatEnd?.let { "Ends ${dayLabel(it, today, locale)}" },
        )
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }

    /**
     * A heading for a week in Upcoming, numbered from the current week: "Week 1 · This week · 9–15 Nov",
     * "Week 2 · Next week · 16–22 Nov", then "Week 3 · 23–29 Nov".
     */
    fun weekHeading(weekStartDay: LocalDate, thisWeek: LocalDate, locale: Locale = Locale.getDefault()): String {
        val n = (ChronoUnit.DAYS.between(thisWeek, weekStartDay) / 7).toInt() + 1
        val end = weekStartDay.plusDays(6)
        val range = if (weekStartDay.month == end.month) {
            "${weekStartDay.dayOfMonth}–${DateTimeFormatter.ofPattern("d MMM", locale).format(end)}"
        } else {
            "${DateTimeFormatter.ofPattern("d MMM", locale).format(weekStartDay)} – ${DateTimeFormatter.ofPattern("d MMM", locale).format(end)}"
        }
        val name = when (n) {
            1 -> "This week · "
            2 -> "Next week · "
            else -> ""
        }
        return "Week $n · $name$range"
    }

    /** One repeat on from [day], in a run that started on [start]. */
    fun step(day: LocalDate, repeat: Repeat, start: LocalDate): LocalDate = when (repeat) {
        Repeat.NONE -> day
        Repeat.DAILY -> day.plusDays(1)
        Repeat.WEEKDAYS -> {
            var d = day.plusDays(1)
            while (d.dayOfWeek == DayOfWeek.SATURDAY || d.dayOfWeek == DayOfWeek.SUNDAY) d = d.plusDays(1)
            d
        }
        Repeat.WEEKLY -> day.plusWeeks(1)
        Repeat.MONTHLY -> backToStartDay(day, day.plusMonths(1), start)
        Repeat.YEARLY -> backToStartDay(day, day.plusYears(1), start)
    }

    /** [next], moved back to the start's day of the month if [day] was only earlier because its month was short. */
    private fun backToStartDay(day: LocalDate, next: LocalDate, start: LocalDate): LocalDate =
        if (day.dayOfMonth == day.lengthOfMonth() && start.dayOfMonth > day.dayOfMonth) next.withDayOfMonth(minOf(start.dayOfMonth, next.lengthOfMonth())) else next

    /** Todoist order: by date (undated last), timed tasks first within a day, then priority, then the order they were added. */
    val taskOrder: Comparator<Task> = compareBy<Task>(
        { it.due == null },
        { it.due },
        { it.time == null },
        { it.time },
        { it.priority },
        { it.createdAt },
    )

    /** Within one day or project: priority first, then time, then the order they were added. */
    val priorityOrder: Comparator<Task> = compareBy<Task>({ it.priority }, { it.due == null }, { it.due }, { it.time == null }, { it.time }, { it.createdAt })

    /** Open tasks due before today. */
    fun overdue(tasks: List<Task>, today: LocalDate): List<Task> =
        tasks.filter { !it.done && it.due != null && it.due.isBefore(today) }.sortedWith(taskOrder)

    /** Open tasks due on [day]. */
    fun dueOn(tasks: List<Task>, day: LocalDate): List<Task> =
        tasks.filter { !it.done && it.due == day }.sortedWith(taskOrder)

    /** Tasks finished on [day], for the "done today" count. */
    fun completedOn(tasks: List<Task>, day: LocalDate, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): List<Task> =
        tasks.filter { it.done && it.doneAt > 0 && java.time.Instant.ofEpochMilli(it.doneAt).atZone(zone).toLocalDate() == day }

    /** A project's (or the Inbox's) open top-level tasks. */
    fun inProject(tasks: List<Task>, projectId: String): List<Task> =
        tasks.filter { !it.done && it.parentId == null && it.projectId == projectId }.sortedWith(taskOrder)

    fun withLabel(tasks: List<Task>, label: String): List<Task> =
        tasks.filter { !it.done && it.labels.any { l -> l.equals(label, true) } }.sortedWith(taskOrder)

    /** When a task's reminder should go off, or null if it has none (no time, already done, or switched off). */
    fun reminderAt(task: Task): LocalDateTime? {
        if (task.done || !task.reminder) return null
        val due = task.due ?: return null
        val time = task.time ?: return null
        return LocalDateTime.of(due, time)
    }

    fun shortDate(millis: Long, today: LocalDate, locale: Locale = Locale.getDefault(), zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): String {
        val day = java.time.Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()
        return when (day) {
            today -> "Today"
            today.minusDays(1) -> "Yesterday"
            else -> DateTimeFormatter.ofPattern(if (day.year == today.year) "d MMM" else "d MMM yyyy", locale).format(day)
        }
    }

    /** A sensible default time for a new reminder: the next whole hour. */
    fun nextHour(now: LocalTime): LocalTime = if (now.hour == 23) LocalTime.of(23, 30) else LocalTime.of(now.hour + 1, 0)
}
