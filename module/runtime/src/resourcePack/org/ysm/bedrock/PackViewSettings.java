package org.ysm.bedrock;

import android.content.SharedPreferences;

/** 读取本次资源发布所用的显示、音量和 HUD 位置。用同一份参数生成资源和缓存修订号，避免设置变更后沿用旧资源。 */
final class PackViewSettings {
    final boolean body, arms, vehicles, projectiles, hud;
    final int volume;
    final HudLayout layout;

    PackViewSettings(
            boolean body,
            boolean arms,
            boolean vehicles,
            boolean projectiles,
            boolean hud,
            int volume,
            HudLayout layout) {
        this.body = body;
        this.arms = arms;
        this.vehicles = vehicles;
        this.projectiles = projectiles;
        this.hud = hud;
        this.volume = volume;
        this.layout = layout;
    }

    static PackViewSettings read(SharedPreferences settings) {
        return new PackViewSettings(
                settings.getBoolean("body", true),
                settings.getBoolean("arms", true),
                settings.getBoolean("vehicles", true),
                settings.getBoolean("projectiles", true),
                settings.getBoolean("hud", true),
                settings.getInt("volume", 100),
                new HudLayout(settings));
    }

    static PackViewSettings bootstrap() {
        return new PackViewSettings(true, true, true, true, false, 100, null);
    }

    String revision() {
        return "/views3/" + body + arms + vehicles + projectiles + hud + "/volume/" + volume;
    }
}
