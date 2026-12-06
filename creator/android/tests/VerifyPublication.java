import com.elfmcys.ysm.model.catalog.source.CatalogLocation;
import com.elfmcys.ysm.model.catalog.source.CatalogRootKind;
import com.elfmcys.ysm.model.domain.ModelPath;
import com.elfmcys.ysm.model.storage.ManagedContainer;
import com.elfmcys.ysm.model.storage.ModelExporter;
import com.elfmcys.ysm.model.storage.PreviewStore;
import com.elfmcys.ysm.natives.NativeRuntime;
import java.nio.file.Files;
import java.nio.file.Path;

/** Cross-platform readback of Android output with the upstream desktop reader and publisher. */
public final class VerifyPublication {
    public static void main(String[] args) throws Exception {
        if (args.length != 2) throw new IllegalArgumentException("Expected Windows JNI DLL and published MXC");
        NativeRuntime.load(Path.of(args[0]).toRealPath().toString());
        NativeRuntime.initialize(new NativeRuntime.JavaConfig(3));
        var location = new CatalogLocation(CatalogRootKind.MODELS, new ModelPath("android-export-check"));
        var model = ManagedContainer.openDirect(Path.of(args[1]), location);
        Path work = Files.createTempDirectory("ysm-upstream-check-");
        Path output = work.resolve("republished.mxc");
        try (var thumbnail = PreviewStore.prepareTexture(model.modelFile().thumbnailSource(model.chunks()))) {
            ModelExporter.export(model, thumbnail, output, "cross-platform verification");
            System.out.println(model.representation().modelId() + " verified "
                    + model.modelFile().getFileView().getAssetView().getChunkTable().size() + " chunks");
        } finally {
            model.representation().close();
            Files.deleteIfExists(output);
            Files.deleteIfExists(work);
        }
    }
}
