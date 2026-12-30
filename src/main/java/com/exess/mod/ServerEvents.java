package com.exess.mod;

import com.exess.mod.entity.BishopEntity;
import com.exess.mod.entity.KingEntity;
import com.exess.mod.entity.KnightEntity;
import com.exess.mod.entity.MittensEntity;
import com.exess.mod.entity.NightmareMittensEntity;
import com.exess.mod.entity.PawnEntity;
import com.exess.mod.entity.QueenEntity;
import com.exess.mod.entity.RookEntity;
import com.exess.mod.util.Spots;
import com.exess.mod.world.ExessData;
import com.exess.mod.world.HoleTask;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseFireBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.ForgeRegistries;

@Mod.EventBusSubscriber(modid = ExessMod.MODID)
public class ServerEvents {
    private static final Map<UUID, Long> JOINED = new HashMap<>();
    private static final Map<UUID, Long> LAST_DIG = new HashMap<>();
    /** A mensagem "Mittens entrou no jogo" sai UMA vez por sessao (nao uma por jogador). */
    private static boolean mittensActive = false;

    private static long silenceUntil = -1L;
    private static long silencePieceAt = -1L;
    private static int lastPieceSound = -1;
    private static final String[] PIECE_SOUNDS = {
            "minecraft:block.wood.step", "minecraft:block.wood.hit", "minecraft:block.wood.place"};

    /** True enquanto o evento de silencio esta rolando (o mod nao toca sons ambientes extras). */
    public static boolean silent(ServerLevel sl) {
        return sl.getGameTime() < silenceUntil;
    }

    // ------------------------------------------------------------ entrada / saida

    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            JOINED.put(sp.getUUID(), sp.serverLevel().getServer().overworld().getGameTime());
            LAST_DIG.remove(sp.getUUID());

            // Cada jogador recebe o proprio Radar e Relogio na primeira vez que entra neste mundo.
            ExessData data = ExessData.get(sp.serverLevel());
            String key = "kit_" + sp.getUUID();
            if (data.timer(key, 0L) == 0L) {
                data.setTimer(key, 1L);
                giveKit(sp);
            }
            if (Balance.SHOW_LOAD_MESSAGE) {
                sp.displayClientMessage(Component.literal("E.xess 1.0.3 ativo").withStyle(ChatFormatting.DARK_GRAY), false);
            }
        }
    }

    /** Depois de morrer e renascer, recebe de novo o que estiver faltando. */
    @SubscribeEvent
    public static void onRespawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            giveKit(sp);
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        JOINED.remove(event.getEntity().getUUID());
        LAST_DIG.remove(event.getEntity().getUUID());
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        JOINED.clear();
        LAST_DIG.clear();
        mittensActive = false;
        silenceUntil = -1L;
        silencePieceAt = -1L;
    }

    private static void giveKit(ServerPlayer p) {
        giveIfMissing(p, ModItems.RADAR.get());
        giveIfMissing(p, ModItems.POCKET_WATCH.get());
    }

    private static void giveIfMissing(ServerPlayer p, Item item) {
        for (ItemStack s : p.getInventory().items) {
            if (s.is(item)) {
                return;
            }
        }
        for (ItemStack s : p.getInventory().offhand) {
            if (s.is(item)) {
                return;
            }
        }
        ItemStack stack = new ItemStack(item);
        if (!p.getInventory().add(stack)) {
            p.drop(stack, false);
        }
    }

    // ------------------------------------------------------------ cavar (a Mittens pode perseguir)

    @SubscribeEvent
    public static void onBreak(BlockEvent.BreakEvent event) {
        if (!(event.getPlayer() instanceof ServerPlayer sp)) {
            return;
        }
        ServerLevel sl = sp.serverLevel();
        if (!sl.canSeeSky(sp.blockPosition())) {
            LAST_DIG.put(sp.getUUID(), sl.getGameTime());
        }
    }

    // ------------------------------------------------------------ loop principal

    @SubscribeEvent
    public static void onLevelTick(TickEvent.LevelTickEvent event) {
        if (event.phase != TickEvent.Phase.END || event.level.isClientSide) {
            return;
        }
        if (!(event.level instanceof ServerLevel sl) || sl.dimension() != Level.OVERWORLD) {
            return;
        }
        HoleTask.tick(sl);
        long now = sl.getGameTime();

        // silencio: um unico som de peca depois de alguns segundos
        if (silencePieceAt >= 0L && now >= silencePieceAt) {
            silencePieceAt = -1L;
            for (ServerPlayer p : sl.players()) {
                if (!p.isSpectator()) {
                    pieceSound(sl, p, sl.random, "minecraft:block.wood.place");
                }
            }
        }
        if (now % Balance.CHECK_INTERVAL != 0) {
            return;
        }
        List<ServerPlayer> players = sl.players().stream().filter(p -> !p.isSpectator()).toList();
        if (players.isEmpty()) {
            return;
        }
        ExessData data = ExessData.get(sl);
        RandomSource r = sl.random;
        long dayTime = sl.getDayTime();
        long day = dayTime / 24000L;
        boolean night = (dayTime % 24000L) >= 13000L;
        ServerPlayer rnd = players.get(r.nextInt(players.size()));

        mittensJoin(sl, players, now);
        mittensEvent(sl, data, players, now, day, r);

        if (night) {
            // Peao
            if (r.nextFloat() < Balance.PAWN_CHANCE && data.queenAt < 0L
                    && !exists(sl, PawnEntity.class) && !exists(sl, QueenEntity.class)) {
                BlockPos pos = Spots.around(sl, rnd, 18, 26, r);
                if (pos != null) {
                    ModEntities.PAWN.get().spawn(sl, pos, MobSpawnType.EVENT);
                }
            }
            // Rainha: evento marcado pelo Peao
            if (data.queenAt >= 0L && now >= data.queenAt && !exists(sl, QueenEntity.class)) {
                ServerPlayer target = rnd;
                for (ServerPlayer p : players) {
                    if (p.getUUID().equals(data.queenTarget)) {
                        target = p;
                    }
                }
                BlockPos pos = Spots.around(sl, target, 20, 28, r);
                if (pos != null) {
                    ModEntities.QUEEN.get().spawn(sl, pos, MobSpawnType.EVENT);
                    data.queenAt = -1L;
                    data.setDirty();
                }
            }
            // Torre: 3 dias + 1 minuto, em cavernas
            if (day >= Balance.ROOK_DAY) {
                long ready = data.timer("rook_ready", -1L);
                if (ready < 0L) {
                    data.setTimer("rook_ready", now + Balance.ROOK_WAIT_TICKS);
                } else if (now >= ready && now >= data.timer("rook_cool", 0L) && !exists(sl, RookEntity.class)) {
                    BlockPos pos = Spots.cave(sl, rnd, 24, 48, r, 3);
                    if (pos != null) {
                        ModEntities.ROOK.get().spawn(sl, pos, MobSpawnType.EVENT);
                    }
                }
            }
            // Bispo: 4 dias
            if (day >= Balance.BISHOP_DAY && now >= data.timer("bishop_cool", 0L)
                    && r.nextFloat() < Balance.BISHOP_CHANCE && !exists(sl, BishopEntity.class)) {
                BlockPos pos = Spots.hidden(sl, rnd, 30, 48, r);
                if (pos != null) {
                    ModEntities.BISHOP.get().spawn(sl, pos, MobSpawnType.EVENT);
                    data.setTimer("bishop_cool", now + Balance.BISHOP_LIFETIME + Balance.BISHOP_COOLDOWN);
                }
            }
            // Cavalo: 5 dias
            if (day >= Balance.KNIGHT_DAY && now >= data.timer("knight_cool", 0L)
                    && r.nextFloat() < Balance.KNIGHT_CHANCE && !exists(sl, KnightEntity.class)) {
                BlockPos pos = Spots.around(sl, rnd, 22, 32, r);
                if (pos != null) {
                    ModEntities.KNIGHT.get().spawn(sl, pos, MobSpawnType.EVENT);
                    data.setTimer("knight_cool", now + Balance.KNIGHT_LIFETIME + Balance.KNIGHT_COOLDOWN);
                }
            }
            // Mittens Nightmare: so observa
            if (now >= data.timer("nightmare_cool", 0L) && r.nextFloat() < Balance.NIGHTMARE_CAT_CHANCE
                    && !exists(sl, NightmareMittensEntity.class)) {
                BlockPos pos = Spots.around(sl, rnd, 20, 35, r);
                if (pos != null) {
                    ModEntities.NIGHTMARE.get().spawn(sl, pos, MobSpawnType.EVENT);
                    data.setTimer("nightmare_cool", now + Balance.NIGHTMARE_CAT_COOLDOWN);
                }
            }
            // Silhueta do Rei do lado de fora da janela
            if (now >= data.timer("king_cool", 0L) && r.nextFloat() < Balance.KING_CHANCE
                    && !exists(sl, KingEntity.class)) {
                BlockPos pos = Spots.kingSpot(sl, rnd, r);
                if (pos != null) {
                    ModEntities.KING.get().spawn(sl, pos, MobSpawnType.EVENT);
                    data.setTimer("king_cool", now + Balance.KING_COOLDOWN);
                }
            }
        }

        scareEvents(sl, data, players, rnd, now, day, night, r);

        // Fase final do Gato (dia 20 em diante): mexe no mundo
        if (data.catActive(sl)) {
            for (ServerPlayer p : players) {
                if (r.nextFloat() < Balance.CAT_EVENT_CHANCE) {
                    catEvent(sl, p, r);
                }
            }
        }
    }

    private static <T extends Entity> boolean exists(ServerLevel sl, Class<T> cls) {
        return !sl.getEntities(EntityTypeTest.forClass(cls), e -> true).isEmpty();
    }

    private static <T extends Entity> int count(ServerLevel sl, Class<T> cls) {
        return sl.getEntities(EntityTypeTest.forClass(cls), e -> true).size();
    }

    // ------------------------------------------------------------ sustos de som

    private static void scareEvents(ServerLevel sl, ExessData data, List<ServerPlayer> players, ServerPlayer rnd,
                                    long now, long day, boolean night, RandomSource r) {
        boolean silent = silent(sl);

        // Evento de silencio
        if (!silent && now >= data.timer("silence_cool", 0L) && r.nextFloat() < Balance.SILENCE_CHANCE) {
            silenceUntil = now + Balance.SILENCE_TICKS;
            silencePieceAt = now + Balance.SILENCE_PIECE_AFTER;
            data.setTimer("silence_cool", now + Balance.SILENCE_COOLDOWN);
            for (ServerPlayer p : players) {
                p.addEffect(new MobEffectInstance(ModEffects.SILENCE.get(), Balance.SILENCE_TICKS, 0, false, false, false));
            }
            return;
        }
        if (silent || !night) {
            return;
        }

        // Som de caverna: UMA vez a cada 2 dias, de noite
        long slot = day / Balance.CAVE_SOUND_EVERY_DAYS;
        if (slot >= 1L && slot > data.timer("cave_slot", 0L) && r.nextFloat() < Balance.CAVE_SOUND_CHANCE) {
            data.setTimer("cave_slot", slot);
            SoundEvent cave = ForgeRegistries.SOUND_EVENTS.getValue(new ResourceLocation("minecraft:ambient.cave"));
            if (cave != null) {
                for (ServerPlayer p : players) {
                    p.playNotifySound(cave, SoundSource.AMBIENT, 1.0F, 0.6F + r.nextFloat() * 0.3F);
                }
            }
        }

        // Som aleatorio de peca de madeira (sem repetir o anterior)
        if (r.nextFloat() < Balance.PIECE_SOUND_CHANCE) {
            int idx;
            do {
                idx = r.nextInt(PIECE_SOUNDS.length);
            } while (idx == lastPieceSound);
            lastPieceSound = idx;
            pieceSound(sl, rnd, r, PIECE_SOUNDS[idx]);
        }

        // Porta abrindo sozinha
        if (now >= data.timer("door_cool", 0L) && r.nextFloat() < Balance.DOOR_CHANCE) {
            if (openDoor(sl, rnd, r)) {
                data.setTimer("door_cool", now + Balance.DOOR_COOLDOWN);
            }
        }
    }

    /** Toca o som a 8-20 blocos do jogador, fora da frente dele. Sem particulas nem entidades. */
    private static void pieceSound(ServerLevel sl, ServerPlayer p, RandomSource r, String id) {
        SoundEvent s = ForgeRegistries.SOUND_EVENTS.getValue(new ResourceLocation(id));
        if (s == null) {
            return;
        }
        Vec3 look = p.getLookAngle();
        for (int i = 0; i < 12; i++) {
            double ang = r.nextDouble() * Math.PI * 2.0;
            double dist = 8.0 + r.nextDouble() * 12.0;
            double dx = Math.cos(ang);
            double dz = Math.sin(ang);
            if (look.x * dx + look.z * dz > 0.3D) {
                continue;
            }
            sl.playSound(null, p.getX() + dx * dist, p.getY(), p.getZ() + dz * dist, s,
                    SoundSource.BLOCKS, 1.0F, 0.75F + r.nextFloat() * 0.3F);
            return;
        }
    }

    private static boolean openDoor(ServerLevel sl, ServerPlayer p, RandomSource r) {
        BlockPos c = p.blockPosition();
        for (int i = 0; i < 160; i++) {
            BlockPos pos = c.offset(r.nextInt(41) - 20, r.nextInt(9) - 4, r.nextInt(41) - 20);
            if (!sl.hasChunkAt(pos) || pos.distSqr(c) < 36.0D) {
                continue;
            }
            BlockState s = sl.getBlockState(pos);
            if (!s.is(BlockTags.WOODEN_DOORS) || s.getValue(DoorBlock.HALF) != DoubleBlockHalf.LOWER
                    || s.getValue(DoorBlock.OPEN)) {
                continue;
            }
            ((DoorBlock) s.getBlock()).setOpen(null, sl, s, pos, true);
            return true;
        }
        return false;
    }

    // ------------------------------------------------------------ Mittens

    /** 1 minuto depois de entrar: "Mittens entrou no jogo" em amarelo, UMA vez. */
    private static void mittensJoin(ServerLevel sl, List<ServerPlayer> players, long now) {
        if (mittensActive) {
            return;
        }
        for (ServerPlayer p : players) {
            Long joined = JOINED.get(p.getUUID());
            if (joined != null && now - joined >= Balance.MITTENS_JOIN_DELAY) {
                mittensActive = true;
                JOINED.clear();
                sl.getServer().getPlayerList().broadcastSystemMessage(
                        Component.literal("Mittens entrou no jogo").withStyle(ChatFormatting.YELLOW), false);
                return;
            }
        }
    }

    /** A cada 5 dias do mundo marca um evento; 50 segundos depois a Mittens aparece (ou a entrada fica vazia). */
    private static void mittensEvent(ServerLevel sl, ExessData data, List<ServerPlayer> players, long now,
                                     long day, RandomSource r) {
        if (!mittensActive) {
            return;
        }
        long block = day / Balance.MITTENS_EVENT_DAYS;
        if (block >= 1L && block > data.timer("mittens_block", 0L)) {
            data.setTimer("mittens_block", block);
            data.setTimer("mittens_at", now + Balance.MITTENS_WAIT_TICKS);
        }
        long at = data.timer("mittens_at", -1L);
        if (at < 0L || now < at) {
            return;
        }
        data.setTimer("mittens_at", -1L);
        if (exists(sl, MittensEntity.class)) {
            return;
        }
        ServerPlayer p = players.get(r.nextInt(players.size()));
        mittensAppear(sl, p, now, r);
    }

    private static void mittensAppear(ServerLevel sl, ServerPlayer p, long now, RandomSource r) {
        // cavando agora: ela aparece atras, no tunel
        Long dig = LAST_DIG.get(p.getUUID());
        if (dig != null && now - dig < Balance.MITTENS_RECENT_DIG_TICKS && !sl.canSeeSky(p.blockPosition())) {
            if (chaseBehind(sl, p)) {
                return;
            }
        }
        int roll = r.nextInt(100);
        BlockPos pos = null;
        if (roll < 35) {
            if (r.nextFloat() < Balance.MITTENS_ENTRANCE_EMPTY) {
                return; // entrada da casa vazia desta vez
            }
            pos = Spots.entrance(sl, p, r);
        } else if (roll < 55) {
            pos = Spots.behindTree(sl, p, r);
        } else if (roll < 65) {
            pos = behindPlayer(sl, p);
        } else if (roll >= 80 && !sl.canSeeSky(p.blockPosition())) {
            pos = Spots.cave(sl, p, 10, 40, r, 2);
        }
        if (pos == null) {
            pos = Spots.around(sl, p, 60, 90, r);
        }
        if (pos != null) {
            ModEntities.MITTENS.get().spawn(sl, pos, MobSpawnType.EVENT);
        }
    }

    /** A Mittens aparece atras do jogador, no tunel, e vai atras dele. */
    private static boolean chaseBehind(ServerLevel sl, ServerPlayer p) {
        Vec3 look = p.getLookAngle();
        double hx = look.x;
        double hz = look.z;
        double len = Math.sqrt(hx * hx + hz * hz);
        if (len < 0.01D) {
            return false;
        }
        hx /= len;
        hz /= len;
        for (int d : new int[]{6, 5, 7, 4}) {
            int x = (int) Math.floor(p.getX() - hx * d);
            int z = (int) Math.floor(p.getZ() - hz * d);
            Integer y = Spots.findStandY(sl, x, z, p.blockPosition().getY(), 2);
            if (y != null) {
                MittensEntity m = ModEntities.MITTENS.get().spawn(sl, new BlockPos(x, y, z), MobSpawnType.EVENT);
                if (m != null) {
                    m.setChase(true);
                    return true;
                }
            }
        }
        return false;
    }

    private static BlockPos behindPlayer(ServerLevel sl, ServerPlayer p) {
        Vec3 look = p.getLookAngle();
        BlockPos pos = BlockPos.containing(p.getX() - look.x * 2.5D, p.getY(), p.getZ() - look.z * 2.5D);
        if (!sl.getBlockState(pos).isAir() || !sl.getBlockState(pos.above()).isAir()) {
            return null;
        }
        return pos;
    }

    // ------------------------------------------------------------ fase final do Gato

    private static void catEvent(ServerLevel sl, ServerPlayer p, RandomSource r) {
        int roll = r.nextInt(100);
        if (roll < 35) {
            if (!exists(sl, MittensEntity.class)) {
                BlockPos pos = behindPlayer(sl, p);
                if (pos != null) {
                    ModEntities.MITTENS.get().spawn(sl, pos, MobSpawnType.EVENT);
                }
            }
        } else if (roll < 60) {
            netherMobs(sl, p, r);
        } else if (roll < 80) {
            bedAndFire(sl, p, r);
        } else {
            HoleTask.start(p);
        }
    }

    private static void netherMobs(ServerLevel sl, ServerPlayer p, RandomSource r) {
        List<EntityType<? extends Mob>> types = List.of(
                EntityType.BLAZE, EntityType.WITHER_SKELETON, EntityType.MAGMA_CUBE, EntityType.ZOMBIFIED_PIGLIN);
        for (int i = 0; i < 3; i++) {
            BlockPos pos = Spots.around(sl, p, 6, 12, r);
            if (pos != null) {
                types.get(r.nextInt(types.size())).spawn(sl, pos, MobSpawnType.EVENT);
            }
        }
    }

    private static void bedAndFire(ServerLevel sl, ServerPlayer p, RandomSource r) {
        BlockPos bed = p.getRespawnPosition();
        if (bed == null || p.getRespawnDimension() != Level.OVERWORLD || !sl.hasChunkAt(bed)) {
            return;
        }
        BlockState s = sl.getBlockState(bed);
        if (s.is(BlockTags.BEDS)) {
            sl.destroyBlock(bed, false);
        }
        for (int i = 0; i < 60; i++) {
            BlockPos f = bed.offset(r.nextInt(17) - 8, r.nextInt(5) - 1, r.nextInt(17) - 8);
            if (sl.hasChunkAt(f) && sl.isEmptyBlock(f) && BaseFireBlock.canBePlacedAt(sl, f, Direction.UP)) {
                sl.setBlockAndUpdate(f, BaseFireBlock.getState(sl, f));
            }
        }
    }

    // ------------------------------------------------------------ comandos de teste

    /** /exess status | gato | invocar <peao|rainha|torre|bispo|cavalo|mittens|nightmare|rei> */
    @SubscribeEvent
    public static void commands(RegisterCommandsEvent event) {
        LiteralArgumentBuilder<CommandSourceStack> root = Commands.literal("exess")
                .requires(src -> src.hasPermission(2));

        root.then(Commands.literal("gato").executes(ctx -> {
            ServerLevel sl = ctx.getSource().getServer().overworld();
            ExessData d = ExessData.get(sl);
            d.catForce = true;
            d.setDirty();
            ctx.getSource().sendSuccess(() -> Component.literal("Fase final do Gato ligada."), true);
            return 1;
        }));

        root.then(Commands.literal("status").executes(ctx -> {
            ServerLevel sl = ctx.getSource().getServer().overworld();
            ExessData d = ExessData.get(sl);
            long dt = sl.getDayTime();
            String msg = "Dia " + (dt / 24000L + 1L)
                    + " | noite: " + ((dt % 24000L) >= 13000L ? "sim" : "nao")
                    + " | Mittens entrou: " + (mittensActive ? "sim" : "nao")
                    + " | Rainha marcada: " + (d.queenAt >= 0L ? "sim" : "nao")
                    + " | em campo: peao " + count(sl, PawnEntity.class)
                    + ", rainha " + count(sl, QueenEntity.class)
                    + ", torre " + count(sl, RookEntity.class)
                    + ", bispo " + count(sl, BishopEntity.class)
                    + ", cavalo " + count(sl, KnightEntity.class)
                    + ", mittens " + count(sl, MittensEntity.class)
                    + ", nightmare " + count(sl, NightmareMittensEntity.class)
                    + ", rei " + count(sl, KingEntity.class);
            ctx.getSource().sendSuccess(() -> Component.literal(msg), false);
            return 1;
        }));

        LiteralArgumentBuilder<CommandSourceStack> summon = Commands.literal("invocar");
        for (String name : List.of("peao", "rainha", "torre", "bispo", "cavalo", "mittens", "nightmare", "rei")) {
            summon.then(Commands.literal(name).executes(ctx -> summon(ctx.getSource(), name)));
        }
        root.then(summon);
        event.getDispatcher().register(root);
    }

    private static int summon(CommandSourceStack src, String name) throws CommandSyntaxException {
        ServerPlayer p = src.getPlayerOrException();
        ServerLevel sl = p.serverLevel();
        BlockPos pos = Spots.around(sl, p, 10, 16, sl.random);
        if (pos == null) {
            pos = p.blockPosition();
        }
        EntityType<? extends Mob> type = switch (name) {
            case "peao" -> ModEntities.PAWN.get();
            case "rainha" -> ModEntities.QUEEN.get();
            case "torre" -> ModEntities.ROOK.get();
            case "bispo" -> ModEntities.BISHOP.get();
            case "cavalo" -> ModEntities.KNIGHT.get();
            case "nightmare" -> ModEntities.NIGHTMARE.get();
            case "rei" -> ModEntities.KING.get();
            default -> ModEntities.MITTENS.get();
        };
        type.spawn(sl, pos, MobSpawnType.COMMAND);
        return 1;
    }
}
