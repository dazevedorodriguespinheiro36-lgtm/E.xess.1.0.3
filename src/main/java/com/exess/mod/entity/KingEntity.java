package com.exess.mod.entity;

import com.exess.mod.Balance;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;

/**
 * Silhueta do Rei: aparece do lado de fora de uma janela, parada e em silencio.
 * Se o jogador sair de casa para investigar (ou chegar perto demais), ela desaparece.
 */
public class KingEntity extends ChessEntity {

    public KingEntity(EntityType<? extends KingEntity> type, Level level) {
        super(type, level);
    }

    @Override
    protected int maxLifeTicks() {
        return Balance.KING_LIFETIME;
    }

    @Override
    protected String spawnSound() {
        return "minecraft:block.stone.place";
    }

    /** Sem som nenhum. */
    @Override
    protected void onSpawnSound() {
    }

    @Override
    public void tick() {
        super.tick();
        if (this.level().isClientSide || this.tickCount < 40 || this.tickCount % 10 != 0) {
            return;
        }
        ServerLevel sl = (ServerLevel) this.level();
        Player t = nearestPlayer(48.0D);
        if (t == null) {
            if (this.tickCount > 200) {
                this.discard();
            }
            return;
        }
        if (sl.canSeeSky(t.blockPosition()) || this.distanceToSqr(t) < 2.5D * 2.5D) {
            this.discard();
        }
    }
}
