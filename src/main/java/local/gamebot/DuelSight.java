package local.gamebot;

import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.RaycastContext;

/** Samples a visible player's hitbox and the current crosshair ray. */
public final class DuelSight {
    private DuelSight() {}

    public static DuelAim.Sample sample(PlayerEntity player, LivingEntity target) {
        return sample(player, target, 0, 0);
    }

    public static DuelAim.Sample sample(PlayerEntity player, LivingEntity target, double leadX, double leadZ) {
        var eye = player.getEyePos();
        var box = target.getBoundingBox().expand(target.getTargetingMargin());
        var center = box.getCenter().add(leadX, 0, leadZ).subtract(eye);
        float yaw = MathHelper.wrapDegrees((float) Math.toDegrees(Math.atan2(center.z, center.x)) - 90 - player.getYaw());
        float pitch = (float) -Math.toDegrees(Math.atan2(center.y, Math.hypot(center.x, center.z))) - player.getPitch();
        var end = eye.add(player.getRotationVec(1).multiply(24));
        var hit = box.raycast(eye, end);
        boolean aimed = box.contains(eye);
        if (!aimed && hit.isPresent()) {
            var block = player.getEntityWorld().raycast(new RaycastContext(eye, end,
                RaycastContext.ShapeType.OUTLINE, RaycastContext.FluidHandling.NONE, player));
            aimed = block.getType() == HitResult.Type.MISS || eye.distanceTo(block.getPos()) >= eye.distanceTo(hit.get());
        }
        return new DuelAim.Sample(yaw, pitch, aimed);
    }
}
