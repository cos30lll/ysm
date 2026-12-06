package org.ysm.bedrock;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.Editable;
import android.text.InputType;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextWatcher;
import android.text.method.TextKeyListener;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.inputmethod.BaseInputConnection;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodManager;

import java.io.*;
import java.lang.reflect.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.Enumeration;
import java.util.zip.*;

/** 连接 Android 输入、软键盘与 Activity 生命周期。窗口上的菜单由游戏渲染线程绘制，Java 将输入和状态转发至 JNI。 */
final class GameMenu {
    interface Listener {
        void event(String operation, String id, String value);
    }

    private static final Handler main = new Handler(Looper.getMainLooper());
    private static volatile GameMenu current;
    private final Activity game;
    private final Listener listener;
    private Window.Callback previous, delegate;
    private final ViewTreeObserver.OnWindowFocusChangeListener focusListener = this::windowFocus;
    private final View.OnLayoutChangeListener layoutListener =
            (v, l, t, r, b, oldL, oldT, oldR, oldB) -> extent(r - l, b - t);
    private boolean captured, backCaptured, attached, resumed = true;
    private int pointerId = -1;
    private View editor;

    private static native boolean connect(byte[] directory);

    private static native void foreground(boolean active);

    private static native boolean pointer(int action, float x, float y, int w, int h);

    private static native boolean back();

    private static native void state(byte[] json);

    private static native void page(byte[] name);

    private static native void text(byte[] value);

    private static native void editing(boolean active);

    private static native void extent(int w, int h);

    private static byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    private static String string(byte[] value) {
        return new String(value, StandardCharsets.UTF_8);
    }

    GameMenu(Activity game, Listener listener) {
        this.game = game;
        this.listener = listener;
    }

    static File resources(Activity game, ZipFile apk) throws Exception {
        final String prefix = "assets/native_ui/";
        java.util.zip.CRC32 revision = new java.util.zip.CRC32();
        int count = 0;
        for (Enumeration<? extends ZipEntry> it = apk.entries(); it.hasMoreElements(); ) {
            ZipEntry e = it.nextElement();
            if (!e.getName().startsWith(prefix) || e.isDirectory()) continue;
            revision.update(bytes(e.getName() + "=" + e.getCrc() + "\n"));
            count++;
        }
        if (count == 0) throw new IOException("YSM 原生界面资源缺失");
        File root = new File(game.getCacheDir(), "ysm-native-ui");
        Files.createDirectories(root.toPath());
        File target = new File(root, Long.toHexString(revision.getValue()));
        if (target.isDirectory()) return target;
        File temp = Files.createTempDirectory(root.toPath(), "prepare-").toFile();
        try {
            for (Enumeration<? extends ZipEntry> it = apk.entries(); it.hasMoreElements(); ) {
                ZipEntry e = it.nextElement();
                if (!e.getName().startsWith(prefix) || e.isDirectory()) continue;
                File out = temp;
                for (String component : e.getName().substring(prefix.length()).split("/", -1))
                    out = DocumentFiles.child(out, component);
                Files.createDirectories(out.getParentFile().toPath());
                try (InputStream in = apk.getInputStream(e)) {
                    Files.copy(in, out.toPath());
                }
            }
            if (!temp.renameTo(target) && !target.isDirectory())
                throw new IOException("无法提交原生界面资源");
        } finally {
            if (temp.exists()) DocumentFiles.remove(temp);
        }
        return target;
    }

    void attach(File resources) {
        if (game.isFinishing() || game.isDestroyed()) return;
        if (!connect(bytes(resources.getAbsolutePath())))
            throw new IllegalStateException("无法连接游戏的 OpenGL 呈现入口");
        previous = game.getWindow().getCallback();
        delegate =
                (Window.Callback)
                        Proxy.newProxyInstance(
                                GameMenu.class.getClassLoader(),
                                new Class<?>[] {Window.Callback.class},
                                (proxy, method, args) -> {
                                    if (resumed
                                            && current == this
                                            && args != null
                                            && args.length == 1) {
                                        if (method.getName().equals("dispatchTouchEvent")
                                                && touch((MotionEvent) args[0])) return true;
                                        if (method.getName().equals("dispatchKeyEvent")
                                                && key((KeyEvent) args[0])) return true;
                                    }
                                    try {
                                        return method.invoke(previous, args);
                                    } catch (InvocationTargetException failure) {
                                        throw failure.getCause();
                                    }
                                });
        current = this;
        attached = true;
        game.getWindow().setCallback(delegate);
        View decor = game.getWindow().getDecorView();
        decor.getViewTreeObserver().addOnWindowFocusChangeListener(focusListener);
        decor.addOnLayoutChangeListener(layoutListener);
        extent(decor.getWidth(), decor.getHeight());
        resumed = decor.hasWindowFocus() || resumed;
        foreground(resumed);
    }

    private boolean touch(MotionEvent e) {
        int action = e.getActionMasked();
        View view = game.getWindow().getDecorView();
        if (action == MotionEvent.ACTION_DOWN) {
            pointerId = e.getPointerId(0);
            captured = pointer(action, e.getX(), e.getY(), view.getWidth(), view.getHeight());
            return captured;
        }
        if (!captured) return false;
        int index = e.findPointerIndex(pointerId);
        if (action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_UP) {
            pointer(
                    index < 0 ? MotionEvent.ACTION_CANCEL : action,
                    index < 0 ? 0 : e.getX(index),
                    index < 0 ? 0 : e.getY(index),
                    view.getWidth(),
                    view.getHeight());
            captured = false;
            pointerId = -1;
        } else if (index >= 0 && action == MotionEvent.ACTION_MOVE) {
            pointer(action, e.getX(index), e.getY(index), view.getWidth(), view.getHeight());
        } else if (action == MotionEvent.ACTION_POINTER_UP && index == e.getActionIndex()) {
            pointer(
                    MotionEvent.ACTION_UP,
                    e.getX(index),
                    e.getY(index),
                    view.getWidth(),
                    view.getHeight());
            pointerId = -1;
        }
        return true;
    }

    private boolean key(KeyEvent e) {
        if (e.getKeyCode() != KeyEvent.KEYCODE_BACK && e.getKeyCode() != KeyEvent.KEYCODE_ESCAPE) {
            if (editor == null || e.isSystem()) return false;
            editor.dispatchKeyEvent(e);
            return true;
        }
        if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) {
            if (editor != null) {
                finishEditing();
                backCaptured = true;
            } else backCaptured = back();
        }
        boolean result = backCaptured;
        if (e.getAction() == KeyEvent.ACTION_UP) backCaptured = false;
        return result;
    }

    // 零大小的编辑框仅提供 Android 输入法连接，支持中文组词。可见的搜索框与文字由原生界面绘制。
    void edit(String value) {
        finishEditing();
        final SpannableStringBuilder buffer = new SpannableStringBuilder(value);
        android.text.Selection.setSelection(buffer, buffer.length());
        View input =
                new View(game) {
                    @Override
                    public boolean onCheckIsTextEditor() {
                        return true;
                    }

                    @Override
                    public boolean onKeyDown(int code, KeyEvent event) {
                        if (code == KeyEvent.KEYCODE_ENTER) {
                            finishEditing();
                            return true;
                        }
                        return TextKeyListener.getInstance(false, TextKeyListener.Capitalize.NONE)
                                .onKeyDown(this, buffer, code, event);
                    }

                    @Override
                    public boolean onKeyUp(int code, KeyEvent event) {
                        return TextKeyListener.getInstance(false, TextKeyListener.Capitalize.NONE)
                                .onKeyUp(this, buffer, code, event);
                    }

                    @Override
                    public InputConnection onCreateInputConnection(EditorInfo info) {
                        info.inputType = InputType.TYPE_CLASS_TEXT;
                        info.imeOptions =
                                EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_EXTRACT_UI;
                        info.initialSelStart = info.initialSelEnd = buffer.length();
                        return new BaseInputConnection(this, true) {
                            @Override
                            public Editable getEditable() {
                                return buffer;
                            }

                            @Override
                            public boolean performEditorAction(int action) {
                                finishEditing();
                                return true;
                            }
                        };
                    }
                };
        editor = input;
        editing(true);
        input.setWillNotDraw(true);
        input.setFocusableInTouchMode(true);
        input.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        ViewGroup root = game.findViewById(android.R.id.content);
        root.addView(input, new ViewGroup.LayoutParams(0, 0));
        buffer.setSpan(
                new TextWatcher() {
                    public void beforeTextChanged(
                            CharSequence s, int start, int count, int after) {}

                    public void onTextChanged(CharSequence s, int start, int before, int count) {
                        if (current == GameMenu.this) text(bytes(s.toString()));
                    }

                    public void afterTextChanged(Editable ignored) {}
                },
                0,
                buffer.length(),
                Spanned.SPAN_INCLUSIVE_INCLUSIVE);
        input.requestFocus();
        input.post(
                () -> {
                    if (editor == input)
                        game.getSystemService(InputMethodManager.class)
                                .showSoftInput(input, InputMethodManager.SHOW_IMPLICIT);
                });
    }

    void finishEditing() {
        View input = editor;
        if (input == null) return;
        editor = null;
        editing(false);
        game.getSystemService(InputMethodManager.class)
                .hideSoftInputFromWindow(input.getWindowToken(), 0);
        if (input.getParent() instanceof ViewGroup)
            ((ViewGroup) input.getParent()).removeView(input);
    }

    private static void onEvent(byte[] op, byte[] id, byte[] arg) {
        final GameMenu owner = current;
        if (owner != null)
            main.post(
                    () -> {
                        if (owner == current)
                            owner.listener.event(string(op), string(id), string(arg));
                    });
    }

    private static void onEditorKey(int action, int keyCode, int meta, int deviceId, int repeat) {
        final GameMenu owner = current;
        if (owner == null) return;
        main.post(
                () -> {
                    if (owner != current || owner.editor == null) return;
                    long time = SystemClock.uptimeMillis();
                    owner.key(new KeyEvent(time, time, action, keyCode, repeat, meta, deviceId, 0));
                });
    }

    void update(String json) {
        if (this == current) state(bytes(json));
    }

    void show(String name) {
        if (this == current) page(bytes(name));
    }

    void resume(boolean value) {
        if (resumed == value) return;
        resumed = value;
        if (this == current) foreground(value);
    }

    private void windowFocus(boolean focused) {
        // 注册生命周期监听器时，虚拟 Activity 可能已经启动；通过现有 DecorView 的焦点事件恢复输入。
        if (this == current) resume(focused);
    }

    void close() {
        finishEditing();
        if (!attached) return;
        ViewTreeObserver observer = game.getWindow().getDecorView().getViewTreeObserver();
        game.getWindow().getDecorView().removeOnLayoutChangeListener(layoutListener);
        if (observer.isAlive()) observer.removeOnWindowFocusChangeListener(focusListener);
        if (current == this) {
            foreground(false);
            current = null;
        }
        if (game.getWindow().getCallback() == delegate) game.getWindow().setCallback(previous);
        attached = false;
    }
}
