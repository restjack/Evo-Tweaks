package dev.restjack.evotweaks.mixin;

import guideme.indices.ItemIndex;
import guideme.internal.GuideRegistry;
import guideme.internal.MutableGuide;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

/**
 * Fixes the GuideME "Hold [G] to open guide" tooltip line flickering on and off.
 *
 * GuideME decides which item the hint belongs to once per client tick, using the FIRST
 * ItemTooltipEvent of that tick. Other mods build tooltips for items that are not hovered
 * (Item Borders asks Prism for a border colour, which calls getTooltipLines for inventory and
 * hotbar items whenever its colour cache misses). When such an item wins the tick and has no
 * guide page, GuideME clears its page list and the hovered item's tooltip loses the line until
 * the next tick: the line blinks and the tooltip jumps between two heights.
 *
 * Fix: tooltips of items that have no guide page are ignored by GuideME entirely. They never
 * showed the line anyway; now they also cannot steal the per-tick update from the hovered item.
 */
@Pseudo
@Mixin(targets = "guideme.internal.hotkey.OpenGuideHotkey", remap = false)
public abstract class OpenGuideHotkeyMixin {

    @Inject(method = "handleTooltip", at = @At("HEAD"), cancellable = true, remap = false)
    private static void evotweaks$ignoreItemsWithoutGuide(ItemStack stack, TooltipFlag flag, List<Component> lines, CallbackInfo ci) {
        if (!evotweaks$hasGuidePage(stack)) {
            ci.cancel();
        }
    }

    // ponytail: same lookup GuideME's own update() does (a hash lookup per guide), run per tooltip event.
    private static boolean evotweaks$hasGuidePage(ItemStack stack) {
        Identifier id = stack.typeHolder().unwrapKey().map(ResourceKey::identifier).orElse(null);
        if (id == null) {
            return false;
        }
        for (MutableGuide guide : GuideRegistry.getAll()) {
            if (guide.isAvailableToOpenHotkey() && guide.getIndex(ItemIndex.class).get(id) != null) {
                return true;
            }
        }
        return false;
    }
}
