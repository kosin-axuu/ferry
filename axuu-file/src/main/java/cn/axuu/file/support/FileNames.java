package cn.axuu.file.support;

import java.net.URI;
import java.net.URLDecoder;
import java.io.IOException;
import java.io.UnsupportedEncodingException;
import java.net.URLConnection;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 文件名相关工具：从地址推断文件名、清洗成安全落盘名、生成 Content-Disposition。
 *
 * @author kosin
 */
public final class FileNames {

    private static final Pattern FILENAME_STAR = Pattern.compile("filename\\*\\s*=\\s*([^;]+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern FILENAME_PLAIN = Pattern.compile("filename\\s*=\\s*\"?([^\";]+)\"?", Pattern.CASE_INSENSITIVE);
    private static final Pattern RFC5987_VALUE = Pattern.compile("([A-Za-z0-9\\-]+)'([A-Za-z0-9\\-]*)'(.*)", Pattern.DOTALL);
    private static final Pattern ILLEGAL_CHARS = Pattern.compile("[\\\\/:*?\"<>|\\x00-\\x1F]");
    private static final Pattern CONTROL_CHARS = Pattern.compile("[\\x00-\\x1F\\x7F]");
    private static final Pattern WINDOWS_RESERVED = Pattern.compile("^(CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9])(\\..*)?$", Pattern.CASE_INSENSITIVE);

    private FileNames() {
    }

    /**
     * 从 Content-Disposition 响应头解析文件名，优先取 RFC 5987 的 filename*
     *
     * @param contentDisposition 响应头原文
     * @return 文件名，解析不到时返回 null
     */
    public static String fromContentDisposition(String contentDisposition) {
        if (contentDisposition == null || contentDisposition.trim().isEmpty()) {
            return null;
        }
        Matcher star = FILENAME_STAR.matcher(contentDisposition);
        if (star.find()) {
            String name = decodeRfc5987(star.group(1).trim());
            if (name != null && !name.trim().isEmpty()) {
                return sanitize(name);
            }
        }
        Matcher plain = FILENAME_PLAIN.matcher(contentDisposition);
        if (plain.find()) {
            String name = plain.group(1).trim();
            if (!name.isEmpty()) {
                return sanitize(percentDecode(name));
            }
        }
        return null;
    }

    /**
     * 从 URL 推断文件名（先取 query 里的 name/file/filename 参数，再取路径最后一段）
     *
     * @param url 文件地址
     * @return 文件名，推断不到时返回 null
     */
    public static String fromUrl(String url) {
        if (url == null || url.trim().isEmpty()) {
            return null;
        }
        try {
            URI uri = URI.create(url.trim());
            String query = uri.getRawQuery();
            if (query != null) {
                for (String pair : query.split("&")) {
                    int idx = pair.indexOf('=');
                    if (idx <= 0) {
                        continue;
                    }
                    String key = percentDecode(pair.substring(0, idx)).toLowerCase(Locale.ROOT);
                    if (key.equals("name") || key.equals("filename") || key.equals("file")) {
                        String value = sanitize(percentDecode(pair.substring(idx + 1)));
                        if (!value.isEmpty()) {
                            return value;
                        }
                    }
                }
            }
            String path = uri.getRawPath() != null ? uri.getRawPath() : url;
            String last = path.substring(path.lastIndexOf('/') + 1);
            String name = sanitize(percentDecode(last));
            return name.isEmpty() ? null : name;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /**
     * 清洗成可安全落盘的文件名：去掉路径分隔符与控制字符，防止路径穿越
     *
     * @param rawName 原始名称
     * @return 安全名称，全部非法时返回 unnamed
     */
    public static String sanitize(String rawName) {
        if (rawName == null || rawName.trim().isEmpty()) {
            return "unnamed";
        }
        String name = CONTROL_CHARS.matcher(rawName).replaceAll("");
        name = ILLEGAL_CHARS.matcher(name).replaceAll("_");
        // 只取 basename，杜绝 "../etc/passwd" 这类穿越
        name = name.substring(name.lastIndexOf('/') + 1);
        name = name.substring(name.lastIndexOf('\\') + 1);
        name = name.replaceAll("^[.\\s]+", "").replaceAll("[.\\s]+$", "");
        if (name.isEmpty()) {
            return "unnamed";
        }
        if (WINDOWS_RESERVED.matcher(name).matches()) {
            name = "_" + name;
        }
        return name.length() > 180 ? name.substring(name.length() - 180) : name;
    }

    /**
     * 在文件名下追加序号后缀，保留原扩展名：a.mp4 -> a(1).mp4
     *
     * @param filename 原文件名
     * @param sequence 序号，从 1 开始
     * @return 加了后缀的文件名
     */
    public static String appendSequence(String filename, int sequence) {
        if (sequence <= 0) {
            return filename;
        }
        int dot = filename.lastIndexOf('.');
        if (dot <= 0) {
            return filename + "(" + sequence + ")";
        }
        return filename.substring(0, dot) + "(" + sequence + ")" + filename.substring(dot);
    }

    /**
     * 扩展名（不含点），没有时返回空串
     *
     * @param filename 文件名
     * @return 小写扩展名
     */
    public static String extension(String filename) {
        if (filename == null) {
            return "";
        }
        int dot = filename.lastIndexOf('.');
        return (dot < 0 || dot == filename.length() - 1) ? "" : filename.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    /**
     * 探测 MIME 类型，先看磁盘真实内容，退化为按文件名猜，最终兜底
     * application/octet-stream
     *
     * @param path 文件路径
     * @return MIME 类型
     */
    public static String probeContentType(Path path) {
        if (path == null) {
            return "application/octet-stream";
        }
        try {
            String byContent = Files.probeContentType(path);
            if (byContent != null && !byContent.trim().isEmpty()) {
                return byContent;
            }
        } catch (IOException | SecurityException ignored) {
            // 某些文件系统不支持探测，按文件名兜底
        }
        String byName = URLConnection.guessContentTypeFromName(path.getFileName().toString());
        return byName != null ? byName : "application/octet-stream";
    }

    /**
     * 探测 MIME 类型（仅凭文件名，文件还没落盘时用）
     *
     * @param filename 文件名
     * @return MIME 类型
     */
    public static String probeContentType(String filename) {
        if (filename == null || filename.trim().isEmpty()) {
            return "application/octet-stream";
        }
        String byName = URLConnection.guessContentTypeFromName(filename);
        return byName != null ? byName : "application/octet-stream";
    }

    /**
     * 生成同时兼容中文文件名的 Content-Disposition 头值（ASCII 回退 + RFC 5987）
     *
     * @param filename 文件名
     * @param inline   true 预览，false 下载
     * @return 头值
     */
    public static String contentDisposition(String filename, boolean inline) {
        String safe = sanitize(filename);
        StringBuilder sb = new StringBuilder(inline ? "inline" : "attachment");
        sb.append("; filename=\"").append(asciiFallback(safe)).append("\"");
        sb.append("; filename*=UTF-8''").append(rfc5987Encode(safe));
        return sb.toString();
    }

    private static String asciiFallback(String filename) {
        StringBuilder sb = new StringBuilder(filename.length());
        for (int i = 0; i < filename.length(); i++) {
            char c = filename.charAt(i);
            sb.append(c < 0x20 || c > 0x7E || c == '"' || c == '\\' ? '_' : c);
        }
        return sb.toString();
    }

    private static String rfc5987Encode(String value) {
        StringBuilder sb = new StringBuilder(value.length());
        for (byte b : value.getBytes(StandardCharsets.UTF_8)) {
            int c = b & 0xFF;
            boolean atype = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                    || c == '!' || c == '#' || c == '$' || c == '&' || c == '+' || c == '-' || c == '.'
                    || c == '^' || c == '_' || c == '`' || c == '|' || c == '~';
            if (atype) {
                sb.append((char) c);
            } else {
                sb.append('%').append(String.format(Locale.ROOT, "%02X", c));
            }
        }
        return sb.toString();
    }

    private static String decodeRfc5987(String raw) {
        Matcher m = RFC5987_VALUE.matcher(raw);
        if (m.matches()) {
            String charset = m.group(2);
            String percentEncoded = m.group(3);
            try {
                return URLDecoder.decode(percentEncoded,
                        charset == null || charset.trim().isEmpty()
                                ? StandardCharsets.UTF_8.name()
                                : java.nio.charset.Charset.forName(charset).name());
            } catch (RuntimeException | UnsupportedEncodingException ignored) {
                return percentDecode(percentEncoded);
            }
        }
        return percentDecode(raw.replace("\"", ""));
    }

    private static String percentDecode(String value) {
        if (value == null || value.indexOf('%') < 0) {
            return value == null ? "" : value;
        }
        try {
            return URLDecoder.decode(value, StandardCharsets.UTF_8.name());
        } catch (IllegalArgumentException | UnsupportedEncodingException e) {
            return value;
        }
    }
}
