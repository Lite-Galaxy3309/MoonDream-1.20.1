package moondream.terrain;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * 原版 {@code EndCityPieces} 的拼接算法移植(23w13a_or_b)。
 *
 * <p>原版不是"随便摆",而是每一步都带一个<b>父结构局部坐标偏移</b>,再按父结构的旋转换算到世界坐标:
 * <pre>
 *   childOrigin = parentOrigin
 *               + rotate(offset, parentSize, parentRotation)     ← 偏移在父结构里的位置
 *               - rotate(0,      childSize,  childRotation)      ← 子结构原点在该旋转下的校正
 * </pre>
 * 和 {@code StructureTemplate#calculateConnectedPosition} 的算法一致,所以接头是精确的。</p>
 *
 * <p>结构件之间的固定偏移全部照抄原版,例如:</p>
 * <pre>
 *   base_floor --(-1,0,-1)--> second_floor_1 --(-1,4,-1)--> third_floor_1 --(-1,8,-1)--> third_roof
 *   tower_base --(0,7,0)--> tower_piece --(0,4,0)*n--> tower_top(-1,4,-1)
 *   bridge_end  --(0,0,-4)--> bridge_piece --(0,n3,-4)--> … --(-3,n3+1,-11)--> 下一栋楼
 * </pre>
 */
public final class EndCityAssembly {

    /** 结构件尺寸查询(返回 {sizeX, sizeZ},不认识返回 null)。 */
    public interface Sizes {
        int[] of(String name);
    }

    /** 一个要盖的结构件。 */
    public static final class Piece {
        public final String name;
        public final int x;
        public final int y;
        public final int z;
        public final int rotation;
        /** true = 连空气一起写(覆盖地形);false = 跳过空气(原版 OW=false 的那几层)。 */
        public final boolean overwrite;
        public final int sizeX;
        public final int sizeZ;

        Piece(String name, int x, int y, int z, int rotation, boolean overwrite, int sizeX, int sizeZ) {
            this.name = name;
            this.x = x;
            this.y = y;
            this.z = z;
            this.rotation = rotation;
            this.overwrite = overwrite;
            this.sizeX = sizeX;
            this.sizeZ = sizeZ;
        }
    }

    /** 原版 {@code TOWER_BRIDGES}:{旋转偏移, offsetX, offsetY, offsetZ} */
    private static final int[][] TOWER_BRIDGES = {
            {0, 1, -1, 0},
            {1, 6, -1, 1},
            {3, 0, -1, 5},
            {2, 5, -1, 6},
    };

    /** 原版 {@code FAT_TOWER_BRIDGES} */
    private static final int[][] FAT_TOWER_BRIDGES = {
            {0, 4, -1, 0},
            {1, 12, -1, 4},
            {3, 0, -1, 8},
            {2, 8, -1, 12},
    };

    private final Sizes sizes;
    private final List<Piece> pieces = new ArrayList<Piece>();
    private final Random random;
    private final int maxPieces;
    private boolean shipCreated;

    private EndCityAssembly(long seed, Sizes sizes, int maxPieces) {
        this.sizes = sizes;
        this.random = new Random(seed);
        this.maxPieces = maxPieces;
    }

    /**
     * 规划一座完整的末地城(和原版 {@code startHouseTower} 同一条流程)。
     *
     * @param maxPieces 方块件上限,防止随机递归把城摊得太大
     */
    public static List<Piece> plan(long seed, int originX, int originY, int originZ,
                                   int maxPieces, Sizes sizes) {
        final EndCityAssembly assembly = new EndCityAssembly(seed, sizes, maxPieces);
        final int rotation = assembly.random.nextInt(4);

        final int[] baseSize = sizes.of("base_floor");
        if (baseSize == null) {
            return assembly.pieces;
        }
        Piece piece = assembly.addAt(originX, originY, originZ, rotation, baseSize[0], baseSize[1],
                "base_floor", true);
        piece = assembly.add(piece, -1, 0, -1, "second_floor_1", rotation, false);
        if (piece == null) {
            return assembly.pieces;
        }
        piece = assembly.add(piece, -1, 4, -1, "third_floor_1", rotation, false);
        if (piece == null) {
            return assembly.pieces;
        }
        piece = assembly.add(piece, -1, 8, -1, "third_roof", rotation, true);
        if (piece != null) {
            assembly.tower(1, piece);
        }
        return assembly.pieces;
    }

    /* ------------------------------------------------------------ 拼接核心 */

    private Piece add(Piece parent, int offX, int offY, int offZ, String name, int rotation, boolean overwrite) {
        if (parent == null || this.pieces.size() >= this.maxPieces) {
            return null;
        }
        final int[] childSize = this.sizes.of(name);
        if (childSize == null) {
            return null;
        }
        // 原版 calculateConnectedPosition:transform(offset, 父旋转) - transform(0, 子旋转)
        // 绕模板原点旋转时 transform(0) 恒为 0,所以只剩父旋转那一项。
        final int[] offsetPos = moondream.nbt.StructureRotation.rotatePivot(offX, offZ, parent.rotation);
        return addAt(parent.x + offsetPos[0], parent.y + offY, parent.z + offsetPos[1],
                rotation, childSize[0], childSize[1], name, overwrite);
    }

    private Piece addAt(int x, int y, int z, int rotation, int sizeX, int sizeZ, String name, boolean overwrite) {
        if (this.pieces.size() >= this.maxPieces) {
            return null;
        }
        final Piece piece = new Piece(name, x, y, z, rotation, overwrite, sizeX, sizeZ);
        this.pieces.add(piece);
        return piece;
    }

    /** 原版 {@code HOUSE_TOWER_GENERATOR}。 */
    private void houseTower(int depth, Piece parent, int offX, int offY, int offZ) {
        if (depth > 8) {
            return;
        }
        Piece piece = add(parent, offX, offY, offZ, "base_floor", parent.rotation, true);
        if (piece == null) {
            return;
        }
        final int roll = this.random.nextInt(3);
        if (roll == 0) {
            add(piece, -1, 4, -1, "base_roof", parent.rotation, true);
        } else if (roll == 1) {
            Piece floor = add(piece, -1, 0, -1, "second_floor_2", parent.rotation, false);
            Piece roof = floor == null ? null : add(floor, -1, 8, -1, "second_roof", parent.rotation, false);
            if (roof != null) {
                tower(depth + 1, roof);
            }
        } else {
            Piece floor = add(piece, -1, 0, -1, "second_floor_2", parent.rotation, false);
            Piece third = floor == null ? null : add(floor, -1, 4, -1, "third_floor_2", parent.rotation, false);
            Piece roof = third == null ? null : add(third, -1, 8, -1, "third_roof", parent.rotation, true);
            if (roof != null) {
                tower(depth + 1, roof);
            }
        }
    }

    /** 原版 {@code TOWER_GENERATOR}。 */
    private void tower(int depth, Piece parent) {
        if (depth > 8 || parent == null) {
            return;
        }
        Piece base = add(parent, 3 + this.random.nextInt(2), -3, 3 + this.random.nextInt(2),
                "tower_base", parent.rotation, true);
        if (base == null) {
            return;
        }
        Piece piece = add(base, 0, 7, 0, "tower_piece", parent.rotation, true);
        Piece bridgeFrom = this.random.nextInt(3) == 0 ? piece : null;
        final int count = 1 + this.random.nextInt(3);
        for (int i = 0; i < count; i++) {
            piece = add(piece, 0, 4, 0, "tower_piece", parent.rotation, true);
            if (piece == null) {
                break;
            }
            if (i < count - 1 && this.random.nextBoolean()) {
                bridgeFrom = piece;
            }
        }
        if (bridgeFrom != null) {
            for (int[] bridge : TOWER_BRIDGES) {
                if (!this.random.nextBoolean()) {
                    continue;
                }
                final int rotation = (parent.rotation + bridge[0]) % 4;
                final Piece end = add(bridgeFrom, bridge[1], bridge[2], bridge[3], "bridge_end", rotation, true);
                if (end != null) {
                    towerBridge(depth + 1, end);
                }
            }
            if (piece != null) {
                add(piece, -1, 4, -1, "tower_top", parent.rotation, true);
            }
        } else if (depth == 7) {
            if (piece != null) {
                add(piece, -1, 4, -1, "tower_top", parent.rotation, true);
            }
        } else {
            fatTower(depth + 1, piece);
        }
    }

    /** 原版 {@code TOWER_BRIDGE_GENERATOR};有 1/10 概率在这里接一艘末地船。 */
    private void towerBridge(int depth, Piece parent) {
        if (parent == null) {
            return;
        }
        final int count = this.random.nextInt(4) + 1;
        Piece piece = add(parent, 0, 0, -4, "bridge_piece", parent.rotation, true);
        int lift = 0;
        for (int i = 0; i < count; i++) {
            if (this.random.nextBoolean()) {
                piece = add(piece, 0, lift, -4, "bridge_piece", parent.rotation, true);
                lift = 0;
            } else if (this.random.nextBoolean()) {
                piece = add(piece, 0, lift, -4, "bridge_steep_stairs", parent.rotation, true);
                lift = 4;
            } else {
                piece = add(piece, 0, lift, -8, "bridge_gentle_stairs", parent.rotation, true);
                lift = 4;
            }
            if (piece == null) {
                return;
            }
        }
        final int shipChance = Math.max(2, 10 - depth);
        if (this.shipCreated || this.random.nextInt(shipChance) != 0) {
            houseTower(depth + 1, piece, -3, lift + 1, -11);
        } else {
            add(piece, -8 + this.random.nextInt(8), lift, -70 + this.random.nextInt(10),
                    "ship", parent.rotation, true);
            this.shipCreated = true;
        }
        add(piece, 4, lift, 0, "bridge_end", (parent.rotation + 2) % 4, true);
    }

    /** 原版 {@code FAT_TOWER_GENERATOR}。 */
    private void fatTower(int depth, Piece parent) {
        if (parent == null) {
            return;
        }
        Piece base = add(parent, -3, 4, -3, "fat_tower_base", parent.rotation, true);
        Piece middle = base == null ? null : add(base, 0, 4, 0, "fat_tower_middle", parent.rotation, true);
        if (middle == null) {
            return;
        }
        for (int i = 0; i < 2 && this.random.nextInt(3) != 0; i++) {
            middle = add(middle, 0, 8, 0, "fat_tower_middle", parent.rotation, true);
            if (middle == null) {
                return;
            }
            for (int[] bridge : FAT_TOWER_BRIDGES) {
                if (!this.random.nextBoolean()) {
                    continue;
                }
                final int rotation = (parent.rotation + bridge[0]) % 4;
                final Piece end = add(middle, bridge[1], bridge[2], bridge[3], "bridge_end", rotation, true);
                if (end != null) {
                    towerBridge(depth + 1, end);
                }
            }
        }
        add(middle, -2, 8, -2, "fat_tower_top", parent.rotation, true);
    }
}
