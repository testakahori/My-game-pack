package jp.streamtorearn.stackinggame.command;

import jp.streamtorearn.stackinggame.lab.LabLayout;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

/** 3階の金・ダイヤを、色とりどりの羊毛へ置き換える。 */
final class MofumofuCommand {
    private static final Block[] WOOL = {
            Blocks.WHITE_WOOL, Blocks.ORANGE_WOOL, Blocks.MAGENTA_WOOL, Blocks.LIGHT_BLUE_WOOL,
            Blocks.YELLOW_WOOL, Blocks.LIME_WOOL, Blocks.PINK_WOOL, Blocks.GRAY_WOOL,
            Blocks.LIGHT_GRAY_WOOL, Blocks.CYAN_WOOL, Blocks.PURPLE_WOOL, Blocks.BLUE_WOOL,
            Blocks.BROWN_WOOL, Blocks.GREEN_WOOL, Blocks.RED_WOOL, Blocks.BLACK_WOOL
    };

    private MofumofuCommand() {}

    /** 金かダイヤが残る一番上の段から、どのマスも同じ確率で1つ選ぶ。端では3×3を内側に寄せる。 */
    private static Iterable<BlockPos> smallPatch(ServerLevel level) {
        var pos = new BlockPos.MutableBlockPos();
        for (int y = LabLayout.FRAME_MAX_Y; y >= LabLayout.FRAME_MIN_Y; y--) {
            int seen = 0, cx = 0, cz = 0;
            for (int x = LabLayout.FRAME_MIN_X; x <= LabLayout.FRAME_MAX_X; x++) {
                for (int z = LabLayout.FRAME_MIN_Z; z <= LabLayout.FRAME_MAX_Z; z++) {
                    if (!eligible(level, pos.set(x, y, z))) continue;
                    if (level.random.nextInt(++seen) == 0) {
                        cx = Math.min(LabLayout.FRAME_MAX_X - 1, Math.max(LabLayout.FRAME_MIN_X + 1, x));
                        cz = Math.min(LabLayout.FRAME_MAX_Z - 1, Math.max(LabLayout.FRAME_MIN_Z + 1, z));
                    }
                }
            }
            if (seen > 0) return BlockPos.betweenClosed(cx - 1, y, cz - 1, cx + 1, y, cz + 1);
        }
        return java.util.List.of();
    }

    private static boolean eligible(ServerLevel level, BlockPos pos) {
        var state = level.getBlockState(pos);
        return state.is(Blocks.GOLD_BLOCK) || state.is(Blocks.DIAMOND_BLOCK);
    }

    static int execute(CommandSourceStack source, boolean small) {
        var level = source.getServer().overworld();
        // 対象の4チャンクだけを読み込む。実行者の位置・ディメンションには依存しない。
        for (int x = -1; x <= 0; x++) for (int z = -1; z <= 0; z++) level.getChunk(x, z);
        int changed = 0;
        var area = small ? smallPatch(level) : BlockPos.betweenClosed(
                LabLayout.FRAME_MIN_X, LabLayout.FRAME_MIN_Y, LabLayout.FRAME_MIN_Z,
                LabLayout.FRAME_MAX_X, LabLayout.FRAME_MAX_Y, LabLayout.FRAME_MAX_Z);
        for (BlockPos pos : area) {
            if (!eligible(level, pos)) continue;
            Block wool = WOOL[level.random.nextInt(WOOL.length)];
            if (level.setBlock(pos, wool.defaultBlockState(), Block.UPDATE_ALL)) changed++;
        }
        int count = changed;
        source.sendSuccess(() -> Component.literal(count == 0
                ? "3階の枠内に金ブロック・ダイヤブロックがありません。"
                : "3階の金・ダイヤ " + count + "個を、色とりどりの羊毛に変えました。"), true);
        return count;
    }
}
