package moondream.gen.noise;

/**
 * Port of {@code net.minecraft.world.level.levelgen.PositionalRandomFactory} (23w13a_or_b).
 *
 * <p>Dropped: the {@code at(BlockPos)} and {@code fromHashOf(ResourceLocation)} overloads (they only
 * need Bukkit/MC types; call {@link #at(int, int, int)} / {@link #fromHashOf(String)} directly with
 * {@code location.toString()}), and the {@code @VisibleForTesting parityConfigString} debug method.</p>
 */
public interface PositionalRandomFactory {
    /** {@code fromHashOf(String)} — e.g. "minecraft:surface" or "octave_-6". */
    RandomSource fromHashOf(String name);

    /** {@code at(int, int, int)} — seeded from {@code Mth.getSeed(x, y, z)}. */
    RandomSource at(int x, int y, int z);
}
