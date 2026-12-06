package com.mojang.minecraftpe;

/** 手机游戏入口的编译签名，运行时由已安装的 ARM64 Minecraft 提供实现。 */
public class MainActivity extends android.app.NativeActivity {
    @Override public void onCreate(android.os.Bundle state) { super.onCreate(state); }
    @Override public void onNewIntent(android.content.Intent intent) { super.onNewIntent(intent); }
}
