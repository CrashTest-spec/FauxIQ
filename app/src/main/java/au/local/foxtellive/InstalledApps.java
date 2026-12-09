package au.local.foxtellive;

import android.app.Activity;
import android.app.AppOpsManager;
import android.app.usage.UsageStats;
import android.app.usage.UsageStatsManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Process;
import android.provider.Settings;
import android.util.LruCache;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/** On-device app metadata for the TV's bundled Apps page. */
final class InstalledApps {
    private static final int ICON_SIZE = 144;
    private static final int ICON_CACHE_BYTES = 4 * 1024 * 1024;
    private static final String HIDDEN_APPS = "hidden-app-ids";
    private static final String APP_LAYOUT = "app-layout";
    private static final int PIN_SLOTS = 7;
    private static final int MAX_FOLDER_NAME = 36;
    private static final long USAGE_WINDOW = TimeUnit.DAYS.toMillis(30);
    private static final String[] LAUNCHER_CATEGORIES = {
        Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER
    };

    private final Context context;
    private final PackageManager manager;
    private final SharedPreferences usage;
    private final SharedPreferences display;
    private final LruCache<String, byte[]> icons = new LruCache<>(ICON_CACHE_BYTES) {
        @Override protected int sizeOf(String key, byte[] bytes) {
            return bytes.length;
        }
    };
    private volatile Map<String, Entry> inventory = Collections.emptyMap();

    InstalledApps(Context context) {
        this.context = context.getApplicationContext();
        manager = this.context.getPackageManager();
        usage = this.context.getSharedPreferences("app-launch-history", Context.MODE_PRIVATE);
        display = this.context.getSharedPreferences("apps-display", Context.MODE_PRIVATE);
    }

    /** Enumerates launchable entries without decoding images on the catalogue thread. */
    JSONObject snapshot(String requestedSort, boolean showHidden) throws JSONException {
        String sort = normalizeSort(requestedSort);
        boolean usageAccess = hasUsageAccess();
        long now = System.currentTimeMillis();
        long start = now - USAGE_WINDOW;
        Map<String, UsageStats> systemUsage = usageAccess && "recent".equals(sort)
            ? systemUsage(start, now) : Collections.emptyMap();
        Map<String, Entry> entries = discover(systemUsage, start, now);
        List<Entry> ordered = new ArrayList<>(entries.values());
        ordered.sort(appOrder(sort));

        JSONArray result = new JSONArray();
        Layout layout = layout();
        Set<String> hiddenIds = display.getStringSet(HIDDEN_APPS, Collections.emptySet());
        int hiddenCount = 0;
        for (Entry entry : ordered) {
            boolean hidden = hiddenIds.contains(entry.id());
            if (hidden) hiddenCount++;
            if (hidden != showHidden) continue;
            result.put(new JSONObject().put("id", entry.id()).put("label", entry.label())
                .put("icon", "/app-icons/" + entry.id() + ".png")
                .put("folder", layout.membership().getOrDefault(entry.id(), ""))
                .put("pin", layout.pins().indexOf(entry.id())));
        }
        JSONArray folders = new JSONArray();
        for (Folder folder : orderedFolders(layout))
            folders.put(new JSONObject().put("id", folder.id()).put("name", folder.name()));
        inventory = Collections.unmodifiableMap(entries);
        return new JSONObject().put("apps", result).put("sort", sort).put("usageAccess", usageAccess)
            .put("showHidden", showHidden).put("hiddenCount", hiddenCount).put("folders", folders);
    }

    private Map<String, Entry> discover(Map<String, UsageStats> systemUsage, long start, long now) {
        Map<String, Entry> entries = new LinkedHashMap<>();
        for (String category : LAUNCHER_CATEGORIES) {
            Intent query = new Intent(Intent.ACTION_MAIN).addCategory(category);
            for (ResolveInfo match : manager.queryIntentActivities(query, 0)) {
                ActivityInfo info = match.activityInfo;
                if (info == null || !info.exported || context.getPackageName().equals(info.packageName)) continue;
                String id = UUID.nameUUIDFromBytes(info.packageName.getBytes(StandardCharsets.UTF_8)).toString();
                if (entries.containsKey(id)) continue;

                CharSequence loadedLabel = match.loadLabel(manager);
                String label = loadedLabel == null ? "" : loadedLabel.toString().trim();
                if (label.isEmpty()) label = info.packageName;
                long firstInstalled = 0;
                long updated = 0;
                try {
                    PackageInfo pkg = manager.getPackageInfo(info.packageName, 0);
                    firstInstalled = pkg.firstInstallTime;
                    updated = pkg.lastUpdateTime;
                } catch (PackageManager.NameNotFoundException missing) {
                    // The launch path rechecks the activity in case the package changed.
                }

                long lastUsed = usage.getLong(id, 0);
                UsageStats stats = systemUsage.get(info.packageName);
                if (stats != null) {
                    long deviceUsage = stats.getLastTimeUsed();
                    if (deviceUsage >= start && deviceUsage <= now) lastUsed = Math.max(lastUsed, deviceUsage);
                }
                entries.put(id, new Entry(id, label, new ComponentName(info.packageName, info.name),
                    category, match, firstInstalled, updated, lastUsed));
            }
        }
        return entries;
    }

    private boolean hasUsageAccess() {
        AppOpsManager appOps = context.getSystemService(AppOpsManager.class);
        if (appOps == null) return false;
        int mode = Build.VERSION.SDK_INT >= 29
            ? appOps.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.getPackageName())
            : appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.getPackageName());
        return mode == AppOpsManager.MODE_ALLOWED || (mode == AppOpsManager.MODE_DEFAULT
            && context.checkSelfPermission(android.Manifest.permission.PACKAGE_USAGE_STATS) == PackageManager.PERMISSION_GRANTED);
    }

    private Map<String, UsageStats> systemUsage(long start, long end) {
        UsageStatsManager stats = context.getSystemService(UsageStatsManager.class);
        if (stats == null) return Collections.emptyMap();
        try {
            Map<String, UsageStats> history = stats.queryAndAggregateUsageStats(start, end);
            return history == null ? Collections.emptyMap() : history;
        } catch (SecurityException unavailable) {
            return Collections.emptyMap();
        }
    }

    private static String normalizeSort(String requested) {
        return "recent".equals(requested) || "newest".equals(requested) ? requested : "name";
    }

    private static Comparator<Entry> appOrder(String sort) {
        Collator collator = Collator.getInstance();
        Comparator<Entry> byName = Comparator.comparing(Entry::label, collator).thenComparing(Entry::id);
        return switch (sort) {
            case "recent" -> Comparator.comparingLong(Entry::lastUsed).reversed().thenComparing(byName);
            case "newest" -> Comparator.comparingLong(Entry::firstInstalled).reversed().thenComparing(byName);
            default -> byName;
        };
    }

    byte[] icon(String id) {
        Entry entry = inventory.get(id);
        if (entry == null) return null;
        String cacheKey = id + ':' + entry.updated();
        byte[] cached = icons.get(cacheKey);
        if (cached != null) return cached;
        try {
            Drawable drawable = entry.match().loadIcon(manager);
            if (drawable == null) drawable = manager.getDefaultActivityIcon();
            if (drawable == null) return null;
            byte[] icon = renderIcon(drawable);
            if (icon != null) icons.put(cacheKey, icon);
            return icon;
        } catch (RuntimeException missing) {
            return null;
        }
    }

    private static byte[] renderIcon(Drawable drawable) {
        int width = drawable.getIntrinsicWidth();
        int height = drawable.getIntrinsicHeight();
        if (width <= 0 || height <= 0) {
            width = ICON_SIZE;
            height = ICON_SIZE;
        }
        float scale = ICON_SIZE / (float) Math.max(width, height);
        int drawWidth = Math.max(1, Math.round(width * scale));
        int drawHeight = Math.max(1, Math.round(height * scale));
        int left = (ICON_SIZE - drawWidth) / 2;
        int top = (ICON_SIZE - drawHeight) / 2;

        Bitmap bitmap = Bitmap.createBitmap(ICON_SIZE, ICON_SIZE, Bitmap.Config.ARGB_8888);
        try {
            drawable.setBounds(left, top, left + drawWidth, top + drawHeight);
            drawable.draw(new Canvas(bitmap));
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            return bitmap.compress(Bitmap.CompressFormat.PNG, 100, bytes) ? bytes.toByteArray() : null;
        } finally {
            bitmap.recycle();
        }
    }

    boolean launch(Activity host, String id) {
        Entry entry = availableEntry(id);
        if (entry == null) return false;
        Intent intent = new Intent(Intent.ACTION_MAIN).addCategory(entry.category()).setComponent(entry.component())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        if (!LauncherActions.open(host, intent)) return false;
        usage.edit().putLong(id, System.currentTimeMillis()).apply();
        return true;
    }

    String label(String id) {
        Entry entry = availableEntry(id);
        return entry == null ? null : entry.label();
    }

    boolean isHidden(String id) {
        return display.getStringSet(HIDDEN_APPS, Collections.emptySet()).contains(id);
    }

    synchronized boolean setHidden(String id, boolean hidden) {
        if (availableEntry(id) == null) return false;
        Set<String> ids = new HashSet<>(display.getStringSet(HIDDEN_APPS, Collections.emptySet()));
        boolean changed = hidden ? ids.add(id) : ids.remove(id);
        if (changed) {
            SharedPreferences.Editor edit = display.edit().putStringSet(HIDDEN_APPS, ids);
            if (hidden) {
                Layout layout = layout();
                if (layout.pins().remove(id)) storeLayout(edit, layout);
            }
            edit.apply();
        }
        return true;
    }

    record Folder(String id, String name) {}

    private record Layout(Map<String, String> folders, Map<String, String> membership, List<String> pins) {}

    private Layout layout() {
        Map<String, String> folders = new LinkedHashMap<>();
        Map<String, String> membership = new LinkedHashMap<>();
        List<String> pins = new ArrayList<>();
        try {
            JSONObject saved = new JSONObject(display.getString(APP_LAYOUT, "{}"));
            readStrings(saved.optJSONObject("folders"), folders);
            readStrings(saved.optJSONObject("membership"), membership);
            membership.values().retainAll(folders.keySet());
            JSONArray ordered = saved.optJSONArray("pins");
            if (ordered != null) for (int i = 0; i < ordered.length() && pins.size() < PIN_SLOTS; i++) {
                String id = ordered.optString(i);
                if (!id.isEmpty() && !pins.contains(id)) pins.add(id);
            }
        } catch (JSONException corruptLayout) {
            // A fresh or unreadable layout starts with the ordinary Apps grid.
        }
        return new Layout(folders, membership, pins);
    }

    private static void readStrings(JSONObject source, Map<String, String> target) {
        if (source == null) return;
        Iterator<String> keys = source.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            Object value = source.opt(key);
            if (value instanceof String string && !string.isEmpty()) target.put(key, string);
        }
    }

    private static void storeLayout(SharedPreferences.Editor edit, Layout layout) {
        try {
            JSONObject saved = new JSONObject()
                .put("folders", new JSONObject(layout.folders()))
                .put("membership", new JSONObject(layout.membership()))
                .put("pins", new JSONArray(layout.pins()));
            edit.putString(APP_LAYOUT, saved.toString());
        } catch (JSONException impossible) {
            throw new IllegalStateException("Unable to save the Apps layout", impossible);
        }
    }

    private void saveLayout(Layout layout) {
        SharedPreferences.Editor edit = display.edit();
        storeLayout(edit, layout);
        edit.apply();
    }

    private static List<Folder> orderedFolders(Layout layout) {
        List<Folder> folders = new ArrayList<>();
        layout.folders().forEach((id, name) -> folders.add(new Folder(id, name)));
        folders.sort(Comparator.comparing(Folder::name, Collator.getInstance()).thenComparing(Folder::id));
        return folders;
    }

    List<Folder> folders() {
        return orderedFolders(layout());
    }

    String folderLabel(String folderId) {
        return layout().folders().get(folderId);
    }

    String folderFor(String id) {
        return layout().membership().getOrDefault(id, "");
    }

    boolean isPinned(String id) {
        return layout().pins().contains(id);
    }

    synchronized boolean setPinned(String id, boolean pinned) {
        if (availableEntry(id) == null || (pinned && isHidden(id))) return false;
        Layout layout = layout();
        if (pinned) {
            if (layout.pins().contains(id)) return true;
            layout.pins().removeIf(app -> !inventory.containsKey(app));
            if (layout.pins().size() >= PIN_SLOTS) return false;
            layout.pins().add(id);
        } else if (!layout.pins().remove(id)) return true;
        saveLayout(layout);
        return true;
    }

    private static String folderName(Layout layout, String folderId, String requestedName) {
        String name = requestedName == null ? "" : requestedName.trim();
        if (name.isEmpty() || name.length() > MAX_FOLDER_NAME || name.chars().anyMatch(Character::isISOControl)) return "";
        for (Map.Entry<String, String> folder : layout.folders().entrySet())
            if (!folder.getKey().equals(folderId) && name.equalsIgnoreCase(folder.getValue())) return "";
        return name;
    }

    synchronized String createFolder(String requestedName) {
        Layout layout = layout();
        String name = folderName(layout, "", requestedName);
        if (name.isEmpty()) return "";
        String id = UUID.randomUUID().toString();
        layout.folders().put(id, name);
        saveLayout(layout);
        return id;
    }

    synchronized boolean renameFolder(String folderId, String requestedName) {
        Layout layout = layout();
        String name = folderName(layout, folderId, requestedName);
        if (name.isEmpty() || !layout.folders().containsKey(folderId)) return false;
        layout.folders().put(folderId, name);
        saveLayout(layout);
        return true;
    }

    synchronized boolean deleteFolder(String folderId) {
        Layout layout = layout();
        if (layout.folders().remove(folderId) == null) return false;
        layout.membership().values().removeIf(folderId::equals);
        saveLayout(layout);
        return true;
    }

    synchronized boolean moveToFolder(String id, String folderId) {
        if (folderId == null || availableEntry(id) == null) return false;
        Layout layout = layout();
        if (folderId.isEmpty()) layout.membership().remove(id);
        else if (layout.folders().containsKey(folderId)) layout.membership().put(id, folderId);
        else return false;
        saveLayout(layout);
        return true;
    }

    boolean openInfo(Activity host, String id) {
        Entry entry = availableEntry(id);
        if (entry == null) return false;
        return LauncherActions.open(host, new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", entry.component().getPackageName(), null)));
    }

    private Entry availableEntry(String id) {
        Entry entry = inventory.get(id);
        if (entry == null) return null;
        try {
            ActivityInfo activity = manager.getActivityInfo(entry.component(), 0);
            return activity.exported && activity.enabled && activity.applicationInfo.enabled ? entry : null;
        } catch (PackageManager.NameNotFoundException | SecurityException removed) {
            return null;
        }
    }

    private record Entry(String id, String label, ComponentName component, String category, ResolveInfo match,
                         long firstInstalled, long updated, long lastUsed) {}
}
