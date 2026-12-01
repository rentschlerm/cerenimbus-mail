package com.rentschler.cerenimbusmail;

import android.content.Intent;
import android.provider.CalendarContract;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Locale;
import java.util.TimeZone;

/** Minimal iCalendar (.ics) reader for meeting invites, plus calendar-insert intents. */
public final class Ics {

    public static final class Event {
        public String title = "";
        public String location = "";
        public String description = "";
        public long start;
        public long end;
        public boolean allDay;
    }

    private Ics() {}

    /** Returns the first VEVENT in the text, or null if none / no start time. */
    public static Event parse(String ics) {
        if (ics == null) return null;
        String text = ics.replace("\r\n", "\n").replace("\r", "\n")
                .replace("\n ", "").replace("\n\t", "");
        Event ev = null;
        boolean inEvent = false;
        int nested = 0;
        boolean endSet = false;
        for (String line : text.split("\n")) {
            if (line.equalsIgnoreCase("BEGIN:VEVENT")) { inEvent = true; ev = new Event(); continue; }
            if (!inEvent) continue;
            if (line.toUpperCase(Locale.ROOT).startsWith("BEGIN:")) { nested++; continue; }
            if (line.toUpperCase(Locale.ROOT).startsWith("END:")) {
                if (nested > 0) { nested--; continue; }
                break; // END:VEVENT
            }
            if (nested > 0) continue; // skip VALARM etc.

            int colon = findValueColon(line);
            if (colon < 0) continue;
            String head = line.substring(0, colon);
            String value = line.substring(colon + 1);
            String[] parts = head.split(";");
            String name = parts[0].toUpperCase(Locale.ROOT);
            String tzid = null;
            boolean dateOnly = false;
            for (int i = 1; i < parts.length; i++) {
                String p = parts[i];
                if (p.toUpperCase(Locale.ROOT).startsWith("TZID=")) tzid = p.substring(5).replace("\"", "");
                if (p.equalsIgnoreCase("VALUE=DATE")) dateOnly = true;
            }
            switch (name) {
                case "SUMMARY": ev.title = unescape(value); break;
                case "LOCATION": ev.location = unescape(value); break;
                case "DESCRIPTION": ev.description = unescape(value); break;
                case "DTSTART":
                    ev.allDay = dateOnly || value.trim().length() == 8;
                    ev.start = parseDate(value.trim(), tzid, ev.allDay);
                    break;
                case "DTEND":
                    ev.end = parseDate(value.trim(), tzid, dateOnly || value.trim().length() == 8);
                    endSet = ev.end > 0;
                    break;
                default: break;
            }
        }
        if (ev == null || ev.start <= 0) return null;
        if (!endSet || ev.end <= ev.start) {
            ev.end = ev.start + (ev.allDay ? 24L * 3600_000L : 3600_000L);
        }
        if (ev.title.isEmpty()) ev.title = "Meeting";
        return ev;
    }

    private static int findValueColon(String line) {
        boolean quoted = false;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (ch == '"') quoted = !quoted;
            else if (ch == ':' && !quoted) return i;
        }
        return -1;
    }

    private static String unescape(String v) {
        return v.replace("\\n", "\n").replace("\\N", "\n").replace("\\,", ",")
                .replace("\\;", ";").replace("\\\\", "\\").trim();
    }

    private static long parseDate(String v, String tzid, boolean dateOnly) {
        try {
            if (dateOnly) {
                SimpleDateFormat f = new SimpleDateFormat("yyyyMMdd", Locale.US);
                f.setTimeZone(TimeZone.getTimeZone("UTC")); // all-day events must be UTC midnight
                return f.parse(v.substring(0, 8)).getTime();
            }
            SimpleDateFormat f = new SimpleDateFormat("yyyyMMdd'T'HHmmss", Locale.US);
            if (v.endsWith("Z") || v.endsWith("z")) {
                f.setTimeZone(TimeZone.getTimeZone("UTC"));
            } else if (tzid != null) {
                f.setTimeZone(resolveZone(tzid));
            } else {
                f.setTimeZone(TimeZone.getDefault());
            }
            return f.parse(v.substring(0, 15)).getTime();
        } catch (ParseException | RuntimeException e) {
            return 0;
        }
    }

    private static TimeZone resolveZone(String id) {
        TimeZone tz = TimeZone.getTimeZone(id);
        if (!"GMT".equals(tz.getID()) || "GMT".equalsIgnoreCase(id) || "UTC".equalsIgnoreCase(id)) return tz;
        // Outlook often sends Windows zone names; map the common ones.
        String lower = id.toLowerCase(Locale.ROOT);
        if (lower.contains("singapore") || lower.contains("china") || lower.contains("taipei")
                || lower.contains("w. australia") || lower.contains("philippine") || lower.contains("malay"))
            return TimeZone.getTimeZone("Asia/Manila");
        if (lower.contains("pacific")) return TimeZone.getTimeZone("America/Los_Angeles");
        if (lower.contains("mountain")) return TimeZone.getTimeZone("America/Denver");
        if (lower.contains("central") && !lower.contains("europe")) return TimeZone.getTimeZone("America/Chicago");
        if (lower.contains("eastern")) return TimeZone.getTimeZone("America/New_York");
        if (lower.contains("gmt standard") || lower.contains("greenwich")) return TimeZone.getTimeZone("Europe/London");
        if (lower.contains("tokyo")) return TimeZone.getTimeZone("Asia/Tokyo");
        if (lower.contains("india")) return TimeZone.getTimeZone("Asia/Kolkata");
        if (lower.contains("aus eastern")) return TimeZone.getTimeZone("Australia/Sydney");
        return TimeZone.getDefault();
    }

    /** Opens the phone's calendar editor (Google Calendar) prefilled with the invite. */
    public static Intent insertIntent(Event ev) {
        Intent i = new Intent(Intent.ACTION_INSERT)
                .setData(CalendarContract.Events.CONTENT_URI)
                .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, ev.start)
                .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, ev.end)
                .putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, ev.allDay)
                .putExtra(CalendarContract.Events.TITLE, ev.title)
                .putExtra(CalendarContract.Events.EVENT_LOCATION, ev.location)
                .putExtra(CalendarContract.Events.DESCRIPTION, ev.description);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return i;
    }

    /** Calendar editor prefilled from a plain email: subject as title, starting next full hour. */
    public static Intent insertFromEmail(String subject, String from) {
        Calendar cal = Calendar.getInstance();
        cal.add(Calendar.HOUR_OF_DAY, 1);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        Event ev = new Event();
        ev.title = (subject == null || subject.isEmpty()) ? "Follow up on email" : subject;
        ev.description = "From email by " + from;
        ev.start = cal.getTimeInMillis();
        ev.end = ev.start + 3600_000L;
        return insertIntent(ev);
    }
}
