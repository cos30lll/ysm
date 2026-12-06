package org.ysm.bedrock;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.Locale;

/** 从已准备好的预览目录读取菜单卡片。标题、署名和说明按菜单语言解析，路径指向当前修订的资源。 */
final class CatalogCard {
    private CatalogCard() {}

    static JSONObject read(ModelVariant choice) throws Exception {
        File metadata = new File(choice.preview, "YSM-model-metadata.json");
        JSONObject card =
                metadata.isFile()
                        ? new JSONObject(ResourcePackStore.read(metadata))
                        : new JSONObject();
        String locale = CatalogSearch.languageCode(Locale.getDefault());
        JSONArray authors = card.optJSONArray("authors");
        StringBuilder names = new StringBuilder();
        JSONArray credits = new JSONArray();
        for (int i = 0; authors != null && i < authors.length(); i++) {
            JSONObject author = authors.optJSONObject(i);
            if (author == null) continue;
            if (names.length() > 0) names.append(", ");
            String name =
                    CatalogSearch.localized(
                            card,
                            locale,
                            "metadata.authors." + i + ".name",
                            author.optString("name"));
            names.append(name);
            JSONObject credit = new JSONObject(author.toString()).put("name", name);
            File avatar = new File(choice.preview, "presentation/author-" + i + ".png");
            if (avatar.isFile()) credit.put("avatar", avatar.getAbsolutePath());
            credits.put(credit);
        }
        JSONObject license = card.optJSONObject("license");
        File cover = new File(choice.preview, "pack_icon.png");
        return new JSONObject()
                .put("id", choice.id)
                .put("family", choice.family)
                .put("texture", choice.texture)
                .put("path", choice.sourceLabel)
                .put(
                        "name",
                        CatalogSearch.localized(
                                card,
                                locale,
                                "metadata.name",
                                card.optString("name", choice.label)))
                .put("authors", credits)
                .put("link", card.optJSONObject("link"))
                .put("author", names.toString())
                .put(
                        "description",
                        CatalogSearch.localized(
                                card, locale, "metadata.tips", card.optString("tips")))
                .put("license", license == null ? "" : license.optString("type"))
                .put("cover", cover.isFile() ? cover.getPath() : "")
                .put("dir", choice.preview.getAbsolutePath());
    }
}
