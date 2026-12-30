package com.exess.mod.entity;

import com.exess.mod.Balance;
import com.exess.mod.ModEffects;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.registries.ForgeRegistries;

/**
 * Assassina. Anda como rainha do xadrez (8 direcoes, ate 9 blocos), escurece o ceu,
 * vira o chao em tabuleiro, mata as arvores e nao deixa ninguem dormir.
 * Quem chegar perto demais morre na hora.
 */
public class QueenEntity extends ChessEntity {

    public QueenEntity(EntityType<? extends QueenEntity> type, Level level) {
        super(type, level);
    }

    @Override
    protected int maxLifeTicks() {
        return Balance.QUEEN_LIFETIME;
    }

    @Override
    protected String spawnSound() {
        return "minecraft:entity.warden.heartbeat";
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
        ServerLevel sl = (ServerLevel) this.level();

        if (this.tickCount == 1) {
            sl.setWeatherParameters(0, 2400, true, true);
        }

        Player t = nearestPlayer(96.0D);
        if (t != null) {
            double r = Balance.QUEEN_KILL_RADIUS;
            if (!t.isCreative() && this.distanceToSqr(t) < r * r) {
                killPlayer(t);
                playNamed("minecraft:entity.generic.explode", 1.0F, 0.6F);
            }
            if (!isMoving() && this.tickCount % Balance.QUEEN_MOVE_INTERVAL == 0) {
                Vec3 m = bestMove(QUEEN_DIRS, Balance.QUEEN_MOVE_MAX, t.position(), 4.5D, true);
                if (m != null) {
                    startMove(m, 10, 0.5F, false, "minecraft:entity.enderman.teleport");
                }
            }
        }
        if (this.tickCount % 10 == 0) {
            corruptWorld(sl);
        }
        if (this.tickCount % 20 == 0) {
            affectPlayers(sl);
        }
    }

    private void affectPlayers(ServerLevel sl) {
        SoundEvent cave = ForgeRegistries.SOUND_EVENTS.getValue(new ResourceLocation("minecraft:ambient.cave"));
        for (ServerPlayer pl : sl.players()) {
            if (pl.isSpectator() || this.distanceToSqr(pl) > 64.0D * 64.0D) {
                continue;
            }
            pl.addEffect(new MobEffectInstance(ModEffects.NIGHTMARE.get(), 100, 0, false, false, false));
            if (pl.isSleeping()) {
                pl.stopSleepInBed(true, true);
                pl.displayClientMessage(Component.literal("Voce nao consegue dormir."), true);
            }
            if (cave != null && !com.exess.mod.ServerEvents.silent(sl) && this.random.nextInt(8) == 0) {
                sl.playSound(null, pl.blockPosition(), cave, SoundSource.AMBIENT, 1.2F,
                        0.5F + this.random.nextFloat() * 0.5F);
            }
        }
    }

    private void corruptWorld(ServerLevel sl) {
        BlockPos c = this.blockPosition();
        for (int i = 0; i < 14; i++) {
            int x = c.getX() + this.random.nextInt(41) - 20;
            int z = c.getZ() + this.random.nextInt(41) - 20;
            BlockPos col = new BlockPos(x, 0, z);
            if (!sl.hasChunkAt(col)) {
                continue;
            }
            BlockPos ground = sl.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, col).below();
            BlockState gs = sl.getBlockState(ground);
            if (gs.is(Blocks.GRASS_BLOCK) || gs.is(BlockTags.DIRT) || gs.is(BlockTags.SAND)
                    || gs.is(BlockTags.BASE_STONE_OVERWORLD)) {
                boolean dark = ((ground.getX() + ground.getZ()) & 1) == 0;
                sl.setBlock(ground, (dark ? Blocks.POLISHED_BLACKSTONE : Blocks.CALCITE).defaultBlockState(), 3);
            }
        }
        for (int i = 0; i < 30; i++) {
            int x = c.getX() + this.random.nextInt(41) - 20;
            int z = c.getZ() + this.random.nextInt(41) - 20;
            int y = c.getY() - 4 + this.random.nextInt(26);
            BlockPos p = new BlockPos(x, y, z);
            if (!sl.hasChunkAt(p)) {
                continue;
            }
            BlockState s = sl.getBlockState(p);
            if (s.is(BlockTags.LEAVES)) {
                sl.setBlock(p, Blocks.AIR.defaultBlockState(), 3);
            } else if (s.is(BlockTags.LOGS)) {
                sl.setBlock(p, Blocks.BLACKSTONE.defaultBlockState(), 3);
            }
        }
    }
}
