package au.local.foxtellive;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

public final class GithubUpdatesTest {
    private static final String REPOSITORY = "Example/FauxIQ";
    private static final URI LATEST = URI.create("https://api.github.com/repos/" + REPOSITORY + "/releases/latest");
    private static final String TAG = "v2.3.21";
    private static final String APK = "FauxIQ-2.3.21.apk";
    private static final URI METADATA_URL = asset("fauxiq-update.json");
    private static final URI APK_URL = asset(APK);
    private static final URI CDN_URL = URI.create("https://release-assets.githubusercontent.com/archive?signature=example");
    private static final byte[] INSTALLER = "sample installer bytes".getBytes(StandardCharsets.UTF_8);

    private record Response(int status, String redirect, byte[] body) {}

    private static final class Fixture implements GithubUpdates.Connector {
        final Map<URI, Response> responses = new HashMap<>();
        final List<URI> connections = new ArrayList<>();

        @Override public HttpURLConnection connect(URI address) throws IOException {
            connections.add(address);
            Response response = responses.get(address);
            if (response == null) throw new AssertionError("Unexpected connection to " + address.getHost());
            return new HttpURLConnection(address.toURL()) {
                @Override public int getResponseCode() {
                    expect(!getInstanceFollowRedirects(), "Redirects must be verified by the updater");
                    expect(getRequestProperty("Authorization") == null, "No credentials should be sent");
                    return response.status();
                }
                @Override public String getHeaderField(String key) {
                    return "Location".equals(key) ? response.redirect() : null;
                }
                @Override public long getContentLengthLong() { return -1; }
                @Override public InputStream getInputStream() { return new ByteArrayInputStream(response.body()); }
                @Override public void disconnect() {}
                @Override public boolean usingProxy() { return false; }
                @Override public void connect() {}
            };
        }

        void put(URI address, byte[] body) { responses.put(address, new Response(200, null, body)); }
        void redirect(URI from, String to) { responses.put(from, new Response(302, to, new byte[0])); }
    }

    public static void main(String[] args) throws Exception {
        expect(REPOSITORY.equals(GithubUpdates.normalizeRepository("https://github.com/" + REPOSITORY + ".git/")),
            "A GitHub URL normalizes to owner/repo");
        for (String invalid : new String[]{null, "", "owner/..", "owner/.git", "https://github.com:8443/owner/repo",
                 "https://github.com@another.example/owner/repo", "http://github.com/owner/repo",
                 "https://github.com/owner/repo?token=value", "owner/repo/releases/latest", "owner/%72epo"}) {
            expect(GithubUpdates.normalizeRepository(invalid).isEmpty(), "Reject invalid repository " + invalid);
        }

        JSONObject update = new JSONObject().put("schema", 1).put("packageName", "au.local.foxtellive")
            .put("versionCode", 47).put("versionName", "2.3.21").put("apk", APK)
            .put("size", INSTALLER.length).put("sha256", sha(INSTALLER));
        Fixture valid = release(update, APK_URL, sha(INSTALLER), false);
        GithubUpdates.Release checked = GithubUpdates.check(REPOSITORY, valid);
        expect(checked.versionCode() == 47 && "au.local.foxtellive".equals(checked.packageName())
            && APK_URL.equals(checked.downloadUrl()) && checked.size() == INSTALLER.length, "Release validated");

        fails("different GitHub release", () -> GithubUpdates.check(REPOSITORY,
            release(update, URI.create(APK_URL.toString().replace("/Example/", "/Another/")), sha(INSTALLER), false)));
        fails("different GitHub release", () -> GithubUpdates.check(REPOSITORY,
            release(update, URI.create(APK_URL.toString().replace(TAG, "v2.3.22")), sha(INSTALLER), false)));
        fails("invalid FauxIQ update metadata", () -> GithubUpdates.check(REPOSITORY,
            release(new JSONObject(update.toString()).put("versionCode", 46.5), APK_URL, sha(INSTALLER), false)));
        fails("invalid FauxIQ update metadata", () -> GithubUpdates.check(REPOSITORY,
            release(new JSONObject(update.toString()).put("size", 256L * 1024 * 1024), APK_URL, sha(INSTALLER), false)));
        fails("no stable release", () -> GithubUpdates.check(REPOSITORY, release(update, APK_URL, sha(INSTALLER), true)));
        fails("does not match the release asset", () -> GithubUpdates.check(REPOSITORY,
            release(update, APK_URL, "0".repeat(64), false)));
        Fixture brokenMetadata = release(update, APK_URL, sha(INSTALLER), false);
        byte[] corrupted = bytes(update);
        corrupted[1] = '!';
        brokenMetadata.put(METADATA_URL, corrupted);
        fails("metadata did not match", () -> GithubUpdates.check(REPOSITORY, brokenMetadata));

        File directory = Files.createTempDirectory("fauxiq-updater-test-").toFile();
        File destination = new File(directory, APK);
        byte[] previous = "already verified bytes".getBytes(StandardCharsets.UTF_8);
        try {
            valid.redirect(APK_URL, CDN_URL.toString());
            valid.put(CDN_URL, INSTALLER);
            Files.write(destination.toPath(), previous);
            List<Integer> progress = new ArrayList<>();
            GithubUpdates.download(checked, destination, () -> true, progress::add, valid);
            expect(Arrays.equals(INSTALLER, Files.readAllBytes(destination.toPath())), "Verified APK replaces destination");
            expect(progress.get(0) == 0 && progress.get(progress.size() - 1) == 100, "Verification completes progress");

            byte[] damaged = Arrays.copyOf(INSTALLER, INSTALLER.length);
            damaged[0] ^= 1;
            valid.put(CDN_URL, damaged);
            Files.write(destination.toPath(), previous);
            fails("did not match the release checksum",
                () -> GithubUpdates.download(checked, destination, () -> true, value -> {}, valid));
            unchanged(directory, destination, previous);

            valid.put(CDN_URL, INSTALLER);
            AtomicBoolean active = new AtomicBoolean(true);
            fails("download cancelled", () -> GithubUpdates.download(checked, destination, active::get,
                value -> { if (value > 0) active.set(false); }, valid));
            unchanged(directory, destination, previous);

            for (String target : new String[]{"https://example.com/app.apk", "http://release-assets.githubusercontent.com/archive",
                    "https://release-assets.githubusercontent.com@another.example/app.apk",
                    "https://github.com/Another/FauxIQ/releases/download/" + TAG + "/" + APK}) {
                valid.redirect(APK_URL, target);
                int requests = valid.connections.size();
                fails("unsupported address", () -> GithubUpdates.download(checked, destination, () -> true, value -> {}, valid));
                expect(valid.connections.size() == requests + 1, "Invalid redirect is blocked before connecting");
                unchanged(directory, destination, previous);
            }
        } finally {
            Files.deleteIfExists(destination.toPath());
            Files.deleteIfExists(directory.toPath());
        }
        System.out.println("PASS: GitHub update manifest, release asset origin, streaming checksum and cancellation");
    }

    private static Fixture release(JSONObject update, URI apk, String digest, boolean preview) throws Exception {
        Fixture fixture = new Fixture();
        byte[] metadata = bytes(update);
        JSONArray assets = new JSONArray()
            .put(asset("fauxiq-update.json", METADATA_URL, metadata.length, sha(metadata)))
            .put(asset(APK, apk, INSTALLER.length, digest));
        fixture.put(LATEST, bytes(new JSONObject().put("tag_name", TAG).put("draft", false)
            .put("prerelease", preview).put("assets", assets)));
        fixture.put(METADATA_URL, metadata);
        return fixture;
    }

    private static JSONObject asset(String name, URI url, long size, String digest) throws Exception {
        return new JSONObject().put("name", name).put("state", "uploaded").put("size", size)
            .put("browser_download_url", url.toString()).put("digest", "sha256:" + digest);
    }

    private static URI asset(String name) {
        return URI.create("https://github.com/" + REPOSITORY + "/releases/download/" + TAG + "/" + name);
    }

    private static byte[] bytes(JSONObject value) { return value.toString().getBytes(StandardCharsets.UTF_8); }

    private static String sha(byte[] data) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
    }

    private static void unchanged(File dir, File destination, byte[] previous) throws IOException {
        expect(Arrays.equals(previous, Files.readAllBytes(destination.toPath())), "Existing APK preserved");
        expect(Arrays.equals(dir.list(), new String[]{destination.getName()}), "No incomplete download remains");
    }

    private interface CheckedAction { void run() throws Exception; }
    private static void fails(String message, CheckedAction action) throws Exception {
        try { action.run(); }
        catch (IOException failure) {
            expect(failure.getMessage().contains(message), "Expected " + message + ", got " + failure.getMessage());
            return;
        }
        throw new AssertionError("Expected " + message);
    }

    private static void expect(boolean value, String hint) {
        if (!value) throw new AssertionError(hint);
    }
}
