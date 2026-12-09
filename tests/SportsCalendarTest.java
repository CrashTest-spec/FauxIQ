package au.local.foxtellive;

import java.time.Instant;
import java.time.ZoneId;
import org.json.JSONArray;
import org.json.JSONObject;

/** Fixture for scheduled coverage, filters, local dates and simulcasts. */
public final class SportsCalendarTest {
    private static final long NOW = Instant.parse("2026-12-04T09:00:00Z").toEpochMilli();
    private static final ZoneId ZONE = ZoneId.of("Australia/Melbourne");

    public static void main(String[] args) throws Exception {
        JSONObject simulcast = programme("Live: AFL: Collingwood v Geelong", "2026-12-05T08:30:00Z", "2026-12-05T11:00:00Z");
        JSONArray lineup = new JSONArray()
            .put(channel(504, "Fox Footy", "kayo", simulcast,
                programme("AFL Replay: A v B", "2026-12-04T11:00:00Z", "2026-12-04T13:00:00Z"),
                programme("Live: AFL: C v D", "2026-12-01T11:00:00Z", "2026-12-01T13:00:00Z")))
            .put(channel(70, "Seven HD", "freeview", programme("AFL: Collingwood v Geelong (Live)",
                "2026-12-05T08:30:00Z", "2026-12-05T12:00:00Z")))
            .put(channel(506, "Fox Sports Mix", "kayo",
                programme("Live: Formula 1: Qualifying", "2026-12-04T08:30:00Z", "2026-12-04T11:00:00Z"),
                programme("Live: NBA: E v F", "2026-12-12T11:00:00Z", "2026-12-12T13:00:00Z"),
                programme("Live: NBA: G v H", "invalid", "2026-12-04T13:00:00Z")))
            .put(channel(2, "ABC", "freeview", programme("Live: Election Debate",
                "2026-12-04T10:00:00Z", "2026-12-04T11:00:00Z")));

        SportsCalendar.Index calendar = SportsCalendar.index(lineup);
        JSONArray shelves = calendar.page("", NOW, ZONE).getJSONArray("shelves");
        require(shelves.length() == 3, "two dates and one browse menu");
        require(shelves.getJSONObject(1).getString("title").equals("Friday 4 December"), "sorted by date");
        JSONObject current = onlyItem(shelves.getJSONObject(1));
        require(current.getString("subtitle").equals("On now · 506 Fox Sports Mix"), "currently airing sports coverage");
        JSONObject upcoming = onlyItem(shelves.getJSONObject(2));
        require(upcoming.getString("subtitle").startsWith("7:30"), "coverage time uses the TV time zone");
        require(upcoming.getString("subtitle").endsWith("504 Fox Footy / 70 Seven HD"), "one listing, both simulcast channels");

        JSONArray teams = calendar.page("calendar-teams", NOW, ZONE).getJSONArray("shelves").getJSONObject(0).getJSONArray("items");
        require(teams.length() == 2 && teams.getJSONObject(0).getString("title").equals("Collingwood"), "group by team");
        JSONObject team = calendar.page(teams.getJSONObject(0).getString("id"), NOW, ZONE);
        require(onlyItem(team.getJSONArray("shelves").getJSONObject(0)).getString("id").equals(upcoming.getString("id")), "team filter uses schedule");
        JSONArray leagues = calendar.page("calendar-competitions", NOW, ZONE).getJSONArray("shelves").getJSONObject(0).getJSONArray("items");
        require(leagues.length() == 2 && leagues.getJSONObject(1).getString("title").equals("Formula 1"), "group by competition");
        JSONObject details = calendar.page(upcoming.getString("id"), NOW, ZONE);
        require(details.getString("kind").equals("sports-calendar-details"), "display details independently of playback");
        require(details.getString("description").contains("Scheduled coverage") && details.getString("description").contains("Fox Footy"), "details distinguish broadcast time and channel");
        String upcomingId = upcoming.getString("id");
        lineup.getJSONObject(0).getJSONArray("schedule").getJSONObject(0).put("title", "Live: AFL: Different Event");
        require(calendar.page(upcomingId, NOW, ZONE).getString("title").equals("AFL: Collingwood v Geelong"),
            "navigation reuses the snapshot after the source lineup changes");

        long later = Instant.parse("2026-12-05T11:30:00Z").toEpochMilli();
        JSONObject survivingSimulcast = calendar.page(upcomingId, later, ZONE);
        require(survivingSimulcast.getString("description").contains("70 Seven HD")
            && !survivingSimulcast.getString("description").contains("Fox Footy"),
            "expired simulcasts drop out without rebuilding the calendar");
        String expired = calendar.page(upcomingId, Instant.parse("2026-12-05T12:00:00Z").toEpochMilli(), ZONE).getString("warning");
        require(expired.contains("listing has changed"), "expired details are no longer available");
        JSONArray laterShelves = calendar.page("", Instant.parse("2026-12-06T09:00:00Z").toEpochMilli(), ZONE).getJSONArray("shelves");
        require(onlyItem(laterShelves.getJSONObject(1)).getString("title").equals("NBA: E v F"),
            "broadcasts can enter the seven-day horizon without reparsing");
        System.out.println("PASS: sports calendar bounds, time zone, filters, simulcasts, details and snapshot reuse");
    }

    private static JSONObject channel(int number, String name, String provider, JSONObject... programmes) throws Exception {
        JSONArray schedule = new JSONArray();
        for (JSONObject programme : programmes) schedule.put(programme);
        return new JSONObject().put("number", number).put("name", name).put("provider", provider).put("schedule", schedule);
    }

    private static JSONObject programme(String title, String start, String end) throws Exception {
        return new JSONObject().put("title", title).put("start", start).put("end", end);
    }

    private static JSONObject onlyItem(JSONObject shelf) throws Exception {
        JSONArray items = shelf.getJSONArray("items");
        require(items.length() == 1, "one expected listing");
        return items.getJSONObject(0);
    }

    private static void require(boolean valid, String message) {
        if (!valid) throw new AssertionError(message);
    }
}
