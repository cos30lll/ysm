package org.ysm.bedrock;

import com.elfmcys.ysm.client.animation.physics.SecondOrder;

import java.util.HashMap;
import java.util.Map;

/** 在当前人物的全部活动动画层之间共享命名弹簧模拟，切换玩家模型时更换状态。 */
final class ControllerSpringState {
    private final Map<String, SecondOrder> channels = new HashMap<>();

    void advance(float seconds) {
        for (SecondOrder channel : channels.values()) channel.update(seconds);
    }

    void reset() {
        channels.clear();
    }

    float sample(String name, float input, float frequency, float damping, float response) {
        if (name.isEmpty()) return 0;
        if (!Float.isFinite(input)
                || !Float.isFinite(frequency)
                || !Float.isFinite(damping)
                || !Float.isFinite(response)) return 0;
        SecondOrder channel = channels.get(name);
        if (channel == null) {
            channels.put(name, new SecondOrder(input, frequency, damping, response));
            return input;
        }
        channel.setArgs(input, frequency, damping, response);
        return channel.getValue();
    }
}
