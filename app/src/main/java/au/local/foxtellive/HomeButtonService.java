package au.local.foxtellive;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.KeyguardManager;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Build;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityManager;
import java.util.HashSet;
import java.util.Set;

/** Opens FauxIQ after the enabled shortcut sees Android's selected Home activity. */
public final class HomeButtonService extends AccessibilityService {
    private static final long REDIRECT_INTERVAL_MS = 550;
    private static final long MAX_EVENT_AGE_MS = 1000;
    private final Set<ComponentName> homeActivities = new HashSet<>();
    private long lastRedirect;
    private boolean watchingPackages;
    private final BroadcastReceiver packageChanges = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            updateHomeFilter();
        }
    };

    static boolean isEnabled(Context context) {
        AccessibilityManager manager = context.getSystemService(AccessibilityManager.class);
        if (manager == null || !manager.isEnabled()) return false;
        ComponentName shortcut = new ComponentName(context, HomeButtonService.class);
        for (AccessibilityServiceInfo service :
                manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)) {
            ResolveInfo resolution = service.getResolveInfo();
            if (resolution == null || resolution.serviceInfo == null) continue;
            ComponentName enabled = ComponentName.createRelative(
                resolution.serviceInfo.packageName, resolution.serviceInfo.name);
            if (shortcut.equals(enabled)) return true;
        }
        return false;
    }

    @Override protected void onServiceConnected() {
        super.onServiceConnected();
        updateHomeFilter();
        if (!watchingPackages) {
            IntentFilter changes = new IntentFilter(Intent.ACTION_PACKAGE_ADDED);
            changes.addAction(Intent.ACTION_PACKAGE_REMOVED);
            changes.addAction(Intent.ACTION_PACKAGE_CHANGED);
            changes.addDataScheme("package");
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(packageChanges, changes, Context.RECEIVER_EXPORTED);
            } else {
                registerReceiver(packageChanges, changes);
            }
            watchingPackages = true;
        }
    }

    private static Intent homeIntent() {
        return new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
    }

    private void updateHomeFilter() {
        homeActivities.clear();
        Set<String> packages = new HashSet<>();
        for (ResolveInfo candidate :
                getPackageManager().queryIntentActivities(homeIntent(), PackageManager.MATCH_DEFAULT_ONLY)) {
            ActivityInfo activity = candidate.activityInfo;
            if (activity == null || getPackageName().equals(activity.packageName)) continue;
            packages.add(activity.packageName);
            homeActivities.add(ComponentName.createRelative(activity.packageName, activity.name));
            if (activity.targetActivity != null) {
                homeActivities.add(ComponentName.createRelative(activity.packageName, activity.targetActivity));
            }
        }
        // A null or empty filter would subscribe to every application.
        if (packages.isEmpty()) packages.add(getPackageName());
        AccessibilityServiceInfo configuration = getServiceInfo();
        if (configuration != null) {
            configuration.packageNames = packages.toArray(new String[0]);
            setServiceInfo(configuration);
        }
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                || event.getPackageName() == null || event.getClassName() == null) return;
        String sourcePackage = event.getPackageName().toString();
        String sourceClass = event.getClassName().toString();
        if (sourcePackage.isEmpty() || sourceClass.isEmpty()) return;
        ComponentName source = ComponentName.createRelative(sourcePackage, sourceClass);
        if (!homeActivities.contains(source)) return;

        long now = SystemClock.uptimeMillis();
        if ((lastRedirect != 0 && now - lastRedirect < REDIRECT_INTERVAL_MS)
                || now - event.getEventTime() > MAX_EVENT_AGE_MS) return;
        ResolveInfo selected = getPackageManager().resolveActivity(homeIntent(), PackageManager.MATCH_DEFAULT_ONLY);
        if (selected == null || selected.activityInfo == null
                || !matchesHome(selected.activityInfo, source)) return;

        PowerManager power = getSystemService(PowerManager.class);
        KeyguardManager keyguard = getSystemService(KeyguardManager.class);
        if ((power != null && !power.isInteractive())
                || (keyguard != null && keyguard.isKeyguardLocked())) return;
        lastRedirect = now;
        try {
            startActivity(homeIntent().setClass(this, TvWebActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED));
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            // Android still displays its selected Home app if launching FauxIQ is unavailable.
        }
    }

    private static boolean matchesHome(ActivityInfo home, ComponentName source) {
        if (!home.packageName.equals(source.getPackageName())) return false;
        if (source.equals(ComponentName.createRelative(home.packageName, home.name))) return true;
        return home.targetActivity != null
            && source.equals(ComponentName.createRelative(home.packageName, home.targetActivity));
    }

    @Override public void onInterrupt() {}

    @Override public void onDestroy() {
        if (watchingPackages) unregisterReceiver(packageChanges);
        super.onDestroy();
    }
}
