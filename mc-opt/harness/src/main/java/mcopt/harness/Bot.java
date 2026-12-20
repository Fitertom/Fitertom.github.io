package mcopt.harness;

import com.mojang.authlib.GameProfile;
import cpw.mods.fml.relauncher.ReflectionHelper;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelOutboundHandlerAdapter;
import io.netty.channel.ChannelPromise;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.util.ReferenceCountUtil;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.network.NetHandlerPlayServer;
import net.minecraft.network.NetworkManager;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.management.ItemInWorldManager;
import net.minecraft.util.ChunkCoordinates;
import net.minecraft.world.WorldServer;

import java.lang.reflect.Field;
import java.util.Queue;
import java.util.UUID;

/**
 * A fake connected player. Without a player the server does almost nothing
 * (no mob spawning, no random block ticks, no chunk loading), so the bot is what
 * makes the simulation representative. Its NetworkManager is backed by an open
 * in-memory channel that silently drops every outgoing packet.
 *
 * Paths: "still" (hover above spawn) or "line" (fly along +X at harness.botSpeed
 * blocks/tick, at y=harness.botY), which forces chunk generation/loading/unloading.
 */
public final class Bot {
    private static final Field CHANNEL =
        ReflectionHelper.findField(NetworkManager.class, "channel", "field_150746_k");
    private static final Field OUT_QUEUE =
        ReflectionHelper.findField(NetworkManager.class, "outboundPacketsQueue", "field_150745_j");

    private final MinecraftServer server;
    private final NetworkManager net;
    final EntityPlayerMP player;
    private final String path;
    private final double speed;
    private final double startX, startY, startZ;

    Bot(MinecraftServer server) {
        this.server = server;
        this.path = System.getProperty("harness.botPath", "line");
        this.speed = Double.parseDouble(System.getProperty("harness.botSpeed", "0.6"));

        WorldServer ws = server.worldServerForDimension(0);
        GameProfile profile = new GameProfile(new UUID(0x484152_4E455353L, 0x426F74_0000_0001L), "HarnessBot");
        player = new EntityPlayerMP(server, ws, profile, new ItemInWorldManager(ws));
        net = new NetworkManager(false);
        try {
            CHANNEL.set(net, new EmbeddedChannel(new ChannelOutboundHandlerAdapter() {
                @Override
                public void write(ChannelHandlerContext ctx, Object msg, ChannelPromise promise) {
                    ReferenceCountUtil.release(msg);
                    promise.setSuccess();
                }
            }));
        } catch (IllegalAccessException e) {
            throw new RuntimeException(e);
        }
        new NetHandlerPlayServer(server, net, player);

        ChunkCoordinates sp = ws.getSpawnPoint();
        startX = sp.posX + 0.5;
        startZ = sp.posZ + 0.5;
        if ("still".equals(path)) {
            startY = ws.getTopSolidOrLiquidBlock(sp.posX, sp.posZ) + 2;
        } else {
            startY = Double.parseDouble(System.getProperty("harness.botY", "100"));
        }
        player.setLocationAndAngles(startX, startY, startZ, 0f, 0f);
        player.capabilities.disableDamage = true;
        player.capabilities.allowFlying = true;
        player.capabilities.isFlying = true;

        server.getConfigurationManager().playerLoggedIn(player);
        drain();
    }

    /** Mirrors what NetHandlerPlayServer.processPlayer does for one movement packet. */
    void tick(int tick) {
        double x = startX, z = startZ;
        if ("line".equals(path)) x = startX + speed * tick;
        player.onUpdateEntity();
        player.setPositionAndRotation(x, startY, z, -90f, 0f);
        server.getConfigurationManager().updatePlayerPertinentChunks(player);
        player.getServerForPlayer().updateEntity(player);
        drain();
    }

    private void drain() {
        try {
            ((Queue<?>) OUT_QUEUE.get(net)).clear();
        } catch (IllegalAccessException e) {
            throw new RuntimeException(e);
        }
    }
}
