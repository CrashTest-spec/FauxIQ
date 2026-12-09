package au.local.foxtellive;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Process;
import android.util.Base64;

import java.nio.charset.StandardCharsets;

/** Exercises encrypted account storage and an Android package replacement without using a real account. */
public final class AccountUpgradeSmoke extends Instrumentation {
    private static final String TEST_PACKAGE = "au.local.foxtellive.upgradesmoke";
    private static final String BINGE = "BINGE";
    private static final String KAYO = "KAYO";
    private static final String STREMIO = "STREMIO";
    private static final String REGION = "Melbourne";
    private static final long MOVIE_POSITION_MS = 123_450;
    private static final long MOVIE_DURATION_MS = 3_600_000;
    private static final long EXPIRY_SECONDS = 4_102_444_800L;
    private static final String STATE_FILE = "synthetic-upgrade-smoke";
    private static final String PREVIOUS_VERSION = "previous-version";
    private static final String PREVIOUS_UID = "previous-uid";

    private Bundle arguments;

    @Override
    public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        this.arguments = arguments;
        start();
    }

    @Override
    public void onStart() {
        Bundle result = new Bundle();
        try {
            Context context = getTargetContext();
            require(TEST_PACKAGE.equals(context.getPackageName()), "Wrong application package.");
            long version = context.getPackageManager().getPackageInfo(TEST_PACKAGE, 0).getLongVersionCode();
            long expectedVersion = Long.parseLong(arguments.getString("version", "0"));
            require(version == expectedVersion, "Unexpected APK version.");
            String phase = arguments.getString("phase", "");
            if (phase.equals("seed")) {
                seed(context, version);
                result.putString("stream", "\nPASS: Version " + version
                    + " saved synthetic Binge, Kayo, and Box Office sessions, device IDs, region, and resume position.\n");
            } else if (phase.equals("verify")) {
                verify(context, version);
                result.putString("stream", "\nPASS: In-place upgrade to version " + version
                    + " preserved encrypted Binge, Kayo, and Box Office sessions, both Hubbl device IDs, region, and Box Office resume.\n");
            } else {
                throw new IllegalArgumentException("Unknown test phase.");
            }
            finish(Activity.RESULT_OK, result);
        } catch (Throwable failure) {
            result.putString("stream", "\nFAIL: " + failure + "\n");
            finish(Activity.RESULT_CANCELED, result);
        }
    }

    private static void seed(Context context, long version) throws Exception {
        SharedPreferences checkpoint = context.getSharedPreferences(STATE_FILE, Context.MODE_PRIVATE);
        require(!checkpoint.contains(PREVIOUS_VERSION), "Test package already seeded.");
        TokenStore store = new TokenStore(context);
        store.save(BINGE, hubblToken(BINGE));
        store.save(KAYO, hubblToken(KAYO));
        store.save(STREMIO, stremioToken());
        String bingeDevice = store.deviceId(BINGE);
        String kayoDevice = store.deviceId(KAYO);

        StandaloneTv television = new StandaloneTv(context);
        try {
            require(television.binge.signedIn() && television.kayo.signedIn() && television.stremio.signedIn(),
                "The older version did not restore the fixture sessions.");
            television.stremio.record(movie(), MOVIE_POSITION_MS, MOVIE_DURATION_MS);
        } finally {
            television.close();
        }

        // The baseline stores use apply(). Commit markers to flush both fixture preference files before replacing the APK.
        require(context.getSharedPreferences("accounts", Context.MODE_PRIVATE).edit()
            .putBoolean("synthetic-upgrade-flushed", true).commit(), "Could not flush synthetic account preferences.");
        require(context.getSharedPreferences("gateway", Context.MODE_PRIVATE).edit()
            .putString("region", REGION).commit(), "Could not flush viewing preferences.");
        require(checkpoint.edit().putLong(PREVIOUS_VERSION, version).putInt(PREVIOUS_UID, Process.myUid())
            .putString(BINGE, bingeDevice).putString(KAYO, kayoDevice).commit(), "Could not save the upgrade checkpoint.");
    }

    private static void verify(Context context, long version) throws Exception {
        SharedPreferences checkpoint = context.getSharedPreferences(STATE_FILE, Context.MODE_PRIVATE);
        long previous = checkpoint.getLong(PREVIOUS_VERSION, 0);
        require(previous > 0 && previous < version, "An older fixture installation is required.");
        require(checkpoint.getInt(PREVIOUS_UID, -1) == Process.myUid(), "Application UID changed after upgrade.");
        TokenStore store = new TokenStore(context);
        require(hubblToken(BINGE).equals(store.load(BINGE)), "Binge's encrypted session did not survive.");
        require(hubblToken(KAYO).equals(store.load(KAYO)), "Kayo's encrypted session did not survive.");
        require(stremioToken().equals(store.load(STREMIO)), "Box Office's encrypted session did not survive.");
        require(checkpoint.getString(BINGE, "").equals(store.deviceId(BINGE)), "Binge's registered device ID changed.");
        require(checkpoint.getString(KAYO, "").equals(store.deviceId(KAYO)), "Kayo's registered device ID changed.");
        require(REGION.equals(context.getSharedPreferences("gateway", Context.MODE_PRIVATE).getString("region", "")),
            "Freeview region did not survive.");
        StandaloneTv television = new StandaloneTv(context);
        try {
            require(television.binge.signedIn(), "Binge did not restore the saved session.");
            require(television.kayo.signedIn(), "Kayo did not restore the saved session.");
            require(television.stremio.signedIn(), "Box Office did not restore the saved session.");
            require(television.stremio.resume(movie()) == MOVIE_POSITION_MS, "Box Office resume position changed.");
        } finally {
            television.close();
        }
    }

    private static String hubblToken(String brand) throws Exception {
        String payload = Provider.obj("user", "synthetic-" + brand, "exp", EXPIRY_SECONDS).toString();
        return "fixture." + Base64.encodeToString(payload.getBytes(StandardCharsets.UTF_8),
            Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING) + ".unsigned";
    }

    private static String stremioToken() throws Exception {
        return Provider.obj("authKey", "synthetic-access-key", "userId", "synthetic-viewer").toString();
    }

    private static TvItem movie() {
        TvItem item = new TvItem();
        item.stremio = true;
        item.stremioType = "movie";
        item.stremioRoot = "synthetic-movie";
        item.rootTitle = "Synthetic Movie";
        item.asset = item.stremioRoot;
        return item;
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
