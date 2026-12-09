package au.local.foxtellive;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.Predicate;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Produces a public display-only slice of the TV's current guide. */
final class CompanionGuide {
    private static final int CHANNELS_PER_PAGE = 30;
    private static final int PROGRAMMES_PER_CHANNEL = 90;
    private static final long ONE_DAY = TimeUnit.DAYS.toMillis(1);
    private static final long WINDOW = TimeUnit.HOURS.toMillis(6);
    private static final String HEX = "0123456789abcdef";

    private CompanionGuide() {}

    static JSONObject page(JSONArray lineup, long requestedAt, int offset,
            Predicate<JSONObject> visible, Function<JSONObject, String> artwork) throws JSONException {
        long now = System.currentTimeMillis();
        long from = requestedAt == 0 ? now : Math.max(now - ONE_DAY, Math.min(now + 7 * ONE_DAY, requestedAt));
        long until = from + WINDOW;
        int first = Math.max(offset, 0);
        int seen = 0;
        JSONArray channels = new JSONArray();
        Object nextOffset = JSONObject.NULL;
        for (int i = 0; i < lineup.length(); i++) {
            JSONObject channel = lineup.optJSONObject(i);
            if (channel == null || !visible.test(channel)) continue;
            if (seen++ < first) continue;
            if (channels.length() == CHANNELS_PER_PAGE) {
                nextOffset = first + CHANNELS_PER_PAGE;
                break;
            }
            int number = channel.optInt("number", -1);
            String logo = artwork.apply(channel);
            channels.put(new JSONObject()
                .put("id", channelId(channel))
                .put("name", displayText(channel, "name", 200))
                .put("number", number < 0 ? JSONObject.NULL : number)
                .put("logo", logo == null ? "" : logo)
                .put("programmes", programmes(channel.optJSONArray("schedule"), from, until)));
        }
        return new JSONObject().put("channels", channels).put("nextOffset", nextOffset)
            .put("from", from).put("until", until).put("zone", ZoneId.systemDefault().getId());
    }

    static String channelId(JSONObject channel) {
        try {
            MessageDigest hash = MessageDigest.getInstance("SHA-256");
            for (String key : new String[]{"stream", "provider", "name"}) {
                byte[] value = channel.optString(key, "").getBytes(StandardCharsets.UTF_8);
                // Length prefixes keep field boundaries unique even when the source includes delimiters.
                for (int shift = 24; shift >= 0; shift -= 8) hash.update((byte) (value.length >>> shift));
                hash.update(value);
            }
            byte[] digest = hash.digest();
            char[] id = new char[32];
            for (int i = 0; i < id.length / 2; i++) {
                int octet = digest[i] & 0xff;
                id[2 * i] = HEX.charAt(octet >>> 4);
                id[2 * i + 1] = HEX.charAt(octet & 0xf);
            }
            return new String(id);
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException("SHA-256 unavailable", error);
        }
    }

    static boolean sports(JSONObject channel) {
        int number = channel.optInt("number", -1);
        return "kayo".equalsIgnoreCase(channel.optString("provider")) || (number >= 500 && number < 600);
    }

    private record Programme(long start, long stop, String title, String description) {}

    private static JSONArray programmes(JSONArray schedule, long from, long until) throws JSONException {
        JSONArray result = new JSONArray();
        if (schedule == null) return result;
        List<Programme> visible = new ArrayList<>();
        for (int i = 0; i < schedule.length(); i++) {
            JSONObject row = schedule.optJSONObject(i);
            if (row == null) continue;
            try {
                long start = Instant.parse(row.optString("start")).toEpochMilli();
                long stop = Instant.parse(row.optString("end")).toEpochMilli();
                if (stop <= from || start >= until || stop <= start) continue;
                visible.add(new Programme(start, stop, displayText(row, "title", 300),
                    displayText(row, "description", 1200)));
            } catch (DateTimeException | ArithmeticException ignored) {
                // A missing or invalid time cannot be placed in the guide.
            }
        }
        visible.sort(Comparator.comparingLong(Programme::start).thenComparingLong(Programme::stop));
        for (int i = 0; i < Math.min(visible.size(), PROGRAMMES_PER_CHANNEL); i++) {
            Programme programme = visible.get(i);
            result.put(new JSONObject().put("title", programme.title()).put("start", programme.start())
                .put("stop", programme.stop()).put("description", programme.description()));
        }
        return result;
    }

    private static String displayText(JSONObject object, String key, int limit) {
        Object value = object.opt(key);
        if (!(value instanceof String text)) return "";
        if (text.length() <= limit) return text;
        int end = Character.isHighSurrogate(text.charAt(limit - 1)) ? limit - 1 : limit;
        return text.substring(0, end);
    }
}
