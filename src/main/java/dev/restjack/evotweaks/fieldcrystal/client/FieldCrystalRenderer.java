package dev.restjack.evotweaks.fieldcrystal.client;

import codechicken.lib.math.MathHelper;
import com.brandon3055.brandonscore.api.TimeKeeper;
import com.brandon3055.brandonscore.client.render.ExtractedModel;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.restjack.evotweaks.fieldcrystal.FieldCrystalTile;
import dev.restjack.evotweaks.fieldcrystal.FieldLogic;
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

import java.util.Random;

/** Socket crystal + steel ring (shared model), plus the optional area box and power arcs. */
public class FieldCrystalRenderer implements BlockEntityRenderer<FieldCrystalTile, FieldCrystalRenderer.State> {
    private static final int ARC_LIMIT = 32;
    private final FieldCrystalModel model = new FieldCrystalModel(false);

    public FieldCrystalRenderer(BlockEntityRendererProvider.Context context) {}

    public static class State extends BlockEntityRenderState {
        ExtractedModel geometry;
        AABB box;
        float[] arcs; // packed x1,y1,z1,x2,y2,z2 per segment, block-local
        int[] arcAlpha;
    }

    @Override
    public State createRenderState() {
        return new State();
    }

    @Override
    public void extractRenderState(FieldCrystalTile tile, State state, float partialTicks, Vec3 cameraPosition,
                                   ModelFeatureRenderer.CrumblingOverlay breakProgress) {
        BlockEntityRenderer.super.extractRenderState(tile, state, partialTicks, cameraPosition, breakProgress);
        BlockPos pos = tile.getBlockPos();
        float time = TimeKeeper.getClientTick() + partialTicks;
        var player = Minecraft.getInstance().player;
        double dx = (player == null ? 0 : player.getX() - (pos.getX() + 0.5)), dy = (player == null ? 0 : player.getY() - (pos.getY() + 0.5)),
                dz = (player == null ? 0 : player.getZ() - (pos.getZ() + 0.5));
        float far = (float) MathHelper.clip(((dx * dx + dy * dy + dz * dz) - 5) / 4096, 0, 1);

        ExtractedModel.Capture capture = new ExtractedModel.Capture();
        model.emit(capture, tile.getTier(), time, far);
        state.geometry = capture.finish();

        state.box = null;
        if (tile.showArea()) {
            int[] b = FieldLogic.box(tile.radius(), tile.offset());
            state.box = new AABB(b[0], b[1], b[2], b[3] + 1, b[4] + 1, b[5] + 1).deflate(0.01);
        }
        state.arcs = null;
        long[] targets = tile.targets();
        if (tile.showArcs() && targets.length > 0 && targets.length <= ARC_LIMIT) {
            int segs = 4;
            state.arcs = new float[targets.length * segs * 6];
            state.arcAlpha = new int[targets.length];
            float sx = 0.5F, sy = (float) FieldCrystalModel.CRYSTAL_Y, sz = 0.5F;
            for (int t = 0; t < targets.length; t++) {
                BlockPos p = BlockPos.of(targets[t]);
                float ex = p.getX() - pos.getX() + 0.5F, ey = p.getY() - pos.getY() + 0.5F, ez = p.getZ() - pos.getZ() + 0.5F;
                // New jitter four times a second; cheap flicker without per-frame noise.
                Random r = new Random(targets[t] * 31 + (long) (time / 5));
                float px = sx, py = sy, pz = sz;
                for (int s = 1; s <= segs; s++) {
                    float f = s / (float) segs, j = s == segs ? 0 : 0.18F;
                    float nx = sx + (ex - sx) * f + (r.nextFloat() - 0.5F) * j, ny = sy + (ey - sy) * f + (r.nextFloat() - 0.5F) * j,
                            nz = sz + (ez - sz) * f + (r.nextFloat() - 0.5F) * j;
                    int o = (t * segs + s - 1) * 6;
                    state.arcs[o] = px; state.arcs[o + 1] = py; state.arcs[o + 2] = pz;
                    state.arcs[o + 3] = nx; state.arcs[o + 4] = ny; state.arcs[o + 5] = nz;
                    px = nx; py = ny; pz = nz;
                }
                state.arcAlpha[t] = (int) (150 + 100 * Math.abs(Math.sin(time * 0.3 + t)));
            }
        }
    }

    @Override
    public void submit(State state, PoseStack poseStack, SubmitNodeCollector collector, CameraRenderState camera) {
        if (state.geometry != null) state.geometry.submit(poseStack, collector);
        AABB box = state.box;
        if (box != null) {
            collector.submitCustomGeometry(poseStack, RenderTypes.lines(), (pose, vc) ->
                    net.minecraft.world.phys.shapes.Shapes.create(box).forAllEdges((x1, y1, z1, x2, y2, z2) ->
                            line(vc, pose, (float) x1, (float) y1, (float) z1, (float) x2, (float) y2, (float) z2, 0xFF2FD6C8, 2.5F)));
        }
        float[] arcs = state.arcs;
        if (arcs != null) {
            int[] alpha = state.arcAlpha;
            int perTarget = arcs.length / alpha.length;
            collector.submitCustomGeometry(poseStack, RenderTypes.lines(), (pose, vc) -> {
                for (int o = 0; o < arcs.length; o += 6) {
                    int colour = alpha[o / perTarget] << 24 | 0x5FF3E6;
                    line(vc, pose, arcs[o], arcs[o + 1], arcs[o + 2], arcs[o + 3], arcs[o + 4], arcs[o + 5], colour, 1.5F);
                }
            });
        }
    }

    private static void line(VertexConsumer vc, PoseStack.Pose pose, float x1, float y1, float z1, float x2, float y2, float z2, int argb, float width) {
        float nx = x2 - x1, ny = y2 - y1, nz = z2 - z1, len = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
        if (len < 1e-4F) return;
        nx /= len; ny /= len; nz /= len;
        vc.addVertex(pose, x1, y1, z1).setColor(argb).setNormal(pose, nx, ny, nz).setLineWidth(width);
        vc.addVertex(pose, x2, y2, z2).setColor(argb).setNormal(pose, nx, ny, nz).setLineWidth(width);
    }

    @Override
    public AABB getRenderBoundingBox(FieldCrystalTile tile) {
        BlockPos p = tile.getBlockPos();
        AABB own = new AABB(p).inflate(0.5);
        if (!tile.showArea() && !tile.showArcs()) return own;
        int[] b = FieldLogic.box(tile.radius(), tile.offset());
        return own.minmax(new AABB(p.getX() + b[0], p.getY() + b[1], p.getZ() + b[2], p.getX() + b[3] + 1, p.getY() + b[4] + 1, p.getZ() + b[5] + 1));
    }
}
