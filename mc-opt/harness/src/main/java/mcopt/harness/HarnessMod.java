package mcopt.harness;

import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.Mod;
import cpw.mods.fml.common.event.FMLServerStartedEvent;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.TickEvent;
import net.minecraft.server.MinecraftServer;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;

/**
 * Differential test harness. Configured with system properties:
 *   harness.ticks      ticks to simulate before shutting down (default 600)
 *   harness.every      checkpoint interval in ticks (default 20)
 *   harness.denseFrom  checkpoint every tick from this tick on (to pin down a divergence)
 *   harness.out        output directory (default harness-out)
 *   harness.dumpTicks  comma-separated ticks to write full text dumps for
 *   harness.bot        spawn the bot player (default true)
 *   harness.botPath    still | line (default line)
 *   harness.seed       seed for all unseeded randomness
 *   harness.fast       tick without sleeping (default true)
 *   harness.canary     self-test: at this tick shift one entity's posX by 1 ulp,
 *                      which a correct harness must report as a divergence
 */
@Mod(modid = "mcopt_harness", name = "mcopt differential harness", version = "0.1.0",
    acceptableRemoteVersions = "*")
public class HarnessMod {
    private static final Logger LOG = LogManager.getLogger("mcopt-harness");

    private final int ticks = Integer.getInteger("harness.ticks", 600);
    private final int every = Integer.getInteger("harness.every", 20);
    private final int denseFrom = Integer.getInteger("harness.denseFrom", Integer.MAX_VALUE);
    private final File out = new File(System.getProperty("harness.out", "harness-out"));
    private final Set<Integer> dumpTicks = new HashSet<>();
    private final int canaryTick = Integer.getInteger("harness.canary", -1);

    private Snapshotter snap;
    private Bot bot;
    private int tick;
    private long startNanos;
    private boolean finished;

    @Mod.EventHandler
    public void serverStarted(FMLServerStartedEvent event) throws Exception {
        String d = System.getProperty("harness.dumpTicks", "");
        for (String s : d.split(",")) {
            if (!s.trim().isEmpty()) dumpTicks.add(Integer.parseInt(s.trim()));
        }
        snap = new Snapshotter(out);
        if (!"false".equals(System.getProperty("harness.bot"))) {
            bot = new Bot(MinecraftServer.getServer());
        }
        LOG.info("harness: seed={} ticks={} every={} out={} patchedSites={}",
            Hooks.SEED, ticks, every, out.getAbsolutePath(), HarnessTransformer.patchedSites);
        snap.snapshot(0, bot, dumpTicks.contains(0));
        FMLCommonHandler.instance().bus().register(this);
        startNanos = System.nanoTime();
    }

    private void canary() {
        for (Object o : MinecraftServer.getServer().worldServerForDimension(0).loadedEntityList) {
            net.minecraft.entity.Entity e = (net.minecraft.entity.Entity) o;
            if (e instanceof net.minecraft.entity.player.EntityPlayer) continue;
            double before = e.posX;
            e.setPosition(Math.nextUp(e.posX), e.posY, e.posZ);
            LOG.warn("harness: CANARY moved entity {} ({}) posX {} -> {}", e.getEntityId(),
                e.getClass().getSimpleName(), before, e.posX);
            return;
        }
        LOG.warn("harness: CANARY found no entity to move");
    }

    @SubscribeEvent
    public void onServerTick(TickEvent.ServerTickEvent event) throws Exception {
        if (event.phase != TickEvent.Phase.END || finished) return;
        tick++;
        if (bot != null) bot.tick(tick);
        if (tick == canaryTick) canary();
        boolean dump = dumpTicks.contains(tick);
        if (tick % every == 0 || tick >= denseFrom || tick == ticks || dump) {
            snap.snapshot(tick, bot, dump);
        }
        if (tick >= ticks) {
            finished = true;
            long ms = (System.nanoTime() - startNanos) / 1000000L;
            snap.close();
            try (Writer w = new OutputStreamWriter(new FileOutputStream(new File(out, "done.txt")), StandardCharsets.UTF_8)) {
                w.write("ticks=" + tick + "\nwall_ms=" + ms + "\nms_per_tick=" + (ms / (double) tick)
                    + "\npatched_sites=" + HarnessTransformer.patchedSites + "\n");
            }
            LOG.info("harness: finished {} ticks in {} ms, shutting down", tick, ms);
            MinecraftServer.getServer().initiateShutdown();
        }
    }
}
