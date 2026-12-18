package moondream.gen.noise;

/**
 * Port of {@code net.minecraft.world.level.levelgen.synth.NoiseUtils} (23w13a_or_b).
 *
 * <p>{@code biasTowardsExtreme} is kept because it lives here in vanilla, though nothing in the noise
 * graph calls it (surface rules do). The two {@code parityNoiseOctaveConfigString} debug helpers are
 * dropped — they reference the permutation table for {@code @VisibleForTesting} dumps only.</p>
 */
public final class NoiseUtils {
    private NoiseUtils() {
    }

    public static double biasTowardsExtreme(double value, double bias) {
        return value + Math.sin(Math.PI * value) * bias / Math.PI;
    }
}
