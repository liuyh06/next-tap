package dev.local.predict;

import android.app.Activity;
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
        if (!UsageEngine.allowed(this)) {
            current = null;
            header();
            LinearLayout box = card();
            label(box, "开启使用情况访问后，Next Tap会在本机分析应用切换记录。", 16, WHITE);
            action(box, "开启使用情况访问", () -> startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)));
            return;
        }
        if (current == null) {
            header();
            label(card(), "正在更新推荐…", 15, MUTED);
        }
        UsageEngine.WORK.execute(() -> {
            try {
                UsageEngine.Snapshot snapshot = UsageEngine.refresh(this);
                PredictWidget.render(this, snapshot);
                runOnUiThread(() -> {
                    if (version != revision || isDestroyed()) return;
                    current = snapshot;
                    show();
                });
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
        label(title, current.result.neural ? "神经网络" : "使用习惯", 13, MUTED);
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
        LinearLayout footer = card();
        label(footer, "实测按打开应用时的桌面推荐统计。组件打开占比为通过组件打开的次数占全部记录的比例。", 13, MUTED);
        AppWidgetManager widgets = AppWidgetManager.getInstance(this);
        if (widgets.isRequestPinAppWidgetSupported()) {
            action(footer, "添加桌面小组件", () -> widgets.requestPinAppWidget(
                    new ComponentName(this, PredictWidget.class), null, null));
        }
        scroll.post(() -> scroll.scrollTo(0, offset));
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
