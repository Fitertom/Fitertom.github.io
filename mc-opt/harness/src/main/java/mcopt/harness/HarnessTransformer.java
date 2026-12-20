package mcopt.harness;

import net.minecraft.launchwrapper.IClassTransformer;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;

import java.nio.charset.StandardCharsets;

/**
 * Rewrites every loaded class (game, Forge, mods) so that unseeded randomness goes
 * through {@link Hooks}, and patches MinecraftServer.run() for fast ticking.
 */
public class HarnessTransformer implements IClassTransformer, Opcodes {
    private static final String HOOKS = "mcopt/harness/Hooks";

    private static final String[] EXCLUDE = {
        "java.", "javax.", "sun.", "com.sun.", "jdk.", "org.objectweb.", "mcopt.harness.",
        "io.netty.", "com.google.", "org.apache.", "org.lwjgl.", "scala.", "LZMA.",
        "gnu.trove.", "com.typesafe.", "net.minecraft.launchwrapper.", "paulscode.",
        "com.mojang.authlib.", "joptsimple.", "org.yaml."
    };

    public static volatile int patchedSites = 0;

    /** -Dharness.deterministic=false disables the randomness rewrite (to prove it is needed). */
    private static final boolean DETERMINISTIC = !"false".equals(System.getProperty("harness.deterministic"));

    @Override
    public byte[] transform(String name, String transformedName, byte[] bytes) {
        if (bytes == null) return null;
        for (String p : EXCLUDE) {
            if (transformedName.startsWith(p)) return bytes;
        }
        boolean isServer = "net.minecraft.server.MinecraftServer".equals(transformedName);
        if (!isServer && !mightNeedPatch(bytes)) return bytes;

        ClassNode cn = new ClassNode();
        new ClassReader(bytes).accept(cn, 0);
        boolean changed = false;
        for (MethodNode mn : cn.methods) {
            if (DETERMINISTIC) changed |= patchRandomness(transformedName, mn);
            changed |= patchChunkIO(mn);
            if (isServer && "run".equals(mn.name) && "()V".equals(mn.desc)) {
                changed |= patchServerLoop(mn);
            }
        }
        if (!changed) return bytes;
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cn.accept(cw);
        return cw.toByteArray();
    }

    private static boolean mightNeedPatch(byte[] bytes) {
        String s = new String(bytes, StandardCharsets.ISO_8859_1);
        return s.contains("java/util/Random") || s.contains("randomUUID")
            || s.contains("shuffle") || s.contains("java/lang/Math") || s.contains("ChunkIOExecutor") || s.contains("ThreadedFileIOBase");
    }

    private static AbstractInsnNode prevReal(AbstractInsnNode n) {
        n = n.getPrevious();
        while (n != null && n.getOpcode() < 0) n = n.getPrevious();
        return n;
    }

    private static boolean patchRandomness(String cls, MethodNode mn) {
        InsnList insns = mn.instructions;
        boolean changed = false;
        int idx = 0;
        String base = cls + "." + mn.name + mn.desc + "#";
        for (AbstractInsnNode n = insns.getFirst(); n != null; n = n.getNext()) {
            if (!(n instanceof MethodInsnNode)) continue;
            MethodInsnNode m = (MethodInsnNode) n;
            String site = base + idx;

            if (m.getOpcode() == INVOKESPECIAL && "java/util/Random".equals(m.owner)
                && "<init>".equals(m.name) && "()V".equals(m.desc)) {
                AbstractInsnNode dup = prevReal(m);
                AbstractInsnNode nw = dup == null ? null : prevReal(dup);
                if (dup != null && dup.getOpcode() == DUP && nw instanceof TypeInsnNode
                    && nw.getOpcode() == NEW && "java/util/Random".equals(((TypeInsnNode) nw).desc)) {
                    insns.remove(nw);
                    insns.remove(dup);
                    insns.insertBefore(m, new LdcInsnNode(site));
                    MethodInsnNode call = new MethodInsnNode(INVOKESTATIC, HOOKS, "newRandom",
                        "(Ljava/lang/String;)Ljava/util/Random;", false);
                    insns.set(m, call);
                    n = call;
                    idx++;
                    changed = true;
                }
            } else if (m.getOpcode() == INVOKESTATIC && "java/lang/Math".equals(m.owner)
                && "random".equals(m.name) && "()D".equals(m.desc)) {
                insns.insertBefore(m, new LdcInsnNode(site));
                MethodInsnNode call = new MethodInsnNode(INVOKESTATIC, HOOKS, "mathRandom",
                    "(Ljava/lang/String;)D", false);
                insns.set(m, call);
                n = call;
                idx++;
                changed = true;
            } else if (m.getOpcode() == INVOKESTATIC && "java/util/UUID".equals(m.owner)
                && "randomUUID".equals(m.name)) {
                insns.insertBefore(m, new LdcInsnNode(site));
                MethodInsnNode call = new MethodInsnNode(INVOKESTATIC, HOOKS, "randomUUID",
                    "(Ljava/lang/String;)Ljava/util/UUID;", false);
                insns.set(m, call);
                n = call;
                idx++;
                changed = true;
            } else if (m.getOpcode() == INVOKESTATIC && "java/util/Collections".equals(m.owner)
                && "shuffle".equals(m.name) && "(Ljava/util/List;)V".equals(m.desc)) {
                insns.insertBefore(m, new LdcInsnNode(site));
                MethodInsnNode call = new MethodInsnNode(INVOKESTATIC, HOOKS, "shuffle",
                    "(Ljava/util/List;Ljava/lang/String;)V", false);
                insns.set(m, call);
                n = call;
                idx++;
                changed = true;
            }
        }
        if (changed) patchedSites += idx;
        return changed;
    }

    private static boolean patchChunkIO(MethodNode mn) {
        boolean changed = false;
        for (AbstractInsnNode n = mn.instructions.getFirst(); n != null; n = n.getNext()) {
            if (n.getOpcode() == INVOKESTATIC) {
                MethodInsnNode m = (MethodInsnNode) n;
                if ("net/minecraftforge/common/chunkio/ChunkIOExecutor".equals(m.owner) && "queueChunkLoad".equals(m.name)) {
                    m.owner = HOOKS;
                    changed = true;
                }
            } else if (n.getOpcode() == INVOKEVIRTUAL) {
                MethodInsnNode m = (MethodInsnNode) n;
                if ("net/minecraft/world/storage/ThreadedFileIOBase".equals(m.owner)
                    && ("queueIO".equals(m.name) || "func_75735_a".equals(m.name))) {
                    MethodInsnNode call = new MethodInsnNode(INVOKESTATIC, HOOKS, "queueIO",
                        "(Lnet/minecraft/world/storage/ThreadedFileIOBase;Lnet/minecraft/world/storage/IThreadedFileIO;)V", false);
                    mn.instructions.set(m, call);
                    n = call;
                    changed = true;
                }
            }
        }
        return changed;
    }

    private static boolean patchServerLoop(MethodNode mn) {
        boolean changed = false;
        for (AbstractInsnNode n = mn.instructions.getFirst(); n != null; n = n.getNext()) {
            if (!(n instanceof MethodInsnNode)) continue;
            MethodInsnNode m = (MethodInsnNode) n;
            if (m.getOpcode() != INVOKESTATIC) continue;
            if ("net/minecraft/server/MinecraftServer".equals(m.owner) && "()J".equals(m.desc)
                && ("getSystemTimeMillis".equals(m.name) || "func_130071_aq".equals(m.name))) {
                m.owner = HOOKS;
                m.name = "clock";
                changed = true;
            } else if ("java/lang/Thread".equals(m.owner) && "sleep".equals(m.name) && "(J)V".equals(m.desc)) {
                m.owner = HOOKS;
                changed = true;
            }
        }
        return changed;
    }
}
