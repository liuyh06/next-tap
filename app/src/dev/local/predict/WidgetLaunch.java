package dev.local.predict;

import android.app.Activity;
import android.os.Bundle;
import android.content.Intent;
import android.widget.Toast;

public final class WidgetLaunch extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        Intent target = getIntent().getParcelableExtra("launch");
        if (state == null && target != null && target.getComponent() != null) {
            String name = target.getComponent().getPackageName();
            long time = System.currentTimeMillis();
            try {
                startActivity(target);
                LiveStats.storage(this).edit().putString("tap:"+time, name).apply();
                RefreshJob.afterTap(this);
            } catch (RuntimeException failure) {
                Toast.makeText(this, "应用暂时无法打开，请刷新推荐", Toast.LENGTH_SHORT).show();
            }
        }
        finish();
    }
}
