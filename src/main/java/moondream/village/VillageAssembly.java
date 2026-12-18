package moondream.village;

import moondream.nbt.StructureRotation;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * 原版拼图结构拼装算法 —— {@code JigsawPlacement} 的逐行移植。
 *
 * <p>村庄"又大、又多件、还自然连在一起"就是靠这套算法:从市中心
 * ({@code town_centers})出发,沿着每个结构件里的 {@code minecraft:jigsaw} 连接点
 * 广度优先地把街道、房子、装饰、村民、铁傀儡接上去。移植时保留了原版的这些细节:</p>
 *
 * <ul>
 *   <li><b>连接点对齐</b>:父件连接点朝向的反方向 == 子件连接点朝向,
 *       且父件 {@code target} == 子件 {@code name};{@code joint=aligned} 还要顶面一致。</li>
 *   <li><b>高度规则</b>:父件 rigid 且子件 rigid 时,两个连接点按 {@code stepY} 垂直对齐;
 *       否则用 {@code WORLD_SURFACE_WG} 的高度把子件贴到地面(街道就是这么贴着地形走的)。</li>
 *   <li><b>不重叠</b>:每个新件必须完全落在"以起点为中心、半径 max_distance_from_center
 *       的盒子"里,而且不能和已经放下的任何结构件相交(原版用 VoxelShape 做的判定,
 *       这里换成等价的整数盒子判定)。</li>
 *   <li><b>expansion hack</b>({@code use_expansion_hack: true}):给矮结构件在垂直方向
 *       预留出下一层池子的高度,免得后面的件叠在一起。</li>
 *   <li><b>深度</b>:{@code size: 6},即最多接 6 层;到了最深层只用回退池
 *       ({@code terminators},把断头路封掉)。</li>
 * </ul>
 */
public final class VillageAssembly {

    /** 拼装要用到的两样外部信息:结构件本体、"这一列第一格空气的高度"。 */
    public interface Source {
        /** 按名字取结构件,取不到返回 null。 */
        VillageTemplate template(String name);

        /**
         * 原版 {@code ChunkGenerator#getFirstFreeHeight(x, z, WORLD_SURFACE_WG)}:
         * 该列最高实心方块<b>上面那一格</b>(也就是地表 + 1)。
         */
        int firstFreeHeight(int x, int z);
    }

    /** 元件 → 尺寸。feature 元件是 0x0x0,空元件返回 null。 */
    public interface Sizes {
        int[] of(VillagePools.Element element);
    }

    /** 拼好的一件:模板名 + 原点 + 旋转 + 包围盒。 */
    public static final class Piece {
        public final VillagePools.Element element;
        public final int x;
        public final int y;
        public final int z;
        /** 0..3(0=不转,1=顺时针 90°)。 */
        public final int rotation;
        /** 地面高度补偿(原版 {@code ground_level_delta})。 */
        public final int groundLevelDelta;
        public final int minX;
        public final int minY;
        public final int minZ;
        public final int maxX;
        public final int maxY;
        public final int maxZ;

        Piece(VillagePools.Element element, int x, int y, int z, int rotation, int groundLevelDelta, Box box) {
            this.element = element;
            this.x = x;
            this.y = y;
            this.z = z;
            this.rotation = rotation;
            this.groundLevelDelta = groundLevelDelta;
            this.minX = box.minX;
            this.minY = box.minY;
            this.minZ = box.minZ;
            this.maxX = box.maxX;
            this.maxY = box.maxY;
            this.maxZ = box.maxZ;
        }

        public boolean rigid() {
            return this.element.rigid;
        }

        public String template() {
            return this.element.template;
        }

        public String processors() {
            return this.element.processors;
        }

        public boolean feature() {
            return this.element.feature != null;
        }

        /** 这件当前的包围盒(可能被 expansion hack 在垂直方向撑大过)。 */
        Box box() {
            return new Box(this.minX, this.minY, this.minZ, this.maxX, this.maxY, this.maxZ);
        }

        @Override
        public String toString() {
            return (this.element.template != null ? this.element.template : "feature:" + this.element.feature)
                    + "@" + this.x + "," + this.y + "," + this.z + " rot=" + this.rotation
                    + " box=[" + this.minX + ".." + this.maxX + ", " + this.minY + ".." + this.maxY
                    + ", " + this.minZ + ".." + this.maxZ + "]";
        }
    }

    /* ------------------------------------------------------------------ 拼装 */

    /** 诊断开关:非 null 时按池子名统计连接点的尝试次数和失败原因(探针用)。 */
    public static java.util.Map<String, int[]> TRACE;

    private static void count(String pool, int index) {
        final java.util.Map<String, int[]> trace = TRACE;
        if (trace == null) {
            return;
        }
        int[] counters = trace.get(pool);
        if (counters == null) {
            counters = new int[5];
            trace.put(pool, counters);
        }
        counters[index]++;
    }

    /** 诊断:非 null 时记录连接点失败的细节(探针用,最多 200 条)。{@link #DETAIL_FILTER} 可以只记某些池子。 */
    public static java.util.List<String> DETAIL;

    /** 诊断:只记录池子名里含这个子串的失败细节。 */
    public static String DETAIL_FILTER;

    private static void detail(String message) {
        final java.util.List<String> detail = DETAIL;
        if (detail != null && detail.size() < 200) {
            detail.add(message);
        }
    }

    /**
     * 从平原村庄市中心开始拼一座完整村庄。
     *
     * @param seed          世界种子派生出来的随机种子(决定整座村庄的布局)
     * @param startX        起点结构件的 x(原版是起始区块的最小角)
     * @param startZ        起点结构件的 z
     * @param maxDepth      原版 {@code size},平原村庄是 6
     * @param expansionHack 原版 {@code use_expansion_hack},平原村庄是 true
     * @param maxDistance   原版 {@code max_distance_from_center},平原村庄是 80
     */
    public static List<Piece> plan(VillagePools pools, Source source, long seed,
                                   int startX, int startZ, int maxDepth,
                                   boolean expansionHack, int maxDistance) {
        return plan(pools, source, seed, startX, startZ, maxDepth, expansionHack, maxDistance,
                "minecraft:village/plains/town_centers");
    }

    /**
     * 通用拼图入口:起始池可以指定,所以同一套算法既能拼村庄也能拼远古城市。
     *
     * @param startPoolId 起始 template_pool(例如 {@code minecraft:ancient_city/city_center})
     */
    public static List<Piece> plan(VillagePools pools, Source source, long seed,
                                   int startX, int startZ, int maxDepth,
                                   boolean expansionHack, int maxDistance, String startPoolId) {        final List<Piece> pieces = new ArrayList<Piece>();
        final Sizes sizes = sizesOf(source);
        final Random random = new Random(seed);

        final VillagePools.Pool startPool = pools.get(startPoolId);
        if (startPool == null || startPool.size() == 0) {
            return pieces;
        }
        final VillagePools.Element startElement = startPool.random(random);
        final VillageTemplate startTemplate = templateOf(startElement, source);
        if (startTemplate == null) {
            return pieces;
        }
        final int rotation = random.nextInt(4);

        // 原版:先以 (startX, 0, startZ) 造件,再把 bbox.minY + 1 挪到地表高度
        Box startBox = box(startTemplate.sizeX, startTemplate.sizeY, startTemplate.sizeZ,
                startX, 0, startZ, rotation);
        final int centerX = (startBox.minX + startBox.maxX) / 2;
        final int centerZ = (startBox.minZ + startBox.maxZ) / 2;
        final int groundY = source.firstFreeHeight(centerX, centerZ);   // 地表 + 1
        final int originY = groundY - 1;
        startBox = startBox.moved(originY - startBox.minY);

        final Piece start = new Piece(startElement, startX, originY, startZ, rotation, 1, startBox);
        pieces.add(start);

        final Box allowed = new Box(centerX - maxDistance, groundY - maxDistance, centerZ - maxDistance,
                centerX + maxDistance, groundY + maxDistance, centerZ + maxDistance);
        final List<Box> occupied = new ArrayList<Box>();
        occupied.add(startBox);

        final Deque<State> queue = new ArrayDeque<State>();
        queue.addLast(new State(start, 0, null, Collections.<Box>emptyList()));

        while (!queue.isEmpty()) {
            final State current = queue.removeFirst();
            final Piece parent = current.piece;
            final int depth = current.depth;
            final VillageTemplate parentTemplate = templateOf(parent.element, source);
            if (parentTemplate == null) {
                continue;
            }
            final List<Jig> parentJigs = jigsaws(parentTemplate, parent.x, parent.y, parent.z, parent.rotation, random);

            outer:
            for (Jig parentJig : parentJigs) {
                final String poolId = parentJig.pool;
                if (poolId == null || "minecraft:empty".equals(poolId)) {
                    continue;
                }
                final VillagePools.Pool pool = pools.get(poolId);
                if (pool == null || pool.size() == 0) {
                    continue;
                }
                final VillagePools.Pool fallback = pools.get(pool.fallback);
                if (fallback == null || (fallback.size() == 0 && !"minecraft:empty".equals(fallback.id))) {
                    continue;
                }

                final String front = parentJig.front;
                final int attachX = parentJig.x + stepX(front);                final int attachY = parentJig.y + stepY(front);
                final int attachZ = parentJig.z + stepZ(front);
                final int parentRelativeY = parentJig.y - parent.minY;

                final List<VillagePools.Element> candidates = new ArrayList<VillagePools.Element>();
                // 到最深层就只接回退池(终止符)
                if (depth != maxDepth) {
                    candidates.addAll(pool.shuffled(random));
                }
                candidates.addAll(fallback.shuffled(random));
                count(poolId, 0);

                for (VillagePools.Element candidate : candidates) {
                    if (candidate.empty) {
                        // 原版:遇到空元件就停,不再试后面的
                        break;
                    }
                    final VillageTemplate childTemplate = templateOf(candidate, source);
                    if (childTemplate == null && candidate.feature == null) {
                        continue;
                    }
                    final boolean feature = childTemplate == null;

                    final List<Integer> rotations = new ArrayList<Integer>();
                    rotations.add(Integer.valueOf(0));
                    rotations.add(Integer.valueOf(1));
                    rotations.add(Integer.valueOf(2));
                    rotations.add(Integer.valueOf(3));
                    Collections.shuffle(rotations, random);

                    for (Integer rotationBox : rotations) {
                        final int childRotation = rotationBox.intValue();
                        final Box childBox0 = feature
                                ? new Box(0, 0, 0, 0, 0, 0)
                                : box(childTemplate.sizeX, childTemplate.sizeY, childTemplate.sizeZ,
                                0, 0, 0, childRotation);
                        final List<Jig> childJigs = feature
                                ? featureJigs()
                                : jigsaws(childTemplate, 0, 0, 0, childRotation, random);
                        final int childSizeX = feature ? 0 : childTemplate.sizeX;
                        final int childSizeY = feature ? 0 : childTemplate.sizeY;
                        final int childSizeZ = feature ? 0 : childTemplate.sizeZ;

                        // expansion hack:给这个件垂直方向预留出下一层池子的高度
                        int expand = 0;
                        if (expansionHack && (childBox0.maxY - childBox0.minY + 1) <= 16) {
                            for (Jig childJig : childJigs) {
                                if (!childBox0.contains(childJig.x + stepX(childJig.front),
                                        childJig.y + stepY(childJig.front),
                                        childJig.z + stepZ(childJig.front))) {
                                    continue;
                                }
                                final int own = maxSize(pools, childJig.pool, sizes);
                                final int back = maxSize(pools, fallbackId(pools, childJig.pool), sizes);
                                final int reserve = Math.max(own, back);
                                if (reserve > expand) {
                                    expand = reserve;
                                }
                            }
                        }

                        for (Jig childJig : childJigs) {
                            if (!canAttach(parentJig, childJig)) {
                                count(poolId, 1);
                                continue;
                            }
                            // 子件原点:让两个连接点对到一起
                            final int originX = attachX - childJig.x;
                            final int originZ = attachZ - childJig.z;
                            int childOriginY = attachY - childJig.y;
                            // 注意:这里的 minY 必须用 childOriginY —— 用错了(比如用了起点件的 originY)
                            // 包围盒会被后面的 shiftY 修正回来,但件原点不会,方块就会整体错位。
                            Box childBox = box(childSizeX, childSizeY, childSizeZ,
                                    originX, childOriginY, originZ, childRotation);

                            final int frontStepY = stepY(front);
                            final int vertical = parentRelativeY - childJig.y + frontStepY;
                            final boolean parentRigid = parent.element.rigid;
                            final boolean childRigid = candidate.rigid;
                            final int targetY;
                            if (parentRigid && childRigid) {
                                targetY = parent.minY + vertical;
                            } else {
                                targetY = source.firstFreeHeight(parentJig.x, parentJig.z) - childJig.y;
                            }
                            final int shiftY = targetY - childBox.minY;
                            childBox = childBox.moved(shiftY);
                            childOriginY += shiftY;

                            if (expand > 0) {
                                final int height = Math.max(expand + 1, childBox.maxY - childBox.minY);
                                if (childBox.minY + height > childBox.maxY) {
                                    childBox = childBox.withMaxY(childBox.minY + height);
                                }
                            }

                            // ---- 空地判定,照抄原版 JigsawPlacement ----
                            // 原版给每个结构件带着一份"空地形状":全局那份 = 允许范围 - 已放置的所有件;
                            // 但连接点落在父件包围盒里面时,它会改用"父件自己的包围盒"当空地,
                            // 于是子件被要求整个包在父件里(街道件 16x16 的四个空角就是给房子留的)。
                            // 少了这条,一间房子都接不上 —— 因为房子必然和街道的包围盒重叠。
                            final Box parentBox = parent.box();
                            final Box childFree;
                            final List<Box> childIgnore;
                            // 顺序和原版一致:先看"连接点在不在父件包围盒里面",再退回继承下来的空地形状
                            if (parentBox.contains(attachX, attachY, attachZ)) {
                                if (!parentBox.containsBox(childBox)) {
                                    count(poolId, 2);
                                    continue;
                                }
                                childFree = parentBox;
                                final List<Box> ignore = new ArrayList<Box>(current.ignore);
                                ignore.add(parentBox);
                                childIgnore = ignore;
                            } else if (current.free != null) {
                                // 父件自己就住在某个包围盒里:子件必须落进同一个盒子
                                if (!current.free.containsBox(childBox)) {
                                    count(poolId, 2);
                                    continue;
                                }
                                childFree = current.free;
                                childIgnore = current.ignore;
                            } else {
                                if (!allowed.containsBox(childBox)) {
                                    count(poolId, 2);
                                    continue;
                                }
                                childFree = null;
                                childIgnore = Collections.<Box>emptyList();
                            }
                            // 兄弟件之间仍然不许重叠(原版这里只看全局空地,会穿模)
                            if (intersectsAny(childBox, occupied, childIgnore)) {
                                count(poolId, 3);
                                if (DETAIL_FILTER == null || poolId.contains(DETAIL_FILTER)) {
                                    detail("相交 " + poolId + " ← " + candidate + " rot=" + childRotation
                                            + " box=" + childBox
                                            + " 父件=" + parent.element + " 父box=" + parentBox
                                            + " attach=" + attachX + "," + attachY + "," + attachZ
                                            + " 撞到 " + firstHit(childBox, occupied, childIgnore));
                                }
                                continue;
                            }
                            occupied.add(childBox);

                            final int delta = childRigid ? parent.groundLevelDelta - vertical : 1;
                            final Piece child = new Piece(candidate, originX, childOriginY, originZ,
                                    childRotation, delta, childBox);
                            pieces.add(child);
                            if (depth + 1 <= maxDepth) {
                                queue.addLast(new State(child, depth + 1, childFree, childIgnore));
                            }
                            // 这个连接点接上了,看下一个连接点(原版 continue block0)
                            count(poolId, 4);
                            continue outer;
                        }
                    }
                }
            }
        }
        return pieces;
    }

    /* ------------------------------------------------------------------ 判定 */

    /**
     * 和"空地"判定对应的相交检查:除了祖先包围盒({@code ignore})之外,不许和任何已放置的件相交。
     *
     * <p>原版用 {@code VoxelShape} 的并集做这件事,整数盒子的等价形式就是这个循环。</p>
     */
    private static boolean intersectsAny(Box candidate, List<Box> occupied, List<Box> ignore) {
        for (Box box : occupied) {
            if (ignore.contains(box)) {
                continue;
            }
            if (box.intersects(candidate)) {
                return true;
            }
        }
        return false;
    }

    private static Box firstHit(Box candidate, List<Box> occupied, List<Box> ignore) {
        for (Box box : occupied) {
            if (!ignore.contains(box) && box.intersects(candidate)) {
                return box;
            }
        }
        return null;
    }

    /** 广度优先队列里的一项:一件 + 深度 + 它继承到的"空地"上下文。 */
    private static final class State {
        final Piece piece;
        final int depth;
        /** null 表示全局模式(允许范围 - 已放置的件)。 */
        final Box free;
        /** 判定相交时要跳过的祖先包围盒。 */
        final List<Box> ignore;

        State(Piece piece, int depth, Box free, List<Box> ignore) {
            this.piece = piece;
            this.depth = depth;
            this.free = free;
            this.ignore = ignore;
        }
    }

    /** 原版 {@code JigsawBlock.canAttach}。 */
    private static boolean canAttach(Jig parent, Jig child) {
        if (!opposite(parent.front).equals(child.front)) {
            return false;
        }
        final boolean rollable = "rollable".equals(parent.joint);
        if (!rollable && !parent.top.equals(child.top)) {
            return false;
        }
        return parent.target.equals(child.name);
    }

    private static VillageTemplate templateOf(VillagePools.Element element, Source source) {
        if (element == null || element.empty) {
            return null;
        }
        if (element.template == null) {
            // list 元件:原版取第一个子元件来算连接点/尺寸
            if (element.children != null && !element.children.isEmpty()) {
                return templateOf(element.children.get(0), source);
            }
            return null;
        }
        return source.template(element.template);
    }

    private static Sizes sizesOf(final Source source) {
        return new Sizes() {
            @Override
            public int[] of(VillagePools.Element element) {
                if (element == null || element.empty) {
                    return null;
                }
                if (element.feature != null) {
                    return new int[]{0, 0, 0};
                }
                final VillageTemplate template = templateOf(element, source);
                if (template == null) {
                    return null;
                }
                return new int[]{template.sizeX, template.sizeY, template.sizeZ};
            }
        };
    }

    private static String fallbackId(VillagePools pools, String poolId) {
        if (poolId == null) {
            return null;
        }
        final VillagePools.Pool pool = pools.get(poolId);
        return pool == null ? null : pool.fallback;
    }

    private static int maxSize(VillagePools pools, String poolId, Sizes sizes) {
        if (poolId == null) {
            return 0;
        }
        final VillagePools.Pool pool = pools.get(poolId);
        return pool == null ? 0 : pool.maxSize(sizes);
    }

    /* ------------------------------------------------------------------ 连接点 */

    /** 结构件里的一个 jigsaw 连接点(已经旋转到世界坐标)。 */
    static final class Jig {
        final int x;
        final int y;
        final int z;
        final String front;
        final String top;
        final String pool;
        final String target;
        final String joint;
        final String name;
        final String finalState;

        Jig(int x, int y, int z, String front, String top, String pool, String target,
            String joint, String name, String finalState) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.front = front;
            this.top = top;
            this.pool = pool;
            this.target = target;
            this.joint = joint;
            this.name = name;
            this.finalState = finalState;
        }
    }

    /**
     * feature 元件的"虚拟连接点":原版 {@code FeaturePoolElement.getShuffledJigsawBlocks}
     * 固定返回一个朝下的 {@code minecraft:bottom} 连接点。
     */
    static List<Jig> featureJigs() {
        final List<Jig> list = new ArrayList<Jig>(1);
        list.add(new Jig(0, 0, 0, "down", "south", "minecraft:empty", "minecraft:empty",
                "rollable", "minecraft:bottom", "minecraft:air"));
        return list;
    }

    /**
     * 取出结构件里的全部 jigsaw 连接点,坐标和朝向都按 {@code rotation} 转好(原版
     * {@code getShuffledJigsawBlocks}),再洗牌。
     */
    static List<Jig> jigsaws(VillageTemplate template, int originX, int originY, int originZ,
                             int rotation, Random random) {
        final List<Jig> list = new ArrayList<Jig>();
        if (template == null) {
            return list;
        }
        for (int[] block : template.blocks) {
            final String state = template.palette[block[3]];
            if (!state.startsWith("minecraft:jigsaw")) {
                continue;
            }
            final Map<String, Object> nbt = block[4] < 0 ? null : template.blockNbt.get(block[4]);
            if (nbt == null) {
                continue;
            }
            final String orientation = property(state, "orientation", "north_up");
            final String[] parts = orientation.split("_");
            final String front = parts.length > 0 ? parts[0] : "north";
            final String top = parts.length > 1 ? parts[1] : "up";

            final int[] xz = StructureRotation.rotatePivot(block[0], block[2], rotation);
            list.add(new Jig(
                    originX + xz[0], originY + block[1], originZ + xz[1],
                    rotateDirection(front, rotation),
                    rotateDirection(top, rotation),
                    normalizePool(stringTag(nbt, "pool")),
                    stringTag(nbt, "target"),
                    jointOf(nbt, front),
                    stringTag(nbt, "name"),
                    stringTag(nbt, "final_state")));
        }
        Collections.shuffle(list, random);
        return list;
    }

    private static String normalizePool(String pool) {
        if (pool == null || pool.isEmpty()) {
            return null;
        }
        return pool.indexOf(':') < 0 ? "minecraft:" + pool : pool;
    }

    private static String jointOf(Map<String, Object> nbt, String front) {
        final Object joint = nbt.get("joint");
        if (joint instanceof String) {
            return (String) joint;
        }
        // 原版:没写 joint 时,水平朝向算 aligned,竖直朝向算 rollable
        final boolean horizontal = "north".equals(front) || "south".equals(front)
                || "east".equals(front) || "west".equals(front);
        return horizontal ? "aligned" : "rollable";
    }

    static String property(String state, String key, String fallback) {
        final int bracket = state.indexOf('[');
        if (bracket < 0) {
            return fallback;
        }
        final String inner = state.substring(bracket + 1, state.endsWith("]") ? state.length() - 1 : state.length());
        for (String property : inner.split(",")) {
            final int equals = property.indexOf('=');
            if (equals > 0 && key.equals(property.substring(0, equals).trim())) {
                return property.substring(equals + 1).trim();
            }
        }
        return fallback;
    }

    private static String stringTag(Map<String, Object> nbt, String key) {
        final Object value = nbt.get(key);
        return value instanceof String ? (String) value : "";
    }

    private static final String[] HORIZONTAL = {"north", "east", "south", "west"};

    static String rotateDirection(String direction, int rotation) {
        for (int i = 0; i < HORIZONTAL.length; i++) {
            if (HORIZONTAL[i].equals(direction)) {
                return HORIZONTAL[Math.floorMod(i + rotation, HORIZONTAL.length)];
            }
        }
        return direction;
    }

    private static String opposite(String direction) {
        if ("north".equals(direction)) {
            return "south";
        }
        if ("south".equals(direction)) {
            return "north";
        }
        if ("east".equals(direction)) {
            return "west";
        }
        if ("west".equals(direction)) {
            return "east";
        }
        if ("up".equals(direction)) {
            return "down";
        }
        if ("down".equals(direction)) {
            return "up";
        }
        return direction;
    }

    static int stepX(String direction) {
        if ("east".equals(direction)) {
            return 1;
        }
        return "west".equals(direction) ? -1 : 0;
    }

    static int stepZ(String direction) {
        if ("south".equals(direction)) {
            return 1;
        }
        return "north".equals(direction) ? -1 : 0;
    }

    static int stepY(String direction) {
        if ("up".equals(direction)) {
            return 1;
        }
        return "down".equals(direction) ? -1 : 0;
    }

    /* ------------------------------------------------------------------ 包围盒 */

    /**
     * 结构件包围盒,和原版 {@code StructureTemplate#getBoundingBox(pos, rotation)} 一致:
     * 取局部 (0,0,0) 和 (size-1) 两个角旋转后的包络,再平移到原点。
     * 尺寸为 0 的元件(feature)按原版当 1x1x1 处理。
     */
    static Box box(int sizeX, int sizeY, int sizeZ, int originX, int originY, int originZ, int rotation) {
        if (sizeX <= 0 || sizeY <= 0 || sizeZ <= 0) {
            return new Box(originX, originY, originZ, originX, originY, originZ);
        }
        final int[] a = StructureRotation.rotatePivot(0, 0, rotation);
        final int[] b = StructureRotation.rotatePivot(sizeX - 1, sizeZ - 1, rotation);
        return new Box(
                originX + Math.min(a[0], b[0]),
                originY,
                originZ + Math.min(a[1], b[1]),
                originX + Math.max(a[0], b[0]),
                originY + sizeY - 1,
                originZ + Math.max(a[1], b[1]));
    }

    static final class Box {
        final int minX;
        final int minY;
        final int minZ;
        final int maxX;
        final int maxY;
        final int maxZ;

        Box(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
            this.minX = minX;
            this.minY = minY;
            this.minZ = minZ;
            this.maxX = maxX;
            this.maxY = maxY;
            this.maxZ = maxZ;
        }

        boolean contains(int x, int y, int z) {
            return x >= this.minX && x <= this.maxX
                    && y >= this.minY && y <= this.maxY
                    && z >= this.minZ && z <= this.maxZ;
        }

        boolean containsBox(Box other) {
            return other.minX >= this.minX && other.maxX <= this.maxX
                    && other.minY >= this.minY && other.maxY <= this.maxY
                    && other.minZ >= this.minZ && other.maxZ <= this.maxZ;
        }

        boolean intersects(Box other) {
            return this.minX <= other.maxX && this.maxX >= other.minX
                    && this.minY <= other.maxY && this.maxY >= other.minY
                    && this.minZ <= other.maxZ && this.maxZ >= other.minZ;
        }

        Box moved(int dy) {
            return new Box(this.minX, this.minY + dy, this.minZ, this.maxX, this.maxY + dy, this.maxZ);
        }

        Box withMaxY(int newMaxY) {
            return new Box(this.minX, this.minY, this.minZ, this.maxX, newMaxY, this.maxZ);
        }

        /**
         * 值相等。{@code ignore} 列表里存的是"祖先包围盒",而 {@code occupied} 里存的是原来的实例,
         * 两个是不同对象 —— 不按值比较的话跳过判定永远失效,房子的村民/铁傀儡一个都放不上去。
         */
        @Override
        public boolean equals(Object other) {
            if (this == other) {
                return true;
            }
            if (!(other instanceof Box)) {
                return false;
            }
            final Box box = (Box) other;
            return this.minX == box.minX && this.minY == box.minY && this.minZ == box.minZ
                    && this.maxX == box.maxX && this.maxY == box.maxY && this.maxZ == box.maxZ;
        }

        @Override
        public int hashCode() {
            int result = this.minX;
            result = 31 * result + this.minY;
            result = 31 * result + this.minZ;
            result = 31 * result + this.maxX;
            result = 31 * result + this.maxY;
            result = 31 * result + this.maxZ;
            return result;
        }

        @Override
        public String toString() {
            return "[" + this.minX + ".." + this.maxX + ", " + this.minY + ".." + this.maxY
                    + ", " + this.minZ + ".." + this.maxZ + "]";
        }
    }
}
