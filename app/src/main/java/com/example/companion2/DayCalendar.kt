package com.example.companion2

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import android.util.Log
import androidx.core.content.ContextCompat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

// Today's events from the calendar already on this phone (whatever accounts it syncs with),
// read on the phone with your permission. Used for the morning rundown, so Orbit knows your
// day in conversation, and for a heads-up ring before each event.
class DayCalendar(private val context: Context, private val settings: Settings) {
    data class Event(val id: Long, val title: String, val start: Long, val end: Long, val allDay: Boolean)

    @Volatile private var debuggedCalendars = false

    @Synchronized
    private fun debugCalendars() {
        if (debuggedCalendars) return
        debuggedCalendars = true
        if (!allowed()) return
        try {
            val uri = CalendarContract.Calendars.CONTENT_URI
            val projection = arrayOf(
                CalendarContract.Calendars._ID,
                CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
                CalendarContract.Calendars.ACCOUNT_NAME
            )
            val selection = "${CalendarContract.Calendars.VISIBLE} = 1"
            context.contentResolver.query(uri, projection, selection, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    val displayName = c.getString(1)
                    val accountName = c.getString(2)
                    Log.d("Orbit", "Visible calendar: ID=$id, CALENDAR_DISPLAY_NAME=$displayName, ACCOUNT_NAME=$accountName")
                }
            }
        } catch (e: Exception) {
            Log.w("Orbit", "Failed to query visible calendars", e)
        }
    }

    fun allowed() = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) ==
        PackageManager.PERMISSION_GRANTED

    // Today's events (all-day ones first), or nothing if it's off or not allowed
    fun today(): List<Event> {
        val isAllowed = allowed()
        debugCalendars()
        val zone = ZoneId.systemDefault()
        val localToday = LocalDate.now(zone)
        val dayStart = localToday.atStartOfDay(zone).toInstant().toEpochMilli()
        val dayEnd = localToday.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val from = localToday.minusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val to = localToday.plusDays(2).atStartOfDay(zone).toInstant().toEpochMilli()

        Log.d("Orbit", "DayCalendar.today(): calendarOn=${settings.calendarOn}, allowed=$isAllowed, from=$from, to=$to")
        if (!settings.calendarOn || !isAllowed) return emptyList()

        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, from)
            ContentUris.appendId(it, to)
        }.build()
        val selection = "${CalendarContract.Events.DELETED} = 0 AND ${CalendarContract.Calendars.VISIBLE} = 1"
        val events = mutableListOf<Event>()
        try {
            context.contentResolver.query(
                uri,
                arrayOf(
                    CalendarContract.Instances.EVENT_ID, CalendarContract.Instances.TITLE,
                    CalendarContract.Instances.BEGIN, CalendarContract.Instances.END,
                    CalendarContract.Instances.ALL_DAY
                ),
                selection, null, CalendarContract.Instances.BEGIN
            )?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    val title = c.getString(1)?.trim().orEmpty().ifBlank { "(sans titre)" }
                    val start = c.getLong(2)
                    val end = c.getLong(3)
                    val allDay = c.getInt(4) == 1

                    val isToday = if (allDay) {
                        Instant.ofEpochMilli(start).atZone(ZoneId.of("UTC")).toLocalDate() == localToday
                    } else {
                        start in dayStart until dayEnd
                    }

                    if (isToday) {
                        events.add(Event(id, title, start, end, allDay))
                    }
                }
            }
        } catch (e: Exception) {
            Log.w("Orbit", "Couldn't read the calendar", e)
        }
        val sorted = events.sortedWith(compareBy({ !it.allDay }, { it.start }))
        Log.d("Orbit", "DayCalendar.today(): found ${sorted.size} events: ${sorted.map { "${it.title}(allDay=${it.allDay})" }}")
        return sorted
    }

    // Today's events as short lines for Orbit, e.g. "2:00 PM–3:00 PM: Dentist"
    fun describeToday(): List<String> {
        val clock = DateTimeFormatter.ofPattern("HH:mm", Locale.FRENCH)
        val zone = ZoneId.systemDefault()
        return today().map { e ->
            if (e.allDay) "Toute la journée : ${e.title}"
            else "${clock.format(Instant.ofEpochMilli(e.start).atZone(zone))}–" +
                "${clock.format(Instant.ofEpochMilli(e.end).atZone(zone))} : ${e.title}"
        }
    }

    // Events in range between startDate and endDate (inclusive)
    fun getEventsInRange(startDate: LocalDate, endDate: LocalDate): List<Event> {
        val isAllowed = allowed()
        debugCalendars()
        val zone = ZoneId.systemDefault()
        if (!settings.calendarOn || !isAllowed) return emptyList()

        val (actualStart, actualEnd) = if (startDate.isAfter(endDate)) endDate to startDate else startDate to endDate

        val from = actualStart.minusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val to = actualEnd.plusDays(2).atStartOfDay(zone).toInstant().toEpochMilli()

        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, from)
            ContentUris.appendId(it, to)
        }.build()
        val selection = "${CalendarContract.Events.DELETED} = 0 AND ${CalendarContract.Calendars.VISIBLE} = 1"
        val events = mutableListOf<Event>()
        try {
            context.contentResolver.query(
                uri,
                arrayOf(
                    CalendarContract.Instances.EVENT_ID, CalendarContract.Instances.TITLE,
                    CalendarContract.Instances.BEGIN, CalendarContract.Instances.END,
                    CalendarContract.Instances.ALL_DAY
                ),
                selection, null, CalendarContract.Instances.BEGIN
            )?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    val title = c.getString(1)?.trim().orEmpty().ifBlank { "(sans titre)" }
                    val start = c.getLong(2)
                    val end = c.getLong(3)
                    val allDay = c.getInt(4) == 1

                    val eventDate = if (allDay) {
                        Instant.ofEpochMilli(start).atZone(ZoneId.of("UTC")).toLocalDate()
                    } else {
                        Instant.ofEpochMilli(start).atZone(zone).toLocalDate()
                    }

                    if (eventDate >= actualStart && eventDate <= actualEnd) {
                        events.add(Event(id, title, start, end, allDay))
                    }
                }
            }
        } catch (e: Exception) {
            Log.w("Orbit", "Couldn't read the calendar", e)
        }
        return events.sortedWith(
            compareBy(
                { if (it.allDay) Instant.ofEpochMilli(it.start).atZone(ZoneId.of("UTC")).toLocalDate() else Instant.ofEpochMilli(it.start).atZone(zone).toLocalDate() },
                { !it.allDay },
                { it.start }
            )
        )
    }

    // Events for the next N days (default 14), sorted chronologically
    fun upcoming(days: Int = 14): List<Event> {
        val zone = ZoneId.systemDefault()
        val localToday = LocalDate.now(zone)
        val endDate = localToday.plusDays(days.toLong())
        return getEventsInRange(localToday, endDate)
    }

    // Formats a list of events into readable lines with date, time, and title
    private fun formatEvents(events: List<Event>): List<String> {
        val clock = DateTimeFormatter.ofPattern("HH:mm", Locale.FRENCH)
        val dateFormatter = DateTimeFormatter.ofPattern("EEEE d MMM", Locale.FRENCH)
        val zone = ZoneId.systemDefault()
        return events.map { e ->
            val eventDate = if (e.allDay) {
                Instant.ofEpochMilli(e.start).atZone(ZoneId.of("UTC")).toLocalDate()
            } else {
                Instant.ofEpochMilli(e.start).atZone(zone).toLocalDate()
            }
            val formattedDate = eventDate.format(dateFormatter).replaceFirstChar { it.uppercase(Locale.FRENCH) }
            if (e.allDay) {
                "$formattedDate · Toute la journée : ${e.title}"
            } else {
                "$formattedDate · ${clock.format(Instant.ofEpochMilli(e.start).atZone(zone))}–" +
                    "${clock.format(Instant.ofEpochMilli(e.end).atZone(zone))} : ${e.title}"
            }
        }
    }

    // Upcoming events for the next N days formatted as readable lines
    fun describeUpcoming(days: Int = 14): List<String> {
        return formatEvents(upcoming(days))
    }

    // Events for an arbitrary date range formatted as readable lines
    fun forRange(startDate: LocalDate, endDate: LocalDate): List<String> {
        return formatEvents(getEventsInRange(startDate, endDate))
    }
}
