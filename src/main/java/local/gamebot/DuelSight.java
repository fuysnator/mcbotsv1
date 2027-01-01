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
        // Optimal Aim uses the point on the hitbox closest to the observer's eye.
        // Use the physical box for scoring, and a projected box for look guidance.
        var physical = target.getBoundingBox();
        var projected = closest(eye, physical.offset(leadX, 0, leadZ)).subtract(eye);
        float[] guidance = angles(player, projected);
        float[] assist = angles(player, closest(eye, physical).subtract(eye));
        double error = optimalError(player, target);
        var end = eye.add(player.getRotationVec(1).multiply(24));
        var hit = box.raycast(eye, end);
        boolean aimed = box.contains(eye);
        if (!aimed && hit.isPresent()) {
            var block = player.getEntityWorld().raycast(new RaycastContext(eye, end,
                RaycastContext.ShapeType.OUTLINE, RaycastContext.FluidHandling.NONE, player));
            aimed = block.getType() == HitResult.Type.MISS || eye.distanceTo(block.getPos()) >= eye.distanceTo(hit.get());
        }
        return new DuelAim.Sample(guidance[0], guidance[1], aimed, error, assist[0], assist[1]);
    }

    private static float[] angles(PlayerEntity player, net.minecraft.util.math.Vec3d toward) {
        if (toward.lengthSquared() < 1e-12) return new float[] {0, 0};
        double horizontal = Math.hypot(toward.x, toward.z);
        float yaw = horizontal < 1e-6 ? 0 : MathHelper.wrapDegrees(
            (float) Math.toDegrees(Math.atan2(toward.z, toward.x)) - 90 - player.getYaw());
        float pitch = (float) -Math.toDegrees(Math.atan2(toward.y, horizontal)) - player.getPitch();
        return new float[] {yaw, pitch};
    }

    public static double optimalError(PlayerEntity player, LivingEntity target) {
        var eye = player.getEyePos();
        var toward = closest(eye, target.getBoundingBox()).subtract(eye);
        if (toward.lengthSquared() < 1e-12) return 0;
        double dot = player.getRotationVec(1).dotProduct(toward.normalize());
        return Math.toDegrees(Math.acos(MathHelper.clamp(dot, -1, 1)));
    }

    private static net.minecraft.util.math.Vec3d closest(net.minecraft.util.math.Vec3d eye,
                                                        net.minecraft.util.math.Box box) {
        return new net.minecraft.util.math.Vec3d(MathHelper.clamp(eye.x, box.minX, box.maxX),
            MathHelper.clamp(eye.y, box.minY, box.maxY), MathHelper.clamp(eye.z, box.minZ, box.maxZ));
    }
}
