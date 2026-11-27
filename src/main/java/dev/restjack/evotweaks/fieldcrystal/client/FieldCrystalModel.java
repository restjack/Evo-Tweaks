package dev.restjack.evotweaks.fieldcrystal.client;

import codechicken.lib.colour.Colour;
import codechicken.lib.math.MathHelper;
import codechicken.lib.render.CCModel;
import codechicken.lib.render.CCRenderState;
import codechicken.lib.render.model.OBJParser;
import codechicken.lib.vec.Matrix4;
import codechicken.lib.vec.Vector3;
import com.brandon3055.draconicevolution.DraconicEvolution;
import com.brandon3055.draconicevolution.client.DEShaders;
import com.brandon3055.draconicevolution.client.render.DEModelEmission;
import com.brandon3055.draconicevolution.client.render.tile.RenderTileEnergyCrystal;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.Identifier;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.util.function.Consumer;

/**
 * The "Socket" look (restjack's pick, 2026-11-27): a teal half crystal (DE's I/O crystal OBJ and shader) growing out of the
 * socket on top of the slab, with one floating steel ring like the Fusion Conductor's. Tier lives in the block model
 * (strip colour + pips). Drawn in block space (0..1); shared by the block entity renderer and the item renderer.
 */
public final class FieldCrystalModel {
    /** Teal shader colours per tier, a little brighter each tier. */
    private static final float[][] CRYSTAL = {{0F, 0.45F, 0.42F}, {0F, 0.55F, 0.52F}, {0F, 0.62F, 0.58F}, {0.04F, 0.72F, 0.66F}};

    private static final RenderType FALLBACK = RenderTypes.entityTranslucent(Identifier.fromNamespaceAndPath(DraconicEvolution.MODID, "textures/models/crystal_no_shader.png"));
    /** Same steel as the Fusion Conductor ring. */
    private static final RenderType STEEL = RenderTypes.entitySolid(Identifier.withDefaultNamespace("textures/block/iron_block.png"));
    private static final int FULL_BRIGHT = 0xF000F0;

    /** Top of the slab (block model is 5/16 high); the crystal grows from here. */
    private static final double SOCKET_Y = 5 / 16D;
    private static final double CRYSTAL_SCALE = 0.55;
    /** Middle of the crystal, where power arcs start. */
    public static final double CRYSTAL_Y = SOCKET_Y + 0.84 * CRYSTAL_SCALE / 2;

    private final CCModel crystal;

    public FieldCrystalModel(boolean backfaced) {
        CCModel half = new OBJParser(Identifier.fromNamespaceAndPath(DraconicEvolution.MODID, "models/block/crystal_half.obj")).quads().ignoreMtl().parse().get("Crystal");
        crystal = backfaced ? half.backfacedCopy() : half;
    }

    /**
     * @param time     animation time in ticks (client ticks + partial)
     * @param distance 0 = near (shader), 1 = far (plain texture fallback), like DE's crystal renderer
     */
    public void emit(MultiBufferSource buffers, int tier, float time, float distance) {
        CCRenderState ccrs = CCRenderState.instance();
        ccrs.reset();
        ccrs.brightness = 240;
        ccrs.overlay = OverlayTexture.NO_OVERLAY;
        ccrs.baseColour = 0xFFFFFFFF;
        Matrix4 mat = new Matrix4(new PoseStack());
        mat.translate(0.5, SOCKET_Y - 0.005, 0.5);
        mat.rotate(180 * MathHelper.torad, new Vector3(1, 0, 0));
        mat.scale(-CRYSTAL_SCALE);
        mat.rotate(time / 400F, new Vector3(0, 1, 0)); // DE's I/O crystal speed
        float[] c = CRYSTAL[tier];
        if (distance < 1) {
            DEShaders.ENERGY_CRYSTAL.setMipmap(distance);
            DEShaders.ENERGY_CRYSTAL.setColour(c[0], c[1], c[2]);
            ccrs.bind(RenderTileEnergyCrystal.crystalType, buffers);
        } else {
            ccrs.baseColour = Colour.packRGBA(c[0] * 1.4F, c[1] * 1.4F, c[2] * 1.4F, 1F);
            ccrs.bind(FALLBACK, buffers);
        }
        DEModelEmission.render(crystal, ccrs, mat);
        ccrs.baseColour = -1;

        float y = (float) (CRYSTAL_Y + 0.03 + Math.sin(time * 0.045) * 0.03);
        Matrix4f m = new Matrix4f().translate(0.5F, y, 0.5F).rotateY(time * 0.025F).rotateX(0.3F);
        ring(buffers.getBuffer(STEEL), m, 0.26F, 0.03F, 0.02F);
    }

    /** Flat steel band (outer radius r, width w, half height h), 24 segments, all four sides. */
    private static void ring(VertexConsumer vc, Matrix4f m, float r, float w, float h) {
        int seg = 24;
        float ri = r - w;
        for (int i = 0; i < seg; i++) {
            double a0 = i * Math.PI * 2 / seg, a1 = a0 + Math.PI * 2 / seg;
            float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0), c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);
            float cm = (float) Math.cos((a0 + a1) / 2), sm = (float) Math.sin((a0 + a1) / 2);
            // top, bottom, outer, inner
            face(vc, m, 0, 1, 0, c0 * r, h, s0 * r, c1 * r, h, s1 * r, c1 * ri, h, s1 * ri, c0 * ri, h, s0 * ri);
            face(vc, m, 0, -1, 0, c0 * ri, -h, s0 * ri, c1 * ri, -h, s1 * ri, c1 * r, -h, s1 * r, c0 * r, -h, s0 * r);
            face(vc, m, cm, 0, sm, c0 * r, h, s0 * r, c0 * r, -h, s0 * r, c1 * r, -h, s1 * r, c1 * r, h, s1 * r);
            face(vc, m, -cm, 0, -sm, c1 * ri, h, s1 * ri, c1 * ri, -h, s1 * ri, c0 * ri, -h, s0 * ri, c0 * ri, h, s0 * ri);
        }
    }

    /** One quad, drawn both ways round so winding never hides it. */
    private static void face(VertexConsumer vc, Matrix4f m, float nx, float ny, float nz, float... p) {
        Vector3f n = m.transformDirection(nx, ny, nz, new Vector3f()).normalize();
        Vector3f[] v = new Vector3f[4];
        for (int i = 0; i < 4; i++) v[i] = m.transformPosition(p[i * 3], p[i * 3 + 1], p[i * 3 + 2], new Vector3f());
        float[][] uv = {{0, 0}, {0, 1}, {1, 1}, {1, 0}};
        for (int i = 0; i < 4; i++) steel(vc, v[i], uv[i], n, 1);
        for (int i = 3; i >= 0; i--) steel(vc, v[i], uv[i], n, -1);
    }

    private static void steel(VertexConsumer vc, Vector3f p, float[] uv, Vector3f n, float sign) {
        vc.addVertex(p.x, p.y, p.z).setColor(-1).setUv(uv[0], uv[1]).setOverlay(OverlayTexture.NO_OVERLAY).setLight(FULL_BRIGHT)
                .setNormal(n.x * sign, n.y * sign, n.z * sign);
    }

    /** Bounds of everything emit() can draw, for the item renderer. */
    public static void extents(Consumer<org.joml.Vector3fc> out) {
        for (float x : new float[]{0F, 1F})
            for (float z : new float[]{0F, 1F})
                for (float y : new float[]{0F, 0.85F})
                    out.accept(new Vector3f(x, y, z));
    }
}
