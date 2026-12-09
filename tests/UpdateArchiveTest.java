package au.local.foxtellive;

import java.io.IOException;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

final class UpdateArchiveTest {
    private static final String PACKAGE = "au.local.foxtellive";
    private static final String VERSION = "2.3.20";
    private static final UpdateArchive.Identity INSTALLED =
        new UpdateArchive.Identity(PACKAGE, 45, "2.3.19", Set.of("current"));

    public static void main(String[] args) throws IOException {
        UpdateArchive.verify(INSTALLED, apk(46, VERSION, "current"), PACKAGE, 46, VERSION);
        UpdateArchive.verify(apk(45, "2.3.19", "one", "two"), apk(46, VERSION, "two", "one"),
            PACKAGE, 46, VERSION);
        reject(null, PACKAGE, 46, VERSION, "not an update");
        reject(new UpdateArchive.Identity("other.app", 46, VERSION, Set.of("current")),
            PACKAGE, 46, VERSION, "not an update");
        reject(apk(46, VERSION, "current"), "other.app", 46, VERSION, "not an update");
        reject(apk(45, "2.3.19", "current"), PACKAGE, 45, "2.3.19", "newer release");
        reject(apk(44, "2.3.18", "current"), PACKAGE, 44, "2.3.18", "newer release");
        reject(apk(47, VERSION, "current"), PACKAGE, 46, VERSION, "newer release");
        reject(apk(46, "different", "current"), PACKAGE, 46, VERSION, "newer release");
        reject(apk(46, VERSION), PACKAGE, 46, VERSION, "different key");
        reject(apk(46, VERSION, "other"), PACKAGE, 46, VERSION, "different key");
        reject(apk(46, VERSION, "current", "extra"), PACKAGE, 46, VERSION, "different key");
        System.out.println("PASS: exact APK package, version, and active signing certificates");
    }

    private static UpdateArchive.Identity apk(long code, String version, String... signers) {
        return new UpdateArchive.Identity(PACKAGE, code, version, new LinkedHashSet<>(List.of(signers)));
    }

    private static void reject(UpdateArchive.Identity archive, String packageName,
                               long versionCode, String versionName, String message) throws IOException {
        try {
            UpdateArchive.verify(INSTALLED, archive, packageName, versionCode, versionName);
        } catch (IOException error) {
            if (!error.getMessage().contains(message)) throw error;
            return;
        }
        throw new AssertionError("Expected archive rejection for " + message);
    }
}
