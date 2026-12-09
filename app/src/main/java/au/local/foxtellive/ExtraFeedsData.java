package au.local.foxtellive;

import android.text.Html;
import android.util.Xml;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.xmlpull.v1.XmlPullParser;

/** Public headline links and Open-Meteo data. No FauxIQ account information is sent. */
final class ExtraFeedsData {
    private static final int MAX_RESPONSE = 1_500_000;
    private static final String FOX_URL = "https://www.foxsports.com.au/en-AU/news";
    private static final String GEOCODER = "geocoding-api.open-meteo.com";
    private static final String WEATHER = "api.open-meteo.com";
    private static final Pattern ANCHOR = Pattern.compile("<a\\b([^>]*?)>(.*?)</a\\s*>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern TITLE = Pattern.compile("<h[1-4]\\b[^>]*>(.*?)</h[1-4]\\s*>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern HREF = attribute("href");
    private static final Pattern MODULE_TYPE = attribute("data-module-item-type");
    private static final Pattern MODULE_NAME = attribute("data-module-item-name");
    private static final Pattern PUBLISHED = attribute("datetime");

    enum Source {
        BBC("BBC News", "https://feeds.bbci.co.uk/news/world/rss.xml", "bbci.co.uk", "bbc.co.uk", "bbc.com"),
        GUARDIAN("The Guardian", "https://www.theguardian.com/world/rss", "theguardian.com"),
        AL_JAZEERA("Al Jazeera", "https://www.aljazeera.com/xml/rss/all.xml", "aljazeera.com"),
        FOX("FOX Sports Australia", FOX_URL, "foxsports.com.au");

        final String label;
        final String address;
        final List<String> hosts;

        Source(String label, String address, String... hosts) {
            this.label = label;
            this.address = address;
            this.hosts = Arrays.asList(hosts);
        }

        boolean accepts(URI uri) { return approved(uri, hosts); }
    }

    record Headline(Source source, String text, URI url, Instant published) {}

    record Place(String id, String name, String area, double latitude, double longitude) {
        String label() { return area.isEmpty() ? name : name + ", " + area; }
        boolean valid() {
            return !id.isEmpty() && !name.isEmpty() && Double.isFinite(latitude) && Double.isFinite(longitude)
                && Math.abs(latitude) <= 90 && Math.abs(longitude) <= 180;
        }
        JSONObject toJson() throws JSONException {
            return new JSONObject().put("id", id).put("name", name).put("area", area)
                .put("latitude", latitude).put("longitude", longitude);
        }
        static Place fromJson(JSONObject data) {
            return new Place(data.optString("id"), data.optString("name").trim(), data.optString("area").trim(),
                data.optDouble("latitude"), data.optDouble("longitude"));
        }
    }

    record Day(LocalDate date, int code, double high, double low, int rain) {}
    record Hour(ZonedDateTime time, int code, double temperature, int rain) {}
    record Forecast(LocalDateTime time, double temperature, double feelsLike, int code, double wind,
                    List<Day> days, List<Hour> hours) {}

    private ExtraFeedsData() {}

    static List<Headline> headlines(Source source) throws Exception {
        byte[] data = fetch(URI.create(source.address), source.hosts);
        List<Headline> headlines = source == Source.FOX
            ? foxHeadlines(new String(data, StandardCharsets.UTF_8))
            : rssHeadlines(source, data);
        if (headlines.isEmpty()) throw new IOException("No headline links available");
        return headlines;
    }

    static List<Headline> rssHeadlines(Source source, byte[] body) throws Exception {
        XmlPullParser reader = Xml.newPullParser();
        reader.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false);
        reader.setInput(new ByteArrayInputStream(body), null);
        List<Headline> items = new ArrayList<>();
        while (reader.next() != XmlPullParser.END_DOCUMENT && items.size() < 45) {
            if (reader.getEventType() != XmlPullParser.START_TAG || !reader.getName().equals("item")) continue;
            int depth = reader.getDepth();
            String title = "", link = "", date = "";
            while (reader.next() != XmlPullParser.END_DOCUMENT
                    && !(reader.getEventType() == XmlPullParser.END_TAG && reader.getDepth() == depth)) {
                if (reader.getEventType() != XmlPullParser.START_TAG || reader.getDepth() != depth + 1) continue;
                switch (reader.getName()) {
                    case "title" -> title = reader.nextText().trim();
                    case "link" -> link = reader.nextText().trim();
                    case "pubDate" -> date = reader.nextText().trim();
                    default -> {}
                }
            }
            URI address = articleAddress(source, link);
            if (!title.isEmpty() && address != null) items.add(new Headline(source, title, address, timestamp(date)));
        }
        return items;
    }

    static List<Headline> foxHeadlines(String html) {
        LinkedHashMap<URI, Headline> items = new LinkedHashMap<>();
        Matcher anchor = ANCHOR.matcher(html);
        while (anchor.find() && items.size() < 30) {
            String attributes = anchor.group(1), card = anchor.group(2);
            if (!"article".equalsIgnoreCase(value(MODULE_TYPE, attributes))) continue;
            URI link = articleAddress(Source.FOX, unescape(value(HREF, attributes)));
            if (link == null || !link.getPath().startsWith("/en-AU/news/")) continue;
            Matcher heading = TITLE.matcher(card);
            String title = unescape(heading.find() ? heading.group(1) : value(MODULE_NAME, attributes));
            if (!title.isEmpty()) items.putIfAbsent(link,
                new Headline(Source.FOX, title, link, timestamp(value(PUBLISHED, card))));
        }
        return new ArrayList<>(items.values());
    }

    private static Pattern attribute(String name) {
        return Pattern.compile("\\b" + name + "\\s*=\\s*([\"'])(.*?)\\1",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    }

    private static String value(Pattern field, String input) {
        Matcher match = field.matcher(input);
        return match.find() ? match.group(2) : "";
    }

    private static String unescape(String html) {
        return Html.fromHtml(html, Html.FROM_HTML_MODE_COMPACT).toString().trim();
    }

    private static Instant timestamp(String text) {
        try { return Instant.parse(text); } catch (Exception ignored) {}
        try { return ZonedDateTime.parse(text, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant(); }
        catch (Exception ignored) { return Instant.EPOCH; }
    }

    private static URI articleAddress(Source source, String value) {
        if (value.isEmpty()) return null;
        try {
            URI uri = URI.create(source.address).resolve(value);
            if ("http".equalsIgnoreCase(uri.getScheme())) uri = URI.create("https:" + uri.getRawSchemeSpecificPart());
            return source.accepts(uri) && uri.getPath() != null && !uri.getPath().isEmpty() ? uri : null;
        } catch (IllegalArgumentException error) {
            return null;
        }
    }

    static Place regionPlace(String region) {
        return switch (region) {
            case "Sydney" -> regionPlace("Sydney", -33.8688, 151.2093);
            case "Brisbane" -> regionPlace("Brisbane", -27.4698, 153.0251);
            case "Adelaide" -> regionPlace("Adelaide", -34.9285, 138.6007);
            case "Perth" -> regionPlace("Perth", -31.9505, 115.8605);
            case "Darwin" -> regionPlace("Darwin", -12.4634, 130.8456);
            case "Hobart" -> regionPlace("Hobart", -42.8821, 147.3272);
            case "Canberra" -> regionPlace("Canberra", -35.2809, 149.1300);
            default -> regionPlace("Melbourne", -37.8136, 144.9631);
        };
    }

    private static Place regionPlace(String city, double latitude, double longitude) {
        return new Place("freeview-region", city, "", latitude, longitude);
    }

    static List<Place> search(String query) throws Exception {
        String name = URLEncoder.encode(query, "UTF-8");
        URI address = URI.create("https://" + GEOCODER + "/v1/search?count=10&language=en&format=json&name=" + name);
        JSONArray rows = json(address, GEOCODER).optJSONArray("results");
        List<Place> results = new ArrayList<>();
        if (rows != null) for (int index = 0; index < rows.length(); index++) {
            JSONObject row = rows.optJSONObject(index);
            if (row == null) continue;
            String area = row.optString("admin1", "").trim(), country = row.optString("country", "").trim();
            if (area.isEmpty()) area = country;
            else if (!country.isEmpty() && !country.equalsIgnoreCase(area)) area += ", " + country;
            Place result = new Place(row.optString("id"), row.optString("name").trim(), area,
                row.optDouble("latitude"), row.optDouble("longitude"));
            if (result.valid()) results.add(result);
        }
        return results;
    }

    static Forecast forecast(Place place) throws Exception {
        if (!place.valid()) throw new IllegalArgumentException("Missing weather location");
        URI address = URI.create(String.format(Locale.ROOT,
            "https://%s/v1/forecast?latitude=%s&longitude=%s"
                + "&current=temperature_2m,apparent_temperature,weather_code,wind_speed_10m"
                + "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max"
                + "&hourly=temperature_2m,weather_code,precipitation_probability"
                + "&temperature_unit=celsius&wind_speed_unit=kmh&timezone=auto"
                + "&forecast_days=7&forecast_hours=24&timeformat=unixtime",
            WEATHER, place.latitude(), place.longitude()));
        return parseForecast(json(address, WEATHER));
    }

    static Forecast parseForecast(JSONObject data) throws JSONException {
        JSONObject current = data.getJSONObject("current"), daily = data.getJSONObject("daily");
        ZoneOffset reportedOffset = ZoneOffset.ofTotalSeconds(data.optInt("utc_offset_seconds", 0));
        ZoneId zone;
        try {
            zone = ZoneId.of(data.optString("timezone", reportedOffset.getId()));
        } catch (DateTimeException unknownZone) {
            zone = reportedOffset;
        }
        JSONArray dates = daily.getJSONArray("time"), codes = daily.getJSONArray("weather_code");
        JSONArray highs = daily.getJSONArray("temperature_2m_max"), lows = daily.getJSONArray("temperature_2m_min");
        JSONArray rain = daily.optJSONArray("precipitation_probability_max");
        List<Day> days = new ArrayList<>();
        for (int index = 0; index < dates.length(); index++) {
            Object dateValue = dates.get(index);
            LocalDate date = dateValue instanceof Number timestamp
                ? Instant.ofEpochSecond(timestamp.longValue()).atOffset(reportedOffset).toLocalDate()
                : LocalDate.parse(dates.getString(index));
            days.add(new Day(date, codes.optInt(index, -1), highs.optDouble(index), lows.optDouble(index),
                rain == null ? -1 : rain.optInt(index, -1)));
        }
        LocalDateTime update = forecastTime(current.get("time"), zone).toLocalDateTime();
        return new Forecast(update, current.optDouble("temperature_2m"),
            current.optDouble("apparent_temperature"), current.optInt("weather_code", -1),
            current.optDouble("wind_speed_10m"), days, parseHours(data.optJSONObject("hourly"), zone));
    }

    private static List<Hour> parseHours(JSONObject hourly, ZoneId zone) {
        List<Hour> hours = new ArrayList<>();
        if (hourly == null) return hours;
        JSONArray times = hourly.optJSONArray("time"), codes = hourly.optJSONArray("weather_code");
        JSONArray temperatures = hourly.optJSONArray("temperature_2m");
        JSONArray rain = hourly.optJSONArray("precipitation_probability");
        if (times == null) return hours;
        for (int index = 0; index < times.length() && hours.size() < 24; index++) {
            Object time = times.opt(index);
            if (time == null || time == JSONObject.NULL) continue;
            try {
                hours.add(new Hour(forecastTime(time, zone), codes == null ? -1 : codes.optInt(index, -1),
                    temperatures == null ? Double.NaN : temperatures.optDouble(index),
                    rain == null ? -1 : rain.optInt(index, -1)));
            } catch (DateTimeException malformedTime) {
                // Keep any other valid hours and the daily forecast.
            }
        }
        return hours;
    }

    private static ZonedDateTime forecastTime(Object time, ZoneId zone) {
        if (time instanceof Number epoch) return Instant.ofEpochSecond(epoch.longValue()).atZone(zone);
        return LocalDateTime.parse(time.toString()).atZone(zone);
    }

    static String weatherLabel(int code) {
        return switch (code) {
            case 0 -> "Clear";
            case 1 -> "Mostly clear";
            case 2 -> "Partly cloudy";
            case 3 -> "Overcast";
            case 45, 48 -> "Fog";
            case 51, 53, 55 -> "Drizzle";
            case 56, 57 -> "Freezing drizzle";
            case 61, 63, 65 -> "Rain";
            case 66, 67 -> "Freezing rain";
            case 71, 73, 75, 77 -> "Snow";
            case 80, 81, 82 -> "Showers";
            case 85, 86 -> "Snow showers";
            case 95 -> "Thunderstorms";
            case 96, 99 -> "Thunderstorms with hail";
            default -> "Conditions unavailable";
        };
    }

    private static JSONObject json(URI address, String host) throws IOException, JSONException {
        return new JSONObject(new String(fetch(address, Collections.singletonList(host)), StandardCharsets.UTF_8));
    }

    private static boolean approved(URI uri, List<String> hosts) {
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null
                || (uri.getPort() != -1 && uri.getPort() != 443)) return false;
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        for (String allowed : hosts) if (host.equals(allowed) || host.endsWith("." + allowed)) return true;
        return false;
    }

    private static byte[] fetch(URI requested, List<String> hosts) throws IOException {
        URI uri = requested;
        for (int redirect = 0; redirect < 5 && approved(uri, hosts); redirect++) {
            HttpURLConnection connection = (HttpURLConnection) uri.toURL().openConnection();
            connection.setConnectTimeout(6500);
            connection.setReadTimeout(9000);
            connection.setInstanceFollowRedirects(false);
            try {
                int status = connection.getResponseCode();
                if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
                    String location = connection.getHeaderField("Location");
                    if (location == null || location.isEmpty()) break;
                    uri = uri.resolve(location);
                    continue;
                }
                if (status != 200) throw new IOException("Feed returned HTTP " + status);
                try (InputStream stream = connection.getInputStream(); ByteArrayOutputStream data = new ByteArrayOutputStream()) {
                    byte[] buffer = new byte[8192];
                    int read;
                    while ((read = stream.read(buffer)) != -1) {
                        if (Thread.currentThread().isInterrupted()) throw new IOException("Feed request cancelled");
                        if (read + data.size() > MAX_RESPONSE) throw new IOException("Feed response is too large");
                        data.write(buffer, 0, read);
                    }
                    return data.toByteArray();
                }
            } finally {
                connection.disconnect();
            }
        }
        throw new IOException("Feed address is unavailable");
    }
}
