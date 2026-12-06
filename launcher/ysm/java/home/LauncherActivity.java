package org.ysm.launcher;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.util.Log;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.content.res.AssetManager;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.ysm.launcher.game.GameLauncher;
import org.ysm.launcher.game.GameLauncher.LaunchIssue;
import org.ysm.launcher.game.InstalledGame;

/** 启动器首页的触控、遥控器输入和渲染生命周期。 */
public final class LauncherActivity extends Activity implements SurfaceHolder.Callback {
    private static final String logTag = "YsmLauncher";
    private static final ExecutorService launchWorker = Executors.newSingleThreadExecutor();

    // 状态值与本地绘制层约定一致，Activity 只负责输入、显示和派发启动请求。
    private static final int ready = 0, loading = 1, startFailed = 5, nextStart = 6;
    private static final int modelSwitch = 1, play = 2;

    static { System.loadLibrary("ysm_launcher"); }
    private static native long attach(Surface surface, AssetManager assets, String gameVersion);
    private static native void detach(long renderer);
    private static native void draw(long renderer, boolean enabled, int status, int pressed, int focus);
    private static native int hit(long renderer, float x, float y);

    private GameLauncher gameLauncher;
    private long renderer;
    private boolean enabled, busy;
    private int status, pressed, focus;
    private SharedPreferences settings;
    private SurfaceView view;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        settings = getSharedPreferences("ysm_launcher", MODE_PRIVATE);
        gameLauncher = new GameLauncher(this, settings);
        enabled = settings.getBoolean("enabled", true);
        view = new SurfaceView(this);
        view.getHolder().addCallback(this);
        view.setFocusableInTouchMode(true);
        view.setOnTouchListener((v, event) -> input(event));
        setContentView(view);
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
    }

    @Override protected void onPostResume() {
        super.onPostResume();
        Intent intent = getIntent();
        if ("org.ysm.launcher.PLAY".equals(intent.getAction())) {
            intent.setAction(null);
            operate(play);
        }
    }

    @Override protected void onResume() {
        super.onResume();
        immersive();
        if (!busy) status = ready;
        repaint();
    }

    private void immersive() {
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused) immersive();
    }

    @Override public void surfaceCreated(SurfaceHolder holder) {
        renderer = attach(holder.getSurface(), getAssets(), InstalledGame.displayVersion(this));
        repaint();
    }
    @Override public void surfaceChanged(SurfaceHolder holder, int format, int w, int h) { repaint(); }
    @Override public void surfaceDestroyed(SurfaceHolder holder) {
        if (renderer != 0) detach(renderer);
        renderer = 0;
        pressed = 0;
    }
    private void repaint() {
        if (renderer != 0) draw(renderer, enabled, status, pressed, focus);
    }

    private boolean input(MotionEvent e) {
        if (busy || renderer == 0) return true;
        int target = hit(renderer, e.getX(), e.getY());
        int action = e.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            focus = 0;
            pressed = target;
        } else if (action == MotionEvent.ACTION_UP) {
            int selected = pressed;
            pressed = 0;
            if (selected != 0 && selected == target) {
                view.performClick();
                operate(selected);
            }
        } else if (action == MotionEvent.ACTION_CANCEL || (action == MotionEvent.ACTION_MOVE && pressed != target)) {
            pressed = 0;
        }
        repaint();
        return true;
    }

    @Override public boolean onKeyDown(int key, KeyEvent e) {
        if (key == KeyEvent.KEYCODE_DPAD_DOWN || key == KeyEvent.KEYCODE_DPAD_UP
                || key == KeyEvent.KEYCODE_TAB) {
            focus = focus == modelSwitch ? play : modelSwitch;
            repaint();
            return true;
        }
        if (key == KeyEvent.KEYCODE_ENTER || key == KeyEvent.KEYCODE_DPAD_CENTER || key == KeyEvent.KEYCODE_SPACE) {
            if (e.getRepeatCount() == 0) operate(focus == modelSwitch ? modelSwitch : play);
            return true;
        }
        return super.onKeyDown(key, e);
    }

    private void operate(int control) {
        // 遥控器、触屏和快捷启动 Intent 最终都到这里。一次只向工作线程派发一个操作。
        if (busy) return;
        final boolean next = control == modelSwitch ? !enabled : enabled;
        busy = true;
        status = loading;
        repaint();
        launchWorker.execute(() -> {
            final int done = applyControl(control, next);
            runOnUiThread(() -> {
                busy = false;
                enabled = settings.getBoolean("enabled", true);
                status = done;
                repaint();
            });
        });
    }

    /** 在工作线程完成可能阻塞的启动或设置写入，将结果映射成首页约定的状态码。 */
    private int applyControl(int control, boolean next) {
        try {
            if (control == play) {
                gameLauncher.launch(next);
                return ready;
            }
            gameLauncher.setModelsEnabled(next);
            return nextStart;
        } catch (LaunchIssue e) {
            Log.w(logTag, "Launcher status " + e.status + " (" + e.getMessage() + ")");
            return e.status;
        } catch (Exception e) {
            Log.e(logTag, "Could not apply the game profile", e);
            return startFailed;
        }
    }
}
