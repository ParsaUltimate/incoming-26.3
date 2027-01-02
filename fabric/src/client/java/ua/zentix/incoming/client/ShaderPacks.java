package ua.zentix.incoming.client;

import java.util.function.BooleanSupplier;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.LoggerFactory;

/** Iris can change packs during a resource reload. Its pack pipeline drops unmapped custom draws.
 * Query the optional public API at submission time, keeping Iris classes out of all descriptors. */
final class ShaderPacks {
    private static volatile BooleanSupplier query = bind();

    private ShaderPacks() {}

    static boolean active() {
        return query.getAsBoolean();
    }

    private static BooleanSupplier bind() {
        if (!FabricLoader.getInstance().isModLoaded("iris")) return () -> false;
        try {
            var api = Class.forName("net.irisshaders.iris.api.v0.IrisApi");
            var instance = api.getMethod("getInstance").invoke(null);
            var active = api.getMethod("isShaderPackInUse");
            return () -> {
                try {
                    return Boolean.TRUE.equals(active.invoke(instance));
                } catch (ReflectiveOperationException | LinkageError failure) {
                    query = fallback(failure);
                    return true;
                }
            };
        } catch (ReflectiveOperationException | LinkageError failure) {
            return fallback(failure);
        }
    }

    private static BooleanSupplier fallback(Throwable failure) {
        LoggerFactory.getLogger(ShaderPacks.class).warn("Iris API unavailable. Using cloud mesh and smoke particles", failure);
        return () -> true;
    }
}
