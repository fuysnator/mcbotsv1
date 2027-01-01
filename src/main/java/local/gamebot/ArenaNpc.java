package local.gamebot;

import com.mojang.authlib.GameProfile;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.ChunkSectionPos;
import net.minecraft.world.GameMode;

/** A server-owned player entity with normal player damage and movement ticks. */
public final class ArenaNpc extends FakePlayer {
    public ArenaNpc(ServerWorld world, GameProfile profile) {
        super(world, profile);
        changeGameMode(GameMode.SURVIVAL);
    }

    @Override public boolean isInvulnerableTo(ServerWorld world, DamageSource source) {
        return isInvulnerable();
    }

    @Override public void tick() {
        if (timeUntilRegen > 0) timeUntilRegen--;
        playerTick();
        if (!isRemoved() && !ChunkSectionPos.from(this).equals(getWatchedSection()))
            getEntityWorld().getChunkManager().updatePosition(this);
    }

    public void input(TabularAgent.Action action) {
        forwardSpeed = action.forward();
        sidewaysSpeed = -action.strafe();
        setJumping(action.jump());
        boolean sprint = action.sprint() && action.forward() > 0 && canSprintOrFly()
            && !hasBlindnessEffect() && !hasVehicle() && !isSneaking() && !isUsingItem()
            && (!isGliding() || isSubmergedInWater())
            && (!isPartlyTouchingWater() || isSubmergedInWater())
            && (!horizontalCollision || collidedSoftly);
        if (isSprinting() != sprint) setSprinting(sprint);
    }

    public void releaseInput() {
        forwardSpeed = 0;
        sidewaysSpeed = 0;
        setJumping(false);
        if (isSprinting()) setSprinting(false);
    }
}
