The preview framing algorithm and the English and Chinese interface strings come from
YesSteveModel/YesSteveModel at 3ec7068136f9a6a07d0eb227d69b20b8bcc00d85.
GuiModelView is from src/main/java/com/elfmcys/ysm/client/gui/GuiModelView.java.
Its camera calculation is preserved. The Bedrock port replaces the Java record
with Java 8 accessors for the Android toolchain. The language files are unchanged.
The upstream Apache License 2.0 is included in LICENSE.

The four images in texture/ come from the same revision's
src/main/resources/assets/ysm/texture/ directory. The Android module
packages those images as UI resources. Minecraft font and block images are
read from the selected game APK at build time.
