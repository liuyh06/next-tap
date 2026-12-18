package dev.local.predict;

import android.app.Activity;
import android.app.AlertDialog;
import android.net.Uri;
import java.io.*;
import java.time.LocalDate;
import android.appwidget.AppWidgetManager;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import java.util.Locale;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;

public final class MainActivity extends Activity {
    private static final int WHITE = 0xfff6f5f7, MUTED = 0xffb5b5bd, PANEL = 0xff262629;
    private static final int ORANGE = 0xffff9047, PURPLE = 0xffb293ff, TEAL = 0xff54dcc5;
    private static final int EXPORT = 10, IMPORT = 11;
    private boolean transferring;
    private LinearLayout column;
    private ScrollView scroll;
    private int revision;
    private boolean weekly;
    private UsageEngine.Snapshot current;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        weekly = state != null && state.getBoolean("week");
        getWindow().setStatusBarColor(Color.BLACK);
        getWindow().setNavigationBarColor(Color.BLACK);
        scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.BLACK);
        scroll.setFitsSystemWindows(true);
        scroll.setVerticalScrollBarEnabled(false);
        column = stack(false);
        column.setPadding(dp(12), dp(8), dp(12), dp(20));
        scroll.addView(column);
        setContentView(scroll);
        RefreshJob.schedule(this);
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putBoolean("week", weekly);
    }

    @Override protected void onResume() {
        super.onResume();
        refresh();
    }

    private void refresh() {
        int version = ++revision;
        if (transferring) return;
        if (!UsageEngine.allowed(this)) {
            current = null;
            header();
            LinearLayout box = card();
            label(box, "开启使用情况访问后，Next Tap会在本机分析应用切换记录。", 16, WHITE);
            action(box, "开启使用情况访问", () -> startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)));
            archiveCard();
            return;
        }
        if (current == null) {
            header();
            label(card(), "正在更新推荐…", 15, MUTED);
        }
        UsageEngine.WORK.execute(() -> {
            try {
                UsageEngine.Snapshot snapshot = UsageEngine.refresh(this, false, true);
                PredictWidget.render(this, snapshot, "app", updated -> runOnUiThread(() -> {
                    if (version != revision || isDestroyed()) return;
                    current = updated;
                    show();
                }));
            } catch (Exception error) {
                runOnUiThread(() -> {
                    if (version != revision || isDestroyed()) return;
                    current = null;
                    header();
                    label(card(), "暂时无法读取使用记录，请点右上角重试。", 15, MUTED);
                });
            }
        });
    }

    private void header() {
        column.removeAllViews();
        LinearLayout row = stack(true);
        row.setPadding(dp(10), 0, 0, 0);
        column.addView(row, MATCH_PARENT, dp(60));
        expand(label(row, "Next Tap", 25, WHITE));
        action(row, "模型", this::settings);
        action(row, "刷新", this::refresh);
    }

    private void show() {
        int offset = scroll.getScrollY();
        header();
        LiveStats stats = new LiveStats(LiveStats.storage(this));
        LiveStats.Counts counts = new LiveStats.Counts();
        if (weekly) {
            for (LiveStats.Counts day : stats.days) counts.add(day);
        } else {
            counts.add(stats.days[6]);
        }
        LinearLayout summary = card();
        LinearLayout heading = row(summary);
        expand(label(heading, "桌面实测", 18, WHITE));
        for (boolean week : new boolean[]{false, true}) {
            TextView period = label(heading, week ? "近七天" : "今天", 14, weekly == week ? ORANGE : MUTED);
            period.setGravity(Gravity.CENTER);
            period.setPadding(dp(13), dp(8), dp(13), dp(8));
            if (weekly == week) period.setBackground(round(0xff493326, 24));
            period.setSelected(weekly == week);
            period.setOnClickListener(v -> {
                weekly = week;
                show();
            });
        }
        summary.addView(new Rings(counts), MATCH_PARENT, dp(166));
        LinearLayout metrics = row(summary);
        metric(metrics, "首选命中", counts.first, counts.total, PURPLE);
        metric(metrics, "前四命中", counts.four, counts.total, ORANGE);
        metric(metrics, "组件打开", counts.widget, counts.total, TEAL);

        LinearLayout apps = card();
        LinearLayout title = row(apps);
        expand(label(title, "接下来可能用到", 16, WHITE));
        label(title, current.mode >= 2 ? Decision.MODES[current.mode] : current.result.neural ? "神经网络" : "使用习惯", 13, MUTED);
        LinearLayout icons = row(apps);
        icons.setPadding(0, dp(14), 0, 0);
        if (current.suggestions.isEmpty()) label(icons, "等待应用切换记录", 14, MUTED);
        for (var app : current.suggestions) {
            LinearLayout tile = stack(false);
            tile.setGravity(Gravity.CENTER_HORIZONTAL);
            icons.addView(tile, new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1));
            ImageView icon = new ImageView(this);
            icon.setImageDrawable(app.loadIcon(getPackageManager()));
            tile.addView(icon, dp(48), dp(48));
            TextView name = label(tile, app.loadLabel(getPackageManager()).toString(), 12, WHITE);
            name.setSingleLine();
            name.setEllipsize(TextUtils.TruncateAt.END);
            name.setPadding(dp(2), dp(6), dp(2), 0);
            tile.setOnClickListener(v -> {
                try {
                    startActivity(UsageEngine.launch(app));
                } catch (ActivityNotFoundException error) {
                    refresh();
                }
            });
        }

        decisionCard();
        LinearLayout trend = card();
        label(trend, "前四命中率 · 近七天", 17, WHITE);
        LinearLayout bars = row(trend);
        bars.setPadding(0, dp(14), 0, 0);
        for (int i = 0; i < 7; i++) {
            var day = stats.days[i];
            var date = stats.today.minusDays(6-i);
            String caption = i == 6 ? "今天" : date.getMonthValue()+"/"+date.getDayOfMonth();
            LinearLayout bar = stack(false);
            bar.setGravity(Gravity.CENTER_HORIZONTAL);
            bars.addView(bar, new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1));
            String value = day.total == 0 ? "—" : Math.round(100f*day.four/day.total)+"%";
            label(bar, value, 11, day.total == 0 ? MUTED : WHITE);
            FrameLayout track = new FrameLayout(this);
            track.setBackground(round(0xff39393e, 8));
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(dp(15), dp(72));
            size.setMargins(0, dp(6), 0, dp(6));
            bar.addView(track, size);
            View fill = new View(this);
            fill.setBackground(round(ORANGE, 8));
            int height = day.total == 0 ? 0 : Math.round(dp(72)*day.four/(float)day.total);
            track.addView(fill, new FrameLayout.LayoutParams(MATCH_PARENT, height, Gravity.BOTTOM));
            label(bar, caption, 11, i == 6 ? ORANGE : MUTED);
            String detail = caption + "  " + day.four + " / " + day.total + " 次命中";
            bar.setContentDescription(detail);
            bar.setOnClickListener(v -> Toast.makeText(this, detail, Toast.LENGTH_SHORT).show());
        }
        Predictor.Result result = current.result;
        LinearLayout history = card();
        label(history, "历史回测 · 前四命中率", 17, WHITE);
        TextView sample = label(history, result.trials == 0 ? "累计至少 80 条记录和 5 个应用后显示对比"
                : current.events+" 条记录中，最近 "+result.trials+" 条用于回测", 13, MUTED);
        sample.setPadding(0, dp(6), 0, dp(12));
        if (result.trials > 0) {
            LinearLayout models = row(history);
            metric(models, "使用习惯", result.baselineHits, result.trials, ORANGE);
            metric(models, "神经网络", result.neuralHits, result.trials, TEAL);
        }
        Replay replay = current.replay;
        LinearLayout experiment = card();
        label(experiment, "第四位替换回测 · 近 7 天", 17, WHITE);
        label(experiment, "只看非组件打开。每次更新前，取近 50 次中漏掉至少 3 次、且不在本次推荐里的应用，选漏掉最多的替换第四位。仅模拟，不改变桌面。", 13, MUTED)
                .setPadding(0, dp(6), 0, dp(10));
        if (replay.mostMissed != null) {
            String name = replay.mostMissed;
            try {
                name = getPackageManager().getApplicationInfo(name, 0).loadLabel(getPackageManager()).toString();
            } catch (android.content.pm.PackageManager.NameNotFoundException ignored) {}
            label(experiment, "最常漏掉 · " + name + "（" + replay.misses + " 次）", 14, WHITE);
        }
        if (replay.changed == 0) {
            label(experiment, "已记录 " + replay.total + " 次，暂时没有符合替换条件的样本。", 14, MUTED);
        } else {
            LinearLayout comparison = row(experiment);
            int delta = replay.gained - replay.lost;
            metric(comparison, "原前四命中", replay.hits, replay.total, ORANGE);
            metric(comparison, "模拟前四命中", replay.hits + delta, replay.total, TEAL);
            label(experiment, String.format(Locale.CHINA, "%d 次打开中有 %d 次涉及替换，新增命中 %d 次，损失 %d 次，净变化 %+d 次。",
                    replay.total, replay.changed, replay.gained, replay.lost, delta), 14, WHITE);
        }
        LinearLayout freshness = card();
        label(freshness, "推荐时效 · 近 7 天", 17, WHITE);
        label(freshness, "按组件更新后经过的时间统计前四命中率，含非组件打开。", 13, MUTED)
                .setPadding(0, dp(6), 0, dp(6));
        String[] titles = {"不足 5 分钟", "5 至不足 15 分钟", "15 分钟及以上", "使用习惯", "神经网络"};
        for (int i = 0; i < titles.length; i++) {
            LinearLayout line = row(freshness);
            line.setPadding(0, dp(i == 3 ? 14 : 6), 0, dp(4));
            expand(label(line, titles[i], 14, WHITE));
            int n = current.feedback.total[i], hits = current.feedback.hits[i];
            label(line, n == 0 ? "暂无样本" : String.format(Locale.CHINA, "%d / %d   %.1f%%",
                    hits, n, hits * 100.0 / n), 14, n == 0 ? MUTED : TEAL);
        }
        label(freshness, "从 1.5 开始记录。两种本地算法只统计实际展示本地推荐的时段。", 12, MUTED)
                .setPadding(0, dp(8), 0, 0);
        archiveCard();
        LinearLayout footer = card();
        label(footer, "实测按打开应用时的桌面推荐统计。组件打开占比为通过组件打开的次数占全部记录的比例。", 13, MUTED);
        AppWidgetManager widgets = AppWidgetManager.getInstance(this);
        if (widgets.isRequestPinAppWidgetSupported()) {
            action(footer, "添加桌面小组件", () -> widgets.requestPinAppWidget(
                    new ComponentName(this, PredictWidget.class), null, null));
        }
        scroll.post(() -> scroll.scrollTo(0, offset));
    }

    private void decisionCard() {
        SharedPreferences prefs = DecisionSettings.prefs(this);
        int mode = prefs.getInt("mode", 0);
        LinearLayout box = card();
        LinearLayout top = row(box);
        expand(label(top, "预测模式", 17, WHITE));
        action(top, "设置", this::settings);
        label(box, Decision.MODES[mode], 15, TEAL);
        if (mode != 0) {
            label(box, prefs.getString("status", "等待决策结果（至少两个候选）"), 13, MUTED);
            label(box, current.mode == 0 ? "本次使用本地结果" : "本次已获得云端评分", 13, MUTED);
        }
        Comparison stats = current.comparison;
        if (stats.requests == 0 && mode == 0) return;
        label(box, "近 7 天 · 同期对比", 16, WHITE).setPadding(0, dp(12), 0, dp(4));
        label(box, "仅统计云端响应后、下次组件更新前的非组件打开。需添加桌面小组件。", 13, MUTED);
        if (stats.requests == 0) return;
        label(box, stats.requests+" 次有效响应，平均 "+stats.latency/stats.requests+" ms，"
                +stats.total+" 次打开", 13, MUTED);
        if (stats.total == 0) return;
        String[] titles = {"本地", "决策", "混合"};
        for (int i=0; i<3; i++) {
            label(box, String.format(Locale.CHINA,"%s    首位 %.1f%%    前四 %.1f%%", titles[i],
                    stats.first[i]*100.0/stats.total, stats.four[i]*100.0/stats.total), 15, WHITE)
                    .setPadding(0, dp(8), 0, 0);
            if (i > 0) label(box, "相比本地前四，新增 "+stats.gain[i]+" 次，损失 "+stats.loss[i]+" 次", 13, MUTED);
        }
    }

    private void settings() {
        SharedPreferences prefs = DecisionSettings.prefs(this);
        LinearLayout box = stack(false);
        box.setPadding(dp(20), dp(8), dp(20), dp(8));
        RadioGroup options = new RadioGroup(this);
        box.addView(options);
        for (int i=0; i<Decision.MODES.length; i++) {
            RadioButton button = new RadioButton(this);
            button.setId(View.generateViewId());
            button.setText(Decision.MODES[i]);
            options.addView(button);
            if (i == prefs.getInt("mode", 0)) options.check(button.getId());
        }
        label(box, "除仅本地外，刷新时会向中科大 api.llm.ustc.edu.cn 发送最多 10 个候选的编号、顺序、类别、次数、距上次使用的分钟数和最近 6 次切换编号。可能消耗额度。", 14, MUTED);
        label(box, "decision · 每 30 秒最多自动请求一次，失败时使用本地结果。混合模式取两种排名的平均值。", 14, MUTED);
        EditText key = new EditText(this);
        key.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        key.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        key.setSingleLine(true);
        key.setSaveEnabled(false);
        key.setHint(prefs.contains("token") ? "已加密保存，留空沿用" : "中科大 API Key（仅在本机加密保存）");
        box.addView(key);
        ScrollView content = new ScrollView(this);
        content.addView(box);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("预测模式 · 1.7")
                .setView(content).setNegativeButton("取消", null).setPositiveButton("保存", null)
                .setNeutralButton("清除密钥", null).create();
        dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        dialog.show();
        for (int id : new int[]{AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEUTRAL}) {
            dialog.getButton(id).setOnClickListener(v -> {
                int mode = options.indexOfChild(options.findViewById(options.getCheckedRadioButtonId()));
                try {
                    DecisionSettings.save(this, mode, key.getText().toString().trim(), id == AlertDialog.BUTTON_NEUTRAL);
                    key.setText("");
                    dialog.dismiss();
                    refresh();
                } catch (Exception error) {
                    key.setError("请检查 API Key 或本机加密服务");
                }
            });
        }
    }

    private void archiveCard() {
        LinearLayout archive = card();
        label(archive, "使用历史", 17, WHITE);
        if (current != null) {
            label(archive, "已保存 " + current.archived + " 条前台记录，当前训练使用 "
                    + current.events + " 次应用切换。", 14, WHITE).setPadding(0, dp(8), 0, 0);
        }
        label(archive, "本机保留 365 天。训练取近 14 天内最多 2200 次切换，连续使用同一应用只算一次。",
                13, MUTED).setPadding(0, dp(6), 0, 0);
        LinearLayout actions = row(archive);
        action(actions, "导出历史", () -> chooseDocument(EXPORT));
        action(actions, "导入历史", () -> chooseDocument(IMPORT));
    }

    private void chooseDocument(int request) {
        boolean exporting = request == EXPORT;
        new AlertDialog.Builder(this)
                .setTitle(exporting ? "导出使用历史" : "合并使用历史")
                .setMessage(exporting
                        ? "JSON 文件含应用包名和使用时间，未加密。请选择可信的保存位置。"
                        : "仅导入 Next Tap 备份中近 365 天的记录，自动跳过重复项。不会覆盖现有记录或桌面实测统计。")
                .setNegativeButton("取消", null)
                .setPositiveButton("选择文件", (dialog, which) -> {
                    Intent intent = new Intent(exporting ? Intent.ACTION_CREATE_DOCUMENT : Intent.ACTION_OPEN_DOCUMENT);
                    intent.addCategory(Intent.CATEGORY_OPENABLE).setType(exporting ? "application/json" : "*/*");
                    if (exporting) intent.putExtra(Intent.EXTRA_TITLE, "next-tap-" + LocalDate.now() + ".json");
                    try {
                        startActivityForResult(intent, request);
                    } catch (ActivityNotFoundException e) {
                        Toast.makeText(this, "系统文件选择器不可用", Toast.LENGTH_LONG).show();
                    }
                }).show();
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if ((request != EXPORT && request != IMPORT) || result != RESULT_OK ||
                data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (!ContentResolver.SCHEME_CONTENT.equals(uri.getScheme())) {
            Toast.makeText(this, "请选择系统文件选择器中的文档", Toast.LENGTH_LONG).show();
            return;
        }
        transferring = true;
        ++revision;
        header();
        label(card(), request == EXPORT ? "正在导出使用历史…" : "正在合并使用历史…", 15, MUTED);
        UsageEngine.WORK.execute(() -> {
            String message = transfer(request, uri);
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                transferring = false;
                Toast.makeText(this, message, Toast.LENGTH_LONG).show();
                current = null;
                refresh();
            });
        });
    }

    private String transfer(int request, Uri uri) {
        try (HistoryStore store = new HistoryStore(this)) {
            var db = store.open();
            long now = System.currentTimeMillis();
            if (request == EXPORT) {
                try (OutputStream out = getContentResolver().openOutputStream(uri, "wt")) {
                    if (out == null) throw new IOException();
                    return "已导出 " + HistoryBackup.write(db, out, now) + " 条记录";
                }
            }
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                if (in == null) throw new IOException();
                return "导入完成，新增 " + HistoryBackup.merge(db, in, now) + " 条记录";
            }
        } catch (IOException | RuntimeException error) {
            return request == EXPORT ? "导出失败，请检查保存位置和可用空间"
                    : "导入失败，请检查备份格式、设备时间和可用空间";
        }
    }

    private void metric(LinearLayout parent, String title, int hits, int total, int color) {
        LinearLayout box = stack(false);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        parent.addView(box, new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1));
        label(box, title, 13, color);
        String rate = total == 0 ? "—" : String.format(Locale.CHINA, "%.1f%%", 100.0*hits/total);
        label(box, rate, 21, WHITE);
        label(box, hits + " 次", 12, MUTED);
    }

    private final class Rings extends View {
        private final LiveStats.Counts data;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        Rings(LiveStats.Counts data) {
            super(MainActivity.this);
            this.data = data;
            setContentDescription("实测 " + data.total + " 次");
        }

        @Override protected void onDraw(Canvas canvas) {
            canvas.translate(getWidth()/2f, getHeight()/2f);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeWidth(dp(9));
            paint.setStyle(Paint.Style.STROKE);
            ring(canvas, 70, ORANGE, data.four);
            ring(canvas, 57, PURPLE, data.first);
            ring(canvas, 44, TEAL, data.widget);
            paint.setStyle(Paint.Style.FILL);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setColor(WHITE);
            paint.setTextSize(dp(data.total > 999 ? 24 : 30));
            canvas.drawText(String.valueOf(data.total), 0, dp(4), paint);
            paint.setTextSize(dp(12));
            paint.setColor(MUTED);
            canvas.drawText("打开次数", 0, dp(21), paint);
        }

        private void ring(Canvas canvas, int radius, int color, int hits) {
            int r = dp(radius);
            paint.setColor(color);
            paint.setAlpha(48);
            canvas.drawCircle(0, 0, r, paint);
            paint.setAlpha(255);
            if (hits > 0) canvas.drawArc(-r, -r, r, r, -90, 360f*hits/data.total, false, paint);
        }
    }

    private LinearLayout stack(boolean horizontal) {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(horizontal ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        if (horizontal) layout.setGravity(Gravity.CENTER_VERTICAL);
        return layout;
    }

    private LinearLayout row(LinearLayout parent) {
        LinearLayout row = stack(true);
        parent.addView(row, MATCH_PARENT, WRAP_CONTENT);
        return row;
    }

    private LinearLayout card() {
        LinearLayout box = stack(false);
        box.setBackground(round(PANEL, 20));
        box.setPadding(dp(16), dp(15), dp(16), dp(16));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT);
        params.bottomMargin = dp(12);
        column.addView(box, params);
        return box;
    }

    private GradientDrawable round(int color, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setCornerRadius(dp(radius));
        shape.setColor(color);
        return shape;
    }

    private TextView label(LinearLayout parent, String text, int size, int color) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setIncludeFontPadding(false);
        parent.addView(view, WRAP_CONTENT, WRAP_CONTENT);
        return view;
    }

    private void expand(View view) {
        view.setLayoutParams(new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1));
    }

    private void action(LinearLayout parent, String title, Runnable action) {
        TextView button = label(parent, title, 16, ORANGE);
        button.setGravity(Gravity.CENTER);
        button.setMinHeight(dp(48));
        button.setPadding(dp(12), 0, dp(12), 0);
        button.setOnClickListener(v -> action.run());
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
