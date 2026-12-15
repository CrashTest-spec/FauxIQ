package au.local.foxtellive;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.Signature;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.text.InputType;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import java.io.File;
import java.io.IOException;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

final class UpdateSettings {
    private static final String REPOSITORY_KEY = "updates-github-repository";
    private static final String CACHE_DIRECTORY = "app-updates";
    private static final String APK_TYPE = "application/vnd.android.package-archive";
    private static final long DOWNLOAD_LIFETIME_MS = TimeUnit.DAYS.toMillis(1);

    private final Activity host;
    private final SharedPreferences preferences;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private volatile int generation;
    private volatile boolean closed;
    private AlertDialog dialog;
    private Download ready;
    private boolean waitingForPermission;

    UpdateSettings(Activity host, SharedPreferences preferences) {
        this.host = host;
        this.preferences = preferences;
    }

    void show() {
        if (closed || (dialog != null && dialog.isShowing())) return;
        String repository = repository();
        boolean downloaded = hasDownload();
        String link = "Open GitHub Repository";
        String[] choices = downloaded
            ? new String[]{"Check for Updates", "Install Download", link, "Change Repository"}
            : new String[]{"Check for Updates", link, "Change Repository"};
        display(new AlertDialog.Builder(host)
            .setTitle("App Updates · " + BuildConfig.VERSION_NAME)
            .setNegativeButton("Close", null)
            .setItems(choices, (d, index) -> {
                if (index == 0) check(repository);
                else if (downloaded && index == 1) offerInstall();
                else if (index == choices.length - 2) openRepository(repository);
                else configureRepository();
            }).create());
    }

    private String repository() {
        String saved = GithubUpdates.normalizeRepository(preferences.getString(REPOSITORY_KEY, ""));
        return saved.isEmpty() ? GithubUpdates.normalizeRepository(BuildConfig.UPDATE_REPOSITORY) : saved;
    }

    private void openRepository(String repository) {
        String address = "https://github.com/" + repository;
        Intent browser = new Intent(Intent.ACTION_VIEW, Uri.parse(address)).addCategory(Intent.CATEGORY_BROWSABLE);
        AlertDialog website = new AlertDialog.Builder(host)
            .setTitle("GitHub Repository")
            .setMessage(address)
            .setPositiveButton("Open in Browser", null)
            .setNegativeButton("Back", (d, w) -> returnToMenu())
            .create();
        display(website);
        website.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            if (!LauncherActions.open(host, browser))
                website.setMessage("Open this address on another device.\n\n" + address);
        });
    }

    private void configureRepository() {
        EditText input = new EditText(host);
        input.setSingleLine();
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        input.setHint("owner/repository");
        input.setText(repository());
        input.selectAll();
        LinearLayout content = new LinearLayout(host);
        content.setPadding(dp(24), 0, dp(24), 0);
        content.addView(input, new LinearLayout.LayoutParams(-1, -2));
        AlertDialog form = new AlertDialog.Builder(host).setTitle("GitHub Repository")
            .setMessage("Enter your public FauxIQ repository, such as owner/repository.")
            .setView(content)
            .setPositiveButton("Save", null)
            .setNegativeButton("Back", (d, w) -> returnToMenu())
            .create();
        display(form);
        form.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String repository = GithubUpdates.normalizeRepository(input.getText().toString());
            if (repository.isEmpty()) {
                input.setError("Enter owner/repository or a GitHub repository link.");
                return;
            }
            preferences.edit().putString(REPOSITORY_KEY, repository).apply();
            ready = null;
            form.dismiss();
            show();
        });
        input.requestFocus();
        form.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
    }

    private void check(String repository) {
        int job = ++generation;
        AlertDialog progress = new AlertDialog.Builder(host).setTitle("App Updates")
            .setMessage("Checking GitHub for a newer version…")
            .setNegativeButton("Cancel", (d, w) -> generation++).create();
        progress.setOnCancelListener(d -> generation++);
        display(progress);
        worker.execute(() -> {
            try {
                GithubUpdates.Release release = GithubUpdates.check(repository);
                PackageInfo current = installedPackage();
                if (!current.packageName.equals(release.packageName()))
                    throw new IOException("This release belongs to a different Android app.");
                host.runOnUiThread(() -> {
                    if (!active(job)) return;
                    if (release.versionCode() <= versionCode(current)) {
                        showResult("You’re up to date. FauxIQ " + current.versionName + " is installed.");
                    } else if (hasDownload() && release.sha256().equals(ready.release().sha256())) {
                        offerInstall();
                    } else {
                        display(new AlertDialog.Builder(host).setTitle("Update Available")
                            .setMessage("FauxIQ " + release.versionName() + " is ready to download ("
                                + String.format(Locale.getDefault(), "%.1f MB", release.size() / 1_000_000.0) + ").")
                            .setPositiveButton("Download", (d, w) -> download(release))
                            .setNegativeButton("Back", (d, w) -> returnToMenu())
                            .create());
                    }
                });
            } catch (IOException | RuntimeException error) {
                showFailure(job, error, "Could not check for updates.");
            }
        });
    }

    private void download(GithubUpdates.Release release) {
        int job = ++generation;
        LinearLayout content = new LinearLayout(host);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(24), dp(12), dp(24), dp(8));
        TextView status = new TextView(host);
        status.setText("Downloading…");
        ProgressBar indicator = new ProgressBar(host, null, android.R.attr.progressBarStyleHorizontal);
        indicator.setMax(100);
        content.addView(status, new LinearLayout.LayoutParams(-1, -2));
        content.addView(indicator, new LinearLayout.LayoutParams(-1, -2));
        AlertDialog progress = new AlertDialog.Builder(host).setTitle("FauxIQ " + release.versionName())
            .setView(content)
            .setNegativeButton("Cancel", (d, w) -> generation++).create();
        progress.setOnCancelListener(d -> generation++);
        display(progress);
        worker.execute(() -> {
            File apk = null;
            try {
                File directory = new File(host.getCacheDir(), CACHE_DIRECTORY);
                if (!directory.isDirectory() && !directory.mkdirs())
                    throw new IOException("FauxIQ could not create space for the download.");
                removeOldDownloads(directory);
                apk = File.createTempFile("fauxiq-", ".apk", directory);
                GithubUpdates.download(release, apk, () -> active(job), percent ->
                    host.runOnUiThread(() -> {
                        if (!active(job)) return;
                        indicator.setProgress(percent);
                        status.setText(percent == 100 ? "Checking the Android package…" : "Downloading… " + percent + "%");
                    }));
                verifyArchive(apk, release);
                Download download = new Download(release, apk);
                host.runOnUiThread(() -> {
                    if (!active(job)) {
                        download.apk().delete();
                        return;
                    }
                    ready = download;
                    offerInstall();
                });
            } catch (IOException | RuntimeException error) {
                if (apk != null) apk.delete();
                showFailure(job, error, "Could not download or verify the update.");
            }
        });
    }

    private void verifyArchive(File apk, GithubUpdates.Release release) throws IOException {
        PackageInfo installed = installedPackage();
        PackageInfo archive = host.getPackageManager().getPackageArchiveInfo(apk.getAbsolutePath(), signingFlag());
        UpdateArchive.verify(archiveIdentity(installed), archiveIdentity(archive),
            release.packageName(), release.versionCode(), release.versionName());
    }

    private PackageInfo installedPackage() throws IOException {
        try {
            return host.getPackageManager().getPackageInfo(host.getPackageName(), signingFlag());
        } catch (PackageManager.NameNotFoundException error) {
            throw new IOException("Could not identify the version installed on this TV.", error);
        }
    }

    private static int signingFlag() {
        return Build.VERSION.SDK_INT >= 28 ? PackageManager.GET_SIGNING_CERTIFICATES : PackageManager.GET_SIGNATURES;
    }

    private static long versionCode(PackageInfo info) {
        return Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode;
    }

    private static Signature[] signers(PackageInfo info) {
        if (Build.VERSION.SDK_INT < 28) return info.signatures;
        return info.signingInfo == null ? null : info.signingInfo.getApkContentsSigners();
    }

    private static UpdateArchive.Identity archiveIdentity(PackageInfo info) {
        if (info == null) return null;
        HashSet<String> certs = new HashSet<>();
        Signature[] signatures = signers(info);
        if (signatures != null) for (Signature signature : signatures) certs.add(signature.toCharsString());
        return new UpdateArchive.Identity(info.packageName, versionCode(info), info.versionName, certs);
    }

    private boolean hasDownload() {
        if (ready != null && ready.apk().isFile()) return true;
        ready = null;
        return false;
    }

    private void offerInstall() {
        if (!hasDownload()) {
            showResult("The downloaded file is no longer available. Check for updates to download it again.");
            return;
        }
        display(new AlertDialog.Builder(host).setTitle("Install FauxIQ " + ready.release().versionName())
            .setMessage("Your download is verified. Android will ask you to confirm the update.")
            .setPositiveButton("Install", (d, w) -> install())
            .setNegativeButton("Later", null)
            .create());
    }

    private void install() {
        if (!hasDownload()) {
            showResult("The downloaded file is no longer available. Check for updates to download it again.");
            return;
        }
        PackageManager manager = host.getPackageManager();
        if (!manager.canRequestPackageInstalls()) {
            display(new AlertDialog.Builder(host).setTitle("Allow FauxIQ to Install Updates")
                .setMessage("Open Android Settings, allow FauxIQ to install apps, then return here.")
                .setPositiveButton("Open Settings", (d, w) -> openPermissionSettings())
                .setNegativeButton("Later", null).create());
            return;
        }
        Uri apk = UpdateFileProvider.getUriForFile(host, host.getPackageName() + ".updates", ready.apk());
        Intent install = new Intent(Intent.ACTION_INSTALL_PACKAGE).setDataAndType(apk, APK_TYPE)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        install.setClipData(ClipData.newRawUri("FauxIQ update", apk));
        List<ResolveInfo> installers = manager.queryIntentActivities(install,
            PackageManager.MATCH_SYSTEM_ONLY | PackageManager.MATCH_DEFAULT_ONLY);
        for (ResolveInfo candidate : installers) {
            if (candidate.activityInfo == null || !candidate.activityInfo.exported) continue;
            Intent target = new Intent(install).setComponent(
                new ComponentName(candidate.activityInfo.packageName, candidate.activityInfo.name));
            if (LauncherActions.open(host, target)) return;
        }
        showResult("Android’s package installer is unavailable on this device.");
    }

    private void openPermissionSettings() {
        Intent settings = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.fromParts("package", host.getPackageName(), null));
        waitingForPermission = LauncherActions.open(host, settings);
        if (!waitingForPermission)
            showResult("Open Android Settings and allow FauxIQ in Install unknown apps.");
    }

    void onPostResume() {
        if (closed || !waitingForPermission) return;
        waitingForPermission = false;
        if (host.getPackageManager().canRequestPackageInstalls()) offerInstall();
    }

    private void display(AlertDialog next) {
        if (dialog != null) dialog.dismiss();
        dialog = next;
        next.show();
    }

    private void returnToMenu() {
        if (dialog != null) dialog.dismiss();
        show();
    }

    private void showResult(String message) {
        display(new AlertDialog.Builder(host).setTitle("App Updates").setMessage(message)
            .setPositiveButton("Back", (d, w) -> returnToMenu())
            .setNegativeButton("Close", null).create());
    }

    private void showFailure(int job, Exception error, String fallback) {
        host.runOnUiThread(() -> {
            if (!active(job)) return;
            showResult(error instanceof IOException && error.getMessage() != null ? error.getMessage() : fallback);
        });
    }

    private boolean active(int job) { return !closed && generation == job; }

    private int dp(int value) { return Math.round(value * host.getResources().getDisplayMetrics().density); }

    private static void removeOldDownloads(File directory) {
        long cutoff = System.currentTimeMillis() - DOWNLOAD_LIFETIME_MS;
        File[] expired = directory.listFiles(file -> file.getName().endsWith(".apk") && file.lastModified() < cutoff);
        if (expired != null) for (File file : expired) file.delete();
    }

    void dismiss() {
        generation++;
        waitingForPermission = false;
        if (dialog != null) dialog.dismiss();
    }

    void close() {
        closed = true;
        dismiss();
        worker.shutdownNow();
    }

    private record Download(GithubUpdates.Release release, File apk) {}
}
