package moondream.village;

import java.util.Random;

/**
 * 村庄用到的原版处理器({@code data/minecraft/worldgen/processor_list/*.json})。
 *
 * <p>平原村庄一共用到四个,规则都是"按概率把某种方块换成另一种",所以直接照抄成代码:</p>
 * <ul>
 *   <li>{@code mossify_10/20/70_percent}:圆石 → 苔石(10% / 20% / 70%)</li>
 *   <li>{@code street_plains}:土径 → 草方块(10%);另外三条规则只在有水时生效,
 *       月球上没有水,跳过</li>
 *   <li>{@code farm_plains}:小麦 → 胡萝卜 30% / 土豆 20% / 甜菜根 10%(依次判定)</li>
 *   <li>{@code zombie_plains}:僵尸村庄专用;{@code village.zombie-variants: false} 时整组元件
 *       在加载池子时就被丢掉了,这里不用管</li>
 * </ul>
 *
 * <p>原版每个方块的随机数是用方块坐标播种的,所以同一位置的替换结果永远一样;
 * 这里用同样的思路(坐标哈希播种),整个村庄重建多少次都是同一个样子。</p>
 */
public final class VillageRules {

    private VillageRules() {
    }

    /**
     * 按处理器改一个方块状态。
     *
     * @param processor 处理器名,{@code minecraft:mossify_20_percent};null = 不处理
     * @param state     该方块的原始状态串(未旋转,和原版处理器看到的一致)
     * @param x/y/z     目标方块的世界坐标(原版用它播种随机数)
     */
    public static String apply(String processor, String state, int x, int y, int z) {
        if (processor == null || state == null) {
            return state;
        }
        if (processor.startsWith("minecraft:mossify_")) {
            final double chance = percent(processor);
            if (chance <= 0.0D) {
                return state;
            }
            if (sameBlock(state, "minecraft:cobblestone") && random(x, y, z) < chance) {
                return "minecraft:mossy_cobblestone";
            }
            return state;
        }
        if ("minecraft:street_plains".equals(processor)) {
            if (sameBlock(state, "minecraft:dirt_path") && random(x, y, z) < 0.10D) {
                return "minecraft:grass_block";
            }
            return state;
        }
        if ("minecraft:farm_plains".equals(processor)) {
            if (sameBlock(state, "minecraft:wheat")) {
                double value = random(x, y, z);
                if (value < 0.30D) {
                    return "minecraft:carrots[age=0]";
                }
                value = random(x + 1, y, z);
                if (value < 0.20D) {
                    return "minecraft:potatoes[age=0]";
                }
                value = random(x + 2, y, z);
                if (value < 0.10D) {
                    return "minecraft:beetroots[age=0]";
                }
            }
            return state;
        }
        return state;
    }

    private static double percent(String processor) {
        final int start = "minecraft:mossify_".length();
        final int end = processor.indexOf("_percent");
        if (end <= start) {
            return 0.0D;
        }
        try {
            return Double.parseDouble(processor.substring(start, end)) / 100.0D;
        } catch (NumberFormatException ex) {
            return 0.0D;
        }
    }

    /** 方块名相同(忽略状态属性)。 */
    static boolean sameBlock(String state, String block) {
        final int bracket = state.indexOf('[');
        final String name = bracket < 0 ? state : state.substring(0, bracket);
        return block.equals(name);
    }

    /** 该坐标的伪随机数(0..1),和原版"用坐标播种"一个意思。 */
    static double random(int x, int y, int z) {
        final long seed = ((long) x * 3129871L) ^ ((long) z * 116129781L) ^ (long) y;
        final Random random = new Random(seed * 0x9E3779B97F4A7C15L + 0x2545F4914F6CDD1DL);
        return random.nextDouble();
    }
}
