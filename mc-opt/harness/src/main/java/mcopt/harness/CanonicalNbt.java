package mcopt.harness;

import cpw.mods.fml.relauncher.ReflectionHelper;
import net.minecraft.nbt.NBTBase;
import net.minecraft.nbt.NBTTagByteArray;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagIntArray;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagString;

import java.io.DataOutputStream;
import java.io.IOException;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Order-independent NBT encoding: compound keys are sorted, floats/doubles are
 * encoded by their raw bits (so -0.0 vs 0.0 and every ulp counts).
 * Two NBT trees hash equal iff they are semantically identical, bit for bit.
 */
public final class CanonicalNbt {
    private static final Field LIST_TAGS = ReflectionHelper.findField(NBTTagList.class, "tagList", "field_74747_a");

    private CanonicalNbt() {
    }

    @SuppressWarnings("unchecked")
    static List<NBTBase> listTags(NBTTagList l) {
        try {
            return (List<NBTBase>) LIST_TAGS.get(l);
        } catch (IllegalAccessException e) {
            throw new RuntimeException(e);
        }
    }

    @SuppressWarnings("unchecked")
    static List<String> sortedKeys(NBTTagCompound c) {
        List<String> keys = new ArrayList<>((java.util.Set<String>) c.func_150296_c());
        Collections.sort(keys);
        return keys;
    }

    public static void write(NBTBase t, DataOutputStream out) throws IOException {
        int id = t.getId();
        out.writeByte(id);
        switch (id) {
            case 1: out.writeByte(((NBTBase.NBTPrimitive) t).func_150290_f()); break;
            case 2: out.writeShort(((NBTBase.NBTPrimitive) t).func_150289_e()); break;
            case 3: out.writeInt(((NBTBase.NBTPrimitive) t).func_150287_d()); break;
            case 4: out.writeLong(((NBTBase.NBTPrimitive) t).func_150291_c()); break;
            case 5: out.writeInt(Float.floatToRawIntBits(((NBTBase.NBTPrimitive) t).func_150288_h())); break;
            case 6: out.writeLong(Double.doubleToRawLongBits(((NBTBase.NBTPrimitive) t).func_150286_g())); break;
            case 7: {
                byte[] b = ((NBTTagByteArray) t).func_150292_c();
                out.writeInt(b.length);
                out.write(b);
                break;
            }
            case 8: writeString(((NBTTagString) t).func_150285_a_(), out); break;
            case 9: {
                NBTTagList l = (NBTTagList) t;
                List<NBTBase> tags = listTags(l);
                out.writeByte(l.func_150303_d());
                out.writeInt(tags.size());
                for (NBTBase e : tags) write(e, out);
                break;
            }
            case 10: {
                NBTTagCompound c = (NBTTagCompound) t;
                List<String> keys = sortedKeys(c);
                out.writeInt(keys.size());
                for (String k : keys) {
                    writeString(k, out);
                    write(c.getTag(k), out);
                }
                break;
            }
            case 11: {
                int[] a = ((NBTTagIntArray) t).func_150302_c();
                out.writeInt(a.length);
                for (int v : a) out.writeInt(v);
                break;
            }
            default:
                break;
        }
    }

    private static void writeString(String s, DataOutputStream out) throws IOException {
        out.writeInt(s.length());
        out.writeChars(s);
    }

    /** Human-readable canonical dump, one value per line, for diffing. */
    public static void dump(NBTBase t, String indent, StringBuilder sb) {
        int id = t.getId();
        switch (id) {
            case 1: sb.append(((NBTBase.NBTPrimitive) t).func_150290_f()).append('b'); break;
            case 2: sb.append(((NBTBase.NBTPrimitive) t).func_150289_e()).append('s'); break;
            case 3: sb.append(((NBTBase.NBTPrimitive) t).func_150287_d()); break;
            case 4: sb.append(((NBTBase.NBTPrimitive) t).func_150291_c()).append('L'); break;
            case 5: {
                float f = ((NBTBase.NBTPrimitive) t).func_150288_h();
                sb.append(f).append("f [0x").append(Integer.toHexString(Float.floatToRawIntBits(f))).append(']');
                break;
            }
            case 6: {
                double d = ((NBTBase.NBTPrimitive) t).func_150286_g();
                sb.append(d).append("d [0x").append(Long.toHexString(Double.doubleToRawLongBits(d))).append(']');
                break;
            }
            case 7: {
                byte[] b = ((NBTTagByteArray) t).func_150292_c();
                sb.append("bytes[").append(b.length).append(']');
                for (int i = 0; i < b.length; i++) {
                    if (i % 64 == 0) sb.append('\n').append(indent).append("  ").append(String.format("%5d: ", i));
                    sb.append(Character.forDigit((b[i] >> 4) & 0xF, 16)).append(Character.forDigit(b[i] & 0xF, 16));
                }
                break;
            }
            case 8: sb.append('"').append(((NBTTagString) t).func_150285_a_()).append('"'); break;
            case 9: {
                List<NBTBase> tags = listTags((NBTTagList) t);
                sb.append("list[").append(tags.size()).append(']');
                for (int i = 0; i < tags.size(); i++) {
                    sb.append('\n').append(indent).append("  [").append(i).append("] ");
                    dump(tags.get(i), indent + "    ", sb);
                }
                break;
            }
            case 10: {
                NBTTagCompound c = (NBTTagCompound) t;
                sb.append('{');
                for (String k : sortedKeys(c)) {
                    sb.append('\n').append(indent).append("  ").append(k).append(": ");
                    dump(c.getTag(k), indent + "    ", sb);
                }
                sb.append('\n').append(indent).append('}');
                break;
            }
            case 11: {
                int[] a = ((NBTTagIntArray) t).func_150302_c();
                sb.append("ints[").append(a.length).append(']');
                for (int i = 0; i < a.length; i++) {
                    if (i % 16 == 0) sb.append('\n').append(indent).append("  ").append(String.format("%5d: ", i));
                    sb.append(a[i]).append(' ');
                }
                break;
            }
            default:
                sb.append("?").append(id);
        }
    }
}
