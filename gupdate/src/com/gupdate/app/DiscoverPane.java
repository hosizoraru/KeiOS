package com.gupdate.app;

import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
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
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 「发现」页：搜 GitHub 上的开源应用，点一张卡进详情。
 *
 * <p>和「软件更新」页刻意分开：这一页只做浏览，不读本地已装列表、不参与检测，
 * 所以打开它不会拖慢冷启动那条「检测 + 更新」的主路径。
 */
final class DiscoverPane {

    private final MainActivity act;
    private final LinearLayout root;
    private final EditText input;
    private final TextView state;
    private final LinearLayout list;
    private final String token;
    private final Handler handler = new Handler(Looper.getMainLooper());

    /** 每次搜索加一，回来的结果对不上就丢掉，防止慢请求盖掉新结果。 */
    private int gen;
    private boolean started;
    private Runnable pending;
    /** 已经翻到第几页（从 1 开始）；每次改查询都回到 1。 */
    private int page;
    /** 列表底部那枚“加载更多”；翻页失败时要把它的文字复位。 */
    private TextView moreView;

    DiscoverPane(MainActivity activity) {
        this.act = activity;
        this.token = TrackStore.token(activity);

        root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Theme.surface);
        root.setPadding(dp(14), dp(12), dp(14), 0);

        TextView title = line("发现", 20, Theme.textPrimary, true);
        root.addView(title);
        root.addView(line("搜 GitHub 上的开源应用，点进去看详情、下载，或者加入跟踪",
                11, Theme.textFaint, false));

        input = new EditText(activity);
        input.setSingleLine(true);
        input.setTextSize(13f);
        input.setTextColor(Theme.textPrimary);
        input.setHintTextColor(Theme.textFaint);
        input.setHint("搜名字、描述或关键词，例如 notes、compose");
        input.setBackgroundResource(R.drawable.bg_box);
        input.setPadding(dp(12), dp(10), dp(12), dp(10));
        input.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        LinearLayout.LayoutParams inputParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        inputParams.topMargin = dp(10);
        root.addView(input, inputParams);

        LinearLayout chips = new LinearLayout(activity);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        chips.setPadding(0, dp(8), 0, 0);
        String[] quick = {"android", "compose", "kotlin", "cli", "笔记"};
        for (String word : quick) {
            TextView chip = new TextView(activity);
            chip.setText(word);
            chip.setTextSize(11f);
            chip.setTextColor(Theme.textSecondary);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(dp(10), dp(5), dp(10), dp(5));
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(9));
            bg.setColor(Theme.soft);
            bg.setStroke(1, Theme.stroke);
            chip.setBackground(bg);
            chip.setOnClickListener(v -> {
                input.setText(word);
                input.setSelection(word.length());
                search(word);
                hideKeyboard();
            });
            LinearLayout.LayoutParams chipParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            chipParams.rightMargin = dp(7);
            chips.addView(chip, chipParams);
        }
        root.addView(chips);

        state = line("", 12, Theme.textSecondary, false);
        state.setPadding(0, dp(10), 0, 0);
        state.setVisibility(View.GONE);
        root.addView(state);

        ScrollView scroll = new ScrollView(activity);
        scroll.setFillViewport(true);
        list = new LinearLayout(activity);
        list.setOrientation(LinearLayout.VERTICAL);
        // 底部留出胶囊底栏的高度，最后一张卡还能滚到底栏上方。
        list.setPadding(0, dp(8), 0, dp(80));
        scroll.addView(list, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        input.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                if (pending != null) handler.removeCallbacks(pending);
                final String text = s.toString().trim();
                pending = () -> search(text);
                // 打字时不必每敲一个字就发一次搜索请求。
                handler.postDelayed(pending, 600L);
            }
        });
        input.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId != EditorInfo.IME_ACTION_SEARCH) return false;
            if (pending != null) handler.removeCallbacks(pending);
            search(input.getText().toString().trim());
            hideKeyboard();
            return true;
        });

        // 和另外两页一样自己吃掉状态栏/导航栏 inset：不这么做，标题会顶到时间和信号图标上。
        Edge.fit(root);
    }

    View view() {
        return root;
    }

    /** 第一次切到这一页才发请求：冷启动那条主路径上不多一次网络往返。 */
    void onShown() {
        if (input != null) {
            input.clearFocus();
            hideKeyboard();
        }
        if (!started) {
            started = true;
            search("");
        }
    }

    void onDestroy() {
        gen++;
        if (pending != null) handler.removeCallbacks(pending);
    }

    // ------------------------------------------------------------ 搜索

    private void search(final String query) {
        search(query, 1, false);
    }

    /**
     * @param pageNo 第几页（GitHub 搜索每页 20 条）
     * @param append true 表示接在当前列表后面，false 表示换一次查询、先清空
     */
    private void search(final String query, final int pageNo, final boolean append) {
        // append 不推进 gen：新查询才作废旧请求，翻页只跟“当前这次查询”对齐。
        final int mine = append ? gen : ++gen;
        if (append) {
            if (moreView != null) moreView.setText("正在加载…");
        } else {
            state.setVisibility(View.VISIBLE);
            state.setText(query.length() == 0 ? "正在加载热门 Android 项目…"
                    : "正在搜索 " + query + " …");
        }
        new Thread(() -> {
            JSONArray items = null;
            String failure = null;
            try {
                items = fetch(query, pageNo);
            } catch (Throwable error) {
                failure = error == null || error.getMessage() == null
                        ? "网络异常" : error.getMessage();
            }
            final JSONArray found = items;
            final String fail = failure;
            act.runOnUiThread(() -> {
                if (mine != gen || act.isFinishing()) return;
                if (fail != null) {
                    if (append) {
                        if (moreView != null) moreView.setText("加载更多");
                        Toast.makeText(act, "加载下一页失败：" + fail,
                                Toast.LENGTH_SHORT).show();
                    } else {
                        state.setText("搜索失败：" + fail);
                    }
                    return;
                }
                render(found, query, append, pageNo);
            });
        }).start();
    }

    private JSONArray fetch(String query, int pageNo) throws Exception {
        String url;
        if (query.length() == 0) {
            url = "https://api.github.com/search/repositories?q="
                    + URLEncoder.encode("topic:android", "UTF-8")
                    + "&sort=stars&order=desc&per_page=20&page=" + pageNo;
        } else {
            // 不传 sort 就是 GitHub 的 best match：名字直接命中的排前面，比按星标硬排准得多。
            // 限定 name/description：readme 里顺带提一句的词会把无关项目拉进来（搜 kazumi 时
            // 一个只在 readme 提到它的项目就挤进了前排）。
            url = "https://api.github.com/search/repositories?q="
                    + URLEncoder.encode(query + " in:name,description", "UTF-8")
                    + "&per_page=20&page=" + pageNo;
        }
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        try {
            connection.setConnectTimeout(10000);
            connection.setReadTimeout(15000);
            connection.setRequestProperty("Accept", "application/vnd.github+json");
            connection.setRequestProperty("User-Agent", "G-Update-Android");
            if (TokenFetch.usable(token)) {
                connection.setRequestProperty("Authorization", "token " + token.trim());
            }
            int code = connection.getResponseCode();
            InputStream in = code >= 400 ? connection.getErrorStream() : connection.getInputStream();
            String body = in == null ? "" : ForkApi.read(in, 0);
            if (code != 200) {
                throw new Exception(code == 403
                        ? "请求太频繁，等一分钟或去填 Token" : "HTTP " + code);
            }
            return new JSONObject(body).optJSONArray("items");
        } finally {
            connection.disconnect();
        }
    }

    private void render(JSONArray items, String query, boolean append, int pageNo) {
        this.page = pageNo;
        if (append) {
            if (moreView != null) {
                list.removeView(moreView);
                moreView = null;
            }
        } else {
            list.removeAllViews();
            moreView = null;
        }
        if (items == null || items.length() == 0) {
            if (append) {
                Toast.makeText(act, "没有更多了", Toast.LENGTH_SHORT).show();
                return;
            }
            state.setText(query.length() == 0 ? "没有拉到热门项目，换个词试试"
                    : "没找到 “" + query + "”，换个说法试试");
            return;
        }
        state.setVisibility(View.GONE);
        List<JSONObject> found = new ArrayList<>();
        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.optJSONObject(i);
            if (item != null) found.add(item);
        }
        if (query.length() > 0) {
            // 服务端 best match 之后本地再压一遍：仓库名就是这个词的永远排第一，
            // 只在前缀/中间命中的让位，星标只在同一档里比。
            found.sort((a, b) -> {
                int ra = DiscoverRank.rank(a.optString("name", ""), query);
                int rb = DiscoverRank.rank(b.optString("name", ""), query);
                if (ra != rb) return ra - rb;
                return Integer.compare(b.optInt("stargazers_count", 0),
                        a.optInt("stargazers_count", 0));
            });
        }
        for (JSONObject item : found) list.addView(card(item));
        if (found.size() >= 20) addMore(query);
    }

    /** 列表底部那枚“加载更多”：一直翻到 GitHub 返回不满 20 条为止。 */
    private void addMore(final String query) {
        final TextView more = new TextView(act);
        more.setText("加载更多");
        more.setTextColor(Theme.accent);
        more.setTextSize(12.5f);
        more.setGravity(Gravity.CENTER);
        more.setPadding(0, dp(10), 0, dp(14));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(12));
        bg.setColor(Theme.card);
        bg.setStroke(1, Theme.stroke);
        more.setBackground(bg);
        more.setOnClickListener(v -> {
            more.setEnabled(false);
            search(query, page + 1, true);
        });
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.bottomMargin = dp(9);
        list.addView(more, params);
        moreView = more;
    }

    private View card(JSONObject repo) {
        final String full = repo.optString("full_name");
        LinearLayout card = new LinearLayout(act);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(12), dp(12), dp(12), dp(12));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(14));
        bg.setColor(Theme.card);
        bg.setStroke(1, Theme.stroke);
        card.setBackground(bg);
        card.setClickable(true);
        card.setOnClickListener(v -> AppDetailActivity.open(act, full));

        ImageView icon = new ImageView(act);
        JSONObject owner = repo.optJSONObject("owner");
        String avatar = owner == null ? "" : owner.optString("avatar_url");
        RemoteImage.load(icon, avatar, R.drawable.ic_star);
        card.addView(icon, new LinearLayout.LayoutParams(dp(46), dp(46)));

        LinearLayout col = new LinearLayout(act);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(10), 0, 0, 0);
        col.addView(line(full, 14.5f, Theme.textPrimary, true));

        String desc = repo.optString("description", "");
        if (desc.length() == 0) desc = "没有写描述";
        TextView body = line(desc, 11.5f, Theme.textSecondary, false);
        body.setMaxLines(2);
        body.setEllipsize(android.text.TextUtils.TruncateAt.END);
        body.setPadding(0, dp(2), 0, 0);
        col.addView(body);

        int stars = repo.optInt("stargazers_count", 0);
        String lang = repo.optString("language", "");
        String sub = "★ " + compact(stars) + (lang.length() > 0 ? " · " + lang : "");
        col.addView(line(sub, 10.5f, Theme.textFaint, false));

        LinearLayout.LayoutParams colParams = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        card.addView(col, colParams);

        LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cardParams.bottomMargin = dp(9);
        card.setLayoutParams(cardParams);
        return card;
    }

    private static String compact(int count) {
        if (count >= 1000000) return String.format(java.util.Locale.ROOT, "%.1fm", count / 1000000f);
        if (count >= 1000) return String.format(java.util.Locale.ROOT, "%.1fk", count / 1000f);
        return String.valueOf(count);
    }

    // ------------------------------------------------------------ 小工具

    private TextView line(String text, float size, int color, boolean bold) {
        TextView view = new TextView(act);
        view.setText(text);
        view.setTextSize(size);
        view.setTextColor(color);
        if (bold) view.setTypeface(Typeface.DEFAULT_BOLD);
        view.setLineSpacing(dp(2), 1f);
        return view;
    }

    private int dp(float value) {
        return (int) (value * act.getResources().getDisplayMetrics().density + 0.5f);
    }

    private void hideKeyboard() {
        try {
            android.view.inputmethod.InputMethodManager keyboard =
                    (android.view.inputmethod.InputMethodManager) act.getSystemService(
                            android.content.Context.INPUT_METHOD_SERVICE);
            if (keyboard != null) keyboard.hideSoftInputFromWindow(root.getWindowToken(), 0);
        } catch (Throwable ignored) {
        }
    }
}
