package com.ibek.ghost;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationManager;
import android.os.Build;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.messenger.Utilities;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.EditTextBoldCursor;
import org.telegram.ui.Components.LayoutHelper;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Locale;

/**
 * Погода в шапке рядом с названием. Данные — Open-Meteo (бесплатно, без ключа).
 * Место: геолокация телефона (если разрешена) или выбранный город.
 */
public class Weather {

    public static final String KEY_ON = "weather_on";
    private static final long STALE_MS = 30 * 60 * 1000L;

    public static class Data {
        public int temp, min, max, code;
        public boolean day = true;
        public long time;
        public String place;
    }

    private static SharedPreferences prefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences("ghost_weather", Context.MODE_PRIVATE);
    }

    public static boolean on() {
        return Extras.get(KEY_ON, true);
    }

    public static boolean useGeo() {
        return prefs().getBoolean("geo", true);
    }

    public static String city() {
        return prefs().getString("city", "");
    }

    private static volatile Data mem;

    public static Data cached() {
        if (mem != null) return mem;
        SharedPreferences p = prefs();
        if (!p.contains("time")) return null;
        Data d = new Data();
        d.temp = p.getInt("temp", 0);
        d.min = p.getInt("min", 0);
        d.max = p.getInt("max", 0);
        d.code = p.getInt("code", 0);
        d.day = p.getBoolean("day", true);
        d.time = p.getLong("time", 0);
        d.place = p.getString("place", "");
        mem = d;
        return d;
    }

    private static void save(Data d) {
        mem = d;
        prefs().edit().putInt("temp", d.temp).putInt("min", d.min).putInt("max", d.max).putInt("code", d.code)
                .putBoolean("day", d.day).putLong("time", d.time).putString("place", d.place == null ? "" : d.place).apply();
    }

    public static boolean hasLocationPermission() {
        Context c = ApplicationLoader.applicationContext;
        return Build.VERSION.SDK_INT < 23
                || c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
                || c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    @SuppressWarnings("MissingPermission")
    private static double[] coordinates() {
        if (useGeo() && hasLocationPermission()) {
            try {
                LocationManager lm = (LocationManager) ApplicationLoader.applicationContext.getSystemService(Context.LOCATION_SERVICE);
                Location best = null;
                for (String provider : lm.getProviders(true)) {
                    Location l = lm.getLastKnownLocation(provider);
                    if (l != null && (best == null || l.getTime() > best.getTime())) best = l;
                }
                if (best != null) {
                    prefs().edit().putFloat("geo_lat", (float) best.getLatitude()).putFloat("geo_lon", (float) best.getLongitude()).apply();
                    return new double[]{best.getLatitude(), best.getLongitude()};
                }
                if (prefs().contains("geo_lat")) {
                    return new double[]{prefs().getFloat("geo_lat", 0), prefs().getFloat("geo_lon", 0)};
                }
            } catch (Throwable t) {
                FileLog.e(t);
            }
        }
        if (prefs().contains("lat")) {
            return new double[]{prefs().getFloat("lat", 0), prefs().getFloat("lon", 0)};
        }
        return null;
    }

    private static String get(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(10000);
        try (BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream(), "UTF-8"))) {
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = r.readLine()) != null) sb.append(line);
            return sb.toString();
        } finally {
            c.disconnect();
        }
    }

    private static boolean loading;

    /** Обновить, если данные старше 30 минут (или force). Результат — в UI-потоке. */
    public static void refresh(boolean force, Utilities.Callback<Data> done) {
        Data d = cached();
        if (!on() && !NewYear.on()) return;
        if (!force && d != null && System.currentTimeMillis() - d.time < STALE_MS) {
            if (done != null) done.run(d);
            return;
        }
        if (loading) return;
        loading = true;
        Utilities.globalQueue.postRunnable(() -> {
            Data res = null;
            try {
                double[] ll = coordinates();
                if (ll != null) {
                    String url = String.format(Locale.US, "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f"
                            + "&current=temperature_2m,weather_code,is_day&daily=temperature_2m_max,temperature_2m_min&timezone=auto&forecast_days=1", ll[0], ll[1]);
                    JSONObject o = new JSONObject(get(url));
                    JSONObject cur = o.getJSONObject("current");
                    JSONObject daily = o.getJSONObject("daily");
                    res = new Data();
                    res.temp = (int) Math.round(cur.getDouble("temperature_2m"));
                    res.code = cur.getInt("weather_code");
                    res.day = cur.optInt("is_day", 1) == 1;
                    res.max = (int) Math.round(daily.getJSONArray("temperature_2m_max").getDouble(0));
                    res.min = (int) Math.round(daily.getJSONArray("temperature_2m_min").getDouble(0));
                    res.time = System.currentTimeMillis();
                    res.place = useGeo() && hasLocationPermission() ? "" : city();
                    save(res);
                }
            } catch (Throwable t) {
                FileLog.e(t);
            }
            final Data out = res != null ? res : cached();
            AndroidUtilities.runOnUIThread(() -> {
                loading = false;
                if (done != null) done.run(out);
            });
        });
    }

    // ---------- значки и описание ----------

    public static int icon(Data d) {
        if (d == null) return R.drawable.ghost_weather_cloud;
        int c = d.code;
        if (c == 0) return d.day ? R.drawable.ghost_weather_sun : R.drawable.ghost_weather_moon;
        if (c == 1 || c == 2) return d.day ? R.drawable.ghost_weather_partly : R.drawable.ghost_weather_moon;
        if (c == 3) return R.drawable.ghost_weather_cloud;
        if (c == 45 || c == 48) return R.drawable.ghost_weather_fog;
        if (c >= 71 && c <= 77 || c == 85 || c == 86) return R.drawable.ghost_weather_snow;
        if (c >= 95) return R.drawable.ghost_weather_storm;
        if (c >= 51 && c <= 67 || c >= 80 && c <= 82) return R.drawable.ghost_weather_rain;
        return R.drawable.ghost_weather_cloud;
    }

    public static String describe(Data d) {
        int c = d.code;
        int res;
        if (c == 0) res = R.string.GhostWeatherClear;
        else if (c == 1 || c == 2) res = R.string.GhostWeatherPartly;
        else if (c == 3) res = R.string.GhostWeatherCloudy;
        else if (c == 45 || c == 48) res = R.string.GhostWeatherFog;
        else if (c >= 51 && c <= 57) res = R.string.GhostWeatherDrizzle;
        else if (c >= 61 && c <= 67 || c >= 80 && c <= 82) res = R.string.GhostWeatherRain;
        else if (c >= 71 && c <= 77 || c == 85 || c == 86) res = R.string.GhostWeatherSnow;
        else if (c >= 95) res = R.string.GhostWeatherStorm;
        else res = R.string.GhostWeatherCloudy;
        return LocaleController.getString(res);
    }

    public static String temp(int t) {
        return (t > 0 ? "+" : t < 0 ? "−" : "") + Math.abs(t) + "°";
    }

    // ---------- вид в шапке ----------

    public static class WeatherView extends LinearLayout {
        final ImageView image;
        final TextView text;

        public WeatherView(Context context) {
            super(context);
            setOrientation(HORIZONTAL);
            setGravity(Gravity.CENTER_VERTICAL);
            image = new ImageView(context);
            image.setScaleType(ImageView.ScaleType.FIT_CENTER);
            addView(image, LayoutHelper.createLinear(22, 22));
            text = new TextView(context);
            text.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
            text.setTypeface(AndroidUtilities.bold());
            text.setSingleLine(true);
            addView(text, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 4, 0, 0, 0));
            setPadding(AndroidUtilities.dp(4), AndroidUtilities.dp(2), AndroidUtilities.dp(4), AndroidUtilities.dp(2));
            bind(cached());
        }

        public void bind(Data d) {
            text.setTextColor(Theme.getColor(Theme.key_actionBarDefaultTitle));
            if (d == null) {
                image.setImageResource(R.drawable.ghost_weather_cloud);
                text.setText("…");
            } else {
                image.setImageResource(icon(d));
                text.setText(temp(d.temp));
            }
        }
    }

    // ---------- диалоги ----------

    public static void showInfo(BaseFragment fragment, WeatherView view) {
        Activity a = fragment.getParentActivity();
        if (a == null) return;
        Data d = cached();
        StringBuilder sb = new StringBuilder();
        if (d != null) {
            sb.append(describe(d)).append(", ").append(temp(d.temp)).append('\n');
            sb.append(LocaleController.formatString(R.string.GhostWeatherToday, temp(d.min), temp(d.max)));
            if (!TextUtils.isEmpty(d.place)) sb.append("\n📍 ").append(d.place);
            else if (useGeo() && hasLocationPermission()) sb.append("\n📍 ").append(LocaleController.getString(R.string.GhostWeatherByGeo));
        } else {
            sb.append(LocaleController.getString(R.string.GhostWeatherNoData));
        }
        AlertDialog.Builder b = new AlertDialog.Builder(a);
        b.setTitle(LocaleController.getString(R.string.GhostWeather));
        b.setMessage(sb.toString());
        b.setPositiveButton(LocaleController.getString(R.string.GhostWeatherRefresh), (dlg, w) -> refresh(true, view::bind));
        b.setNeutralButton(LocaleController.getString(R.string.GhostWeatherPlace), (dlg, w) -> choosePlace(fragment, view));
        b.setNegativeButton(LocaleController.getString(R.string.Close), null);
        fragment.showDialog(b.create());
    }

    public static void choosePlace(BaseFragment fragment, WeatherView view) {
        Activity a = fragment.getParentActivity();
        if (a == null) return;
        AlertDialog.Builder b = new AlertDialog.Builder(a);
        b.setTitle(LocaleController.getString(R.string.GhostWeatherPlace));
        b.setItems(new CharSequence[]{
                LocaleController.getString(R.string.GhostWeatherByGeo),
                LocaleController.getString(R.string.GhostWeatherPickCity)
        }, (dlg, which) -> {
            if (which == 0) {
                prefs().edit().putBoolean("geo", true).apply();
                if (!hasLocationPermission() && Build.VERSION.SDK_INT >= 23) {
                    a.requestPermissions(new String[]{Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION}, 2);
                }
                AndroidUtilities.runOnUIThread(() -> refresh(true, view != null ? view::bind : null), 1500);
            } else {
                askCity(fragment, view);
            }
        });
        fragment.showDialog(b.create());
    }

    private static void askCity(BaseFragment fragment, WeatherView view) {
        Activity a = fragment.getParentActivity();
        if (a == null) return;
        EditTextBoldCursor et = new EditTextBoldCursor(a);
        et.setHint(LocaleController.getString(R.string.GhostWeatherCityHint));
        et.setText(city());
        et.setSingleLine(true);
        et.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
        et.setHintTextColor(Theme.getColor(Theme.key_dialogTextHint));
        et.setCursorColor(Theme.getColor(Theme.key_dialogTextBlack));
        et.setPadding(AndroidUtilities.dp(24), AndroidUtilities.dp(10), AndroidUtilities.dp(24), AndroidUtilities.dp(10));
        AlertDialog.Builder b = new AlertDialog.Builder(a);
        b.setTitle(LocaleController.getString(R.string.GhostWeatherPickCity));
        b.setView(et);
        b.setPositiveButton(LocaleController.getString(R.string.Search), (dlg, w) -> {
            String q = et.getText() == null ? "" : et.getText().toString().trim();
            if (q.isEmpty()) return;
            Utilities.globalQueue.postRunnable(() -> {
                ArrayList<Object[]> found = new ArrayList<>();
                try {
                    JSONObject o = new JSONObject(get("https://geocoding-api.open-meteo.com/v1/search?count=8&language=ru&name=" + URLEncoder.encode(q, "UTF-8")));
                    JSONArray arr = o.optJSONArray("results");
                    if (arr != null) {
                        for (int i = 0; i < arr.length(); i++) {
                            JSONObject r = arr.getJSONObject(i);
                            String name = r.optString("name");
                            String admin = r.optString("admin1", "");
                            String country = r.optString("country", "");
                            String label = name + (admin.isEmpty() || admin.equals(name) ? "" : ", " + admin) + (country.isEmpty() ? "" : ", " + country);
                            found.add(new Object[]{label, name, r.getDouble("latitude"), r.getDouble("longitude")});
                        }
                    }
                } catch (Throwable t) {
                    FileLog.e(t);
                }
                AndroidUtilities.runOnUIThread(() -> {
                    if (fragment.getParentActivity() == null) return;
                    if (found.isEmpty()) {
                        AlertDialog.Builder nb = new AlertDialog.Builder(fragment.getParentActivity());
                        nb.setTitle(LocaleController.getString(R.string.GhostWeatherPickCity));
                        nb.setMessage(LocaleController.getString(R.string.GhostWeatherNotFound));
                        nb.setPositiveButton(LocaleController.getString(R.string.OK), null);
                        fragment.showDialog(nb.create());
                        return;
                    }
                    CharSequence[] labels = new CharSequence[found.size()];
                    for (int i = 0; i < labels.length; i++) labels[i] = (String) found.get(i)[0];
                    AlertDialog.Builder pb = new AlertDialog.Builder(fragment.getParentActivity());
                    pb.setTitle(LocaleController.getString(R.string.GhostWeatherPickCity));
                    pb.setItems(labels, (d2, which) -> {
                        Object[] r = found.get(which);
                        prefs().edit().putBoolean("geo", false).putString("city", (String) r[1])
                                .putFloat("lat", ((Double) r[2]).floatValue()).putFloat("lon", ((Double) r[3]).floatValue()).apply();
                        refresh(true, view != null ? view::bind : null);
                    });
                    fragment.showDialog(pb.create());
                });
            });
        });
        b.setNegativeButton(LocaleController.getString(R.string.Cancel), null);
        fragment.showDialog(b.create());
    }
}
