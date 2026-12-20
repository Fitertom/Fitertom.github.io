package mcopt.harness;

import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Static replacements that the transformer redirects game code to.
 *
 * Every source of "unseeded" randomness gets a deterministic seed derived from
 * (global seed, call site, how many times that call site has been hit). Keying by
 * call site keeps unrelated code (other threads, other mods) from shifting each
 * other's sequences.
 */
public final class Hooks {
    public static final long SEED = Long.getLong("harness.seed", 0x5EEDL);
    public static final boolean FAST = !"false".equals(System.getProperty("harness.fast"));

    private static final ConcurrentHashMap<String, AtomicLong> COUNTERS = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, Random> SITE_RANDOMS = new ConcurrentHashMap<>();

    private Hooks() {
    }

    // ---- randomness -------------------------------------------------------

    private static long fnv64(String s) {
        long h = 0xcbf29ce484222325L;
        for (int i = 0; i < s.length(); i++) {
            h ^= s.charAt(i);
            h *= 0x100000001b3L;
        }
        return h;
    }

    private static long mix(long z) {
        z = (z ^ (z >>> 30)) * 0xbf58476d1ce4e5b9L;
        z = (z ^ (z >>> 27)) * 0x94d049bb133111ebL;
        return z ^ (z >>> 31);
    }

    private static long nextSeed(String site) {
        AtomicLong c = COUNTERS.get(site);
        if (c == null) {
            AtomicLong fresh = new AtomicLong();
            c = COUNTERS.putIfAbsent(site, fresh);
            if (c == null) c = fresh;
        }
        long n = c.getAndIncrement();
        return mix(SEED ^ fnv64(site) ^ (n * 0x9E3779B97F4A7C15L));
    }

    private static Random siteRandom(String site) {
        Random r = SITE_RANDOMS.get(site);
        if (r == null) {
            Random fresh = new Random(mix(SEED ^ fnv64(site)));
            r = SITE_RANDOMS.putIfAbsent(site, fresh);
            if (r == null) r = fresh;
        }
        return r;
    }

    /** Replaces {@code new Random()}. */
    public static Random newRandom(String site) {
        return new Random(nextSeed(site));
    }

    /** Replaces {@code Math.random()}. */
    public static double mathRandom(String site) {
        return siteRandom(site).nextDouble();
    }

    /** Replaces {@code UUID.randomUUID()}. */
    public static UUID randomUUID(String site) {
        long msb = nextSeed(site);
        long lsb = nextSeed(site);
        msb = (msb & ~0xF000L) | 0x4000L;               // version 4
        lsb = (lsb & 0x3FFFFFFFFFFFFFFFL) | 0x8000000000000000L; // IETF variant
        return new UUID(msb, lsb);
    }

    /** Replaces {@code Collections.shuffle(List)}. */
    public static void shuffle(List<?> list, String site) {
        Collections.shuffle(list, siteRandom(site));
    }

    // ---- chunk IO ---------------------------------------------------------

    public static final boolean SYNC_CHUNK_IO = !"false".equals(System.getProperty("harness.syncChunkIO"));

    /**
     * Replaces ChunkIOExecutor.queueChunkLoad. Forge loads already-generated chunks
     * on a worker thread and hands them to the server thread whenever the disk read
     * finishes, so *when* a chunk appears depends on IO timing. Here the load
     * completes immediately: one of the orderings the real game can produce, and the
     * same one on both sides of a comparison.
     */
    public static void queueChunkLoad(net.minecraft.world.World world,
                                      net.minecraft.world.chunk.storage.AnvilChunkLoader loader,
                                      net.minecraft.world.gen.ChunkProviderServer provider,
                                      int x, int z, Runnable runnable) {
        if (!SYNC_CHUNK_IO) {
            net.minecraftforge.common.chunkio.ChunkIOExecutor.queueChunkLoad(world, loader, provider, x, z, runnable);
            return;
        }
        net.minecraftforge.common.chunkio.ChunkIOExecutor.syncChunkLoad(world, loader, provider, x, z);
        runnable.run();
    }

    /**
     * Replaces ThreadedFileIOBase.queueIO. Vanilla writes chunks on a background
     * thread, and AnvilChunkLoader drops a chunk from its "pending" set *before*
     * the write lands on disk, so a chunk requested in that window gets
     * regenerated from scratch (the classic chunk-rollback race). Here the write
     * happens immediately on the calling thread.
     */
    public static void queueIO(net.minecraft.world.storage.ThreadedFileIOBase io,
                               net.minecraft.world.storage.IThreadedFileIO task) {
        if (!SYNC_CHUNK_IO) {
            io.queueIO(task);
            return;
        }
        while (task.writeNextIO()) {
            // drain
        }
    }

    // ---- fast ticking -----------------------------------------------------

    private static long fakeNow = Long.MIN_VALUE;

    /**
     * Replaces MinecraftServer.getSystemTimeMillis() inside MinecraftServer.run().
     * In fast mode every call pretends 51 ms have passed, so the loop runs one tick
     * per iteration without waiting. Tick count stays the unit of simulation, so
     * this does not change game logic.
     */
    public static synchronized long clock() {
        long real = System.nanoTime() / 1000000L;
        if (!FAST) return real;
        if (fakeNow == Long.MIN_VALUE) fakeNow = real;
        fakeNow += 51L;
        return fakeNow;
    }

    /** Replaces Thread.sleep(long) inside MinecraftServer.run(). */
    public static void sleep(long ms) throws InterruptedException {
        if (FAST) {
            Thread.yield();
        } else {
            Thread.sleep(ms);
        }
    }
}
