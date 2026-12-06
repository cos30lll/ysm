package org.ysm.creator;

import java.lang.reflect.Modifier;

public final class AndroidClassVisibility {
    private AndroidClassVisibility() {}

    // Android 类加载器没有命名的 JPMS 模块，访问嵌套类时仍需逐级检查外层类的可见性。
    public static void requirePublic(Class<?> type) {
        for (Class<?> current = type; current != null; current = current.getEnclosingClass())
            if (!Modifier.isPublic(current.getModifiers()))
                throw new IllegalArgumentException("Class or enclosing class is not public: " + type.getName());
    }
}
