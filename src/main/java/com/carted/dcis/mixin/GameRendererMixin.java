package com.carted.dcis.mixin;

import com.carted.dcis.DcisClientMod;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRenderer.class)
public class GameRendererMixin {
    @Inject(method = "bobHurt", at = @At("TAIL"), require = 0)
    private void dcis$applyChaosCameraRoll(PoseStack poseStack, float partialTick, CallbackInfo ci) {
        if (DcisClientMod.chaos.isFlipped()) {
            poseStack.mulPose(Axis.ZP.rotationDegrees(180.0f));
        } else if (DcisClientMod.chaos.isDrunk()) {
            float sway = (float) Math.sin(System.currentTimeMillis() / 260.0) * 16.0f;
            poseStack.mulPose(Axis.ZP.rotationDegrees(sway));
        }
    }
}
