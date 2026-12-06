package org.ysm.launcher;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Process;
import android.util.Log;
import android.widget.Toast;
import com.mojang.minecraftpe.MainActivity;
import org.ysm.bedrock.GameModuleEntry;
import org.ysm.launcher.game.ActivePacks;
import org.ysm.launcher.game.GameLauncher;

public final class PhoneGameActivity extends MainActivity {
    private boolean models;

    @Override protected void attachBaseContext(Context host) {
        super.attachBaseContext(PhoneComponentFactory.activityBase(host));
    }

    @Override public void onCreate(Bundle state) {
        setTheme(PhoneComponentFactory.splashTheme());
        models = getIntent().getBooleanExtra(GameLauncher.enableModelsExtra, true);
        if (models) {
            try {
                GameModuleEntry.startPhone(this, PhoneComponentFactory.hostApk());
            } catch (Exception | LinkageError failure) {
                Log.e("YsmLauncher", "Could not start YSM in the game activity", failure);
                Toast.makeText(this, "YSM 模型加载失败", Toast.LENGTH_LONG).show();
            }
        } else {
            try {
                ActivePacks.removeModelPacks(getDataDir());
                java.io.File external = getExternalFilesDir(null);
                if (external != null) ActivePacks.removeModelPacks(external);
            } catch (Exception failure) {
                Log.e("YsmLauncher", "Could not deactivate the YSM resource packs", failure);
                Toast.makeText(this, "无法关闭 YSM 资源包，请重试。", Toast.LENGTH_LONG).show();
                super.onCreate(state);
                finish();
                return;
            }
        }
        super.onCreate(state);
    }

    @Override public void onNewIntent(Intent intent) {
        if (intent.hasExtra(GameLauncher.enableModelsExtra) && intent.getBooleanExtra(GameLauncher.enableModelsExtra, true) != models) {
            Toast.makeText(this, "请先保存并退出游戏，再启动以切换 YSM", Toast.LENGTH_LONG).show();
            return;
        }
        super.onNewIntent(intent);
    }

    @Override protected void onDestroy() {
        boolean finished = isFinishing();
        super.onDestroy();
        if (finished) Process.killProcess(Process.myPid());
    }
}
