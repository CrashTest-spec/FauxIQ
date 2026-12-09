package au.local.foxtellive;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import org.json.JSONObject;

/** Plays a Box Office trailer in an isolated YouTube embed. */
public final class TrailerActivity extends Activity {
    static final String EXTRA_VIDEO_ID = "au.local.foxtellive.TRAILER_VIDEO_ID";
    private static final long LOAD_TIMEOUT_MS = 20_000;
    private static final long POLL_MS = 500;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable poll = this::pollPlayer;
    private LinearLayout content;
    private WebView player;
    private TextView status;
    private Button transport;
    private Button back;
    private boolean resumed;
    private boolean started;
    private boolean failed;
    private long loadDeadline;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        String id = getIntent().getStringExtra(EXTRA_VIDEO_ID);
        if (id == null || !StremioModel.validTrailerId(id)) {
            finish();
            return;
        }

        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().getDecorView().setSystemUiVisibility(
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);

        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setBackgroundColor(Color.BLACK);
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(12), 0, dp(12), 0);
        bar.setBackgroundColor(0xFF081B43);
        content.addView(bar, new LinearLayout.LayoutParams(-1, dp(56)));

        back = new Button(this);
        back.setText("Back to Box Office");
        back.setAllCaps(false);
        back.setOnClickListener(view -> finish());
        bar.addView(back, new LinearLayout.LayoutParams(-2, -2));

        status = new TextView(this);
        status.setTextColor(Color.WHITE);
        status.setTextSize(16);
        status.setGravity(Gravity.CENTER);
        status.setPadding(dp(12), 0, dp(12), 0);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        status.setText("Loading trailer…");
        bar.addView(status, new LinearLayout.LayoutParams(0, -1, 1));

        transport = new Button(this);
        transport.setText("Play");
        transport.setAllCaps(false);
        transport.setOnClickListener(view -> command("toggle"));
        bar.addView(transport, new LinearLayout.LayoutParams(dp(104), -2));
        setContentView(content);
        transport.requestFocus();

        player = new WebView(this);
        player.setBackgroundColor(Color.BLACK);
        WebSettings settings = player.getSettings();
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        // The viewer has already pressed Watch Trailer. Start once the embed is visible.
        settings.setMediaPlaybackRequiresUserGesture(false);
        player.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri url = request.getUrl();
                if (!"https".equalsIgnoreCase(url.getScheme())) return true;
                if (!request.isForMainFrame()) return false;
                if (request.hasGesture() && isYoutubeLink(url)) {
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW, url).addCategory(Intent.CATEGORY_BROWSABLE));
                    } catch (ActivityNotFoundException ignored) {
                        status.setText("YouTube link unavailable on this device.");
                    }
                }
                return true;
            }
        });
        content.addView(player, new LinearLayout.LayoutParams(-1, 0, 1));

        // The bundled page establishes the app's own HTTPS referrer for YouTube.
        String origin = "https://" + getPackageName().toLowerCase(Locale.ROOT);
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                getAssets().open("trailer.html"), StandardCharsets.UTF_8))) {
            StringBuilder page = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) page.append(line).append('\n');
            String html = page.toString().replace("__VIDEO_ID__", JSONObject.quote(id));
            loadDeadline = SystemClock.uptimeMillis() + LOAD_TIMEOUT_MS;
            player.loadDataWithBaseURL(origin + "/", html, "text/html", "UTF-8", null);
        } catch (IOException error) {
            fail("Trailer player could not open.");
        }
    }

    private boolean isYoutubeLink(Uri url) {
        String host = url.getHost();
        return host != null && (host.equals("youtube.com") || host.endsWith(".youtube.com")
            || host.equals("youtu.be"));
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void command(String command) {
        if (player != null && !failed) player.evaluateJavascript(
            "if (window.fauxiqTrailerControl) window.fauxiqTrailerControl(" + JSONObject.quote(command) + ")", null);
    }

    private void pollPlayer() {
        if (!resumed || player == null || failed) return;
        player.evaluateJavascript("window.fauxiqTrailerState || 0", value -> {
            if (!resumed || player == null || failed) return;
            int state = 0;
            if (value != null && value.matches("-?[0-9]{1,4}")) state = Integer.parseInt(value);
            if (state < 0) {
                fail(switch (state) {
                    case -100 -> "This trailer is no longer available.";
                    case -101, -150 -> "The publisher has disabled playback in embedded players.";
                    case -153 -> "YouTube could not identify the trailer player.";
                    default -> "YouTube could not play this trailer.";
                });
                return;
            }
            if (state == 0 && SystemClock.uptimeMillis() >= loadDeadline) {
                fail("Trailer could not load. Check your connection and try again.");
                return;
            }
            if (state > 0 && !started && hasWindowFocus() && player.isShown()) {
                started = true;
                if (state == 1) command("play");
            }
            boolean playing = state == 2 || state == 5;
            updateText(transport, playing ? "Pause" : "Play");
            updateText(status, switch (state) {
                case 0 -> "Loading trailer…";
                case 5 -> "Buffering trailer…";
                case 6 -> "Press Play to start the trailer.";
                default -> "YouTube trailer";
            });
            handler.postDelayed(poll, POLL_MS);
        });
    }

    private void updateText(TextView view, String text) {
        if (!text.contentEquals(view.getText())) view.setText(text);
    }

    private void fail(String message) {
        failed = true;
        status.setText(message);
        back.requestFocus();
        transport.setEnabled(false);
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        String command = switch (event.getKeyCode()) {
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> "toggle";
            case KeyEvent.KEYCODE_MEDIA_PLAY -> "play";
            case KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_STOP -> "pause";
            default -> null;
        };
        if (command == null) return super.dispatchKeyEvent(event);
        if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) command(command);
        return true;
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        if (player != null) player.onResume();
        handler.post(poll);
    }

    @Override protected void onPause() {
        resumed = false;
        handler.removeCallbacks(poll);
        command("pause");
        if (player != null) player.onPause();
        super.onPause();
    }

    @Override protected void onDestroy() {
        handler.removeCallbacks(poll);
        if (player != null) {
            player.stopLoading();
            content.removeView(player);
            player.destroy();
            player = null;
        }
        super.onDestroy();
    }
}
