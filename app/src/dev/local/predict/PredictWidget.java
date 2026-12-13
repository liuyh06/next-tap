package dev.local.predict;

import android.app.*;
import android.appwidget.*;
import android.content.*;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.widget.RemoteViews;

public final class PredictWidget extends AppWidgetProvider {
    private static final int[] ITEMS = {R.id.item0, R.id.item1, R.id.item2, R.id.item3};
    @Override public void onUpdate(Context context, AppWidgetManager manager, int[] ids) {
        RefreshJob.schedule(context);
        PendingResult pending = goAsync();
        UsageEngine.WORK.execute(() -> {
            try {
                render(context, UsageEngine.refresh(context), "widget");
            } catch (Exception error) {
                render(context, null, "error");
            } finally {
                pending.finish();
            }
        });
    }

    @Override public void onDisabled(Context context) {
        Context app = context.getApplicationContext();
        UsageEngine.WORK.execute(() -> LiveStats.published(app, null, "disabled"));
    }

    private static Bitmap icon(Context context, Drawable drawable) {
        int side = Math.min(256, Math.round(64 * context.getResources().getDisplayMetrics().density));
        Bitmap image = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888);
        Drawable icon = drawable.mutate();
        icon.setBounds(0, 0, side, side);
        icon.draw(new Canvas(image));
        return image;
    }

    static void render(Context context, UsageEngine.Snapshot snapshot, String source) {
        AppWidgetManager manager = AppWidgetManager.getInstance(context);
        int[] ids = manager.getAppWidgetIds(new ComponentName(context, PredictWidget.class));
        if (ids.length == 0) return;
        RemoteViews view = new RemoteViews(context.getPackageName(), R.layout.predict_widget);
        PendingIntent settings = PendingIntent.getActivity(context, 10, new Intent(context, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        view.setOnClickPendingIntent(R.id.widget_title, settings);
        boolean empty = snapshot == null || snapshot.suggestions.isEmpty();
        view.setViewVisibility(R.id.grid, empty ? View.GONE : View.VISIBLE);
        view.setViewVisibility(R.id.empty, empty ? View.VISIBLE : View.GONE);
        view.setOnClickPendingIntent(R.id.empty, settings);
        if (empty) {
            String message = snapshot == null ? "点按重试" : "等待使用记录";
            if (!UsageEngine.allowed(context)) message = "开启使用情况访问";
            view.setTextViewText(R.id.empty, message);
        }
        for (int i = 0; i < ITEMS.length; i++) {
            if (snapshot != null && i < snapshot.suggestions.size()) {
                var app = snapshot.suggestions.get(i);
                view.setViewVisibility(ITEMS[i], View.VISIBLE);
                view.setImageViewBitmap(ITEMS[i], icon(context, app.loadIcon(context.getPackageManager())));
                view.setContentDescription(ITEMS[i], app.loadLabel(context.getPackageManager()));
                view.setOnClickPendingIntent(ITEMS[i], PendingIntent.getActivity(context, 20+i,
                        new Intent(context, WidgetLaunch.class).putExtra("launch", UsageEngine.launch(app))
                                .setIdentifier(app.activityInfo.packageName), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
            } else {
                view.setViewVisibility(ITEMS[i], View.INVISIBLE);
            }
        }
        manager.updateAppWidget(ids, view);
        LiveStats.published(context, snapshot, source);
    }
}
