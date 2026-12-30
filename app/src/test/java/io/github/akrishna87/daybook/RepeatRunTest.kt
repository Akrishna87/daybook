package io.github.akrishna87.daybook

import io.github.akrishna87.daybook.model.Agenda
import io.github.akrishna87.daybook.model.Data
import io.github.akrishna87.daybook.model.Dates
import io.github.akrishna87.daybook.model.Note
import io.github.akrishna87.daybook.model.QuickAdd
import io.github.akrishna87.daybook.model.Recording
import io.github.akrishna87.daybook.model.Repeat
import io.github.akrishna87.daybook.model.Task
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.util.Locale

/** Repeating tasks with a start and end date, their week numbers, and voice notes on notes. */
class RepeatRunTest {
    private val today = LocalDate.of(2026, 11, 9) // a Monday
    private val run = Task(
        title = "Gym",
        due = today,
        repeat = Repeat.WEEKLY,
        repeatStart = today,
        repeatEnd = today.plusWeeks(6).minusDays(1),
    )

    @Test
    fun aRunStopsAtItsEndDate() {
        assertEquals(today.plusWeeks(1), Dates.nextOccurrence(run, today))
        val last = run.copy(due = today.plusWeeks(5))
        assertNull(Dates.nextOccurrence(last, today.plusWeeks(5)))
        // Without an end it carries on.
        assertEquals(today.plusWeeks(6), Dates.nextOccurrence(last.copy(repeatEnd = null), today.plusWeeks(5)))
        assertNull(Dates.nextOccurrence(run.copy(repeat = Repeat.NONE), today))
    }

    @Test
    fun weeksAreCountedFromTheStart() {
        assertEquals(1, Dates.weekNumber(today, today))
        assertEquals(1, Dates.weekNumber(today, today.plusDays(6)))
        assertEquals(2, Dates.weekNumber(today, today.plusDays(7)))
        assertNull(Dates.weekNumber(today, today.minusDays(1)))
        assertEquals(6, Dates.totalWeeks(today, today.plusWeeks(6).minusDays(1)))
        assertEquals("Week 1 of 6", Dates.weekLabel(run))
        assertEquals("Week 3 of 6", Dates.weekLabel(run.copy(due = today.plusWeeks(2))))
        assertEquals("Week 3", Dates.weekLabel(run.copy(due = today.plusWeeks(2), repeatEnd = null)))
        // Completed copies of an occurrence keep their week; plain tasks have none.
        assertEquals("Week 2 of 6", Dates.weekLabel(run.copy(due = today.plusWeeks(1), repeat = Repeat.NONE, seriesId = "x", done = true)))
        assertNull(Dates.weekLabel(Task(title = "x", due = today)))
        assertNull(Dates.weekLabel(run.copy(repeatStart = null)))
    }

    @Test
    fun upcomingNumbersItsWeeks() {
        assertEquals("Week 1 · This week · 9–15 Nov", Dates.weekHeading(today, today, Locale.ENGLISH))
        assertEquals("Week 2 · Next week · 16–22 Nov", Dates.weekHeading(today.plusWeeks(1), today, Locale.ENGLISH))
        assertEquals("Week 4 · 30 Nov – 6 Dec", Dates.weekHeading(today.plusWeeks(3), today, Locale.ENGLISH))
    }

    @Test
    fun quickAddReadsTheEnd() {
        val p = QuickAdd.parse("Gym every monday for 6 weeks", today)
        assertEquals("Gym", p.title)
        assertEquals(Repeat.WEEKLY, p.repeat)
        assertEquals(today, p.due)
        assertEquals(today.plusWeeks(6).minusDays(1), p.repeatEnd)

        val u = QuickAdd.parse("Vitamins every day until dec 31", today)
        assertEquals("Vitamins", u.title)
        assertEquals(Repeat.DAILY, u.repeat)
        assertEquals(LocalDate.of(2026, 12, 31), u.repeatEnd)

        val d = QuickAdd.parse("Stretch daily for 10 days", today)
        assertEquals(today.plusDays(9), d.repeatEnd)

        // Without a repeat, "for 2 weeks" is just part of the title.
        val plain = QuickAdd.parse("Book hotel for 2 weeks", today)
        assertEquals("Book hotel for 2 weeks", plain.title)
        assertNull(plain.repeatEnd)
    }

    @Test
    fun startEndAndVoiceNotesAreSaved() {
        val history = run.copy(id = "h", repeat = Repeat.NONE, seriesId = run.id, done = true, doneAt = 5L)
        val note = Note(title = "Standup", recordings = listOf(Recording(id = "r1", file = "voice-1.m4a", durationMs = 12_000L, createdAt = 7L)))
        val back = Data.fromJson(JSONObject(Data(tasks = listOf(run, history), notes = listOf(note)).toJson().toString()))
        assertEquals(run, back.task(run.id))
        assertEquals(history, back.task("h"))
        assertEquals(note.recordings, back.note(note.id)!!.recordings)
        // A note with only a voice note isn't empty.
        assertTrue(!Note(recordings = note.recordings).isBlank)
    }

    @Test
    fun monthlyTasksGoBackToTheirDayAfterAShortMonth() {
        val rent = Task(title = "Rent", due = LocalDate.of(2027, 2, 28), repeat = Repeat.MONTHLY, repeatStart = LocalDate.of(2027, 1, 31))
        assertEquals(LocalDate.of(2027, 3, 31), Dates.nextOccurrence(rent, LocalDate.of(2027, 2, 28)))
        assertEquals(
            listOf(LocalDate.of(2027, 2, 28), LocalDate.of(2027, 3, 31), LocalDate.of(2027, 4, 30), LocalDate.of(2027, 5, 31)),
            Agenda.occurrences(rent, LocalDate.of(2027, 1, 1), LocalDate.of(2027, 5, 31)),
        )
        val leap = Task(title = "Birthday", due = LocalDate.of(2027, 2, 28), repeat = Repeat.YEARLY, repeatStart = LocalDate.of(2024, 2, 29))
        assertEquals(LocalDate.of(2028, 2, 29), Dates.nextOccurrence(leap, LocalDate.of(2027, 2, 28)))
    }

    @Test
    fun puttingOneOffKeepsTheRhythm() {
        // Overdue since Monday and rescheduled to Wednesday: the next one is still on Monday.
        val late = run.copy(due = today.plusDays(2))
        assertEquals(today.plusWeeks(1), Dates.nextOccurrence(late, today.plusDays(2)))
        assertEquals(listOf(today.plusDays(2), today.plusWeeks(1)), Agenda.occurrences(late, today, today.plusWeeks(1)))
    }

    @Test
    fun pickingANewDateMovesTheRun() {
        // The third Monday of the run moved to Wednesday: every Wednesday from here, and still week 3.
        val moved = Dates.moveSeries(run.copy(due = today.plusWeeks(2)), today.plusWeeks(2).plusDays(2))
        assertEquals(today.plusDays(2), moved.repeatStart)
        assertEquals("Week 3 of 6", Dates.weekLabel(moved))
        assertEquals(today.plusWeeks(3).plusDays(2), Dates.nextOccurrence(moved, today))
        // One already put off by two days lands on the day picked, not two days after it.
        assertEquals(today.plusDays(4), Dates.moveSeries(run.copy(due = today.plusDays(2)), today.plusDays(4)).repeatStart)

        val monthly = Task(title = "Rent", due = LocalDate.of(2027, 3, 15), repeat = Repeat.MONTHLY, repeatStart = LocalDate.of(2027, 1, 15))
        val first = Dates.moveSeries(monthly, LocalDate.of(2027, 5, 1))
        assertEquals(LocalDate.of(2027, 6, 1), Dates.nextOccurrence(first, today))
        val last = Dates.moveSeries(monthly, LocalDate.of(2027, 3, 31))
        assertEquals(LocalDate.of(2027, 4, 30), Dates.nextOccurrence(last, today))
        assertEquals(LocalDate.of(2027, 5, 31), Dates.nextOccurrence(last.copy(due = LocalDate.of(2027, 4, 30)), today))

        // A daily task keeps its start and end, unless it moves before the start.
        val daily = run.copy(repeat = Repeat.DAILY)
        assertEquals(daily.copy(due = today.plusDays(1)), Dates.moveSeries(daily, today.plusDays(1)))
        assertEquals(today.minusDays(1), Dates.moveSeries(daily, today.minusDays(1)).repeatStart)
    }

    @Test
    fun tasksFromBuild15AreKept() {
        // As written by the last build from the old repository.
        val json = """{"version":2,"tasks":[
            {"id":"s","title":"Bins","priority":4,"due":"2026-12-14","time":"","repeat":"WEEKLY","repeatStart":"2026-12-07","repeatEnd":"2027-01-11","occurrenceLabel":"","seriesId":"","reminder":true,"done":false,"doneAt":0,"createdAt":1},
            {"id":"r","title":"Bins","priority":4,"due":"2026-12-07","time":"","repeat":"NONE","repeatStart":"","repeatEnd":"","occurrenceLabel":"Week 1 of 6","seriesId":"s","reminder":false,"done":true,"doneAt":5,"createdAt":5}
            ],"projects":[],"notes":[],"notebooks":[],"settings":{"theme":"DARK"}}"""
        val d = Data.fromJson(JSONObject(json))
        assertEquals("Week 2 of 6", Dates.weekLabel(d.task("s")!!))
        assertEquals("Week 1 of 6", Dates.weekLabel(d.task("r")!!))
        assertEquals(d, Data.fromJson(JSONObject(d.toJson().toString())))
    }

    @Test
    fun importedFilesCannotRepeatIdsOrReachOtherFiles() {
        val t = Task(id = "same", title = "a")
        val note = Note(title = "n", recordings = listOf(Recording(file = "../daybook.json")))
        val back = Data.fromJson(JSONObject(Data(tasks = listOf(t, t.copy(title = "b")), notes = listOf(note, note)).toJson().toString()))
        assertEquals(listOf("a"), back.tasks.map { it.title })
        assertEquals(listOf("daybook.json"), back.notes.single().recordings.map { it.file })
    }
}
