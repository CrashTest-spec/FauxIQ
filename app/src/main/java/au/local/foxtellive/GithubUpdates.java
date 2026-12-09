package au.local.foxtellive;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reads and verifies the public release assets before Android inspects the downloaded APK. */
final class GithubUpdates {
    private static final String METADATA = "fauxiq-update.json";
    private static final int MAX_RELEASE_JSON = 1024 * 1024;
    private static final int MAX_METADATA = 64 * 1024;
    private static final long MAX_APK = 128 * 1024 * 1024L;
    private static final int MAX_REDIRECTS = 4;
    private static final Pattern REPOSITORY = Pattern.compile(
        "([A-Za-z0-9](?:[A-Za-z0-9-]{0,37}[A-Za-z0-9])?)/([A-Za-z0-9_.-]{1,100})/?"
    );
    private static final Pattern VERSION = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,63}");
    private static final Pattern PACKAGE = Pattern.compile("[A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z][A-Za-z0-9_]*)+");
    private static final Pattern APK = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,123}\\.apk");
    private static final Pattern SHA256 = Pattern.compile("[A-Fa-f0-9]{64}");

    record Release(String packageName, long versionCode, String versionName, String apk,
                   String sha256, long size, URI downloadUrl) {}

    private record Asset(URI url, long size, String sha256) {}

    @FunctionalInterface
    interface Connector {
        HttpURLConnection connect(URI address) throws IOException;
    }

    private GithubUpdates() {}

    static String normalizeRepository(String input) {
        if (input == null) return "";
        String value = input.trim();
        if (value.regionMatches(true, 0, "https://github.com/", 0, "https://github.com/".length()))
            value = value.substring("https://github.com/".length());
        Matcher matcher = REPOSITORY.matcher(value);
        if (!matcher.matches()) return "";
        String name = matcher.group(2);
        if (name.toLowerCase(Locale.ROOT).endsWith(".git")) name = name.substring(0, name.length() - 4);
        if (name.isEmpty() || ".".equals(name) || "..".equals(name)) return "";
        return matcher.group(1) + "/" + name;
    }

    static Release check(String repo) throws IOException {
        return check(repo, GithubUpdates::connect);
    }

    static Release check(String repo, Connector connector) throws IOException {
        String repository = normalizeRepository(repo);
        if (repository.isEmpty()) throw problem("Enter a GitHub repository as owner/repository.");
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(45);
        URI address = URI.create("https://api.github.com/repos/" + repository + "/releases/latest");
        try {
            byte[] response = read(address, MAX_RELEASE_JSON, true, deadline, connector);
            JSONObject release = json(response);
            String tag = string(release, "tag_name");
            if (!VERSION.matcher(tag).matches() || release.optBoolean("draft", true)
                    || release.optBoolean("prerelease", true)) {
                throw problem("GitHub has no stable release for this repository.");
            }
            JSONArray assets = release.optJSONArray("assets");
            Asset metadata = findAsset(assets, repository, tag, METADATA, MAX_METADATA);
            byte[] data = read(metadata.url(), (int) metadata.size(), false, deadline, connector);
            if (data.length != metadata.size() || !matchesDigest(metadata.sha256(), hash().digest(data)))
                throw problem("The update metadata did not match the GitHub release.");
            JSONObject update = json(data);
            String packageName = string(update, "packageName");
            String versionName = string(update, "versionName");
            String apk = string(update, "apk");
            String sha256 = string(update, "sha256").toLowerCase(Locale.ROOT);
            long versionCode = integer(update, "versionCode");
            long size = integer(update, "size");
            if (integer(update, "schema") != 1 || packageName.length() > 255
                    || !PACKAGE.matcher(packageName).matches() || !VERSION.matcher(versionName).matches()
                    || !APK.matcher(apk).matches() || !SHA256.matcher(sha256).matches()
                    || versionCode <= 0 || size <= 0 || size > MAX_APK) {
                throw problem("The release has invalid FauxIQ update metadata.");
            }
            Asset installer = findAsset(assets, repository, tag, apk, MAX_APK);
            if (installer.size() != size || (!installer.sha256().isEmpty() && !installer.sha256().equals(sha256)))
                throw problem("The APK listed in the metadata does not match the release asset.");
            return new Release(packageName, versionCode, versionName, apk, sha256, size, installer.url());
        } catch (JSONException invalid) {
            throw problem("GitHub returned unreadable FauxIQ update metadata.");
        } catch (IOException unavailable) {
            throw friendly(unavailable);
        }
    }

    static void download(Release release, File destination, BooleanSupplier active,
                         IntConsumer percent) throws IOException {
        download(release, destination, active, percent, GithubUpdates::connect);
    }

    static void download(Release release, File destination, BooleanSupplier active, IntConsumer percent,
                         Connector connector) throws IOException {
        if (release.size() <= 0 || release.size() > MAX_APK || !SHA256.matcher(release.sha256()).matches())
            throw problem("The download does not have valid FauxIQ update metadata.");
        if (!secure(release.downloadUrl()) || !"github.com".equalsIgnoreCase(release.downloadUrl().getHost()))
            throw problem("GitHub returned an unsupported update address.");
        long deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(5);
        checkDownload(active, deadline);
        File partial;
        try {
            partial = File.createTempFile("fauxiq-update-", ".part", destination.getAbsoluteFile().getParentFile());
        } catch (IOException unavailable) {
            throw problem("The TV could not save the update. Check its available storage.");
        }
        HttpURLConnection connection = null;
        try {
            connection = open(release.downloadUrl(), false, deadline, connector);
            checkLength(connection, release.size());
            MessageDigest digest = hash();
            long total = 0;
            int lastPercent = 0;
            percent.accept(lastPercent);
            try (InputStream input = connection.getInputStream(); FileOutputStream output = new FileOutputStream(partial)) {
                byte[] buffer = new byte[64 * 1024];
                for (int read; (read = input.read(buffer)) != -1; ) {
                    checkDownload(active, deadline);
                    total += read;
                    if (total > release.size()) throw problem("The APK is bigger than expected.");
                    output.write(buffer, 0, read);
                    digest.update(buffer, 0, read);
                    int progress = (int) Math.min(99, total * 100 / release.size());
                    if (progress != lastPercent) {
                        percent.accept(progress);
                        lastPercent = progress;
                    }
                }
                output.getFD().sync();
            }
            checkDownload(active, deadline);
            if (total != release.size() || !matchesDigest(release.sha256(), digest.digest()))
                throw problem("The APK download did not match the release checksum.");
            if (!partial.renameTo(destination)) throw problem("The TV could not save the verified update.");
            percent.accept(100);
        } catch (IOException unavailable) {
            throw friendly(unavailable);
        } finally {
            if (connection != null) connection.disconnect();
            if (partial.exists()) partial.delete();
        }
    }

    private static Asset findAsset(JSONArray assets, String repository, String tag, String name,
                                   long maxSize) throws IOException {
        Asset found = null;
        for (int i = 0; assets != null && i < assets.length(); i++) {
            JSONObject item = assets.optJSONObject(i);
            if (item == null || !name.equals(string(item, "name"))) continue;
            String state = string(item, "state");
            long size = integer(item, "size");
            if (found != null || !"uploaded".equals(state) || size <= 0 || size > maxSize)
                throw problem("GitHub returned an invalid update asset.");
            URI url = assetAddress(string(item, "browser_download_url"), repository, tag, name);
            String digest = string(item, "digest").toLowerCase(Locale.ROOT);
            if (!digest.isEmpty() && (!digest.startsWith("sha256:") || !SHA256.matcher(digest.substring(7)).matches()))
                throw problem("GitHub returned an invalid update checksum.");
            found = new Asset(url, size, digest.isEmpty() ? "" : digest.substring(7));
        }
        if (found == null) throw problem("The latest GitHub release is missing a FauxIQ update asset.");
        return found;
    }

    private static URI assetAddress(String address, String repo, String tag, String name) throws IOException {
        URI uri = parseUri(address);
        if (!secure(uri) || !"github.com".equalsIgnoreCase(uri.getHost()) || uri.getRawQuery() != null)
            throw problem("GitHub returned an unsupported update address.");
        String[] path = uri.getRawPath().split("/", -1);
        if (path.length != 7 || !(path[1] + "/" + path[2]).equalsIgnoreCase(repo)
                || !"releases".equals(path[3]) || !"download".equals(path[4])
                || !tag.equals(path[5]) || !name.equals(path[6])) {
            throw problem("The update asset belongs to a different GitHub release.");
        }
        return uri;
    }

    private static byte[] read(URI address, int limit, boolean api, long deadline, Connector connector)
            throws IOException {
        HttpURLConnection connection = open(address, api, deadline, connector);
        try {
            checkLength(connection, limit);
            try (InputStream input = connection.getInputStream(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192];
                for (int read; (read = input.read(buffer)) != -1; ) {
                    checkDeadline(deadline);
                    if (output.size() + read > limit) throw problem("GitHub returned an unexpectedly large update response.");
                    output.write(buffer, 0, read);
                }
                return output.toByteArray();
            }
        } finally {
            connection.disconnect();
        }
    }

    private static HttpURLConnection open(URI original, boolean api, long deadline, Connector connector)
            throws IOException {
        URI address = original;
        for (int attempt = 0; attempt <= MAX_REDIRECTS; attempt++) {
            checkDeadline(deadline);
            HttpURLConnection connection = connector.connect(address);
            boolean keepOpen = false;
            try {
                connection.setInstanceFollowRedirects(false);
                connection.setConnectTimeout(8000);
                connection.setReadTimeout(12000);
                connection.setRequestProperty("User-Agent", "FauxIQ-Updater");
                connection.setRequestProperty("Accept-Encoding", "identity");
                if (api) {
                    connection.setRequestProperty("Accept", "application/vnd.github+json");
                    connection.setRequestProperty("X-GitHub-Api-Version", "2022-11-28");
                }
                int status = connection.getResponseCode();
                if (status == 200) {
                    keepOpen = true;
                    return connection;
                }
                if (!api && (status == 301 || status == 302 || status == 303 || status == 307 || status == 308)) {
                    address = redirect(original, address, connection.getHeaderField("Location"));
                } else if (api && status == 404) {
                    throw problem("This public GitHub repository has no stable release yet.");
                } else if (api && (status == 403 || status == 429)) {
                    throw problem("GitHub is limiting update checks. Try again later.");
                } else {
                    throw problem("GitHub could not send the update (HTTP " + status + ").");
                }
            } finally {
                if (!keepOpen) connection.disconnect();
            }
        }
        throw problem("GitHub redirected the download too many times.");
    }

    private static URI redirect(URI original, URI address, String location) throws IOException {
        URI next = address.resolve(parseUri(location));
        if (!secure(next)) throw problem("GitHub redirected the update to an unsupported address.");
        String host = next.getHost().toLowerCase(Locale.ROOT);
        if (next.equals(original) || "release-assets.githubusercontent.com".equals(host)
                || "objects.githubusercontent.com".equals(host) || "github-releases.githubusercontent.com".equals(host))
            return next;
        throw problem("GitHub redirected the update to an unsupported address.");
    }

    private static HttpURLConnection connect(URI address) throws IOException {
        return (HttpURLConnection) address.toURL().openConnection();
    }

    private static boolean secure(URI uri) {
        return uri != null && "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null
            && uri.getPort() == -1 && uri.getRawUserInfo() == null && uri.getRawFragment() == null;
    }

    private static URI parseUri(String address) throws IOException {
        if (address == null || address.isEmpty()) throw problem("GitHub returned an unsupported update address.");
        try { return URI.create(address); }
        catch (IllegalArgumentException invalid) { throw problem("GitHub returned an unsupported update address."); }
    }

    private static JSONObject json(byte[] data) throws JSONException {
        return new JSONObject(new String(data, StandardCharsets.UTF_8));
    }

    private static String string(JSONObject object, String key) {
        Object value = object.opt(key);
        return value instanceof String text ? text : "";
    }

    private static long integer(JSONObject object, String key) {
        Object value = object.opt(key);
        return value instanceof Long || value instanceof Integer ? ((Number) value).longValue() : -1;
    }

    private static MessageDigest hash() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }

    private static boolean matchesDigest(String expected, byte[] actual) {
        if (expected.isEmpty()) return true;
        byte[] bytes = new byte[actual.length];
        for (int i = 0; i < bytes.length; i++) {
            int first = Character.digit(expected.charAt(i * 2), 16);
            int second = Character.digit(expected.charAt(i * 2 + 1), 16);
            bytes[i] = (byte) ((first << 4) | second);
        }
        return MessageDigest.isEqual(bytes, actual);
    }

    private static void checkLength(HttpURLConnection connection, long limit) throws IOException {
        if (connection.getContentLengthLong() > limit) throw problem("GitHub returned an unexpectedly large update response.");
    }

    private static void checkDeadline(long deadline) throws IOException {
        if (deadline - System.nanoTime() <= 0) throw problem("The GitHub update timed out. Try again.");
    }

    private static void checkDownload(BooleanSupplier active, long deadline) throws IOException {
        if (Thread.currentThread().isInterrupted() || !active.getAsBoolean())
            throw problem("Update download cancelled.");
        checkDeadline(deadline);
    }

    private static final class UpdateProblem extends IOException {
        private UpdateProblem(String message) { super(message); }
    }

    private static IOException problem(String message) { return new UpdateProblem(message); }

    private static IOException friendly(IOException error) {
        if (error instanceof UpdateProblem) return error;
        if (error instanceof SocketTimeoutException) return problem("The GitHub update timed out. Try again.");
        if (error instanceof InterruptedIOException && Thread.currentThread().isInterrupted())
            return problem("Update download cancelled.");
        return problem("Could not complete the GitHub update. Check the TV’s internet connection and storage.");
    }
}
