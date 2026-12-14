package cn.axuu.sharding.algorithm;

import java.nio.charset.StandardCharsets;

/**
 * 纯 Java 零依赖 MurmurHash3 (x86 32-bit) 实现。
 * <p>
 * 相比 Java 内置 {@link String#hashCode()}：
 * <ul>
 *   <li>具备优秀的雪崩分布特性，适合 UUID / CUID / 业务编码等字符串分片键；</li>
 *   <li>跨 JDK / 跨语言结果完全一致，方便迁移脚本或异构服务复算分片位置。</li>
 * </ul>
 */
public final class Murmur3Hash {

    private static final int C1 = 0xcc9e2d51;
    private static final int C2 = 0x1b873593;
    private static final int DEFAULT_SEED = 0x9747b28c;

    private Murmur3Hash() {
    }

    public static int hash32(String text) {
        return hash32(text == null ? new byte[0] : text.getBytes(StandardCharsets.UTF_8), DEFAULT_SEED);
    }

    public static int hash32(byte[] data) {
        return hash32(data, DEFAULT_SEED);
    }

    public static int hash32(byte[] data, int seed) {
        int length = data.length;
        int h1 = seed;
        int roundedEnd = length & 0xfffffffc;

        for (int i = 0; i < roundedEnd; i += 4) {
            int k1 = (data[i] & 0xff)
                    | ((data[i + 1] & 0xff) << 8)
                    | ((data[i + 2] & 0xff) << 16)
                    | (data[i + 3] << 24);
            k1 *= C1;
            k1 = Integer.rotateLeft(k1, 15);
            k1 *= C2;

            h1 ^= k1;
            h1 = Integer.rotateLeft(h1, 13);
            h1 = h1 * 5 + 0xe6546b64;
        }

        int k1 = 0;
        switch (length & 0x03) {
            case 3:
                k1 = (data[roundedEnd + 2] & 0xff) << 16;
                // fall through
            case 2:
                k1 |= (data[roundedEnd + 1] & 0xff) << 8;
                // fall through
            case 1:
                k1 |= (data[roundedEnd] & 0xff);
                k1 *= C1;
                k1 = Integer.rotateLeft(k1, 15);
                k1 *= C2;
                h1 ^= k1;
                break;
            default:
                break;
        }

        h1 ^= length;
        h1 ^= (h1 >>> 16);
        h1 *= 0x85ebca6b;
        h1 ^= (h1 >>> 13);
        h1 *= 0xc2b2ae35;
        h1 ^= (h1 >>> 16);
        return h1;
    }
}
