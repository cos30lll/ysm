package org.ysm.creator;

import com.elfmcys.ysm.format.parser.DefaultAnimationFilter;
import com.elfmcys.ysm.format.parser.ModelParser;
import com.elfmcys.ysm.format.vfs.Directory;
import com.elfmcys.ysm.model.catalog.source.CatalogLocation;
import com.elfmcys.ysm.model.catalog.source.CatalogRootKind;
import com.elfmcys.ysm.model.domain.ModelPath;
import com.elfmcys.ysm.model.storage.ManagedContainer;
import com.elfmcys.ysm.model.storage.ModelExporter;
import com.elfmcys.ysm.model.storage.PreviewStore;
import com.elfmcys.ysm.proto.mixel.manifest.info.PreviewSource;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.Callable;

/** 将已规范化的作者目录编译成 MXC。平台入口负责加载 JNI、选择目录和提供后备预览。 */
public final class MxcPublication {
    private MxcPublication() {}

    /**
     * 编译中间文件归调用方的 scratch 目录管理。最终文件只在上游发布器完成内容校验后出现。
     * publicationFile 必须位于 output 所在的文件系统，避免跨卷搬运暴露未完成的文件。
     */
    public static String publish(Path author, Path scratch, String catalogName, Path publicationFile,
                                 Path output, Callable<byte[]> fallbackPreview) throws Exception {
        Path compiled;
        try (Directory directory = new Directory(author)) {
            compiled = ModelParser.parse(directory, scratch, DefaultAnimationFilter.keepAll());
        }
        var location = new CatalogLocation(CatalogRootKind.MODELS, new ModelPath(catalogName));
        var model = ManagedContainer.openDirect(compiled, location);
        try (var preview = selectPreview(model, fallbackPreview)) {
            ModelExporter.export(model, preview, publicationFile, "");
            Files.move(publicationFile, output);
            return model.representation().modelId().toString();
        } finally {
            model.representation().close();
        }
    }

    private static PreviewStore.EncodedPreview selectPreview(ManagedContainer model, Callable<byte[]> fallback)
            throws Exception {
        // 作者在清单中声明的预览优先。只有容器无法提供预览时，才读取外部图片或调用设备渲染。
        var view = model.modelFile();
        if (view.getThumbnailPreviewSource() != PreviewSource.UNSPECIFIED) {
            var existing = view.thumbnailSource(model.chunks());
            if (existing != null) return PreviewStore.prepareTexture(existing);
        }
        return PreviewStore.decode(fallback.call());
    }
}
