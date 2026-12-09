package com.gupdate.app;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * 一个仓库的详情页：简介、数据、最新版本与更新日志、可下载的资产、历史版本。
 *
 * <p>这页是「发现」的下游：从搜索结果点进来，能直接看、直接下、直接加入跟踪。
 * 它不参与主界面的检测循环，读完就退，不常驻。
 */
public final class AppDetailActivity extends Activity {

    static final String EXTRA_FULL = "full";

    private LinearLayout body;
    private String full = "";
    private JSONObject repo;
    private JSONArray releases;

    static void open(Context context, String value) {
        try {
            Intent intent = new Intent(context, AppDetailActivity.class);
            intent.putExtra(EXTRA_FULL, value);
            context.startActivity(intent);
        } catch (Throwable ignored) {
        }
    }

    @Override
    protected void onCreate(Bundle state) {
        Settings settings = Settings.load(this);
        setTheme(Theme.themeRes(this, settings));
        super.onCreate(state);
        Crash.install(this);
        Theme.load(this);
        Theme.applyBars(getWindow(), Theme.light(this, settings));
        full = getIntent() == null ? "" : getIntent().getStringExtra(EXTRA_FULL);
        if (full == null) full = "";

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(Theme.surface);
        body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(16), dp(14), dp(16), dp(28));
        scroll.addView(body, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        Edge.fit(scroll);
        setContentView(scroll);

        status("正在读取仓库信息…");
        load();
    }

    private void load() {
        new Thread(() -> {
            String failure = null;
            try {
                repo = get("/repos/" + full);
                releases = getArray("/repos/" + full + "/releases?per_page=6");
            } catch (Throwable error) {
                failure = error == null || error.getMessage() == null
                        ? "网络异常" : error.getMessage();
            }
            final String fail = failure;
            runOnUiThread(() -> {
                if (isFinishing()) return;
                if (fail != null) {
                    status("读取失败：" + fail + "\n\n可以先去 GitHub 页面看看。");
                    addButton("在浏览器打开", false, () -> openUrl("https://github.com/" + full));
                    return;
                }
                render();
            });
        }).start();
    }

    private void render() {
        body.removeAllViews();

        TextView back = line("‹ 返回", 12, Theme.textSecondary, false);
        back.setPadding(0, 0, 0, dp(10));
        back.setOnClickListener(v -> finish());
        body.addView(back);

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        ImageView icon = new ImageView(this);
        JSONObject owner = repo.optJSONObject("owner");
        RemoteImage.load(icon, owner == null ? "" : owner.optString("avatar_url"),
                R.drawable.ic_star);
        top.addView(icon, new LinearLayout.LayoutParams(dp(58), dp(58)));

        LinearLayout nameCol = new LinearLayout(this);
        nameCol.setOrientation(LinearLayout.VERTICAL);
        nameCol.setPadding(dp(12), 0, 0, 0);
        nameCol.addView(line(full, 17, Theme.textPrimary, true));
        String desc = repo.optString("description", "");
        if (desc.length() > 0) {
            TextView sub = line(desc, 12, Theme.textSecondary, false);
            sub.setMaxLines(3);
            sub.setEllipsize(TextUtils.TruncateAt.END);
            sub.setPadding(0, dp(3), 0, 0);
            nameCol.addView(sub);
        }
        top.addView(nameCol, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        body.addView(top);

        int stars = repo.optInt("stargazers_count", 0);
        int forks = repo.optInt("forks_count", 0);
        String lang = repo.optString("language", "");
        String license = repo.optJSONObject("license") == null ? ""
                : repo.optJSONObject("license").optString("spdx_id", "");
        String meta = "★ " + num(stars) + "   ⑂ " + num(forks)
                + (lang.length() > 0 ? "   " + lang : "")
                + (license.length() > 0 ? "   " + license : "");
        TextView metaView = line(meta, 11, Theme.textFaint, false);
        metaView.setPadding(0, dp(10), 0, 0);
        body.addView(metaView);

        boolean tracked = RepoAdd.isTracked(this, link());
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setPadding(0, dp(12), 0, 0);
        actions.addView(pill(tracked ? "已在跟踪" : "加入跟踪", true, () -> {
            if (tracked) {
                toast("已经在跟踪列表里了");
                return;
            }
            TrackedItem added = RepoAdd.add(this, link());
            toast(added == null ? "已经在跟踪列表里了" : "已加入跟踪，回「软件更新」页下拉即可");
            if (added != null) setResult(RESULT_OK);
            render();
        }));
        actions.addView(spacer());
        actions.addView(pill("打开 GitHub", false,
                () -> openUrl("https://github.com/" + full)));
        body.addView(actions);

        JSONObject latest = firstRelease();
        if (latest != null) {
            body.addView(section("最新版本 · " + latest.optString("tag_name", "")));
            String when = date(latest.optString("published_at", ""));
            if (when.length() > 0) body.addView(line(when, 10.5f, Theme.textFaint, false));

            String notes = latest.optString("body", "");
            if (notes.length() > 0) {
                TextView notesView = line(trim(notes, 2600), 11.5f, Theme.textSecondary, false);
                notesView.setLineSpacing(dp(3), 1f);
                notesView.setPadding(0, dp(8), 0, dp(4));
                body.addView(notesView);
            }
            addAssets(latest.optJSONArray("assets"), "下载");
        } else {
            body.addView(section("还没有发布版本"));
            body.addView(line("这个仓库还没有 Release，可能只提供源码。", 11.5f,
                    Theme.textFaint, false));
        }

        List<JSONObject> older = olderReleases();
        if (!older.isEmpty()) {
            body.addView(section("历史版本"));
            for (JSONObject release : older) {
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(0, dp(8), 0, dp(8));

                LinearLayout col = new LinearLayout(this);
                col.setOrientation(LinearLayout.VERTICAL);
                col.addView(line(release.optString("tag_name", "?"), 12.5f,
                        Theme.textPrimary, true));
                col.addView(line(date(release.optString("published_at", "")), 10,
                        Theme.textFaint, false));
                row.addView(col, new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                JSONObject asset = firstApk(release.optJSONArray("assets"));
                row.addView(pill(asset == null ? "无 APK" : "下载", false,
                        () -> {
                            if (asset == null) {
                                openUrl("https://github.com/" + full + "/releases");
                            } else {
                                download(asset);
                            }
                        }));
                body.addView(row);
                body.addView(divider());
            }
        }
    }

    private void addAssets(JSONArray assets, String label) {
        JSONObject asset = firstApk(assets);
        if (asset == null) {
            body.addView(line("这个版本没有可下载的 APK 资产", 11, Theme.textFaint, false));
            return;
        }
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(10), 0, 0);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(line(asset.optString("name", ""), 12, Theme.textSecondary, false));
        col.addView(line(Format.size(asset.optLong("size", 0L)), 10, Theme.textFaint, false));
        row.addView(col, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(pill(label, true, () -> download(asset)));
        body.addView(row);
    }

    private void download(final JSONObject asset) {
        final String name = asset.optString("name", "");
        final String url = asset.optString("browser_download_url", "");
        if (!name.toLowerCase(Locale.ROOT).endsWith(".apk")) {
            toast("不是 APK，交给浏览器");
            openUrl(url);
            return;
        }
        if (Build.VERSION.SDK_INT < 29
                && checkSelfPermission("android.permission.WRITE_EXTERNAL_STORAGE")
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{"android.permission.WRITE_EXTERNAL_STORAGE"}, 3001);
            toast("先给存储权限，再点一次下载");
            return;
        }
        toast("正在准备下载…");
        new Thread(() -> {
            TrackedItem.Asset picked = new TrackedItem.Asset();
            picked.name = name;
            picked.size = asset.optLong("size", 0L);
            picked.url = Mirrors.pick(this, url);
            long id = DownloadHelper.enqueue(this, picked, name);
            runOnUiThread(() -> toast(id == DownloadHelper.NOT_OURS
                    ? "无法创建下载任务，改用浏览器" : "已加入下载，完成看通知栏"));
        }).start();
    }

    // ------------------------------------------------------------ 数据

    private JSONObject get(String path) throws Exception {
        String raw = raw(path);
        return new JSONObject(raw);
    }

    private JSONArray getArray(String path) throws Exception {
        return new JSONArray(raw(path));
    }

    private String raw(String path) throws Exception {
        HttpURLConnection connection =
                (HttpURLConnection) new URL("https://api.github.com" + path).openConnection();
        try {
            connection.setConnectTimeout(10000);
            connection.setReadTimeout(15000);
            connection.setRequestProperty("Accept", "application/vnd.github+json");
            connection.setRequestProperty("User-Agent", "G-Update-Android");
            String token = TrackStore.token(this);
            if (TokenFetch.usable(token)) {
                connection.setRequestProperty("Authorization", "token " + token.trim());
            }
            int code = connection.getResponseCode();
            InputStream in = code >= 400
                    ? connection.getErrorStream() : connection.getInputStream();
            String text = in == null ? "" : ForkApi.read(in, 0);
            if (code != 200) throw new Exception("HTTP " + code);
            return text;
        } finally {
            connection.disconnect();
        }
    }

    private JSONObject firstRelease() {
        if (releases == null) return null;
        for (int i = 0; i < releases.length(); i++) {
            JSONObject release = releases.optJSONObject(i);
            if (release != null && !release.optBoolean("draft", false)) return release;
        }
        return null;
    }

    private List<JSONObject> olderReleases() {
        List<JSONObject> out = new ArrayList<>();
        if (releases == null) return out;
        boolean skippedFirst = false;
        for (int i = 0; i < releases.length() && out.size() < 4; i++) {
            JSONObject release = releases.optJSONObject(i);
            if (release == null || release.optBoolean("draft", false)) continue;
            if (!skippedFirst) {
                skippedFirst = true;
                continue;
            }
            out.add(release);
        }
        return out;
    }

    private static JSONObject firstApk(JSONArray assets) {
        if (assets == null) return null;
        for (int i = 0; i < assets.length(); i++) {
            JSONObject asset = assets.optJSONObject(i);
            if (asset == null) continue;
            if (asset.optString("name", "").toLowerCase(Locale.ROOT).endsWith(".apk")) return asset;
        }
        return null;
    }

    private RepoLink link() {
        return RepoLink.parse("https://github.com/" + full);
    }

    private static String date(String iso) {
        if (iso == null || iso.length() < 10) return "";
        try {
            SimpleDateFormat in = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.ROOT);
            in.setTimeZone(TimeZone.getTimeZone("UTC"));
            Date parsed = in.parse(iso);
            SimpleDateFormat out = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT);
            return parsed == null ? iso.substring(0, 10) : out.format(parsed);
        } catch (Throwable ignored) {
            return iso.substring(0, 10);
        }
    }

    private static String num(int value) {
        if (value >= 1000000) return String.format(Locale.ROOT, "%.1fm", value / 1000000f);
        if (value >= 1000) return String.format(Locale.ROOT, "%.1fk", value / 1000f);
        return String.valueOf(value);
    }

    private static String trim(String text, int limit) {
        String cleaned = text.replace("\r", "");
        return cleaned.length() <= limit ? cleaned : cleaned.substring(0, limit) + "…";
    }

    // ------------------------------------------------------------ 视图

    private void status(String text) {
        body.removeAllViews();
        TextView view = line(text, 12.5f, Theme.textSecondary, false);
        view.setLineSpacing(dp(3), 1f);
        body.addView(view);
    }

    private void addButton(String text, boolean primary, Runnable click) {
        TextView view = pill(text, primary, click);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(14);
        body.addView(view, params);
    }

    private TextView section(String text) {
        TextView view = line(text, 13.5f, Theme.textPrimary, true);
        view.setPadding(0, dp(18), 0, dp(2));
        return view;
    }

    private View divider() {
        View line = new View(this);
        line.setBackgroundColor(Theme.stroke);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1) / 2));
        line.setLayoutParams(params);
        return line;
    }

    private View spacer() {
        return new View(this);
    }

    private TextView pill(String text, boolean primary, final Runnable click) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(12.5f);
        view.setGravity(Gravity.CENTER);
        view.setTextColor(primary ? 0xFFFFFFFF : Theme.textPrimary);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(10));
        bg.setColor(primary ? Theme.accent : Theme.soft);
        if (!primary) bg.setStroke(1, Theme.stroke);
        view.setBackground(bg);
        view.setPadding(dp(14), dp(8), dp(14), dp(8));
        view.setOnClickListener(v -> click.run());
        return view;
    }

    private TextView line(String text, float size, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(text == null ? "" : text);
        view.setTextSize(size);
        view.setTextColor(color);
        if (bold) view.setTypeface(Typeface.DEFAULT_BOLD);
        view.setLineSpacing(dp(2), 1f);
        return view;
    }

    private int dp(float value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    private void toast(String message) {
        try {
            Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
        } catch (Throwable ignored) {
        }
    }

    private void openUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Throwable ignored) {
        }
    }
}
