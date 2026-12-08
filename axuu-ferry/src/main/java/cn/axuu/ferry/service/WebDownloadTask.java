package cn.axuu.ferry.service;

import cn.axuu.ferry.config.FerryProperties;
import cn.axuu.ferry.service.abs.DownloadTask;
import cn.axuu.ferry.support.FileNames;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 远程文件下载任务：HTTP(S) 分片并发下载，支持断点续传。
 * <p>
 * 探测阶段做三件事：取 {@code Content-Length}、看 {@code Accept-Ranges}、
 * 再用一次 {@code Range: bytes=0-0} 实测（必须回 206 且只有 1 字节）才算真支持分片。
 * <p>
 * <b>为什么必须实测</b>：不少服务器会直接忽略 Range 返回整个文件。若在下载中途才发现，
 * 多个线程会把整份内容分别灌进各自的分片，拼出来就是损坏文件。
 * 探测期一次定下模式，整个任务不再切换，就没有这类竞态。
 * <ul>
 *   <li>支持分片 -&gt; 按 Range 并发下载，每片独立退避重试，中断后只补没下完的分片；</li>
 *   <li>不支持或不给长度 -&gt; 单条流顺序下载，此时不具备续传能力。</li>
 * </ul>
 *
 * @author kosin
 */
public class WebDownloadTask extends DownloadTask {

    private static final Logger log = LoggerFactory.getLogger(WebDownloadTask.class);

    private static final String UA = "Mozilla/5.0 (compatible; kosin-ferry/1.0)";

    public WebDownloadTask(String id, String originFilePath, String filename, int threadCount,
                           FerryProperties.Download config, FileService fileService) {
        super(id, originFilePath, filename, threadCount, config, fileService);
    }

    /**
     * 探测总长度并实测 Range 支持度。HEAD 拿不到长度时退化为 GET 只读响应头
     *
     * @return 总字节数，未知返回 0
     */
    @Override
    protected long probe() {
        long len = headLength();
        if (len <= 0) {
            len = getLength();
        }
        rangeSupported = len > 1 && verifyRangeSupport();
        return Math.max(0L, len);
    }

    private long headLength() {
        HttpURLConnection conn = null;
        try {
            conn = connect(null, true);
            int code = conn.getResponseCode();
            return code >= 200 && code < 300 ? conn.getContentLengthLong() : -1L;
        } catch (IOException e) {
            log.debug("HEAD 探测失败: {}", e.toString());
            return -1L;
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private long getLength() {
        HttpURLConnection conn = null;
        try {
            conn = connect(null, false);
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                throw new IOException("服务器返回 " + code);
            }
            long len = conn.getContentLengthLong();
            // 只探长度，正文一口都不读，读完立刻断开
            closeBody(conn);
            return len;
        } catch (IOException e) {
            log.debug("GET 探测失败: {}", e.toString());
            return -1L;
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    /**
     * 用 {@code bytes=0-0} 实测服务器是否真按 Range 响应，避免中途降级引发竞态
     *
     * @return true 表示可以放心分片
     */
    private boolean verifyRangeSupport() {
        HttpURLConnection conn = null;
        try {
            conn = connect("bytes=0-0", false);
            int code = conn.getResponseCode();
            if (code != HttpURLConnection.HTTP_PARTIAL) {
                log.debug("服务器对 Range 返回 {}，改用单流下载", code);
                return false;
            }
            long len = conn.getContentLengthLong();
            if (len > 1) {
                log.debug("服务器返回 206 但长度为 {}，改用单流下载", len);
                return false;
            }
            closeBody(conn);
            return true;
        } catch (IOException e) {
            log.debug("Range 实测失败，改用单流下载: {}", e.toString());
            return false;
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private void closeBody(HttpURLConnection conn) {
        try (InputStream in = conn.getInputStream()) {
            in.read(new byte[16]);
        } catch (IOException ignored) {
            // 探测阶段关不掉无所谓，disconnect 会收拾
        }
    }

    @Override
    protected void transfer(List<Chunk> chunks) throws Exception {
        if (chunks.isEmpty()) {
            return;
        }
        if (!rangeSupported || totalBytes <= 0) {
            streamAll(chunks.get(0));
            return;
        }
        if (chunks.size() == 1) {
            downloadChunk(chunks.get(0));
            return;
        }
        ExecutorService pool = Executors.newFixedThreadPool(Math.min(chunks.size(), threadCount));
        CountDownLatch latch = new CountDownLatch(chunks.size());
        AtomicReference<Throwable> failure = new AtomicReference<>();
        try {
            for (Chunk chunk : chunks) {
                pool.execute(() -> {
                    try {
                        if (!shouldStop() && failure.get() == null) {
                            downloadChunk(chunk);
                        }
                    } catch (Throwable t) {
                        if (!shouldStop()) {
                            failure.compareAndSet(null, t);
                        }
                    } finally {
                        latch.countDown();
                    }
                });
            }
            latch.await();
        } finally {
            pool.shutdownNow();
            try {
                if (!pool.awaitTermination(5, TimeUnit.SECONDS)) {
                    log.warn("下载线程池未在 5 秒内结束: {}", id);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        Throwable t = failure.get();
        if (t != null) {
            throw new IOException(t.getMessage() == null ? "分片下载失败" : t.getMessage(), t);
        }
    }

    /**
     * 下载一个分片，失败按 maxRetries 指数退避重试。
     * 每次失败都会 abort 该片，所以磁盘上不会留下半截数据
     *
     * @param chunk 分片
     * @throws IOException 重试耗尽仍失败
     */
    private void downloadChunk(Chunk chunk) throws IOException {
        long expect = chunk.length();
        IOException last = null;
        for (int attempt = 0; attempt <= config.getMaxRetries(); attempt++) {
            if (isCancelled()) {
                return;
            }
            awaitWhilePaused();
            if (isCancelled() || isPaused()) {
                return;
            }
            if (attempt > 0 && !backoff(attempt)) {
                return;
            }
            HttpURLConnection conn = null;
            Part part = null;
            try {
                conn = connect("bytes=" + chunk.start + "-" + (chunk.end - 1), false);
                int code = conn.getResponseCode();
                if (code != HttpURLConnection.HTTP_PARTIAL) {
                    throw new IOException("服务器对 Range 返回 " + code + "，期望 206");
                }
                part = openPart(chunk);
                long got = drain(conn, part, expect);
                if (got != expect) {
                    throw new IOException("分片 " + chunk.index + " 长度不符: " + got + "/" + expect);
                }
                part.commit();
                return;
            } catch (IOException e) {
                last = e;
                if (part != null) {
                    part.abort();
                }
                if (isCancelled() || isPaused()) {
                    return;
                }
                log.warn("分片 {} 第 {} 次尝试失败: {}", chunk.index, attempt + 1, e.toString());
            } finally {
                if (conn != null) {
                    conn.disconnect();
                }
            }
        }
        throw last != null ? last : new IOException("分片 " + chunk.index + " 下载失败");
    }

    /**
     * 源不给长度或不支持 Range 时的单流下载，全部内容写进 0 号分片
     *
     * @param chunk 唯一分片
     * @throws IOException 重试耗尽仍失败
     */
    private void streamAll(Chunk chunk) throws IOException {
        IOException last = null;
        for (int attempt = 0; attempt <= config.getMaxRetries(); attempt++) {
            if (shouldStop()) {
                return;
            }
            if (attempt > 0 && !backoff(attempt)) {
                return;
            }
            HttpURLConnection conn = null;
            Part part = null;
            try {
                conn = connect(null, false);
                int code = conn.getResponseCode();
                if (code < 200 || code >= 300) {
                    throw new IOException("服务器返回 " + code);
                }
                part = openPart(chunk);
                long written = drain(conn, part, Long.MAX_VALUE);
                if (written <= 0) {
                    throw new IOException("未读取到任何数据");
                }
                part.commit();
                return;
            } catch (IOException e) {
                last = e;
                if (part != null) {
                    part.abort();
                }
                if (shouldStop()) {
                    return;
                }
                log.warn("单流下载第 {} 次尝试失败: {}", attempt + 1, e.toString());
            } finally {
                if (conn != null) {
                    conn.disconnect();
                }
            }
        }
        throw last != null ? last : new IOException("下载失败");
    }

    /**
     * 把响应体搬进分片。中途暂停或取消直接抛出，由调用方 abort 本片，
     * 绝不留下偏移错位的半截数据
     *
     * @return 实际写入字节数
     */
    private long drain(HttpURLConnection conn, Part part, long limit) throws IOException {
        byte[] buffer = new byte[config.getBufferSize()];
        long copied = 0L;
        try (InputStream in = conn.getInputStream()) {
            int len;
            while (copied < limit && (len = in.read(buffer)) != -1) {
                if (isCancelled()) {
                    throw new IOException("下载已取消");
                }
                if (isPaused()) {
                    throw new IOException("下载已暂停");
                }
                int want = (int) Math.min(len, limit - copied);
                part.write(buffer, 0, want);
                copied += want;
            }
        }
        return copied;
    }

    /**
     * 建立连接并手工跟随重定向。请求头必须在 connect 之前设置才生效；
     * 跳转后仍需带 Range，且拒绝 https 降到 http
     *
     * @param range Range 头值，null 表示不带
     * @param head  是否用 HEAD
     * @return 已连接、可读状态码的连接
     * @throws IOException 连接失败
     */
    private HttpURLConnection connect(String range, boolean head) throws IOException {
        HttpURLConnection conn = open(originFilePath, range, head);
        int hops = 0;
        while (hops++ < 5) {
            int code = conn.getResponseCode();
            if (code != HttpURLConnection.HTTP_MOVED_PERM && code != HttpURLConnection.HTTP_MOVED_TEMP
                    && code != 307 && code != 308) {
                return conn;
            }
            String location = conn.getHeaderField("Location");
            URL from = conn.getURL();
            conn.disconnect();
            if (location == null || location.isBlank()) {
                throw new IOException("重定向缺少 Location");
            }
            URL next = new URL(from, location);
            if ("https".equalsIgnoreCase(from.getProtocol()) && !"https".equalsIgnoreCase(next.getProtocol())) {
                throw new IOException("拒绝从 https 降级到 http 的重定向: " + next);
            }
            conn = open(next.toString(), range, head);
        }
        conn.disconnect();
        throw new IOException("重定向次数超过 5 次");
    }

    private HttpURLConnection open(String where, String range, boolean head) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(where).openConnection();
        conn.setRequestMethod(head ? "HEAD" : "GET");
        conn.setConnectTimeout(config.getConnectTimeout());
        conn.setReadTimeout(config.getReadTimeout());
        conn.setRequestProperty("User-Agent", UA);
        // 拒绝压缩：压缩后长度与 Content-Length 不符，Range 边界和进度都会算错
        conn.setRequestProperty("Accept-Encoding", "identity");
        conn.setInstanceFollowRedirects(false);
        if (range != null && !head) {
            conn.setRequestProperty("Range", range);
        }
        return conn;
    }

    /**
     * 未指定文件名时从地址推断：优先 {@code Content-Disposition}（含 RFC 5987 中文名），
     * 其次 URL 路径或 query 里的 name 参数
     *
     * @return 文件名，推断不到返回 null
     */
    public String resolveFilenameFromUrl() {
        return detectFilename(originFilePath, config);
    }

    /**
     * 只做文件名探测，不产生可用任务。工厂在调用方没给文件名时用它，
     * 因此无需为了拿一个名字就先创建分片目录
     *
     * @param where 源地址
     * @param cfg   下载配置
     * @return 文件名，推断不到返回 null
     */
    public static String detectFilename(String where, FerryProperties.Download cfg) {
        HttpURLConnection conn = null;
        try {
            conn = openAt(where, null, true, cfg);
            String name = FileNames.fromContentDisposition(conn.getHeaderField("Content-Disposition"));
            return name != null ? name : FileNames.fromUrl(where);
        } catch (IOException e) {
            return FileNames.fromUrl(where);
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private static HttpURLConnection openAt(String where, String range, boolean head,
                                            FerryProperties.Download cfg) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(where).openConnection();
        conn.setRequestMethod(head ? "HEAD" : "GET");
        conn.setConnectTimeout(cfg.getConnectTimeout());
        conn.setReadTimeout(cfg.getReadTimeout());
        conn.setRequestProperty("User-Agent", UA);
        conn.setRequestProperty("Accept-Encoding", "identity");
        conn.setInstanceFollowRedirects(true);
        if (range != null && !head) {
            conn.setRequestProperty("Range", range);
        }
        return conn;
    }

    @Override
    protected void logFailure(String message, Throwable t) {
        log.error("{}: {}", message, t == null ? "" : t.getMessage(), t);
    }
}