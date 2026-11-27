package dev.restjack.evotweaks.fieldcrystal.client;

import com.brandon3055.brandonscore.api.TimeKeeper;
import com.brandon3055.brandonscore.client.render.ExtractedModel;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.special.SpecialModelRenderer;
import net.minecraft.world.item.ItemStack;
import org.joml.Vector3fc;

import java.util.function.Consumer;

/**
 * Item layer that draws the same socket crystal and steel ring as the block entity renderer. The item JSON is a
 * composite of the slab block model plus this, so the item and JEI icon match the placed block.
 * Same extraction pattern as DE's DESpecialItemRenderers (geometry frozen at extraction, light applied at submit).
 */
public record FieldCrystalItemRenderer(FieldCrystalModel model, int tier) implements SpecialModelRenderer<ExtractedModel> {

    public record Unbaked(int tier) implements SpecialModelRenderer.Unbaked<ExtractedModel> {
        public static final MapCodec<Unbaked> MAP_CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
                Codec.intRange(0, 3).fieldOf("tier").forGetter(Unbaked::tier)).apply(i, Unbaked::new));

        @Override
        public MapCodec<Unbaked> type() {
            return MAP_CODEC;
        }

        @Override
        public SpecialModelRenderer<ExtractedModel> bake(SpecialModelRenderer.BakingContext context) {
            return new FieldCrystalItemRenderer(new FieldCrystalModel(true), tier);
        }
    }

    @Override
    public ExtractedModel extractArgument(ItemStack stack) {
        ExtractedModel.Capture capture = new ExtractedModel.Capture();
        model.emit(capture, tier, TimeKeeper.getClientTick(), 0);
        return capture.finish();
    }

    @Override
    public void submit(ExtractedModel geometry, PoseStack pose, SubmitNodeCollector collector, int light, int overlay, boolean hasFoil, int outlineColor) {
        if (geometry != null) geometry.submit(pose, collector); // everything in it is full-bright already
    }

    @Override
    public void getExtents(Consumer<Vector3fc> output) {
        FieldCrystalModel.extents(output);
    }
}
