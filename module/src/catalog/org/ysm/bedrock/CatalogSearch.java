package org.ysm.bedrock;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.Locale;

/** 为模型目录准备检索用的元数据、语言代码与可以逐级浏览的虚拟目录。 */
final class CatalogSearch {
    static final String languages = "ysm_catalog_languages";

    static void copyTerms(JSONObject input, JSONObject output, JSONObject metadata)
            throws JSONException {
        copyTerm(input, output, "metadata.name");
        copyTerm(input, output, "metadata.tips");
        JSONArray authors = metadata.optJSONArray("authors");
        for (int i = 0; authors != null && i < authors.length(); i++)
            copyTerm(input, output, authorKey(i));
    }

    private static void copyTerm(JSONObject input, JSONObject output, String key)
            throws JSONException {
        Object value = input.opt(key);
        if (value instanceof String) output.put(key, value);
    }

    private static String authorKey(int index) {
        return "metadata.authors." + index + ".name";
    }

    static String languageCode(Locale locale) {
        String language = locale.getLanguage();
        String country = locale.getCountry();
        if (!country.isEmpty()) return language + "_" + country.toLowerCase(Locale.ROOT);
        if ("zh".equals(language)) return "Hant".equals(locale.getScript()) ? "zh_tw" : "zh_cn";
        return language;
    }

    // Upstream's “Show Model ID First” displays the source filename without its archive extension.

    static String localized(JSONObject metadata, String locale, String key, String fallback) {
        JSONObject languages = metadata.optJSONObject(CatalogSearch.languages);
        if (languages == null) return fallback;
        JSONObject local = languages.optJSONObject(locale),
                english = languages.optJSONObject("en_us");
        if (local != null && local.has(key)) return local.optString(key, fallback);
        return english == null ? fallback : english.optString(key, fallback);
    }
}
