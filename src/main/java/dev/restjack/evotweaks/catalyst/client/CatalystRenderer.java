package dev.restjack.evotweaks.catalyst.client;

import codechicken.lib.math.MathHelper;
import com.brandon3055.brandonscore.api.TimeKeeper;
import com.brandon3055.brandonscore.client.render.ExtractedModel;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.restjack.evotweaks.catalyst.CatalystLogic;
import dev.restjack.evotweaks.catalyst.CatalystTile;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * The Scanner plinth look, plus the world flow overlay when this player switched it on: every crystal link as a line whose
 * width follows its OP/t, a bright dash running the way power flows, a ring around each crystal coloured by its
 * charge (green / yellow / red, grey when its chunk is not loaded), dashed lines from I/O crystals to the core, and
 * outlines on capped (yellow) and unpowered (red) machines.
 */
public class CatalystRenderer implements BlockEntityRenderer<CatalystTile, CatalystRenderer.State> {
    private static final int GOOD = 0xFF5FD38A, LOW = 0xFFE3B341, BAD = 0xFFE0585A, GREY = 0xFF777777, LINK = 0xFF3FD36A,
            DASH = 0xFFD4FFDC, FACE = 0xFFFF9A40;
    private final CatalystModel model = new CatalystModel(false);

    public CatalystRenderer(BlockEntityRendererProvider.Context context) {}

    public static class State extends BlockEntityRenderState {
        ExtractedModel geometry;
        /** packed x1,y1,z1,x2,y2,z2 per line, block-local */
        float[] lines;
        int[] colour;
        float[] width;
        int count;
    }

    @Override
    public State createRenderState() {
        return new State();
    }

    @Override
    public void extractRenderState(CatalystTile tile, State state, float partialTicks, Vec3 cameraPosition,
                                   ModelFeatureRenderer.CrumblingOverlay breakProgress) {
        BlockEntityRenderer.super.extractRenderState(tile, state, partialTicks, cameraPosition, breakProgress);
        BlockPos pos = tile.getBlockPos();
        float time = TimeKeeper.getClientTick() + partialTicks;
        var player = Minecraft.getInstance().player;
        double d = player == null ? 0 : player.distanceToSqr(pos.getCenter());
        float far = (float) MathHelper.clip((d - 5) / 4096, 0, 1);
        ExtractedModel.Capture capture = new ExtractedModel.Capture();
        model.emit(capture, time, far);
        state.geometry = capture.finish();

        state.count = 0;
        JsonObject s = CatalystClient.overlayOn(pos) ? CatalystClient.LATEST.get(pos) : null;
        if (s != null) overlay(state, s, pos, time);
    }

    private static void overlay(State st, JsonObject s, BlockPos pos, float time) {
        Lines out = new Lines();
        JsonArray nodes = CatalystLogic.nodes(s);
        float[][] c = new float[nodes.size()][];
        for (int i = 0; i < nodes.size(); i++) {
            JsonArray p = nodes.get(i).getAsJsonObject().getAsJsonArray("p");
            c[i] = new float[]{p.get(0).getAsInt() - pos.getX() + 0.5F, p.get(1).getAsInt() - pos.getY() + 0.5F, p.get(2).getAsInt() - pos.getZ() + 0.5F};
        }
        long max = 1;
        for (JsonElement e : s.getAsJsonArray("l")) max = Math.max(max, Math.abs(e.getAsJsonArray().get(2).getAsLong()));
        for (JsonElement e : s.getAsJsonArray("l")) {
            JsonArray l = e.getAsJsonArray();
            int a = l.get(0).getAsInt(), b = l.get(1).getAsInt();
            long f = l.get(2).getAsLong();
            boolean unl = CatalystLogic.kind(nodes.get(a).getAsJsonObject()).equals(CatalystLogic.UNLOADED)
                    || CatalystLogic.kind(nodes.get(b).getAsJsonObject()).equals(CatalystLogic.UNLOADED);
            float[] from = f >= 0 ? c[a] : c[b], to = f >= 0 ? c[b] : c[a];
            double share = Math.sqrt(Math.abs(f) / (double) max);
            out.add(from, to, unl ? GREY : f == 0 ? 0x80000000 | (LINK & 0xFFFFFF) : LINK, f == 0 ? 1.5F : (float) (2 + 6 * share));
            if (f != 0 && !unl) {
                // a dash running from sender to receiver; faster for bigger flows
                float len = dist(from, to);
                float speed = (float) (0.05 + 0.25 * share);
                float u = len <= 0 ? 0 : (time * speed / len) % 1F, du = Math.min(0.25F, 0.8F / Math.max(1, len));
                out.add(lerp(from, to, u), lerp(from, to, Math.min(1, u + du)), DASH, (float) (3 + 6 * share));
            }
        }
        if (s.has("fl")) {
            for (JsonElement e : s.getAsJsonArray("fl")) {
                JsonArray f = e.getAsJsonArray();
                float[] a = c[f.get(0).getAsInt()], b = c[f.get(1).getAsInt()];
                for (int k = 0; k < 8; k += 2) out.add(lerp(a, b, k / 8F), lerp(a, b, (k + 1) / 8F), FACE, 2F);
            }
        }
        for (int i = 0; i < nodes.size(); i++) {
            JsonObject n = nodes.get(i).getAsJsonObject();
            String k = CatalystLogic.kind(n);
            if (k.equals(CatalystLogic.CAT) || k.equals(CatalystLogic.OTHER)) continue;
            int col = k.equals(CatalystLogic.UNLOADED) ? GREY : colourFor(CatalystLogic.fill(n));
            ring(out, c[i], k.equals(CatalystLogic.CORE) ? 2.2F : 0.6F, col);
        }
        for (JsonElement e : CatalystLogic.machines(s)) {
            JsonObject m = e.getAsJsonObject();
            int status = m.get("s").getAsInt();
            int col = status == CatalystLogic.CAPPED ? LOW : status == CatalystLogic.UNPOWERED ? BAD : status == CatalystLogic.OK ? 0x90000000 | (GOOD & 0xFFFFFF) : 0;
            if (col == 0) continue;
            JsonArray p = m.getAsJsonArray("p");
            box(out, p.get(0).getAsInt() - pos.getX(), p.get(1).getAsInt() - pos.getY(), p.get(2).getAsInt() - pos.getZ(), col);
        }
        st.lines = out.lines;
        st.colour = out.colour;
        st.width = out.width;
        st.count = out.n;
    }

    private static int colourFor(double fill) {
        return fill < 0.2 ? BAD : fill < 0.5 ? LOW : GOOD;
    }

    private static void ring(Lines out, float[] c, float r, int col) {
        int n = 20;
        for (int i = 0; i < n; i++) {
            double a0 = 2 * Math.PI * i / n, a1 = 2 * Math.PI * (i + 1) / n;
            out.add(new float[]{c[0] + (float) Math.cos(a0) * r, c[1] - 0.45F, c[2] + (float) Math.sin(a0) * r},
                    new float[]{c[0] + (float) Math.cos(a1) * r, c[1] - 0.45F, c[2] + (float) Math.sin(a1) * r}, col, 2.5F);
        }
    }

    private static void box(Lines out, float x, float y, float z, int col) {
        float a = 0.02F, b = 0.98F;
        float[][] v = new float[8][];
        for (int i = 0; i < 8; i++) v[i] = new float[]{x + ((i & 1) == 0 ? a : b), y + ((i & 2) == 0 ? a : b), z + ((i & 4) == 0 ? a : b)};
        int[][] edges = {{0, 1}, {2, 3}, {4, 5}, {6, 7}, {0, 2}, {1, 3}, {4, 6}, {5, 7}, {0, 4}, {1, 5}, {2, 6}, {3, 7}};
        for (int[] e : edges) out.add(v[e[0]], v[e[1]], col, 2F);
    }

    private static float dist(float[] a, float[] b) {
        float dx = b[0] - a[0], dy = b[1] - a[1], dz = b[2] - a[2];
        return (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    private static float[] lerp(float[] a, float[] b, float t) {
        return new float[]{a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t, a[2] + (b[2] - a[2]) * t};
    }

    /** Growable line list. */
    private static final class Lines {
        float[] lines = new float[6 * 64];
        int[] colour = new int[64];
        float[] width = new float[64];
        int n;

        void add(float[] a, float[] b, int col, float w) {
            if (n == colour.length) {
                lines = java.util.Arrays.copyOf(lines, lines.length * 2);
                colour = java.util.Arrays.copyOf(colour, colour.length * 2);
                width = java.util.Arrays.copyOf(width, width.length * 2);
            }
            System.arraycopy(a, 0, lines, n * 6, 3);
            System.arraycopy(b, 0, lines, n * 6 + 3, 3);
            colour[n] = col;
            width[n] = w;
            n++;
        }
    }

    @Override
    public void submit(State state, PoseStack poseStack, SubmitNodeCollector collector, CameraRenderState camera) {
        if (state.geometry != null) state.geometry.submit(poseStack, collector);
        if (state.count == 0) return;
        float[] l = state.lines;
        int[] col = state.colour;
        float[] w = state.width;
        int count = state.count;
        collector.submitCustomGeometry(poseStack, RenderTypes.lines(), (pose, vc) -> {
            for (int i = 0; i < count; i++) {
                int o = i * 6;
                line(vc, pose, l[o], l[o + 1], l[o + 2], l[o + 3], l[o + 4], l[o + 5], col[i], w[i]);
            }
        });
    }

    private static void line(VertexConsumer vc, PoseStack.Pose pose, float x1, float y1, float z1, float x2, float y2, float z2, int argb, float width) {
        float nx = x2 - x1, ny = y2 - y1, nz = z2 - z1, len = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
        if (len < 1e-4F) return;
        nx /= len; ny /= len; nz /= len;
        vc.addVertex(pose, x1, y1, z1).setColor(argb).setNormal(pose, nx, ny, nz).setLineWidth(width);
        vc.addVertex(pose, x2, y2, z2).setColor(argb).setNormal(pose, nx, ny, nz).setLineWidth(width);
    }

    @Override
    public int getViewDistance() {
        return 160; // the overlay can span a whole base
    }

    @Override
    public AABB getRenderBoundingBox(CatalystTile tile) {
        BlockPos p = tile.getBlockPos();
        AABB box = new AABB(p).inflate(0.5);
        JsonObject s = CatalystClient.overlayOn(p) ? CatalystClient.LATEST.get(p) : null;
        if (s == null) return box;
        for (JsonElement e : CatalystLogic.nodes(s)) box = box.minmax(new AABB(at(e.getAsJsonObject().getAsJsonArray("p"))).inflate(2.5));
        for (JsonElement e : CatalystLogic.machines(s)) box = box.minmax(new AABB(at(e.getAsJsonObject().getAsJsonArray("p"))));
        return box;
    }

    private static BlockPos at(JsonArray p) {
        return new BlockPos(p.get(0).getAsInt(), p.get(1).getAsInt(), p.get(2).getAsInt());
    }
}
