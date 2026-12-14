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

    private var debuggedCalendars = false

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
        debugCalendars()
        val zone = ZoneId.systemDefault()
        val localToday = LocalDate.now(zone)
        val dayStart = localToday.atStartOfDay(zone).toInstant().toEpochMilli()
        val dayEnd = localToday.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val from = localToday.minusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val to = localToday.plusDays(2).atStartOfDay(zone).toInstant().toEpochMilli()

        Log.d("Orbit", "DayCalendar.today(): calendarOn=${settings.calendarOn}, allowed=${allowed()}, from=$from, to=$to")
        if (!settings.calendarOn || !allowed()) return emptyList()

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
}
