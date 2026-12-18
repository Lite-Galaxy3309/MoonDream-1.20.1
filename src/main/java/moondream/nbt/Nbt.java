package moondream.nbt;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/**
 * 极简 NBT 读取器 —— 只为了读原版结构文件({@code data/minecraft/structures/end_city/*.nbt})。
 *
 * <p>不引第三方库:结构文件用到的 tag 只有 byte/short/int/long/float/double/byte[]/string/
 * list/compound,int[]/long[] 也顺手支持了。返回值:</p>
 * <ul>
 *   <li>compound → {@link LinkedHashMap}&lt;String, Object&gt;</li>
 *   <li>list → {@link ArrayList}&lt;Object&gt;</li>
 *   <li>数值 → Byte/Short/Integer/Long/Float/Double</li>
 *   <li>string → String,byte[] → byte[],int[] → int[],long[] → long[]</li>
 * </ul>
 */
public final class Nbt {

    private Nbt() {
    }

    public static Map<String, Object> read(InputStream in) throws IOException {
        final DataInputStream data = new DataInputStream(new GZIPInputStream(in));
        final int type = data.readUnsignedByte();
        if (type != TAG_COMPOUND) {
            throw new IOException("结构文件根节点不是 compound,而是 tag " + type);
        }
        data.readUTF();   // 根节点名字,没用
        return readCompound(data);
    }

    private static final int TAG_END = 0;
    private static final int TAG_COMPOUND = 10;

    private static Map<String, Object> readCompound(DataInputStream data) throws IOException {
        final Map<String, Object> map = new LinkedHashMap<String, Object>();
        while (true) {
            final int type = data.readUnsignedByte();
            if (type == TAG_END) {
                return map;
            }
            final String name = data.readUTF();
            map.put(name, readPayload(data, type));
        }
    }

    private static Object readPayload(DataInputStream data, int type) throws IOException {
        switch (type) {
            case 1:
                return data.readByte();
            case 2:
                return data.readShort();
            case 3:
                return data.readInt();
            case 4:
                return data.readLong();
            case 5:
                return data.readFloat();
            case 6:
                return data.readDouble();
            case 7: {
                final byte[] bytes = new byte[data.readInt()];
                data.readFully(bytes);
                return bytes;
            }
            case 8:
                return data.readUTF();
            case 9: {
                final int elementType = data.readUnsignedByte();
                final int length = data.readInt();
                final List<Object> list = new ArrayList<Object>(Math.max(0, length));
                for (int i = 0; i < length; i++) {
                    list.add(readPayload(data, elementType));
                }
                return list;
            }
            case 10:
                return readCompound(data);
            case 11: {
                final int[] ints = new int[data.readInt()];
                for (int i = 0; i < ints.length; i++) {
                    ints[i] = data.readInt();
                }
                return ints;
            }
            case 12: {
                final long[] longs = new long[data.readInt()];
                for (int i = 0; i < longs.length; i++) {
                    longs[i] = data.readLong();
                }
                return longs;
            }
            default:
                throw new IOException("不认识的 NBT tag: " + type);
        }
    }
}
