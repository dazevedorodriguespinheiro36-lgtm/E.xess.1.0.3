package com.exess.mod.entity;

import com.exess.mod.Balance;
import com.exess.mod.util.Spots;
import com.exess.mod.world.ExessData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/**
 * Sentinela. Anda em linha reta (frente, tras, esquerda, direita), ate 9 blocos, destruindo o caminho.
 * So ataca quem olhar para ela a menos de 9 blocos. So desaparece quando mata o jogador.
 */
public class RookEntity extends ChessEntity {
    private boolean capturing = false;

    public RookEntity(EntityType<? extends RookEntity> type, Level level) {
        super(type, level);
    }

    @Override
    protected int maxLifeTicks() {
        return Integer.MAX_VALUE;
    }

    @Override
    protected String spawnSound() {
        return "minecraft:block.anvil.land";
    }

    @Override
    protected float spawnPitch() {
        return 0.5F;
    }

    @Override
    public void tick() {
        super.tick();
        if (this.level().isClientSide) {
            return;
        }
        Player t = nearestPlayer(160.0D);
        if (t == null) {
            return;
        }
        double dist = Math.sqrt(this.distanceToSqr(t));

        if (capturing) {
            if (!t.isCreative() && (dist < 2.4D || this.getBoundingBox().inflate(0.5D).intersects(t.getBoundingBox()))) {
                killAndLeave(t);
                return;
            }
            if (!isMoving()) {
                capturing = false;
            }
            return;
        }
        if (isMoving()) {
            return;
        }
        if (!t.isCreative() && dist <= Balance.ROOK_LOOK_RANGE && isLookedAtBy(t)) {
            capturing = true;
            startMove(t.position(), 8, 0.3F, true, "minecraft:entity.enderman.stare");
        } else if (this.tickCount % Balance.ROOK_MOVE_INTERVAL == 0) {
            step(t);
        }
    }

    private void killAndLeave(Player t) {
        killPlayer(t);
        playNamed("minecraft:entity.generic.explode", 1.0F, 0.5F);
        ServerLevel sl = (ServerLevel) this.level();
        ExessData d = ExessData.get(sl);
        d.setTimer("rook_cool", sl.getGameTime() + Balance.ROOK_COOLDOWN);
        this.discard();
    }

    /** Um lance de torre em direcao ao jogador. */
    private void step(Player t) {
        double dx = t.getX() - this.getX();
        double dz = t.getZ() - this.getZ();
        int sx = 0;
        int sz = 0;
        double dist;
        if (Math.abs(dx) >= Math.abs(dz)) {
            sx = (int) Math.signum(dx);
            dist = Math.abs(dx);
        } else {
            sz = (int) Math.signum(dz);
            dist = Math.abs(dz);
        }
        if (dist < 1.5D) {
            return;
        }
        int len = (int) Math.min(Balance.ROOK_MOVE_MAX, Math.max(1.0D, Math.floor(dist) - 1.0D));
        Vec3 dest = new Vec3(this.getX() + sx * len, this.getY(), this.getZ() + sz * len);
        startMove(dest, 10, 0.2F, true, "minecraft:block.grindstone.use");
    }

    @Override
    protected void onMoveEnd() {
        Integer y = Spots.findStandY(this.level(), Mth.floor(this.getX()), Mth.floor(this.getZ()),
                this.blockPosition().getY(), 3);
        if (y != null) {
            this.setPos(this.getX(), y, this.getZ());
        }
    }
}
