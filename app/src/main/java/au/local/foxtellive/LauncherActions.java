package au.local.foxtellive;

import android.app.Activity;
import android.app.role.RoleManager;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.widget.Toast;

final class LauncherActions {
    private static final String PLAY_STORE = "com.android.vending";
    private static final int REQUEST_HOME_ROLE = 423;

    private LauncherActions() {}

    static boolean isHomeIntent(Intent intent) {
        return intent != null && Intent.ACTION_MAIN.equals(intent.getAction())
            && intent.hasCategory(Intent.CATEGORY_HOME);
    }

    static boolean isDefaultHome(Activity activity) {
        Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        ResolveInfo resolved = activity.getPackageManager().resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY);
        return resolved != null && resolved.activityInfo != null
            && activity.getPackageName().equals(resolved.activityInfo.packageName);
    }

    static boolean holdsHomeRole(Activity activity) {
        if (Build.VERSION.SDK_INT < 29) return false;
        RoleManager manager = activity.getSystemService(RoleManager.class);
        return manager != null && manager.isRoleAvailable(RoleManager.ROLE_HOME)
            && manager.isRoleHeld(RoleManager.ROLE_HOME);
    }

    static void chooseHome(Activity activity) {
        // The system Home picker also works on TV builds that immediately dismiss the role request.
        if (open(activity, new Intent(Settings.ACTION_HOME_SETTINGS))) return;
        if (Build.VERSION.SDK_INT >= 29) {
            RoleManager manager = activity.getSystemService(RoleManager.class);
            if (manager != null && manager.isRoleAvailable(RoleManager.ROLE_HOME)
                    && !manager.isRoleHeld(RoleManager.ROLE_HOME)) {
                try {
                    activity.startActivityForResult(
                        manager.createRequestRoleIntent(RoleManager.ROLE_HOME), REQUEST_HOME_ROLE);
                    return;
                } catch (ActivityNotFoundException | SecurityException unavailable) {
                    // Fall back to Default Apps when this device has no role prompt.
                }
            }
        }
        if (open(activity, new Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))) return;
        Toast.makeText(activity, "This TV does not expose default home app settings.", Toast.LENGTH_LONG).show();
    }

    static void openPlayStore(Activity activity) {
        PackageManager manager = activity.getPackageManager();
        if (open(activity, manager.getLeanbackLaunchIntentForPackage(PLAY_STORE))
                || open(activity, manager.getLaunchIntentForPackage(PLAY_STORE))) return;

        Intent market = new Intent(Intent.ACTION_VIEW, Uri.parse("market://search?q=Android%20TV&c=apps"))
            .setPackage(PLAY_STORE);
        if (open(activity, market)) return;

        Intent webStore = new Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps"))
            .addCategory(Intent.CATEGORY_BROWSABLE);
        if (open(activity, webStore)) return;
        Toast.makeText(activity, "Google Play Store is unavailable on this device.", Toast.LENGTH_LONG).show();
    }

    static boolean open(Activity activity, Intent intent) {
        if (intent == null) return false;
        try {
            activity.startActivity(intent);
            return true;
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            return false;
        }
    }
}
