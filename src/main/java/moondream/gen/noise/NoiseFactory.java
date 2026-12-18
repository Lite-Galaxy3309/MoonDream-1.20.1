package moondream.gen.noise;

/**
 * Reproduces <em>exactly</em> how 23w13a_or_b derives the {@link RandomSource} handed to
 * {@link NormalNoise} for a registry id, and how the {@link BlendedNoise} behind
 * {@code minecraft:blend_density} is seeded.
 *
 * <h2>Seed derivation (verbatim from RandomState.java)</h2>
 * <ul>
 *   <li><b>RandomState.java:47</b> —
 *       {@code this.random = noiseGeneratorSettings.getRandomSource().newInstance(l).forkPositional();}
 *       This is the root factory. {@code getRandomSource()} (NoiseGeneratorSettings) is
 *       {@code WorldgenRandom.Algorithm.XOROSHIRO} unless {@code legacy_random_source} is true, in
 *       which case it is {@code LEGACY}; {@code newInstance(seed)} is therefore
 *       {@code new XoroshiroRandomSource(worldSeed)} (which consumes
 *       {@code RandomSupport.upgradeSeedTo128bit}) or {@code new LegacyRandomSource(worldSeed)},
 *       and {@code forkPositional()} then burns <b>2 longs</b> (xoroshiro) or <b>1 long</b>
 *       (legacy) to seed the factory.</li>
 *   <li><b>Noises.java:82</b> —
 *       {@code NormalNoise.create(positionalRandomFactory.fromHashOf(reference.unwrapKey().orElseThrow().location()), ...)}.
 *       So the per-noise seed is {@code root.fromHashOf("minecraft:<id>")} — MD5 for the xoroshiro
 *       factory, {@code String.hashCode()} for the legacy factory. <b>This</b> is the line the
 *       per-noise seed derivation comes from (reached via RandomState.java:129
 *       {@code getOrCreateNoise} → {@code Noises.instantiate}).</li>
 *   <li><b>RandomState.java:90</b> — inside {@code NoiseWiringHelper.wrapNew},
 *       {@code RandomSource randomSource = bl ? this.newLegacyInstance(0L) : RandomState.this.random.fromHashOf(new ResourceLocation("terrain"));}
 *       i.e. the blended-noise instance is re-seeded from {@code root.fromHashOf("minecraft:terrain")},
 *       or from a brand-new {@code LegacyRandomSource(worldSeed + 0L)} when
 *       {@code legacy_random_source} is set, and then {@code blendedNoise.withNewRandom(randomSource)}
 *       rebuilds its three Perlin noises. Note the legacy branch ignores the root factory entirely.</li>
 *   <li><b>RandomState.java:62</b>/<b>:63</b> and <b>:71</b>/<b>:75</b> — with
 *       {@code legacy_random_source = true}, {@code NormalNoise}s for {@code minecraft:temperature}
 *       and {@code minecraft:vegetation} are <em>not</em> taken from the registry at all: they are
 *       {@code NormalNoise.createLegacyNetherBiome(new LegacyRandomSource(worldSeed + 0L), new NoiseParameters(-7, 1.0, 1.0))}
 *       and {@code ... + 1L} respectively. {@code minecraft:offset} is likewise special-cased at
 *       <b>:79</b> to {@code NoiseParameters(0, 0.0)} through the (legacy) positional factory.</li>
 * </ul>
 *
 * <p>Because {@code PositionalRandomFactory} is immutable and {@code fromHashOf} does not advance any
 * state, nothing else that {@code RandomState} does (aquifer/ore factories, surface system) can shift
 * these values — so a single static derivation per id is faithful.</p>
 *
 * <p>Not reproduced: the per-{@code RandomState} memoisation ({@code ConcurrentHashMap}); these
 * factories are pure, so callers may cache the results themselves.</p>
 */
public final class NoiseFactory {
    /** {@code new ResourceLocation("terrain")} in RandomState.java:90. */
    public static final String TERRAIN = "minecraft:terrain";
    /** {@code Noises.SHIFT} = {@code new ResourceLocation("offset")}; the legacy flag special-cases it. */
    public static final String OFFSET = "minecraft:offset";

    /** {@code NoiseRouterData.java:83} BASE_3D_NOISE_OVERWORLD = createUnseeded(0.25, 0.125, 80.0, 160.0, 8.0) */
    public static final double[] OVERWORLD_BLEND = {0.25, 0.125, 80.0, 160.0, 8.0};
    /** {@code NoiseRouterData.java:84} BASE_3D_NOISE_NETHER = createUnseeded(0.25, 0.375, 80.0, 60.0, 8.0) */
    public static final double[] NETHER_BLEND = {0.25, 0.375, 80.0, 60.0, 8.0};
    /** {@code NoiseRouterData.java:85} BASE_3D_NOISE_END = createUnseeded(0.25, 0.25, 80.0, 160.0, 4.0) */
    public static final double[] END_BLEND = {0.25, 0.25, 80.0, 160.0, 4.0};

    private NoiseFactory() {
    }

    /**
     * Equivalent to {@code RandomState.getOrCreateNoise(...)} with {@code legacy_random_source: false}
     * (the only mode a 1.20.1 Paper plugin can encounter; 1.20.1 has no legacy flag).
     */
    public static NormalNoise normalNoise(long worldSeed, String noiseId) {
        return normalNoise(worldSeed, noiseId, false);
    }

    /**
     * @param legacyRandomSource {@code NoiseGeneratorSettings.useLegacyRandomSource()}
     *                           ({@code legacy_random_source} in the settings JSON)
     */
    public static NormalNoise normalNoise(long worldSeed, String noiseId, boolean legacyRandomSource) {
        String id = canonicalId(noiseId);
        if (legacyRandomSource) {
            // RandomState.java:71/75 — the legacy nether-biome overrides, amplitudes [-7, 1.0, 1.0].
            if ("minecraft:temperature".equals(id)) {
                return NormalNoise.createLegacyNetherBiome(new LegacyRandomSource(worldSeed + 0L), new NormalNoise.NoiseParameters(-7, 1.0, 1.0));
            }
            if ("minecraft:vegetation".equals(id)) {
                return NormalNoise.createLegacyNetherBiome(new LegacyRandomSource(worldSeed + 1L), new NormalNoise.NoiseParameters(-7, 1.0, 1.0));
            }
            // RandomState.java:79 — Noises.SHIFT through the legacy positional factory, amplitudes [0.0].
            if (OFFSET.equals(id)) {
                return NormalNoise.create(rootPositional(worldSeed, true).fromHashOf(OFFSET), new NormalNoise.NoiseParameters(0, 0.0));
            }
        }
        NormalNoise.NoiseParameters parameters = VanillaNoises.get(id);
        if (parameters == null) {
            throw new IllegalArgumentException("No vanilla noise parameters for id '" + id
                    + "'; add it to VanillaNoises (copy from NoiseData.java). Known ids: " + VanillaNoises.all().keySet());
        }
        return NormalNoise.create(rootPositional(worldSeed, legacyRandomSource).fromHashOf(id), parameters);
    }

    /** {@code RandomState.java:47} — {@code algorithm.newInstance(worldSeed).forkPositional()}. */
    public static PositionalRandomFactory rootPositional(long worldSeed, boolean legacyRandomSource) {
        if (legacyRandomSource) {
            return new LegacyRandomSource(worldSeed).forkPositional();
        }
        return new XoroshiroRandomSource(worldSeed).forkPositional();
    }

    /**
     * {@code RandomState.java:90} + {@code BlendedNoise.withNewRandom}: the density function is
     * re-seeded from {@code root.fromHashOf("minecraft:terrain")}, or from
     * {@code new LegacyRandomSource(worldSeed)} when the legacy flag is set.
     *
     * @param xzScale              {@code xz_scale} in the JSON
     * @param yScale               {@code y_scale}
     * @param xzFactor             {@code xz_factor}
     * @param yFactor              {@code y_factor}
     * @param smearScaleMultiplier {@code smear_scale_multiplier}
     */
    public static BlendedNoise blendedNoise(long worldSeed, boolean legacyRandomSource,
                                            double xzScale, double yScale, double xzFactor, double yFactor, double smearScaleMultiplier) {
        RandomSource randomSource = legacyRandomSource
                ? new LegacyRandomSource(worldSeed + 0L)
                : rootPositional(worldSeed, false).fromHashOf(TERRAIN);
        return new BlendedNoise(randomSource, xzScale, yScale, xzFactor, yFactor, smearScaleMultiplier);
    }

    /** Overworld {@code minecraft:blend_density} parameters (0.25, 0.125, 80.0, 160.0, 8.0). */
    public static BlendedNoise blendedNoise(long worldSeed) {
        return blendedNoise(worldSeed, false);
    }

    /** Overworld {@code minecraft:blend_density} parameters, explicit legacy flag. */
    public static BlendedNoise blendedNoise(long worldSeed, boolean legacyRandomSource) {
        return blendedNoise(worldSeed, legacyRandomSource,
                OVERWORLD_BLEND[0], OVERWORLD_BLEND[1], OVERWORLD_BLEND[2], OVERWORLD_BLEND[3], OVERWORLD_BLEND[4]);
    }

    /**
     * Convenience only: accepts "surface" as well as "minecraft:surface". Vanilla ids always carry the
     * namespace, and the hash is taken over the canonical form, so both spellings give identical noise.
     */
    private static String canonicalId(String noiseId) {
        return noiseId.indexOf(':') >= 0 ? noiseId : "minecraft:" + noiseId;
    }
}
