package dev.restjack.evotweaks.fieldcrystal.client;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static dev.restjack.evotweaks.EvoTweaks.MODID;

/**
 * "Where is that machine?": a pulsing teal box around a block, drawn through walls, plus a line from the Field Crystal
 * to it, for 10 s or until toggled off. Same approach as Draconic's Core Monitor highlight (MonitorHighlight, eli.8),
 * copied rather than called so we do not depend on a class only our DE fork has. Client only.
 */
final class FieldHighlight {
    private static final int DURATION = 20 * 10;
    private static final int RGB = 0x40F0E0;

    private static final RenderPipeline FILL_PIPELINE = RenderPipeline.builder(RenderPipelines.DEBUG_FILLED_SNIPPET)
            .withLocation(Identifier.fromNamespaceAndPath(MODID, "pipeline/field_highlight_fill"))
            .withVertexFormat(DefaultVertexFormat.POSITION_COLOR, VertexFormat.Mode.QUADS)
            .withCull(false).withDepthStencilState(Optional.empty()).build();
    private static final RenderPipeline LINE_PIPELINE = RenderPipeline.builder(RenderPipelines.LINES_SNIPPET)
            .withLocation(Identifier.fromNamespaceAndPath(MODID, "pipeline/field_highlight_lines"))
            .withDepthStencilState(Optional.empty()).build();
    private static final RenderType FILL = RenderType.create("evotweaks_field_highlight_fill", RenderSetup.builder(FILL_PIPELINE).createRenderSetup());
    private static final RenderType LINES = RenderType.create("evotweaks_field_highlight_lines", RenderSetup.builder(LINE_PIPELINE).createRenderSetup());

    private record Mark(String dim, BlockPos from, BlockPos pos, long until) {}

    private static final List<Mark> MARKS = new ArrayList<>();

    private FieldHighlight() {}

    private static long now() {
        var level = Minecraft.getInstance().level;
        return level == null ? 0 : level.getGameTime();
    }

    private static String dim() {
        var level = Minecraft.getInstance().level;
        return level == null ? "" : level.dimension().identifier().toString();
    }

    static boolean isOn(BlockPos pos) {
        long t = now();
        String d = dim();
        return MARKS.stream().anyMatch(m -> m.pos.equals(pos) && m.dim.equals(d) && m.until > t);
    }

    /** Turns the highlight on (10 s) or off. Returns true if it is now on. */
    static boolean toggle(BlockPos crystal, BlockPos pos) {
        String d = dim();
        if (isOn(pos)) {
            MARKS.removeIf(m -> m.pos.equals(pos) && m.dim.equals(d));
            return false;
        }
        MARKS.add(new Mark(d, crystal.immutable(), pos.immutable(), now() + DURATION));
        return true;
    }

    static void render(RenderLevelStageEvent.AfterTranslucentParticles event) {
        var mc = Minecraft.getInstance();
        if (mc.level == null || MARKS.isEmpty()) return;
        long t = now();
        MARKS.removeIf(m -> m.until <= t);
        String d = dim();
        PoseStack pose = event.getPoseStack();
        float partialTicks = mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        Vec3 cam = mc.gameRenderer.getMainCamera().position();
        MultiBufferSource.BufferSource source = mc.renderBuffers().bufferSource();
        float pulse = 0.6F + 0.4F * (float) Math.sin((t + partialTicks) * Math.PI / 15); // 1.5 s
        for (Mark m : MARKS) {
            if (!m.dim.equals(d)) continue;
            int line = ((int) (0xFF * pulse) << 24) | RGB;
            pose.pushPose();
            pose.translate(m.pos.getX() - cam.x, m.pos.getY() - cam.y, m.pos.getZ() - cam.z);
            float a = -0.03F, b = 1.03F;
            box(source.getBuffer(FILL), pose.last(), a, b, ((int) (0x40 * pulse) << 24) | RGB);
            source.endBatch(FILL);
            VertexConsumer vc = source.getBuffer(LINES);
            edges(vc, pose.last(), a, b, line);
            // crystal (its gem sits at y + 0.62) to the machine's centre
            line(vc, pose.last(), m.from.getX() - m.pos.getX() + 0.5F, m.from.getY() - m.pos.getY() + 0.62F,
                    m.from.getZ() - m.pos.getZ() + 0.5F, 0.5F, 0.5F, 0.5F, (0x90 << 24) | RGB);
            source.endBatch(LINES);
            pose.popPose();
        }
    }

    private static void box(VertexConsumer vc, PoseStack.Pose p, float a, float b, int c) {
        float[][][] faces = {
                {{a, a, a}, {b, a, a}, {b, a, b}, {a, a, b}}, {{a, b, a}, {a, b, b}, {b, b, b}, {b, b, a}},
                {{a, a, a}, {a, b, a}, {b, b, a}, {b, a, a}}, {{a, a, b}, {b, a, b}, {b, b, b}, {a, b, b}},
                {{a, a, a}, {a, a, b}, {a, b, b}, {a, b, a}}, {{b, a, a}, {b, b, a}, {b, b, b}, {b, a, b}}};
        for (float[][] f : faces) for (float[] v : f) vc.addVertex(p, v[0], v[1], v[2]).setColor(c);
    }

    private static void edges(VertexConsumer vc, PoseStack.Pose p, float a, float b, int c) {
        float[] s = {a, b};
        for (float y : s) for (float z : s) line(vc, p, a, y, z, b, y, z, c);
        for (float x : s) for (float z : s) line(vc, p, x, a, z, x, b, z, c);
        for (float x : s) for (float y : s) line(vc, p, x, y, a, x, y, b, c);
    }

    private static void line(VertexConsumer vc, PoseStack.Pose p, float x0, float y0, float z0, float x1, float y1, float z1, int c) {
        float nx = x1 - x0, ny = y1 - y0, nz = z1 - z0, len = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
        if (len < 1.0E-4F) return;
        nx /= len; ny /= len; nz /= len;
        vc.addVertex(p, x0, y0, z0).setColor(c).setNormal(p, nx, ny, nz).setLineWidth(3F);
        vc.addVertex(p, x1, y1, z1).setColor(c).setNormal(p, nx, ny, nz).setLineWidth(3F);
    }
}
