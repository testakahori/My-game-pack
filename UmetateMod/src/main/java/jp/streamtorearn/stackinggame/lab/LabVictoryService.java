package jp.streamtorearn.stackinggame.lab;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundClearTitlesPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitlesAnimationPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.projectile.FireworkRocketEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * 勝ちの判定（埋め立て PR1 の Task 4。2026-10-26 ユーザーの決定）。
 * 3階の中央の枠の内側（LabLayout.FRAME_*。2704マス）が金とダイヤで全部埋まったら 10 から数え、1マスでも欠けたら止まる。
 * 0 で花火・キラキラの粒子・黄緑の「congratulation」のタイトルを出し、枠の中を全部消す。
 * 研究室の処理中（復元・地獄）は、埋まっていないものとして扱う（呼ぶ側が allowed=false で渡す）。
 */
public final class LabVictoryService {
    private static final int CHECK_EVERY_TICKS = 5;
    private static final int[] FIREWORK_COLORS = {0xFF5555, 0xFFFF55, 0x55FF55, 0x55FFFF, 0x5555FF, 0xFF55FF, 0xFFAA00, 0xFFFFFF};
    private final LabVictoryCountdown countdown = new LabVictoryCountdown();
    private final LabProgressBar progress = new LabProgressBar();
    private BlockPos knownGap;
    private int wins;

    /** 防衛中は毎 tick 全体を確認する。建設中も埋め切った tick を取りこぼさない。 */
    public void tick(ServerLevel level, long tick, boolean allowed) {
        if (!allowed) {
            knownGap = null;
            progress.hide();
            if (countdown.update(false, tick) == LabVictoryCountdown.Signal.STOP) stopped(level);
            return;
        }
        // 前回見つけた穴がまだあれば満杯ではない。通常の表示更新の間はその1マスだけ調べる。
        if (tick % CHECK_EVERY_TICKS != 0 && knownGap != null && !counts(level.getBlockState(knownGap))) return;
        Frame frame = scan(level);
        knownGap = frame.firstGap();
        var signal = countdown.update(frame.remaining() == 0, tick);
        switch (signal) {
            case START, SECOND -> showSeconds(level, countdown.secondsLeft());
            case STOP -> stopped(level);
            case WIN -> {
                progress.hide();
                wins++;
                celebrate(level);
                softenFall(level);
                clearFrame(level);
                // 消去直後、次の確認を待たずに満杯になっても次のラウンドを始められるようにする。
                countdown.update(false, tick);
                return;
            }
            default -> {}
        }
        if (!countdown.counting() || tick % CHECK_EVERY_TICKS == 0 || signal != LabVictoryCountdown.Signal.NONE)
            progress.update(level, tick, frame, countdown.secondsLeft());
    }

    public int wins() { return wins; }
    void setGauge(ServerPlayer player, boolean enabled) { progress.setEnabled(player, enabled); }
    void clearGauge() { progress.clear(); }

    record Frame(int filled, BlockPos firstGap) {
        int remaining() { return LabLayout.FRAME_VOLUME - filled; }
        BlockPos lastGap() { return remaining() == 1 ? firstGap : null; }
    }

    private static boolean counts(BlockState state) {
        return state.is(Blocks.GOLD_BLOCK) || state.is(Blocks.DIAMOND_BLOCK);
    }

    /** 勝敗と画面表示は、同じ走査の結果を使う。 */
    private static Frame scan(ServerLevel level) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int filled = 0;
        BlockPos gap = null;
        for (int x = LabLayout.FRAME_MIN_X; x <= LabLayout.FRAME_MAX_X; x++) {
            for (int z = LabLayout.FRAME_MIN_Z; z <= LabLayout.FRAME_MAX_Z; z++) {
                var chunk = level.getChunk(x >> 4, z >> 4);
                for (int y = LabLayout.FRAME_MIN_Y; y <= LabLayout.FRAME_MAX_Y; y++) {
                    BlockState state = chunk.getBlockState(pos.set(x, y, z));
                    if (counts(state)) filled++;
                    else if (gap == null) gap = pos.immutable();
                }
            }
        }
        return new Frame(filled, gap);
    }

    private static void showSeconds(ServerLevel level, int seconds) {
        for (ServerPlayer player : level.players()) {
            player.connection.send(new ClientboundSetTitlesAnimationPacket(0, 25, 5));
            player.connection.send(new ClientboundSetTitleTextPacket(Component.literal(Integer.toString(seconds)).withStyle(ChatFormatting.GOLD)));
            player.playNotifySound(SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.PLAYERS, 1f, 0.5f + (10 - seconds) * 0.1f);
        }
    }

    private static void stopped(ServerLevel level) {
        for (ServerPlayer player : level.players()) {
            player.connection.send(new ClientboundClearTitlesPacket(true));
            player.displayClientMessage(Component.literal("防衛中断！ 埋め直して10秒キープ").withStyle(ChatFormatting.RED), true);
        }
    }

    private static void celebrate(ServerLevel level) {
        double cx = (LabLayout.FRAME_MIN_X + LabLayout.FRAME_MAX_X) / 2.0 + 0.5, cz = (LabLayout.FRAME_MIN_Z + LabLayout.FRAME_MAX_Z) / 2.0 + 0.5;
        double top = LabLayout.FRAME_MAX_Y + 2;
        // 花火：枠の四隅と辺の中ほど、まん中の上から8発。色は毎回いくつか混ぜる。
        double[][] spots = {{-6, -6}, {6, -6}, {-6, 6}, {6, 6}, {0, -6}, {0, 6}, {-6, 0}, {6, 0}};
        for (int i = 0; i < spots.length; i++) {
            FireworkRocketEntity rocket = new FireworkRocketEntity(level, spots[i][0] + 0.5, top, spots[i][1] + 0.5, firework(level, i));
            level.addFreshEntity(rocket);
        }
        // キラキラ：トーテム・エンドロッド・ハッピービレジャーの粒子を枠のまわりに。
        double cy = (LabLayout.FRAME_MIN_Y + LabLayout.FRAME_MAX_Y) / 2.0;
        level.sendParticles(ParticleTypes.TOTEM_OF_UNDYING, cx, cy, cz, 300, 6, 8, 6, 0.6);
        level.sendParticles(ParticleTypes.END_ROD, cx, cy, cz, 150, 6, 8, 6, 0.05);
        level.sendParticles(ParticleTypes.HAPPY_VILLAGER, cx, cy, cz, 120, 6, 8, 6, 0.1);
        for (ServerPlayer player : level.players()) {
            player.connection.send(new ClientboundSetTitlesAnimationPacket(10, 70, 20));
            player.connection.send(new ClientboundSetTitleTextPacket(Component.literal("congratulation").withStyle(ChatFormatting.GREEN)));
            player.playNotifySound(SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, SoundSource.PLAYERS, 1f, 1f);
        }
    }

    private static ItemStack firework(ServerLevel level, int index) {
        ItemStack stack = new ItemStack(Items.FIREWORK_ROCKET);
        CompoundTag fireworks = stack.getOrCreateTagElement("Fireworks");
        fireworks.putByte("Flight", (byte) 1);
        ListTag explosions = new ListTag();
        CompoundTag explosion = new CompoundTag();
        explosion.putByte("Type", (byte) (index % 5));
        int a = FIREWORK_COLORS[level.random.nextInt(FIREWORK_COLORS.length)], b = FIREWORK_COLORS[level.random.nextInt(FIREWORK_COLORS.length)];
        explosion.putIntArray("Colors", new int[]{a, b});
        explosion.putIntArray("FadeColors", new int[]{0xFFFFFF});
        explosion.putBoolean("Flicker", true);
        explosion.putBoolean("Trail", true);
        explosions.add(explosion);
        fireworks.put("Explosions", explosions);
        return stack;
    }

    /**
     * 枠の上に立っている人（最後の段を置いたところ）が、消したあと16マス落ちて死なないように、ゆっくり落ちる効果をかける
     * （最後のレビュー 重要3）。枠の真上の列（X・Z が枠の骨組みまで）にいて、枠の底より上の人だけ。
     */
    private static void softenFall(ServerLevel level) {
        for (ServerPlayer player : level.players()) {
            int x = player.getBlockX(), z = player.getBlockZ();
            if (x < LabLayout.FRAME_MIN_X - 1 || x > LabLayout.FRAME_MAX_X + 1 || z < LabLayout.FRAME_MIN_Z - 1 || z > LabLayout.FRAME_MAX_Z + 1) continue;
            if (player.getY() < LabLayout.FRAME_MIN_Y) continue;
            player.addEffect(new MobEffectInstance(MobEffects.SLOW_FALLING, 10 * 20, 0, false, false, true));
            player.fallDistance = 0;
        }
    }

    private static void clearFrame(ServerLevel level) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        BlockState air = Blocks.AIR.defaultBlockState();
        // 物は落とさない（setBlock は壊さずに置き換える）。中のマスは、まわりへ知らせない（中は金とダイヤだけ）。
        // 外側の面のマスは、まわりへ知らせる（形の更新も）。枠の上の砂・砂利が落ち、溶岩や水が流れ込む（浮いたまま残さない。最後のレビュー 軽い9）。
        for (int pass = 0; pass < 2; pass++)
            for (int x = LabLayout.FRAME_MIN_X; x <= LabLayout.FRAME_MAX_X; x++)
                for (int y = LabLayout.FRAME_MIN_Y; y <= LabLayout.FRAME_MAX_Y; y++)
                    for (int z = LabLayout.FRAME_MIN_Z; z <= LabLayout.FRAME_MAX_Z; z++) {
                        boolean face = x == LabLayout.FRAME_MIN_X || x == LabLayout.FRAME_MAX_X || y == LabLayout.FRAME_MIN_Y
                                || y == LabLayout.FRAME_MAX_Y || z == LabLayout.FRAME_MIN_Z || z == LabLayout.FRAME_MAX_Z;
                        if (pass == 0 && !face) level.setBlock(pos.set(x, y, z), air, 18);
                        if (pass == 1 && face) level.setBlock(pos.set(x, y, z), air, 3);
                    }
    }
}
