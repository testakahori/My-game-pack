package jp.streamtorearn.stackinggame.lab;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.BossEvent.BossBarColor;
import net.minecraft.world.BossEvent.BossBarOverlay;

/** 3階で使うバーは1本だけ。埋める量から、守りきるまでの時間へ切り替える。 */
final class LabProgressBar {
    private final ServerBossEvent bar = new ServerBossEvent(Component.empty(), BossBarColor.BLUE, BossBarOverlay.PROGRESS);
    // 接続中だけ有効。ワールドや配信設定には保存しない。
    private final Set<UUID> viewers = new HashSet<>();
    private int previous = -1;
    private int lost;
    private long showLossUntil;
    private BlockPos markedGap;

    void update(ServerLevel level, long tick, LabVictoryService.Frame frame, int seconds) {
        if (viewers.isEmpty()) return;
        if (previous > frame.filled()) {
            lost = previous - frame.filled();
            showLossUntil = tick + 2 * LabVictoryCountdown.TICKS_PER_SECOND;
        }
        previous = frame.filled();

        if (frame.remaining() == 0) {
            showLossUntil = 0;
            show("守りきれ！ あと " + seconds + " 秒", BossBarColor.YELLOW, BossBarOverlay.NOTCHED_10,
                    seconds / (float) LabVictoryCountdown.SECONDS);
        } else {
            boolean hit = tick < showLossUntil;
            String title = "あと " + frame.remaining() + " マス";
            var gap = frame.lastGap();
            if (gap != null) {
                // 中に埋もれた穴も、上から列を見つけて必要な深さまで掘れる。
                int layer = gap.getY() - LabLayout.FRAME_MIN_Y + 1;
                title += "  |  " + layer + "段目  X" + gap.getX() + " Z" + gap.getZ();
                for (ServerPlayer p : level.players()) {
                    if (!viewers.contains(p.getUUID())) continue;
                    if (!gap.equals(markedGap) || tick % 10 == 0 || !bar.getPlayers().contains(p))
                        level.sendParticles(p, ParticleTypes.END_ROD, false, gap.getX() + .5, LabLayout.FRAME_MAX_Y + 1.2,
                                gap.getZ() + .5, 3, .08, .10, .08, .005);
                }
            } else if (hit) {
                title = "−" + lost + " マス！  " + title;
            } else {
                title = "埋め立て " + frame.filled() + "/" + LabLayout.FRAME_VOLUME + "  |  " + title;
            }
            show(title, hit ? BossBarColor.RED : BossBarColor.BLUE, BossBarOverlay.PROGRESS,
                    frame.filled() / (float) LabLayout.FRAME_VOLUME);
        }
        markedGap = frame.lastGap();
        // 退出・転送・リスポーンでプレイヤーの実体が入れ替わることがある。
        for (ServerPlayer p : List.copyOf(bar.getPlayers())) {
            if (!level.players().contains(p) || !viewers.contains(p.getUUID())) bar.removePlayer(p);
        }
        for (ServerPlayer p : level.players()) if (viewers.contains(p.getUUID())) bar.addPlayer(p);
    }

    private void show(String title, BossBarColor color, BossBarOverlay overlay, float fraction) {
        if (!title.equals(bar.getName().getString())) bar.setName(Component.literal(title));
        bar.setColor(color);
        bar.setOverlay(overlay);
        bar.setProgress(fraction);
    }

    void setEnabled(ServerPlayer player, boolean enabled) {
        if (enabled) {
            viewers.add(player.getUUID());
        } else {
            viewers.remove(player.getUUID());
            bar.removePlayer(player);
            if (viewers.isEmpty()) hide();
        }
    }

    void clear() {
        viewers.clear();
        hide();
    }

    void hide() {
        if (!bar.getPlayers().isEmpty()) bar.removeAllPlayers();
        previous = -1;
        markedGap = null;
        showLossUntil = 0;
    }
}
