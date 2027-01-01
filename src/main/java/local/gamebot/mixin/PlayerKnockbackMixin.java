package local.gamebot.mixin;

import local.gamebot.ArenaNpc;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.math.Vec3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(PlayerEntity.class)
public abstract class PlayerKnockbackMixin {
    @Redirect(method = "knockbackTarget", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/entity/Entity;setVelocity(Lnet/minecraft/util/math/Vec3d;)V"))
    private void botlearn$keepNpcVelocity(Entity target, Vec3d previousVelocity) {
        // Real players receive the velocity packet on their client. The NPC has no client.
        if (!(target instanceof ArenaNpc)) target.setVelocity(previousVelocity);
    }
}
