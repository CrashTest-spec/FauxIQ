package au.local.foxtellive;

import java.io.IOException;
import java.util.Set;

/** Checks the APK identity independently of how or where the file was acquired. */
final class UpdateArchive {
    private UpdateArchive() {}

    record Identity(String packageName, long versionCode, String versionName, Set<String> signers) {}

    static void verify(Identity installed, Identity archive,
                       String expectedPackage, long expectedVersion, String expectedVersionName)
            throws IOException {
        if (archive == null || !installed.packageName().equals(archive.packageName())
                || !expectedPackage.equals(archive.packageName()))
            throw new IOException("The downloaded package is not an update for FauxIQ.");
        if (archive.versionCode() != expectedVersion || archive.versionCode() <= installed.versionCode()
                || !expectedVersionName.equals(archive.versionName()))
            throw new IOException("The Android package does not match the newer release advertised on GitHub.");
        if (installed.signers().isEmpty() || !installed.signers().equals(archive.signers()))
            throw new IOException("This update was signed with a different key than the FauxIQ installed on this TV.");
    }
}
