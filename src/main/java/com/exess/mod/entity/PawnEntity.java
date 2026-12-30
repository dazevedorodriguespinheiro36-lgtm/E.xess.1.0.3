package com.exess.mod.entity;

import com.exess.mod.Balance;
import com.exess.mod.world.ExessData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;

/**
 * Iniciador. Fica parado. Quem olhar para ele fica no escuro por 5 segundos;
 * no meio da cegueira ele some e um evento (a Rainha) e marcado para daqui a um tempo.
 */
public class PawnEntity extends ChessEntity {
    private boolean triggered = false;
    private int vanishAt = -1;

    public PawnEntity(EntityType<? extends PawnEntity> type, Level level) {
        super(type, level);
    }

    @Override
    protected int maxLifeTicks() {
        return Balance.PAWN_LIFETIME;
    }

    @Override
    protected String spawnSound() {
        return "minecraft:block.wooden_door.open";
    }

    @Override
    protected float spawnPitch() {
        return 0.6F;
    }

    @Override
    public void tick() {
        super.tick();
        if (this.level().isClientSide) {
            return;
        }
        if (vanishAt > 0) {
            if (this.tickCount >= vanishAt) {
                this.discard();
            }
            return;
        }
        if (triggered || this.tickCount < 20 || this.tickCount % 5 != 0) {
            return;
        }
        ServerLevel sl = (ServerLevel) this.level();
        double r2 = Balance.PAWN_LOOK_RANGE * Balance.PAWN_LOOK_RANGE;
        for (ServerPlayer p : sl.players()) {
            if (!p.isSpectator() && this.distanceToSqr(p) < r2 && isLookedAtBy(p)) {
                trigger(sl, p);
                break;
            }
        }
    }

    private void trigger(ServerLevel sl, ServerPlayer p) {
        triggered = true;
        vanishAt = this.tickCount + Balance.PAWN_VANISH_AFTER;
        p.addEffect(new MobEffectInstance(MobEffects.BLINDNESS, Balance.PAWN_BLIND_TICKS, 0, false, false));
        playNamed("minecraft:block.stone.place", 1.5F, 0.5F);
        ExessData d = ExessData.get(sl);
        d.queenAt = sl.getGameTime() + Balance.QUEEN_WAIT_TICKS + this.random.nextInt(Balance.QUEEN_WAIT_RANDOM);
        d.queenTarget = p.getUUID();
        d.setDirty();
    }
}
