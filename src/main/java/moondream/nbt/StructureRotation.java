package moondream.nbt;

import java.util.Locale;

/**
 * 结构旋转:把坐标和方块状态一起绕 Y 轴转 90° 的整数倍。
 *
 * <p>只转坐标会把楼梯/柱子转歪,所以状态串里的这些属性要一起改:</p>
 * <ul>
 *   <li>{@code facing=north|east|south|west} → 顺移 {@code rotation} 步</li>
 *   <li>{@code axis=x|z} → 奇数次旋转时互换(x 轴变 z 轴)</li>
 *   <li>{@code rotation=0..15}(旗帜/告示牌)→ 加 {@code rotation*4}</li>
 *   <li>{@code shape}(楼梯转角)、{@code hinge} 不随旋转变化,保持不变</li>
 * </ul>
 */
public final class StructureRotation {

    private static final String[] FACINGS = {"north", "east", "south", "west"};

    private StructureRotation() {
    }

    /**
     * 原版 {@code StructureTemplate#transform(pos, mirror, rotation, pivot)} 的旋转部分,
     * 轴心是模板原点(BLOCK 坐标为 0,0),不做尺寸翻转 —— 旋转后结构会伸向负坐标一侧,
     * 这和原版放置/拼接口径完全一致。
     *
     * <pre>
     *   NONE(0)         : (x,  z)
     *   CLOCKWISE_90(1) : (-z, x)
     *   CLOCKWISE_180(2): (-x,-z)
     *   COUNTERCLOCKWISE_90(3): (z, -x)
     * </pre>
     */
    public static int[] rotatePivot(int x, int z, int rotation) {
        switch (Math.floorMod(rotation, 4)) {
            case 1:
                return new int[]{-z, x};
            case 2:
                return new int[]{-x, -z};
            case 3:
                return new int[]{z, -x};
            default:
                return new int[]{x, z};
        }
    }

    /** 水平坐标旋转后的新坐标(原点在 0,0,尺寸为 sizeX/sizeZ)。 */
    public static int[] rotateXZ(int x, int z, int sizeX, int sizeZ, int rotation) {
        switch (Math.floorMod(rotation, 4)) {
            case 1:
                return new int[]{sizeZ - 1 - z, x};
            case 2:
                return new int[]{sizeX - 1 - x, sizeZ - 1 - z};
            case 3:
                return new int[]{z, sizeX - 1 - x};
            default:
                return new int[]{x, z};
        }
    }

    public static int rotatedSizeX(int sizeX, int sizeZ, int rotation) {
        return (Math.floorMod(rotation, 4) % 2 == 1) ? sizeZ : sizeX;
    }

    public static int rotatedSizeZ(int sizeX, int sizeZ, int rotation) {
        return (Math.floorMod(rotation, 4) % 2 == 1) ? sizeX : sizeZ;
    }

    /**
     * 旋转一个方块状态串。例:{@code minecraft:purpur_stairs[facing=east,half=top]}
     * 转 90° 后是 {@code minecraft:purpur_stairs[facing=south,half=top]}。
     */
    public static String rotateState(String state, int rotation) {
        final int turns = Math.floorMod(rotation, 4);
        if (turns == 0) {
            return state;
        }
        final int bracket = state.indexOf('[');
        if (bracket < 0) {
            return state;
        }
        final String name = state.substring(0, bracket);
        final String inner = state.substring(bracket + 1, state.endsWith("]") ? state.length() - 1 : state.length());
        final String[] properties = inner.split(",");

        final StringBuilder builder = new StringBuilder(name).append('[');
        boolean first = true;
        for (String property : properties) {
            final int equals = property.indexOf('=');
            if (equals < 0) {
                continue;
            }
            final String key = property.substring(0, equals).trim();
            final String value = property.substring(equals + 1).trim();
            final String rotated = rotateValue(key, value, turns);

            if (!first) {
                builder.append(',');
            }
            first = false;
            builder.append(key).append('=').append(rotated);
        }
        return builder.append(']').toString();
    }

    /** 水平方向串顺移 {@code turns} 步;不是水平方向(up/down)原样返回。 */
    private static String rotateHorizontal(String direction, int turns) {
        for (int i = 0; i < FACINGS.length; i++) {
            if (FACINGS[i].equals(direction)) {
                return FACINGS[(i + turns) % FACINGS.length];
            }
        }
        return direction;
    }

    private static String rotateValue(String key, String value, int turns) {
        if ("facing".equals(key)) {
            return rotateHorizontal(value, turns);
        }
        if ("axis".equals(key) && turns % 2 == 1) {
            if ("x".equals(value)) {
                return "z";
            }
            if ("z".equals(value)) {
                return "x";
            }
            return value;
        }
        if ("orientation".equals(key)) {
            // 拼图方块 {@code facing}_{top},比如 north_up / up_north / down_north。
            // 只有水平的那一半跟着转(和原版 Orientation 的 rotate 一致)。
            final int underscore = value.indexOf('_');
            if (underscore < 0) {
                return value;
            }
            return rotateHorizontal(value.substring(0, underscore), turns) + "_"
                    + rotateHorizontal(value.substring(underscore + 1), turns);
        }
        if ("rotation".equals(key)) {
            try {
                final int degrees = Integer.parseInt(value);
                return String.valueOf((degrees + turns * 4) & 15);
            } catch (NumberFormatException ignored) {
                return value;
            }
        }
        return value;
    }

    /** 调试用。 */
    public static String describe(int rotation) {
        return String.format(Locale.ROOT, "%d°", Math.floorMod(rotation, 4) * 90);
    }
}
