package au.local.foxtellive;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;
import java.net.URI;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONException;

import au.local.foxtellive.ExtraFeedsData.Day;
import au.local.foxtellive.ExtraFeedsData.Forecast;
import au.local.foxtellive.ExtraFeedsData.Headline;
import au.local.foxtellive.ExtraFeedsData.Hour;
import au.local.foxtellive.ExtraFeedsData.Place;
import au.local.foxtellive.ExtraFeedsData.Source;

public final class ExtraFeedsActivity extends Activity {
    public static final String EXTRA_PAGE = "page";
    public static final String NEWS = "news";
    public static final String WEATHER = "weather";
    public static final String FOX_SPORTS = "fox-sports";

    private static final int BACKGROUND = 0xff081b43;
    private static final int PANEL = 0xff15335c;
    private static final int SECONDARY = 0xffbdcee7;
    private static final int FOCUS = 0xfff0d23d;
    private static final DateTimeFormatter ARTICLE_DATE = DateTimeFormatter.ofPattern("d MMM · h:mm a", Locale.ENGLISH)
        .withZone(ZoneId.systemDefault());
    private static final DateTimeFormatter FORECAST_DATE = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH);
    private static final DateTimeFormatter LOCAL_TIME = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH);
    private static final DateTimeFormatter HOURLY_TIME = DateTimeFormatter.ofPattern("EEE h:mm a z", Locale.ENGLISH);

    private final ExecutorService requests = Executors.newFixedThreadPool(3);
    private final EnumMap<Source, List<Headline>> sourceItems = new EnumMap<>(Source.class);
    private final List<Headline> headlines = new ArrayList<>();
    private final List<Place> places = new ArrayList<>();
    private FrameLayout root;
    private LinearLayout page;
    private LinearLayout forecastBody;
    private ScrollView forecastScroll;
    private Button hourlyChoice;
    private Button dailyChoice;
    private TextView status;
    private Button refresh;
    private ListView articleList;
    private HeadlineAdapter adapter;
    private LinearLayout articlePage;
    private WebView articleView;
    private int articlePosition;
    private volatile int requestVersion;
    private int searchVersion;
    private int pendingSources;
    private int missedSources;
    private String pageType;
    private SharedPreferences weatherSettings;
    private Place defaultPlace;
    private Place selectedPlace;
    private String displayedForecastPlace;
    private Forecast displayedForecast;
    private boolean hourlyForecast;

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        String requestedPage = getIntent().getStringExtra(EXTRA_PAGE);
        pageType = WEATHER.equals(requestedPage) || FOX_SPORTS.equals(requestedPage) ? requestedPage : NEWS;
        immersive();
        root = new FrameLayout(this);
        root.setBackgroundColor(BACKGROUND);
        page = vertical();
        page.setPadding(dp(36), dp(22), dp(36), dp(16));
        root.addView(page, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        page.addView(header, new LinearLayout.LayoutParams(-1, -2));
        Button back = button("Back", v -> finish());
        header.addView(back);
        TextView title = text(pageType.equals(WEATHER) ? "Weather"
            : pageType.equals(FOX_SPORTS) ? "FOX Sports News" : "News", 28, Color.WHITE);
        title.setTypeface(null, Typeface.BOLD);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(0, -2, 1);
        titleParams.setMarginStart(dp(18));
        header.addView(title, titleParams);
        if (pageType.equals(WEATHER)) {
            header.addView(button("Locations", v -> chooseLocation()));
            header.addView(button("Add location", v -> searchLocation()));
        }
        refresh = button("Refresh", v -> reload());
        header.addView(refresh);

        status = text("", 14, SECONDARY);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        status.setPadding(0, dp(12), 0, dp(8));
        page.addView(status);
        if (pageType.equals(WEATHER)) {
            readWeatherSettings();
            LinearLayout forecastChoices = new LinearLayout(this);
            forecastChoices.setPadding(0, 0, 0, dp(8));
            dailyChoice = button("7-day forecast", v -> selectForecast(false));
            hourlyChoice = button("Hourly forecast", v -> selectForecast(true));
            dailyChoice.setId(View.generateViewId());
            hourlyChoice.setId(View.generateViewId());
            forecastChoices.addView(dailyChoice);
            forecastChoices.addView(hourlyChoice);
            page.addView(forecastChoices, new LinearLayout.LayoutParams(-1, -2));
            forecastScroll = new ScrollView(this);
            forecastScroll.setId(View.generateViewId());
            forecastScroll.setFocusable(true);
            forecastScroll.setFillViewport(false);
            dailyChoice.setNextFocusDownId(forecastScroll.getId());
            hourlyChoice.setNextFocusDownId(forecastScroll.getId());
            updateForecastChoices();
            forecastBody = vertical();
            forecastScroll.addView(forecastBody);
            page.addView(forecastScroll, new LinearLayout.LayoutParams(-1, 0, 1));
        } else {
            articleList = new ListView(this);
            articleList.setDivider(null);
            articleList.setSelector(box(FOCUS, 0x33f0d23d));
            articleList.setDrawSelectorOnTop(true);
            adapter = new HeadlineAdapter();
            articleList.setAdapter(adapter);
            articleList.setOnItemClickListener((parent, row, position, id) -> showArticle(position));
            page.addView(articleList, new LinearLayout.LayoutParams(-1, 0, 1));
        }
        reload();
        refresh.requestFocus();
    }

    private void immersive() {
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_FULLSCREEN
            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
    }

    @Override
    public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused) immersive();
    }

    private void reload() {
        if (pageType.equals(WEATHER)) loadForecast();
        else {
            int version = ++requestVersion;
            Source[] sources = pageType.equals(FOX_SPORTS)
                ? new Source[] {Source.FOX}
                : new Source[] {Source.BBC, Source.GUARDIAN, Source.AL_JAZEERA};
            pendingSources = sources.length;
            missedSources = 0;
            status.setText("Loading headlines…");
            for (Source source : sources) requests.execute(() -> {
                if (version != requestVersion) return;
                List<Headline> items = null;
                try { items = ExtraFeedsData.headlines(source); } catch (Exception ignored) {}
                List<Headline> result = items;
                runOnUiThread(() -> applyHeadlines(version, source, result));
            });
        }
    }

    private void applyHeadlines(int version, Source source, List<Headline> result) {
        if (isFinishing() || isDestroyed() || version != requestVersion) return;
        pendingSources--;
        if (result == null) missedSources++;
        else {
            sourceItems.put(source, result);
            LinkedHashMap<URI, Headline> merged = new LinkedHashMap<>();
            sourceItems.values().forEach(items -> items.forEach(item -> merged.putIfAbsent(item.url(), item)));
            headlines.clear();
            headlines.addAll(merged.values());
            if (source != Source.FOX) headlines.sort(Comparator.comparing(Headline::published).reversed());
            adapter.notifyDataSetChanged();
        }
        if (pendingSources == 0) {
            if (headlines.isEmpty()) status.setText("Couldn’t load headlines. Select Refresh to try again.");
            else if (missedSources > 0) status.setText("Some headlines could be out of date. Select Refresh to try again.");
            else status.setText(pageType.equals(FOX_SPORTS) ? "Latest articles from FOX Sports Australia" : "World headlines");
        }
    }

    private final class HeadlineAdapter extends BaseAdapter {
        @Override public int getCount() { return headlines.size(); }
        @Override public Headline getItem(int position) { return headlines.get(position); }
        @Override public long getItemId(int position) { return position; }
        @Override public View getView(int position, View convertView, ViewGroup parent) {
            LinearLayout row = convertView == null ? vertical() : (LinearLayout) convertView;
            if (convertView == null) {
                row.setPadding(dp(14), dp(10), dp(14), dp(10));
                row.setBackgroundColor(PANEL);
                TextView headline = text("", 19, Color.WHITE);
                headline.setMaxLines(2);
                headline.setEllipsize(TextUtils.TruncateAt.END);
                row.addView(headline);
                row.addView(text("", 13, SECONDARY));
            }
            Headline item = getItem(position);
            ((TextView) row.getChildAt(0)).setText(item.text());
            String time = item.published().equals(java.time.Instant.EPOCH) ? "" : "  ·  " + ARTICLE_DATE.format(item.published());
            ((TextView) row.getChildAt(1)).setText(item.source().label + time);
            return row;
        }
    }

    private void showArticle(int position) {
        Headline item = headlines.get(position);
        articlePosition = position;
        articlePage = vertical();
        articlePage.setBackgroundColor(BACKGROUND);
        LinearLayout header = new LinearLayout(this);
        header.setPadding(dp(24), dp(10), dp(24), dp(8));
        header.setGravity(Gravity.CENTER_VERTICAL);
        Button close = button("Back to headlines", v -> closeArticle());
        header.addView(close);
        TextView publisher = text(item.source().label, 20, Color.WHITE);
        LinearLayout.LayoutParams publisherParams = new LinearLayout.LayoutParams(0, -2, 1);
        publisherParams.setMarginStart(dp(16));
        header.addView(publisher, publisherParams);
        header.addView(button("Open in browser", v -> openBrowser(item)));
        articlePage.addView(header);
        TextView articleStatus = text("Opening article…", 14, SECONDARY);
        articleStatus.setPadding(dp(24), 0, dp(24), dp(8));
        articlePage.addView(articleStatus);

        articleView = new WebView(this);
        articleView.getSettings().setAllowFileAccess(false);
        articleView.getSettings().setAllowContentAccess(false);
        articleView.getSettings().setMixedContentMode(android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        articleView.getSettings().setJavaScriptEnabled(true);
        articleView.getSettings().setDomStorageEnabled(true);
        articleView.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                if (!request.isForMainFrame()) return !"https".equalsIgnoreCase(request.getUrl().getScheme());
                try { return !item.source().accepts(URI.create(request.getUrl().toString())); }
                catch (IllegalArgumentException error) { return true; }
            }

            @Override public void onPageFinished(WebView view, String url) {
                if ("Opening article…".contentEquals(articleStatus.getText())) articleStatus.setVisibility(View.GONE);
            }

            @Override public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (request.isForMainFrame()) showArticleError();
            }

            @Override public void onReceivedHttpError(WebView view, WebResourceRequest request, WebResourceResponse response) {
                if (request.isForMainFrame()) showArticleError();
            }

            private void showArticleError() {
                articleStatus.setVisibility(View.VISIBLE);
                articleStatus.setText("Couldn’t open this article here. Try Open in browser.");
            }
        });
        articleView.setFocusable(true);
        articleView.setOnKeyListener((view, code, event) -> {
            if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
            if (code == KeyEvent.KEYCODE_DPAD_DOWN) {
                articleView.scrollBy(0, dp(150));
                return true;
            }
            if (code == KeyEvent.KEYCODE_DPAD_UP && articleView.getScrollY() > 0) {
                articleView.scrollBy(0, -dp(150));
                return true;
            }
            return false;
        });
        articlePage.addView(articleView, new LinearLayout.LayoutParams(-1, 0, 1));
        page.setVisibility(View.GONE);
        root.addView(articlePage, new FrameLayout.LayoutParams(-1, -1));
        close.requestFocus();
        articleView.loadUrl(item.url().toString());
    }

    private void openBrowser(Headline item) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(item.url().toString())).addCategory(Intent.CATEGORY_BROWSABLE));
        } catch (ActivityNotFoundException error) {
            android.widget.Toast.makeText(this, "No browser is installed on this device", android.widget.Toast.LENGTH_SHORT).show();
        }
    }

    private void closeArticle() {
        articleView.stopLoading();
        articlePage.removeView(articleView);
        articleView.destroy();
        root.removeView(articlePage);
        articleView = null;
        articlePage = null;
        page.setVisibility(View.VISIBLE);
        articleList.requestFocus();
        articleList.setSelection(articlePosition);
    }

    private void readWeatherSettings() {
        defaultPlace = ExtraFeedsData.regionPlace(getSharedPreferences("gateway", MODE_PRIVATE)
            .getString("region", "Melbourne"));
        weatherSettings = getSharedPreferences("weather", MODE_PRIVATE);
        try {
            JSONArray stored = new JSONArray(weatherSettings.getString("locations", "[]"));
            for (int index = 0; index < stored.length(); index++) {
                Place place = Place.fromJson(stored.getJSONObject(index));
                if (place.valid()) places.add(place);
            }
        } catch (JSONException ignored) {}
        String selectedId = weatherSettings.getString("selected", defaultPlace.id());
        selectedPlace = defaultPlace;
        for (Place place : places) {
            if (place.id().equals(selectedId)) selectedPlace = place;
        }
    }

    private void selectPlace(Place place) {
        selectedPlace = place;
        JSONArray stored = new JSONArray();
        for (Place saved : places) {
            try { stored.put(saved.toJson()); } catch (JSONException ignored) {}
        }
        weatherSettings.edit().putString("locations", stored.toString()).putString("selected", place.id()).apply();
        reload();
    }

    private void chooseLocation() {
        List<Place> choices = new ArrayList<>();
        choices.add(defaultPlace);
        choices.addAll(places);
        String[] labels = new String[choices.size()];
        int selection = 0;
        for (int index = 0; index < choices.size(); index++) {
            Place place = choices.get(index);
            labels[index] = place.label() + (index == 0 ? " (Freeview region)" : "");
            if (place.id().equals(selectedPlace.id())) selection = index;
        }
        AlertDialog.Builder options = new AlertDialog.Builder(this).setTitle("Weather locations")
            .setSingleChoiceItems(labels, selection, (dialog, index) -> {
                dialog.dismiss();
                selectPlace(choices.get(index));
            })
            .setNegativeButton("Cancel", null);
        if (!places.isEmpty()) options.setNeutralButton("Remove saved location", (dialog, ignored) -> removeLocation());
        options.show();
    }

    private void removeLocation() {
        String[] labels = new String[places.size()];
        for (int index = 0; index < places.size(); index++) labels[index] = places.get(index).label();
        new AlertDialog.Builder(this).setTitle("Remove saved location")
            .setItems(labels, (dialog, index) -> {
                Place removed = places.remove(index);
                selectPlace(removed.id().equals(selectedPlace.id()) ? defaultPlace : selectedPlace);
            })
            .setNegativeButton("Cancel", null).show();
    }

    private void searchLocation() {
        EditText query = new EditText(this);
        query.setSingleLine(true);
        query.setHint("City or suburb");
        query.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        query.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        LinearLayout body = vertical();
        body.setPadding(dp(24), dp(8), dp(24), 0);
        body.addView(query, new LinearLayout.LayoutParams(-1, -2));
        TextView searchStatus = text("", 14, SECONDARY);
        body.addView(searchStatus);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Add weather location").setView(body)
            .setPositiveButton("Search", null).setNegativeButton("Cancel", null).create();
        dialog.setOnDismissListener(ignored -> searchVersion++);
        dialog.setOnShowListener(ignored -> {
            Button search = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            search.setOnClickListener(v -> findPlaces(dialog, query, search, searchStatus));
            query.setOnEditorActionListener((v, action, event) -> {
                if (action != EditorInfo.IME_ACTION_SEARCH) return false;
                if (search.isEnabled()) search.performClick();
                return true;
            });
        });
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
            | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        dialog.show();
        query.requestFocus();
    }

    private void findPlaces(AlertDialog dialog, EditText query, Button search, TextView searchStatus) {
        String name = query.getText().toString().trim();
        if (name.length() < 2) {
            searchStatus.setText("Enter at least two characters.");
            return;
        }
        search.setEnabled(false);
        searchStatus.setText("Searching…");
        int version = ++searchVersion;
        requests.execute(() -> {
            List<Place> found = null;
            try { found = ExtraFeedsData.search(name); } catch (Exception ignored) {}
            List<Place> result = found;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || version != searchVersion || !dialog.isShowing()) return;
                search.setEnabled(true);
                if (result == null) {
                    searchStatus.setText("Search is unavailable. Try again shortly.");
                } else if (result.isEmpty()) {
                    searchStatus.setText("No matches. Try another spelling or a nearby city.");
                } else {
                    dialog.dismiss();
                    showPlaces(result);
                }
            });
        });
    }

    private void showPlaces(List<Place> matches) {
        String[] labels = new String[matches.size()];
        for (int index = 0; index < matches.size(); index++) labels[index] = matches.get(index).label();
        new AlertDialog.Builder(this).setTitle("Choose a location")
            .setItems(labels, (dialog, index) -> {
                Place selected = matches.get(index);
                places.removeIf(place -> place.id().equals(selected.id()));
                places.add(selected);
                selectPlace(selected);
            })
            .setNegativeButton("Cancel", null).show();
    }

    private void loadForecast() {
        Place place = selectedPlace;
        int version = ++requestVersion;
        status.setText("Updating " + place.label() + "…");
        if (!place.id().equals(displayedForecastPlace)) {
            forecastBody.removeAllViews();
            displayedForecastPlace = null;
            displayedForecast = null;
        }
        requests.execute(() -> {
            if (version != requestVersion) return;
            Forecast forecast = null;
            try { forecast = ExtraFeedsData.forecast(place); } catch (Exception ignored) {}
            Forecast result = forecast;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || version != requestVersion) return;
                if (result == null) {
                    status.setText("Couldn’t update " + place.label() + ". Select Refresh to try again.");
                    return;
                }
                showForecast(place, result);
            });
        });
    }

    private void selectForecast(boolean hourly) {
        if (hourlyForecast == hourly) return;
        hourlyForecast = hourly;
        updateForecastChoices();
        if (displayedForecast != null) renderForecast(selectedPlace, displayedForecast);
    }

    private void updateForecastChoices() {
        hourlyChoice.setSelected(hourlyForecast);
        dailyChoice.setSelected(!hourlyForecast);
        forecastScroll.setNextFocusUpId((hourlyForecast ? hourlyChoice : dailyChoice).getId());
    }

    private void showForecast(Place place, Forecast forecast) {
        displayedForecastPlace = place.id();
        displayedForecast = forecast;
        status.setText("Updated " + LOCAL_TIME.format(forecast.time()) + " local time");
        renderForecast(place, forecast);
    }

    private void renderForecast(Place place, Forecast forecast) {
        forecastScroll.scrollTo(0, 0);
        forecastBody.removeAllViews();
        LinearLayout current = vertical();
        current.setBackgroundColor(PANEL);
        current.setPadding(dp(14), dp(10), dp(14), dp(10));
        forecastBody.addView(current, new LinearLayout.LayoutParams(-1, -2));
        TextView location = text(place.label(), 20, Color.WHITE);
        current.addView(location);
        TextView value = text(temperature(forecast.temperature()) + "    " + ExtraFeedsData.weatherLabel(forecast.code()),
            27, Color.WHITE);
        value.setTypeface(null, Typeface.BOLD);
        current.addView(value);
        String wind = Double.isFinite(forecast.wind()) ? Math.round(forecast.wind()) + " km/h" : "unavailable";
        current.addView(text("Feels like " + temperature(forecast.feelsLike()) + "    ·    Wind " + wind, 14, SECONDARY));
        if (hourlyForecast) {
            if (forecast.hours().isEmpty()) {
                TextView unavailable = text("Hourly forecast unavailable. Select Refresh to try again.", 15, SECONDARY);
                unavailable.setPadding(dp(14), dp(12), dp(14), dp(8));
                forecastBody.addView(unavailable);
            } else {
                weatherRow("Local time", "Conditions", "Temperature", "Rain chance", true);
                for (Hour hour : forecast.hours()) {
                    weatherRow(HOURLY_TIME.format(hour.time()), ExtraFeedsData.weatherLabel(hour.code()),
                        temperature(hour.temperature()), hour.rain() < 0 ? "—" : hour.rain() + "%", false);
                }
            }
        } else {
            weatherRow("7-day forecast", "Conditions", "High / low", "Rain chance", true);
            for (Day day : forecast.days()) {
                weatherRow(FORECAST_DATE.format(day.date()), ExtraFeedsData.weatherLabel(day.code()),
                    temperature(day.high()) + " / " + temperature(day.low()), day.rain() < 0 ? "—" : day.rain() + "%", false);
            }
        }
        TextView source = text("Weather data by Open-Meteo", 12, SECONDARY);
        source.setPadding(dp(14), dp(8), dp(14), 0);
        forecastBody.addView(source);
    }

    private void weatherRow(String date, String conditions, String range, String rain, boolean heading) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), dp(5), dp(14), dp(5));
        if (!heading) row.setBackgroundColor(forecastBody.getChildCount() % 2 == 0 ? 0xff10294e : PANEL);
        String[] values = {date, conditions, range, rain};
        float[] widths = {1.1f, 1.5f, 1f, .8f};
        for (int index = 0; index < values.length; index++) {
            TextView field = text(values[index], 15, heading ? SECONDARY : Color.WHITE);
            if (heading) field.setTypeface(null, Typeface.BOLD);
            row.addView(field, new LinearLayout.LayoutParams(0, -2, widths[index]));
        }
        forecastBody.addView(row, new LinearLayout.LayoutParams(-1, -2));
    }

    private static String temperature(double value) {
        return Double.isFinite(value) ? Math.round(value) + "°C" : "—";
    }

    private LinearLayout vertical() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private TextView text(String label, int size, int color) {
        TextView view = new TextView(this);
        view.setText(label);
        view.setTextColor(color);
        view.setTextSize(size);
        return view;
    }

    private Button button(String label, View.OnClickListener click) {
        Button button = new Button(this);
        button.setAllCaps(false);
        button.setText(label);
        button.setTextSize(15);
        button.setTextColor(new ColorStateList(new int[][] {{android.R.attr.state_focused}, {}},
            new int[] {BACKGROUND, Color.WHITE}));
        button.setPadding(dp(12), 0, dp(12), 0);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setMinHeight(0);
        button.setMinimumHeight(0);
        button.setSingleLine(true);
        button.setOnClickListener(click);
        StateListDrawable background = new StateListDrawable();
        background.addState(new int[] {android.R.attr.state_focused}, box(FOCUS, FOCUS));
        background.addState(new int[] {android.R.attr.state_selected}, box(FOCUS, PANEL));
        background.addState(new int[] {}, box(0xff3c5984, PANEL));
        button.setBackground(background);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, dp(40));
        params.setMarginStart(dp(8));
        button.setLayoutParams(params);
        return button;
    }

    private GradientDrawable box(int border, int fill) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(fill);
        drawable.setStroke(dp(1), border);
        return drawable;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    @Override
    public void onBackPressed() {
        if (articleView == null) super.onBackPressed();
        else closeArticle();
    }

    @Override
    public void onDestroy() {
        if (articleView != null) closeArticle();
        requests.shutdownNow();
        super.onDestroy();
    }
}
