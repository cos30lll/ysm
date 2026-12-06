package org.ysm.bedrock;

import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONObject;

import java.io.File;

/** 按原生层采样的发动机音调播放作者循环音轨，关闭或切换模型时取消上一段播放。 */
final class ActorMotorAudio implements Runnable {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private String event;
    private int ticket, pulse;
    private boolean playing;

    void select(File pack, SharedPreferences settings, boolean enabled) {
        close();
        if (!enabled || pack == null) return;
        try {
            File metadata = new File(pack, "YSM-model-metadata.json");
            JSONObject motor =
                    new JSONObject(ResourcePackStore.read(metadata)).optJSONObject(MountMotor.card);
            if (motor == null) return;
            String candidate = motor.getString("event");
            if (!candidate.matches("ysm\\.audio\\.[0-9a-f]{64}")
                    || !new File(pack, "audio/" + candidate.substring("ysm.audio.".length()))
                            .isFile()) return;
            if (!ResourceReload.motorEnabled(true)) return;
            event = candidate;
            ModelAudio.select(pack, settings, ++ticket);
            ModelAudio.volume(settings.getInt("volume", 100));
            handler.post(this);
        } catch (Exception | LinkageError failure) {
            android.util.Log.w(Entry.logTag, "无法使用作者马达录音", failure);
            close();
        }
    }

    public void run() {
        if (event == null) return;
        long sample = ResourceReload.motorStatus();
        int sequence = (int) (sample >>> 32);
        float pitch = Float.intBitsToFloat((int) sample);
        if (pitch > 0 && sequence != pulse) {
            ModelAudio.start(event, "motor", 7, 1, pitch);
            playing = true;
        } else if (playing && !(pitch > 0)) {
            ModelAudio.stop("motor", true);
            playing = false;
        }
        pulse = sequence;
        handler.postDelayed(this, playing ? 16 : 32);
    }

    void close() {
        handler.removeCallbacks(this);
        if (event != null) {
            ResourceReload.motorEnabled(false);
            // 同时撤销已投递的播放请求，防止关闭后旧音轨再次启动。
            ModelAudio.deselect(++ticket);
        }
        event = null;
        pulse = 0;
        playing = false;
    }
}
