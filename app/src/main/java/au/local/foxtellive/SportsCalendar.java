package au.local.foxtellive;

import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Lists scheduled sports broadcasts from the same lineup as the TV guide. */
final class SportsCalendar {
    private static final Locale AU = Locale.forLanguageTag("en-AU");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("h:mm a", AU);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEEE d MMMM", AU);
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("EEE d MMM, h:mm a", AU);
    private static final Pattern LIVE = Pattern.compile("(?iu)^(?:\\[live]|live\\b)[:\\s–—-]*");
    private static final Pattern LIVE_SUFFIX = Pattern.compile("(?iu)\\s+(?:\\(live\\)|\\[live])$");
    private static final Pattern MATCHUP = Pattern.compile("(?iu)\\s+(?:vs?\\.?|versus)\\s+");
    private static final Pattern REPEATED = Pattern.compile(
        "(?iu)\\b(?:replay(?:s)?|highlights?|classic matches|mini[- ]match|press conference)\\b");
    private static final String TEAMS = "calendar-teams";
    private static final String COMPETITIONS = "calendar-competitions";

    private record Competition(String name, Pattern aliases) {
        Competition(String name, String aliases) {
            this(name, Pattern.compile("(?iu)(?<![\\p{L}\\p{N}])(?:" + aliases + ")(?![\\p{L}\\p{N}])"));
        }
    }

    private static final List<Competition> LEAGUES = Arrays.asList(
        new Competition("AFLW", "aflw|afl women's"), new Competition("AFL", "afl"),
        new Competition("NRLW", "nrlw|nrl women's"), new Competition("NRL", "nrl|state of origin"),
        new Competition("Big Bash League", "big bash league|big bash|wbbl|bbl"),
        new Competition("The Ashes", "ashes"), new Competition("WNBA", "wnba"),
        new Competition("NBA", "nba"), new Competition("NFL", "nfl"), new Competition("NBL", "nbl"),
        new Competition("MLB", "mlb|major league baseball"), new Competition("NHL", "nhl"),
        new Competition("Formula 1", "formula 1|f1"), new Competition("Formula 2", "formula 2|f2"),
        new Competition("MotoGP", "motogp"), new Competition("Supercars", "supercars|bathurst 1000"),
        new Competition("A-League", "a[- ]league"), new Competition("Premier League", "premier league"),
        new Competition("Champions League", "champions league"), new Competition("La Liga", "la liga"),
        new Competition("Bundesliga", "bundesliga"), new Competition("Serie A", "serie a"),
        new Competition("Ligue 1", "ligue 1"), new Competition("Super Rugby", "super rugby"),
        new Competition("The Rugby Championship", "rugby championship"),
        new Competition("Suncorp Super Netball", "super netball"), new Competition("Wimbledon", "wimbledon"),
        new Competition("Australian Open", "australian open"), new Competition("Roland Garros", "roland garros|french open"),
        new Competition("US Open", "u\\.?s\\.? open"), new Competition("PGA Tour", "pga tour"),
        new Competition("ATP Tour", "atp tour"), new Competition("WTA Tour", "wta tour"),
        new Competition("UFC", "ufc"));

    private record EventKey(long start, String title) {}

    private record Broadcast(long end, String title, String description,
                             String competition, List<String> teams, String channel) {}

    private record Event(String id, long start, long end, List<Broadcast> broadcasts) {
        Broadcast activeBroadcast(long now) {
            for (Broadcast broadcast : broadcasts)
                if (broadcast.end() > now) return broadcast;
            return null;
        }

        String channelNames(long now) {
            if (broadcasts.size() == 1) return broadcasts.get(0).channel();
            var names = new LinkedHashSet<String>();
            for (Broadcast broadcast : broadcasts)
                if (broadcast.end() > now) names.add(broadcast.channel());
            return String.join(" / ", names);
        }
    }

    private record Group(String id, String name, boolean byTeam, List<Event> events) {
        boolean matches(Broadcast broadcast) {
            if (!byTeam) return name.equalsIgnoreCase(broadcast.competition());
            for (String team : broadcast.teams())
                if (name.equalsIgnoreCase(team)) return true;
            return false;
        }
    }

    private SportsCalendar() {}

    /** Snapshot of parsed programmes. Page requests never read or reparse the lineup. */
    static final class Index {
        private final List<Event> events;
        private final Map<String, Event> eventsById;
        private final Map<String, Group> teams;
        private final Map<String, Group> competitions;

        private Index(List<Event> events) {
            this.events = Collections.unmodifiableList(events);
            Map<String, Event> byId = new LinkedHashMap<>();
            for (Event event : events) byId.put(event.id(), event);
            eventsById = Collections.unmodifiableMap(byId);
            teams = groups(events, true);
            competitions = groups(events, false);
        }

        JSONObject page(String selection, long now, ZoneId zone) throws JSONException {
            long until = Instant.ofEpochMilli(now).plus(7, ChronoUnit.DAYS).toEpochMilli();
            if (selection.isEmpty()) {
                JSONArray waysToBrowse = new JSONArray().put(card(TEAMS, "By Team", ""))
                    .put(card(COMPETITIONS, "By Competition", ""));
                JSONArray shelves = new JSONArray().put(shelf("Browse", waysToBrowse));
                appendSchedule(shelves, events, null, now, until, zone);
                if (shelves.length() == 1)
                    return SportsCalendar.page("Sports Calendar", "", new JSONArray(), "No upcoming sports broadcasts in the TV guide.");
                return SportsCalendar.page("Sports Calendar", "", shelves, "");
            }
            if (selection.equals(TEAMS) || selection.equals(COMPETITIONS)) {
                boolean byTeam = selection.equals(TEAMS);
                JSONArray entries = new JSONArray();
                for (Group group : (byTeam ? teams : competitions).values()) {
                    int matches = countMatches(group, now, until);
                    if (matches > 0)
                        entries.put(card(group.id(), group.name(), matches + (matches == 1 ? " broadcast" : " broadcasts")));
                }
                String title = byTeam ? "By Team" : "By Competition";
                JSONArray shelves = entries.length() > 0 ? new JSONArray().put(shelf(title, entries)) : new JSONArray();
                return SportsCalendar.page(title, "", shelves, entries.length() == 0 ? "The TV guide does not name any "
                    + (byTeam ? "teams" : "competitions") + " for the upcoming broadcasts." : "");
            }
            Event event = eventsById.get(selection);
            if (event != null && event.start() < until && event.end() > now)
                return detail(event, event.activeBroadcast(now), now, zone);
            Group group = selection.startsWith(TEAMS + ":") ? teams.get(selection) : competitions.get(selection);
            if (group != null) {
                JSONArray shelves = new JSONArray();
                appendSchedule(shelves, group.events(), group, now, until, zone);
                if (shelves.length() > 0) return SportsCalendar.page(group.name(), "", shelves, "");
            }
            return SportsCalendar.page("Sports Calendar", "", new JSONArray(), "This listing has changed. Open Sports Calendar again.");
        }
    }

    static Index index(JSONArray lineup) {
        Map<EventKey, List<Broadcast>> found = new LinkedHashMap<>();
        for (int index = 0; index < lineup.length(); index++) {
            JSONObject station = lineup.optJSONObject(index);
            if (station == null) continue;
            JSONArray schedule = station.optJSONArray("schedule");
            String channel = station.optString("name").trim();
            if (schedule == null || channel.isEmpty()) continue;
            int number = station.optInt("number", -1);
            boolean sportsChannel = CompanionGuide.sports(station) && !channel.equalsIgnoreCase("Fox Sports News");
            if (number > 0) channel = number + " " + channel;
            for (int row = 0; row < schedule.length(); row++) {
                JSONObject programme = schedule.optJSONObject(row);
                if (programme == null) continue;
                String title = programme.optString("title").trim();
                if (title.isEmpty() || REPEATED.matcher(title).find()) continue;
                String name = LIVE.matcher(title).replaceFirst("").trim();
                name = LIVE_SUFFIX.matcher(name).replaceFirst("").trim();
                if (name.isEmpty()) continue;
                List<String> teams = teams(name);
                if (name.equals(title) && teams.isEmpty()) continue;
                long start = at(programme, "start"), end = at(programme, "end");
                if (start <= 0 || end <= start) continue;
                String description = programme.optString("description").trim();
                String competition = competition(title + " " + description);
                if (!sportsChannel && competition.isEmpty()) continue;
                EventKey key = new EventKey(start, name.toLowerCase(Locale.ROOT));
                found.computeIfAbsent(key, unused -> new ArrayList<>())
                    .add(new Broadcast(end, name, description, competition, teams, channel));
            }
        }
        List<Event> events = new ArrayList<>(found.size());
        for (var entry : found.entrySet()) {
            EventKey key = entry.getKey();
            List<Broadcast> broadcasts = entry.getValue();
            long end = 0;
            for (Broadcast broadcast : broadcasts) end = Math.max(end, broadcast.end());
            String eventId = id("calendar-event", key.start() + "|" + key.title());
            events.add(new Event(eventId, key.start(), end, Collections.unmodifiableList(broadcasts)));
        }
        events.sort(Comparator.comparingLong(Event::start)
            .thenComparing(event -> event.broadcasts().get(0).title(), String.CASE_INSENSITIVE_ORDER));
        return new Index(events);
    }

    private static long at(JSONObject programme, String key) {
        try { return Instant.parse(programme.optString(key)).toEpochMilli(); }
        catch (DateTimeException | ArithmeticException invalid) { return -1; }
    }

    private static String competition(String text) {
        return LEAGUES.stream().filter(league -> league.aliases().matcher(text).find())
            .findFirst().map(Competition::name).orElse("");
    }

    private static List<String> teams(String title) {
        String matchup = title.substring(title.lastIndexOf(':') + 1).trim();
        String[] pair = MATCHUP.split(matchup);
        if (pair.length != 2) return Collections.emptyList();
        String first = pair[0].trim(), second = pair[1].trim();
        return first.isEmpty() || second.isEmpty() || first.length() > 65 || second.length() > 65
            ? Collections.emptyList() : Arrays.asList(first, second);
    }

    private static Map<String, Group> groups(List<Event> events, boolean byTeam) {
        Map<String, List<Event>> byName = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (Event event : events) {
            for (Broadcast broadcast : event.broadcasts()) {
                List<String> names = byTeam ? broadcast.teams() : Collections.singletonList(broadcast.competition());
                for (String name : names) {
                    if (name.isEmpty()) continue;
                    List<Event> matches = byName.computeIfAbsent(name, unused -> new ArrayList<>());
                    // Multiple broadcasts of the same event may mention this group.
                    if (matches.isEmpty() || matches.get(matches.size() - 1) != event) matches.add(event);
                }
            }
        }
        Map<String, Group> groups = new LinkedHashMap<>();
        for (var entry : byName.entrySet()) {
            String id = id(byTeam ? TEAMS : COMPETITIONS, entry.getKey());
            groups.put(id, new Group(id, entry.getKey(), byTeam, Collections.unmodifiableList(entry.getValue())));
        }
        return Collections.unmodifiableMap(groups);
    }

    private static int countMatches(Group group, long now, long until) {
        int count = 0;
        for (Event event : group.events()) {
            if (event.start() >= until) break;
            if (event.end() > now && group.matches(event.activeBroadcast(now))) count++;
        }
        return count;
    }

    private static void appendSchedule(JSONArray shelves, List<Event> events, Group group, long now, long until,
                                       ZoneId zone) throws JSONException {
        Map<LocalDate, JSONArray> days = new LinkedHashMap<>();
        for (Event event : events) {
            if (event.start() >= until) break;
            if (event.end() <= now) continue;
            Broadcast broadcast = event.activeBroadcast(now);
            if (group != null && !group.matches(broadcast)) continue;
            var time = Instant.ofEpochMilli(event.start()).atZone(zone);
            String when = event.start() <= now ? "On now" : TIME.format(time);
            days.computeIfAbsent(time.toLocalDate(), unused -> new JSONArray())
                .put(card(event.id(), broadcast.title(), when + " · " + event.channelNames(now)));
        }
        for (var day : days.entrySet()) shelves.put(shelf(DAY.format(day.getKey()), day.getValue()));
    }

    private static JSONObject detail(Event event, Broadcast broadcast, long now, ZoneId zone) throws JSONException {
        String description = "Scheduled coverage · " + DATE_TIME.withZone(zone).format(Instant.ofEpochMilli(event.start()))
            + (event.start() <= now ? " (on now)" : "") + "\n" + event.channelNames(now);
        if (!broadcast.competition().isEmpty()) description += "\n" + broadcast.competition();
        if (!broadcast.description().isEmpty()) description += "\n\n" + broadcast.description();
        return page(broadcast.title(), description, new JSONArray(), "").put("kind", "sports-calendar-details");
    }

    private static JSONObject card(String id, String title, String subtitle) throws JSONException {
        return new JSONObject().put("id", id).put("title", title).put("subtitle", subtitle).put("playable", false);
    }

    private static JSONObject shelf(String title, JSONArray entries) throws JSONException {
        return new JSONObject().put("title", title).put("items", entries);
    }

    private static JSONObject page(String title, String description, JSONArray shelves, String warning) throws JSONException {
        return new JSONObject().put("kind", "sports-calendar").put("title", title).put("description", description)
            .put("shelves", shelves).put("warning", warning);
    }

    private static String id(String prefix, String value) {
        return prefix + ":" + UUID.nameUUIDFromBytes(value.toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8));
    }
}
