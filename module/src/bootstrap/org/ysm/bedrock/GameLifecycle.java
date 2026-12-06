package org.ysm.bedrock;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.ContextWrapper;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.inspector.WindowInspector;

import java.util.Map;
import java.util.WeakHashMap;

/** 将 Android 活动的前后台变化转发给对应的模型会话，销毁后释放声音和菜单。 */
final class GameLifecycle implements Application.ActivityLifecycleCallbacks {
    private final Entry entry;
    private final boolean singleGameActivity;
    private final Map<Activity, ActivityState> activities = new WeakHashMap<>();

    // onResume 可能早于窗口的 post 回调。先记录可见性，目录创建后再同步给它。
    private static final class ActivityState {
        boolean resumed;
        Entry.Selector selector;
    }

    GameLifecycle(Entry entry, boolean singleGameActivity) {
        this.entry = entry;
        this.singleGameActivity = singleGameActivity;
    }

    // 在已创建 Activity 的进程中启用模块时，通过现有窗口补接一次生命周期。
    void inspectExistingWindow(int attempt) {
        if (Build.VERSION.SDK_INT < 29 || !activities.isEmpty()) return;
        for (View window : WindowInspector.getGlobalWindowViews()) {
            inspectView(window);
        }
        if (activities.isEmpty() && attempt < 40) {
            new Handler(android.os.Looper.getMainLooper())
                    .postDelayed(() -> inspectExistingWindow(attempt + 1), 250);
        }
    }

    private void inspectView(View view) {
        if (!activities.isEmpty()) return;
        Context context = view.getContext();
        while (context instanceof ContextWrapper) {
            if (context instanceof Activity) {
                attach((Activity) context);
                break;
            }
            Context next = ((ContextWrapper) context).getBaseContext();
            if (context == next) break;
            context = next;
        }
        if (view instanceof ViewGroup && activities.isEmpty()) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); ++i) inspectView(group.getChildAt(i));
        }
    }

    @Override
    public void onActivityCreated(Activity activity, Bundle state) {
        attach(activity);
    }

    private void attach(Activity activity) {
        if (activities.containsKey(activity)) return;
        if (!singleGameActivity
                && !activity.getClass().getName().equals(Entry.gamePackage + ".MainActivity"))
            return;
        ActivityState state = new ActivityState();
        state.resumed = activity.hasWindowFocus();
        activities.put(activity, state);
        activity.getWindow()
                .getDecorView()
                .post(
                        () -> {
                            if (activity.isFinishing() || activity.isDestroyed()) return;
                            try {
                                Entry.Selector session = entry.prepareSelector(activity);
                                state.selector = session;
                                session.setResumed(state.resumed);
                                session.showSelector();
                            } catch (Exception | LinkageError e) {
                                Log.e(Entry.logTag, "无法初始化模型目录", e);
                            }
                        });
    }

    @Override
    public void onActivityResumed(Activity activity) {
        attach(activity);
        foreground(activity, true);
    }

    @Override
    public void onActivityPaused(Activity activity) {
        foreground(activity, false);
    }

    private void foreground(Activity activity, boolean resumed) {
        ActivityState state = activities.get(activity);
        if (state == null) return;
        state.resumed = resumed;
        if (state.selector != null) state.selector.setResumed(resumed);
    }

    @Override
    public void onActivityStopped(Activity activity) {
        if (activities.containsKey(activity)) ModelAudio.silence();
    }

    @Override
    public void onActivityDestroyed(Activity activity) {
        ActivityState state = activities.remove(activity);
        if (state != null && state.selector != null) state.selector.closedNormally();
    }

    @Override
    public void onActivityStarted(Activity activity) {}

    @Override
    public void onActivitySaveInstanceState(Activity activity, Bundle state) {}
}
