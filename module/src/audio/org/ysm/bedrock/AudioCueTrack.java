package org.ysm.bedrock;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/** 根据前后两次游戏帧的播放位置，派发这段时间跨过的模型音效事件。 */
final class AudioCueTrack {
    private static final class Cue {
        final double at;
        final String sound, key;

        Cue(double at, String sound, String key) {
            this.at = at;
            this.sound = sound;
            this.key = key;
        }
    }

    private final List<Cue> cues = new ArrayList<>();
    private final double period;
    private double previous = -1;

    AudioCueTrack(JSONObject data) throws Exception {
        JSONArray events = data.getJSONArray("cues");
        for (int i = 0; i < events.length(); i++) {
            JSONArray cue = events.getJSONArray(i);
            cues.add(new Cue(cue.getDouble(0), cue.getString(1), cue.optString(2, "")));
        }
        Collections.sort(cues, Comparator.comparingDouble(c -> c.at));
        period = data.optDouble("period", 0);
    }
}
