package org.ysm.bedrock;

import android.app.*;
import android.util.Log;

import org.json.*;

import java.io.*;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.*;

/** 合并内置目录、导入索引和旧目录，准备缩略图。工作线程生成完整列表后一次性发布给菜单。 */
final class ModelLibraryIndex {
    /** 空的保存值代表原版。旧 ID 仍可直接定位外观，只有已经移除的外观才回退到目录首项。 */
    static ModelVariant restore(String savedId, List<ModelVariant> choices) {
        if (savedId.isEmpty() || choices.isEmpty()) return null;
        for (ModelVariant choice : choices) {
            if (choice.matchesSavedId(savedId)) return choice;
        }
        return choices.get(0);
    }

    /** 重导入优先保留同一材质；材质被作者移除时，再选同一作者来源的首个外观。 */
    static ModelVariant replacementFor(ModelVariant active, List<ModelVariant> choices) {
        if (active == null) return null;
        ModelVariant firstInFamily = null;
        for (ModelVariant choice : choices) {
            if (choice.matchesSavedId(active.id)) return choice;
            if (firstInFamily == null && choice.family.equals(active.family))
                firstInFamily = choice;
        }
        return firstInFamily;
    }

    static List<ModelVariant> importedChoices(File library) {
        List<ModelVariant> found = new ArrayList<>();
        File[] families = library.listFiles(File::isDirectory);
        if (families == null) return found;
        // 来源索引记录了被替换的旧材质，必须比松散目录先读，避免升级后外观重复。
        Arrays.sort(
                families,
                Comparator.comparing(ModelLibraryIndex::hasSourceIndex)
                        .thenComparing(File::getName)
                        .reversed());
        Set<String> importedIds = new HashSet<>();
        for (File origin : families) {
            try {
                readFamily(origin, importedIds, found);
            } catch (Exception damaged) {
                Log.w(Entry.logTag, "无法读取导入的模型目录 " + origin.getName(), damaged);
            }
        }
        found.sort(
                Comparator.comparing((ModelVariant choice) -> choice.sourceLabel)
                        .thenComparing(choice -> choice.family)
                        .thenComparingInt(choice -> choice.variant));
        return found;
    }

    private static boolean hasSourceIndex(File origin) {
        return origin.getName().startsWith("source-");
    }

    private static void readFamily(File origin, Set<String> importedIds, List<ModelVariant> found)
            throws Exception {
        boolean indexed = hasSourceIndex(origin);
        File folder = origin;
        String label = null;
        if (indexed) {
            File current = new File(origin, "current");
            if (!current.isFile()) return;
            JSONObject record = new JSONObject(ResourcePackStore.read(current));
            folder = DocumentFiles.child(origin, record.getString("family"));
            label = record.getString("label");
            JSONArray variants = record.optJSONArray("variantIds");
            if (variants != null) {
                for (int i = 0; i < variants.length(); i++) importedIds.add(variants.getString(i));
            }
        }
        File[] rows = folder.listFiles((dir, name) -> name.endsWith(".json"));
        if (rows == null) return;
        Arrays.sort(rows, Comparator.comparing(File::getName));
        for (File file : rows) {
            JSONObject row = new JSONObject(ResourcePackStore.read(file));
            if (indexed) row.put("family", origin.getName()).put("sourceLabel", label);
            ModelVariant choice = new ModelVariant(row, folder);
            if (choice.file.isFile() && (indexed || !importedIds.contains(choice.legacyId))) {
                found.add(choice);
            }
            if (indexed) importedIds.add(choice.legacyId);
        }
    }

    static List<ModelVariant> load(Activity game, JSONArray bundled) throws Exception {
        List<ModelVariant> found = new ArrayList<>();
        for (int i = 0; i < bundled.length(); i++)
            found.add(new ModelVariant(bundled.getJSONObject(i), null));
        found.addAll(importedChoices(GameModelImporter.library(game)));
        File cache = new File(game.getCacheDir(), "ysm-cards");
        Files.createDirectories(cache.toPath());
        for (Iterator<ModelVariant> it = found.iterator(); it.hasNext(); ) {
            ModelVariant c = it.next();
            File cards = c.file == null ? cache : new File(cache, "ysm-imported");
            Files.createDirectories(cards.toPath());
            c.preview = new File(cards, c.revision);
            if (new File(c.preview, "manifest.json").isFile()) continue;
            File stage = Files.createTempDirectory(cache.toPath(), "card-").toFile();
            try (InputStream in = c.open()) {
                ResourcePackStore.unpack(in, stage);
                if (!stage.renameTo(c.preview) && !c.preview.isDirectory())
                    throw new IOException("无法准备模型预览");
            } catch (Exception damaged) {
                if (c.file == null) throw damaged;
                it.remove();
                Log.w(Entry.logTag, "无法读取导入的模型预览 " + c.sourceLabel, damaged);
            } finally {
                if (stage.exists()) DocumentFiles.remove(stage);
            }
        }
        for (ModelVariant choice : found) choice.display = CatalogCard.read(choice);
        return Collections.unmodifiableList(found);
    }
}
