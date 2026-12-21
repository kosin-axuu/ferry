package cn.axuu.file.support;

import org.springframework.core.io.AbstractFileResolvingResource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpRange;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;

/**
 * 把磁盘文件按 HTTP Range 语义吐出去，供断点续传下载接口复用。
 * <p>
 * 做对这几件事，浏览器才会续传、播放器才能拖动进度：
 * <ul>
 *   <li>无 {@code Range} 请求头时返回 200，且<b>不能</b>带 {@code Content-Range}。
 *       原实现无条件附带该头，属于协议非法，部分客户端会直接报错。</li>
 *   <li>带 {@code Range} 时返回 206 + {@code Content-Range} + {@code Accept-Ranges}。</li>
 *   <li>范围越界返回 416 并带 {@code Content-Range: bytes * /size}。</li>
 *   <li>响应体只暴露文件的一段区间并流式写出，不把整个大文件读进内存。</li>
 *   <li>文件名走 {@code filename*}（RFC 5987），中文文件名不再乱码。</li>
 * </ul>
 *
 * @author kosin
 */
public final class RangeResponses {

    /**
     * 流式拷贝的缓冲大小
     */
    private static final int BUFFER = 64 * 1024;

    private RangeResponses() {
    }

    /**
     * 构造支持断点续传的响应
     *
     * @param file        磁盘文件
     * @param rangeHeader {@code Range} 请求头原文，可为 null
     * @param filename    展示给用户的文件名
     * @param contentType MIME，null 时按文件探测
     * @param inline      true 浏览器内预览，false 另存为下载
     * @return 响应实体
     * @throws IOException 读取文件属性失败
     */
    public static ResponseEntity<Resource> of(Path file, String rangeHeader, String filename,
                                              String contentType, boolean inline) throws IOException {
        if (!Files.isRegularFile(file)) {
            return ResponseEntity.notFound().build();
        }
        long total = Files.size(file);
        String mime = contentType != null && !contentType.trim().isEmpty()
                ? contentType : FileNames.probeContentType(file);
        String disposition = disposition(filename, inline);

        if (rangeHeader == null || rangeHeader.trim().isEmpty()) {
            return ResponseEntity.ok()
                    .header(HttpHeaders.ACCEPT_RANGES, "bytes")
                    .header(HttpHeaders.CONTENT_TYPE, mime)
                    .header(HttpHeaders.CONTENT_DISPOSITION, disposition)
                    .header(HttpHeaders.CONTENT_LENGTH, Long.toString(total))
                    .header("X-Content-Type-Options", "nosniff")
                    .body(new FileSystemResource(file));
        }

        List<HttpRange> ranges;
        try {
            ranges = HttpRange.parseRanges(rangeHeader);
        } catch (IllegalArgumentException e) {
            // 语法非法的 Range 按规范忽略，退回整文件 200，别让客户端拿到 500
            return ResponseEntity.ok()
                    .header(HttpHeaders.ACCEPT_RANGES, "bytes")
                    .header(HttpHeaders.CONTENT_TYPE, mime)
                    .header(HttpHeaders.CONTENT_DISPOSITION, disposition)
                    .header(HttpHeaders.CONTENT_LENGTH, Long.toString(total))
                    .body(new FileSystemResource(file));
        }
        if (ranges.isEmpty() || total <= 0) {
            return ResponseEntity.status(HttpStatus.REQUESTED_RANGE_NOT_SATISFIABLE)
                    .header(HttpHeaders.CONTENT_RANGE, "bytes */" + total)
                    .header(HttpHeaders.ACCEPT_RANGES, "bytes")
                    .build();
        }

        HttpRange range = ranges.get(0);
        // Spring 6.1 只有 getRangeStart/getRangeEnd（闭区间），不要假设有 getRangeLength
        long start = range.getRangeStart(total);
        long end = range.getRangeEnd(total);
        long length = end - start + 1;
        if (start < 0 || end < start || length <= 0 || start >= total) {
            return ResponseEntity.status(HttpStatus.REQUESTED_RANGE_NOT_SATISFIABLE)
                    .header(HttpHeaders.CONTENT_RANGE, "bytes */" + total)
                    .header(HttpHeaders.ACCEPT_RANGES, "bytes")
                    .build();
        }
        end = Math.min(total - 1, end);
        return ResponseEntity.status(HttpStatus.PARTIAL_CONTENT)
                .header(HttpHeaders.ACCEPT_RANGES, "bytes")
                .header(HttpHeaders.CONTENT_RANGE, "bytes " + start + "-" + end + "/" + total)
                .header(HttpHeaders.CONTENT_TYPE, mime)
                .header(HttpHeaders.CONTENT_LENGTH, Long.toString(end - start + 1))
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition)
                .header("X-Content-Type-Options", "nosniff")
                .body(new SliceResource(file, start, end - start + 1));
    }

    private static String disposition(String filename, boolean inline) {
        String safe = FileNames.sanitize(filename);
        return ContentDisposition.builder(inline ? "inline" : "attachment")
                .filename(safe, StandardCharsets.UTF_8)
                .build()
                .toString();
    }

    /**
     * 只暴露文件 {@code [start, start+length)} 区间的 Resource。
     * Spring 会用流写出，全程不把文件读进内存
     */
    /**
     * 只读 length 字节就收尾，并把多余的字节留给下一次读，避免把区间外的内容写进响应
     */
    static final class BoundedStream extends java.io.FilterInputStream {

        private long remaining;

        BoundedStream(InputStream in, long limit) {
            super(in);
            this.remaining = limit;
        }

        @Override
        public int read() throws IOException {
            if (remaining <= 0) {
                return -1;
            }
            int b = super.read();
            if (b >= 0) {
                remaining--;
            }
            return b;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (remaining <= 0) {
                return -1;
            }
            int got = super.read(b, off, (int) Math.min(len, remaining));
            if (got > 0) {
                remaining -= got;
            }
            return got;
        }
    }

    static final class SliceResource extends AbstractFileResolvingResource {

        private final Path file;
        private final long start;
        private final long length;

        SliceResource(Path file, long start, long length) {
            this.file = file;
            this.start = start;
            this.length = length;
        }

        @Override
        public InputStream getInputStream() throws IOException {
            FileChannel channel = FileChannel.open(file, StandardOpenOption.READ).position(start);
            return new BoundedStream(Channels.newInputStream(channel), length);
        }

        @Override
        public long contentLength() {
            return length;
        }

        @Override
        public String getFilename() {
            return file.getFileName() == null ? null : file.getFileName().toString();
        }

        @Override
        public boolean exists() {
            return Files.isRegularFile(file);
        }

        @Override
        public boolean isReadable() {
            return Files.isReadable(file);
        }

        @Override
        public String getDescription() {
            return "file [" + file + "] range [" + start + ", " + (start + length) + ")";
        }
    }
}
