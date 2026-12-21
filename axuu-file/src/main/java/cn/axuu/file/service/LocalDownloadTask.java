package cn.axuu.file.service;

import cn.axuu.file.config.FileProperties;
import cn.axuu.file.service.abs.DownloadTask;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 本机文件复制任务：多线程分段复制，与远程下载共用同一套断点续传语义。
 * <p>
 * 用途是把挂载盘 / NAS 上的大文件复制到本服务并登记入库，入库后即可被秒传命中，
 * 也能直接走文件下载接口对外提供。
 * <p>
 * 本地读取天然支持任意偏移，所以只要拿到长度就一律按片复制；
 * 源文件被并发修改（长度变了）时基类会重新规划分片，不会拼出损坏结果。
 *
 * @author kosin
 */
public class LocalDownloadTask extends DownloadTask {

    private static final Logger log = LoggerFactory.getLogger(LocalDownloadTask.class);

    /**
     * 源文件绝对路径，构造时即规范化
     */
    private final Path source;

    public LocalDownloadTask(String id, String originFilePath, String filename, int threadCount,
                             FileProperties.Download config, FileService fileService) {
        super(id, originFilePath, filename, threadCount, config, fileService);
        this.source = Paths.get(originFilePath).toAbsolutePath().normalize();
    }

    /**
     * 读取源文件大小。源不存在、不可读或为空目录时直接抛错，让任务带上明确失败原因
     *
     * @return 总字节数
     * @throws IOException 源不可用
     */
    @Override
    protected long probe() throws IOException {
        if (!Files.exists(source)) {
            throw new IOException("源文件不存在: " + source);
        }
        if (!Files.isRegularFile(source)) {
            throw new IOException("源不是普通文件（目录或设备请手工处理）: " + source);
        }
        if (!Files.isReadable(source)) {
            throw new IOException("源文件不可读: " + source);
        }
        long size = Files.size(source);
        if (size <= 0) {
            throw new IOException("源文件为空: " + source);
        }
        // 本地随机读没有成本，能给长度就按片走，小文件由基类自动只切一片
        rangeSupported = true;
        return size;
    }

    @Override
    protected void transfer(List<Chunk> chunks) throws Exception {
        if (chunks.isEmpty()) {
            return;
        }
        if (chunks.size() == 1) {
            copyChunk(chunks.get(0));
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
                            copyChunk(chunk);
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
                    log.warn("复制线程池未在 5 秒内结束: {}", id);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        Throwable t = failure.get();
        if (t != null) {
            throw new IOException(t.getMessage() == null ? "分段复制失败" : t.getMessage(), t);
        }
    }

    /**
     * 复制一个分片。任何异常都 abort 本片，因此磁盘上不会留下半截分片
     *
     * @param chunk 分片
     * @throws IOException 读写失败
     */
    private void copyChunk(Chunk chunk) throws IOException {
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
            Part part = null;
            try {
                part = openPart(chunk);
                long copied = expect > 0 ? copyExact(source, part, chunk.start, expect)
                        : copyUntilEnd(source, part, chunk.start);
                if (expect > 0 && copied != expect) {
                    throw new IOException("分片 " + chunk.index + " 复制不完整: " + copied + "/" + expect);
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
                log.warn("分片 {} 第 {} 次复制失败: {}", chunk.index, attempt + 1, e.toString());
            }
        }
        throw last != null ? last : new IOException("分片 " + chunk.index + " 复制失败");
    }

    private long copyExact(Path from, Part part, long start, long length) throws IOException {
        byte[] buffer = new byte[config.getBufferSize()];
        long copied = 0L;
        try (RandomAccessFile in = new RandomAccessFile(from.toFile(), "r")) {
            in.seek(start);
            while (copied < length) {
                bailIfStopped();
                int want = (int) Math.min(buffer.length, length - copied);
                int len = in.read(buffer, 0, want);
                if (len <= 0) {
                    break;
                }
                part.write(buffer, 0, len);
                copied += len;
            }
        }
        return copied;
    }

    private long copyUntilEnd(Path from, Part part, long start) throws IOException {
        byte[] buffer = new byte[config.getBufferSize()];
        long copied = 0L;
        try (RandomAccessFile in = new RandomAccessFile(from.toFile(), "r")) {
            in.seek(start);
            int len;
            while ((len = in.read(buffer)) != -1) {
                bailIfStopped();
                part.write(buffer, 0, len);
                copied += len;
            }
        }
        return copied;
    }

    private void bailIfStopped() throws IOException {
        if (isCancelled()) {
            throw new IOException("复制已取消");
        }
        if (isPaused()) {
            throw new IOException("复制已暂停");
        }
    }

    /**
     * 源文件当前是否可读，供调用方做前置校验
     *
     * @return true 表示存在且可读
     */
    public boolean sourceExists() {
        return Files.isRegularFile(source) && Files.isReadable(source);
    }

    /**
     * 规范化后的源路径
     *
     * @return 路径
     */
    public Path getSource() {
        return source;
    }

    @Override
    protected void logFailure(String message, Throwable t) {
        log.error("{}: {}", message, t == null ? "" : t.getMessage(), t);
    }
}