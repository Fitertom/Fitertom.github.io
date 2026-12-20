package mcopt.harness;

import cpw.mods.fml.relauncher.ReflectionHelper;
import net.minecraft.entity.Entity;
import net.minecraft.nbt.NBTBase;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagString;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.AnvilChunkLoader;
import net.minecraftforge.common.DimensionManager;

import java.io.BufferedWriter;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * Captures the observable game state as a list of (key, hash) records:
 * every loaded chunk (blocks, metadata, light, heightmap, biomes, entities, tile
 * entities, scheduled ticks), the ordered entity list (update order matters),
 * the ordered tile entity list, world info, the bot, and global counters.
 */
public final class Snapshotter {
    private static final Method WRITE_CHUNK = ReflectionHelper.findMethod(AnvilChunkLoader.class, null,
        new String[]{"writeChunkToNBT", "func_75820_a"}, Chunk.class, World.class, NBTTagCompound.class);
    private static final Field NEXT_ENTITY_ID = ReflectionHelper.findField(Entity.class, "nextEntityID", "field_70152_a");

    private final AnvilChunkLoader loader = new AnvilChunkLoader(new File("harness-unused"));
    private final Writer hashes;
    private final File dumpRoot;

    Snapshotter(File outDir) throws IOException {
        outDir.mkdirs();
        hashes = new BufferedWriter(new OutputStreamWriter(
            new FileOutputStream(new File(outDir, "hashes.tsv")), StandardCharsets.UTF_8));
        dumpRoot = new File(outDir, "dump");
    }

    void close() throws IOException {
        hashes.close();
    }

    void snapshot(int tick, Bot bot, boolean dump) throws Exception {
        Integer[] dims = DimensionManager.getIDs();
        Arrays.sort(dims);
        for (int dim : dims) {
            WorldServer w = DimensionManager.getWorld(dim);
            if (w == null) continue;

            NBTTagCompound info = w.getWorldInfo().getNBTTagCompound();
            info.removeTag("LastPlayed"); // wall clock
            record(tick, dim, "world", info, dump);

            List<Chunk> chunks = new ArrayList<>((List<Chunk>) w.theChunkProviderServer.loadedChunks);
            Collections.sort(chunks, new Comparator<Chunk>() {
                @Override
                public int compare(Chunk a, Chunk b) {
                    return a.xPosition != b.xPosition ? Integer.compare(a.xPosition, b.xPosition)
                        : Integer.compare(a.zPosition, b.zPosition);
                }
            });
            NBTTagList loadedOrder = new NBTTagList();
            for (Chunk c : chunks) {
                loadedOrder.appendTag(new NBTTagString(c.xPosition + "," + c.zPosition));
                boolean hadEntities = c.hasEntities;
                NBTTagCompound nbt = new NBTTagCompound();
                WRITE_CHUNK.invoke(loader, c, w, nbt);
                c.hasEntities = hadEntities;
                record(tick, dim, "chunk:" + c.xPosition + "," + c.zPosition, nbt, dump);
            }
            record(tick, dim, "loaded-chunks", loadedOrder, dump);

            NBTTagList ents = new NBTTagList();
            for (Object o : w.loadedEntityList) {
                Entity e = (Entity) o;
                NBTTagCompound n = new NBTTagCompound();
                n.setString("class", e.getClass().getName());
                n.setInteger("id", e.getEntityId());
                n.setBoolean("dead", e.isDead);
                NBTTagCompound data = new NBTTagCompound();
                e.writeToNBT(data);
                n.setTag("data", data);
                ents.appendTag(n);
            }
            record(tick, dim, "entities", ents, dump);

            NBTTagList tes = new NBTTagList();
            for (Object o : w.loadedTileEntityList) {
                TileEntity te = (TileEntity) o;
                tes.appendTag(new NBTTagString(te.getClass().getName() + "@" + te.xCoord + "," + te.yCoord + "," + te.zCoord));
            }
            record(tick, dim, "tile-entity-order", tes, dump);
        }

        NBTTagCompound global = new NBTTagCompound();
        global.setInteger("nextEntityID", NEXT_ENTITY_ID.getInt(null));
        record(tick, 0, "global", global, dump);

        if (bot != null) {
            NBTTagCompound p = new NBTTagCompound();
            bot.player.writeToNBT(p);
            record(tick, 0, "bot", p, dump);
        }
        hashes.flush();
    }

    private void record(int tick, int dim, String key, NBTBase nbt, boolean dump) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(16384);
        CanonicalNbt.write(nbt, new DataOutputStream(bytes));
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray());
        StringBuilder hex = new StringBuilder(32);
        for (int i = 0; i < 16; i++) hex.append(String.format("%02x", digest[i]));
        hashes.write(tick + "\t" + dim + "\t" + key + "\t" + hex + "\n");

        if (dump) {
            File dir = new File(dumpRoot, "t" + tick + "/d" + dim);
            dir.mkdirs();
            StringBuilder sb = new StringBuilder();
            CanonicalNbt.dump(nbt, "", sb);
            sb.append('\n');
            try (Writer wr = new OutputStreamWriter(
                new FileOutputStream(new File(dir, key.replace(':', '_') + ".txt")), StandardCharsets.UTF_8)) {
                wr.write(sb.toString());
            }
        }
    }
}
