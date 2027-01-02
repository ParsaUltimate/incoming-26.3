package ua.zentix.incoming.client;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.client.rendering.v1.FabricRenderState;
import net.fabricmc.fabric.api.client.rendering.v1.RenderStateDataKey;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.world.phys.Vec3;
import ua.zentix.incoming.client.fx.smoke.FirePlume;
import ua.zentix.incoming.client.fx.smoke.History;
import ua.zentix.incoming.nuclear.model.FuelPool;
import ua.zentix.incoming.util.Air;
import ua.zentix.incoming.util.Stability;

/** Extract the wind-bent smoke path on the game thread. Only immutable segments cross to rendering. */
public final class SmokeVolume {
    public static final int TAIL_SECONDS = 50;
    private static final int SEGMENTS = 10;
    private static final RenderStateDataKey<List<Segment>> KEY = RenderStateDataKey.create();
    private static RenderType renderType;

    public static boolean enabled() { return renderType != null && PlumeVolume.enabled(); }

    public void initialize(Consumer<Frame> sources) {
        if (!PlumeVolume.registered()) return;
        renderType = PlumeVolume.pipeline("fuel_smoke");
        LevelRenderEvents.END_EXTRACTION.register(context -> {
            var state = context.levelState();
            var level = context.level();
            var frame = new Frame(Air.of(level), state.cameraRenderState.pos, level.getGameTime(), state.worldPartialTicks);
            sources.accept(frame);
            ((FabricRenderState) (Object) state).setData(KEY, List.copyOf(frame.segments));
        });
        LevelRenderEvents.COLLECT_SUBMITS.register(context -> {
            if (!enabled()) return;
            var state = (FabricRenderState) (Object) context.levelState();
            var segments = state.getData(KEY);
            if (segments != null) for (var segment : segments) segment.draw(context);
        });
    }

    public static final class Frame {
        private final List<Segment> segments = new ArrayList<>();
        private final Air air;
        private final Vec3 eye;
        private final long tick;
        private final float partial;

        private Frame(Air air, Vec3 eye, long tick, float partial) {
            this.air = air;
            this.eye = eye;
            this.tick = tick;
            this.partial = partial;
        }

        public void append(Vec3 centre, FuelPool pool, long start, History history) {
            double age = (tick - start + partial) / 20.0;
            if (age <= 0 || centre.distanceToSqr(eye) > 400 * 400 || segments.size() >= 240) return;
            var wind = air.wind();
            double speed = Math.max(FirePlume.CALM, wind.at(10, Stability.alpha(air.stability())));
            double soot = pool.fuel().sootYield / pool.fuel().heatJPerKg;
            var plume = new FirePlume(pool.watts(), pool.radius(), soot, speed, air.stability());
            double end = Math.min(speed * Math.min(age, TAIL_SECONDS), plume.visible(384));
            var cross = new Vec3(-wind.z(), 0, wind.x());
            // Quadratic spacing follows the steepest part of the original FireSmoke column near the flame.
            for (int i = 0; i < SEGMENTS; i++) {
                double a = end * i * i / (SEGMENTS * SEGMENTS);
                double b = end * (i + 1) * (i + 1) / (SEGMENTS * SEGMENTS);
                double mid = (a + b) * 0.5;
                double emitted = history.at(age - mid / speed);
                if (emitted <= 0) continue;
                var from = centre.add(a * wind.x(), plume.rise(a), a * wind.z());
                var to = centre.add(b * wind.x(), plume.rise(b), b * wind.z());
                double length = from.distanceTo(to);
                if (length < 0.01) continue;
                double tau = plume.tau(mid) * emitted * (b - a) / length;
                if (tau < 0.002) continue;
                var axis = to.subtract(from).normalize();
                var normal = cross.cross(axis);
                double heat = plume.excess(plume.rise(mid)) / FirePlume.FLAME_K;
                double width = 2.75 * plume.sigmaY(mid), height = 2.75 * plume.sigmaZ(mid);
                var center = from.lerp(to, 0.5).subtract(eye);
                segments.add(new Segment(center, cross.scale(width), normal.scale(height),
                        axis.scale(length * 0.63), (float) tau, (float) heat, (float) age));
            }
        }
    }

    private record Segment(Vec3 center, Vec3 left, Vec3 up, Vec3 along, float tau, float heat, float age) {
        private float local(Vec3 axis) {
            return (float) (-center.dot(axis) / axis.lengthSqr());
        }

        void draw(LevelRenderContext context) {
            float ex = local(left), ey = local(up), ez = local(along);
            boolean inside = Math.max(Math.abs(ex), Math.max(Math.abs(ey), Math.abs(ez))) < 1;
            float aspect = (float) (along.length() / Math.sqrt(left.length() * up.length()));
            context.submitNodeCollector().submitCustomGeometry(context.poseStack(), renderType, (matrix, buffer) -> {
                for (int face = 0; face < 6; face++) {
                    float side = face < 2 ? ex : face < 4 ? ey : ez;
                    if (!inside && (face % 2 == 0 ? side > -1 : side < 1)) continue;
                    for (int v : PlumeVolume.FACES[face]) {
                        int x = 2 * (v & 1) - 1, y = (v & 2) - 1, z = (v >> 1 & 2) - 1;
                        var p = center.add(left.scale(x)).add(up.scale(y)).add(along.scale(z));
                        buffer.addVertex(matrix, (float) p.x, (float) p.y, (float) p.z)
                                .setColor(tau / (1 + tau), heat, aspect / (1 + aspect), 1.0f)
                                .setUv(ex, ey).setUv1(Math.clamp(Math.round(ez * 128), -32767, 32767),
                                        Math.round(age * 32) & 32767)
                                .setUv2(0, 0).setNormal(x, y, z);
                    }
                }
            });
        }
    }
}
