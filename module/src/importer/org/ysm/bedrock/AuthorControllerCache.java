package org.ysm.bedrock;


import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.math.BigDecimal;
import java.security.MessageDigest;
import java.util.Iterator;

/** 从既有导入缓存识别作者资源和缺失的控制器，以便旧模型复用新版编译结果。 */
final class AuthorControllerCache {

    /** JSON objects have no member order. Arrays (bone lists, transform vectors, slots) do. */
    static boolean sameJson(Object a, Object b) throws Exception {
        if (a == b) return true;
        if (a == null || b == null) return false;
        if (a instanceof JSONObject && b instanceof JSONObject) {
            JSONObject left = (JSONObject) a, right = (JSONObject) b;
            if (left.length() != right.length()) return false;
            for (Iterator<String> keys = left.keys(); keys.hasNext(); ) {
                String k = keys.next();
                if (!right.has(k) || !sameJson(left.get(k), right.get(k))) return false;
            }
            return true;
        }
        if (a instanceof JSONArray && b instanceof JSONArray) {
            JSONArray left = (JSONArray) a, right = (JSONArray) b;
            if (left.length() != right.length()) return false;
            for (int i = 0; i < left.length(); i++)
                if (!sameJson(left.get(i), right.get(i))) return false;
            return true;
        }
        if (a instanceof Number && b instanceof Number)
            return new BigDecimal(a.toString()).compareTo(new BigDecimal(b.toString())) == 0;
        return a.equals(b);
    }

    static byte[] digest(File file) throws Exception {
        MessageDigest sha = MessageDigest.getInstance("SHA-256");
        byte[] chunk = new byte[16384];
        try (InputStream stream = new FileInputStream(file)) {
            int size;
            while ((size = stream.read(chunk)) != -1) sha.update(chunk, 0, size);
        }
        return sha.digest();
    }
}
