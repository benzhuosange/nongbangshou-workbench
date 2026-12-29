package com.nongbang.plugins;

import android.app.Activity;
import android.app.Application;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.Toast;

/**
 * Subclass of DCloudApplication so the extension entry works on the native
 * Activity window without relying on WebView DOM timing or page content.
 * Only android:name in AndroidManifest.xml points to this class; every
 * original class and DEX file remains untouched.
 */
public class NbsApplication extends io.dcloud.application.DCloudApplication {
    private static final String TAG = "NbsNativeEntry";
    private static final Object TAG_KEY = "nbs_native_entry_button_v2";
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    @Override
    public void onCreate() {
        super.onCreate();
        registerActivityLifecycleCallbacks(new ActivityLifecycleCallbacks() {
            @Override public void onActivityCreated(Activity a, Bundle b) {}
            @Override public void onActivityStarted(Activity a) { scheduleAttach(a, 400L); }
            @Override public void onActivityResumed(Activity a) {
                scheduleAttach(a, 0L);
                scheduleAttach(a, 1200L);
                scheduleAttach(a, 3500L);
                scheduleAttach(a, 7000L);
            }
            @Override public void onActivityPaused(Activity a) {}
            @Override public void onActivityStopped(Activity a) {}
            @Override public void onActivitySaveInstanceState(Activity a, Bundle b) {}
            @Override public void onActivityDestroyed(Activity a) {}
        });
        Log.i(TAG, "NbsApplication entry hook installed");
    }

    private void scheduleAttach(final Activity a, long delayMs) {
        mainHandler.postDelayed(new Runnable() {
            @Override public void run() { attachButton(a); }
        }, delayMs);
    }

    private void attachButton(Activity a) {
        try {
            if (a == null || a.isFinishing()) return;
            if (android.os.Build.VERSION.SDK_INT >= 17 && a.isDestroyed()) return;
            String cls = a.getClass().getName();
            if (cls.startsWith("com.nongbang.plugins.") || cls.startsWith("com.weida.rfidprint.")) return;
            if (cls.equals("io.dcloud.PandoraEntry")) return;
            if (a.getWindow() == null) return;
            ViewGroup decor = (ViewGroup) a.getWindow().getDecorView();
            if (decor == null) return;
            View existing = decor.findViewWithTag(TAG_KEY);
            if (existing != null) {
                existing.bringToFront();
                return;
            }
            Button b = new Button(a);
            b.setTag(TAG_KEY);
            b.setText("扩展插件");
            b.setTextColor(Color.WHITE);
            b.setTextSize(13f);
            b.setTypeface(Typeface.DEFAULT_BOLD);
            b.setAllCaps(false);
            b.setPadding(0, 0, 0, 0);
            b.setMinWidth(0);
            b.setMinimumWidth(0);
            b.setMinimumHeight(0);
            GradientDrawable gd = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{0xFF1557D6, 0xFF1687E8});
            gd.setCornerRadius(dp(a, 18));
            b.setBackground(gd);
            b.setElevation(dp(a, 5));
            b.setAlpha(0.96f);
            b.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    try {
                        Intent it = new Intent(a, PluginCenterActivity.class);
                        it.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
                        a.startActivity(it);
                    } catch (Exception e) {
                        Toast.makeText(a, "打开扩展插件失败：" + e.getMessage(), Toast.LENGTH_SHORT).show();
                    }
                }
            });
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(dp(a, 92), dp(a, 36));
            lp.gravity = Gravity.TOP | Gravity.END;
            lp.rightMargin = dp(a, 8);
            lp.topMargin = dp(a, 112);
            decor.addView(b, lp);
            b.bringToFront();
            Log.i(TAG, "attached native entry button to " + cls);
        } catch (Throwable t) {
            Log.w(TAG, "attach failed: " + t);
        }
    }

    private int dp(Activity a, int v) {
        return Math.round(v * a.getResources().getDisplayMetrics().density);
    }
}
