package cn.axuu.file.support;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;

/**
 * 摘要（哈希）计算工具，秒传与分片校验依赖它。
 * <p>
 * 全部按流式计算，不会把大文件整个读进内存。
 *
 * @author kosin
 */
public final class Digests {

    /**
     * 默认摘要算法。MD5 计算快，秒传判重场景足够用
     */
    public static final String DEFAULT_ALGORITHM = "MD5";

    private static final int BUFFER_SIZE = 64 * 1024;

    private Digests() {
    }

    /**
     * 归一化算法名称，不可用时回退到默认算法
     *
     * @param algorithm 配置的算法名
     * @return 大写的可用算法名
     */
    public static String normalizeAlgorithm(String algorithm) {
        if (algorithm == null || algorithm.trim().isEmpty()) {
            return DEFAULT_ALGORITHM;
        }
        String upper = algorithm.trim().toUpperCase(Locale.ROOT);
        try {
            MessageDigest.getInstance(upper);
            return upper;
        } catch (NoSuchAlgorithmException e) {
            return DEFAULT_ALGORITHM;
        }
    }

    /**
     * 计算输入流的十六进制摘要
     *
     * @param in        输入流（由调用方负责关闭）
     * @param algorithm 摘要算法
     * @return 小写十六进制字符串
     * @throws IOException 读取失败
     */
    public static String hexOf(InputStream in, String algorithm) throws IOException {
        MessageDigest digest = newDigest(algorithm);
        byte[] buffer = new byte[BUFFER_SIZE];
        int len;
        while ((len = in.read(buffer)) != -1) {
            digest.update(buffer, 0, len);
        }
        return toHex(digest.digest());
    }

    /**
     * 计算文件的十六进制摘要
     *
     * @param path      文件路径
     * @param algorithm 摘要算法
     * @return 小写十六进制字符串
     * @throws IOException 读取失败
     */
    public static String hexOf(Path path, String algorithm) throws IOException {
        try (InputStream in = Files.newInputStream(path)) {
            return hexOf(in, algorithm);
        }
    }

    /**
     * 计算字节数组的十六进制摘要
     *
     * @param bytes     数据
     * @param algorithm 摘要算法
     * @return 小写十六进制字符串
     */
    public static String hexOf(byte[] bytes, String algorithm) {
        MessageDigest digest = newDigest(algorithm);
        digest.update(bytes);
        return toHex(digest.digest());
    }

    /**
     * 新建一个摘要实例。MessageDigest 非线程安全，每个线程各取一个
     *
     * @param algorithm 摘要算法
     * @return MessageDigest
     */
    public static MessageDigest newDigest(String algorithm) {
        try {
            return MessageDigest.getInstance(normalizeAlgorithm(algorithm));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("不支持的摘要算法: " + algorithm, e);
        }
    }

    /**
     * 字节数组转小写十六进制
     *
     * @param bytes 数据
     * @return 十六进制字符串
     */
    public static String toHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16));
            sb.append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }
}
