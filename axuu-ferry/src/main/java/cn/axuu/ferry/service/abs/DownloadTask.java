package cn.axuu.ferry.service.abs;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import cn.axuu.ferry.config.FerryProperties;
import cn.axuu.ferry.model.FileMeta;
import cn.axuu.ferry.service.FileService;
import cn.axuu.ferry.service.PartSink;
import cn.axuu.ferry.support.FileNames;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 下载任务基类。
 * <p>
 * 子类只负责一件事：<b>把字节交给 {@link Part}</b>。状态机、暂停/恢复/取消、
 * 断点续传、进度与速度统计、完成后的合并入库全部在这里统一实现，
 * 因此远程下载与本机复制共用同一套续传语义。
 * <p>
 * <b>断点续传怎么实现</b>：文件按定长切成若干片。{@link Chunk} 描述「哪一段字节还没下」，
 * {@link #openPart(Chunk)} 按需打开写入端，写完必须显式 {@link Part#commit()} 才算这片完成，
 * 出错则 {@link Part#abort()} 不留痕迹。于是「分片可见」严格等价于「分片完整」，
 * 续传清单就是「应传序号 - 已完成序号」，不需要任何额外记账文件；
 * 崩溃或断网留下的半截数据不可见，重跑会完整重下那一片，绝不会出现偏移错位的脏数据。
 * <p>
 * <b>重启后仍可续传</b>：分片落在仓库目录里，用同一个任务 ID 重新提交即可跳过已完成分片。
 *
 * @author kosin
 */
public abstract class DownloadTask implements Runnable {

    /**
     * 任务状态
     */
    public enum Status {
        /**
         * 已创建，尚未开始
         */
        PENDING,
        /**
         * 下载中
         */
        RUNNING,
        /**
         * 已暂停，已完成分片保留，恢复后只补差集
         */
        PAUSED,
        /**
         * 下载完成并已入库
         */
        COMPLETED,
        /**
         * 已取消，已下载内容已删除
         */
        CANCELLED,
        /**
         * 失败，可 resume 从已完成分片继续
         */
        FAILED
    }

    protected final String id;
    protected final String originFilePath;
    protected final String filename;
    protected final int threadCount;
    protected final FerryProperties.Download config;
    protected final FileService fileService;

    /**
     * 文件总字节数。探测前为 -1，源不给长度时为 0
     */
    protected volatile long totalBytes = -1L;

    /**
     * 实际使用的分片大小，0 表示未分片
     */
    protected volatile long chunkSize = 0L;

    protected volatile Status status = Status.PENDING;

    /**
     * 源是否支持按区间读取，决定能否分片与续传
     */
    protected volatile boolean rangeSupported = false;

    private final AtomicBoolean cancelled = new AtomicBoolean(false);
    /**
     * 执行体占用标记，保证同一任务同时只有一个 run 在跑，
     * 并发 resume 与失败重跑都靠它挡掉
     */
    private final AtomicBoolean inFlight = new AtomicBoolean(false);

    private final AtomicLong downloadedBytes = new AtomicLong(0);

    private final ReentrantLock pauseLock = new ReentrantLock();
    private final Condition resumeSignal = pauseLock.newCondition();
    private volatile boolean paused = false;

    private volatile long sampleAt = System.currentTimeMillis();
    private volatile long sampleBytes = 0L;
    private volatile long speedBps = 0L;

    private volatile String errorMessage;
    /**
     * 原始异常，仅在 FAILED 时有值，供监听器打栈定位
     */
    private volatile Throwable failure;
    private volatile FileMeta published;

    protected DownloadTask(String id, String originFilePath, String filename, int threadCount,
                           FerryProperties.Download config, FileService fileService) {
        this.id = id;
        this.originFilePath = originFilePath;
        this.filename = FileNames.sanitize(filename);
        this.threadCount = threadCount > 0 ? threadCount : config.getThreadCount();
        this.config = config;
        this.fileService = fileService;
    }

    /**
     * 子类实现：探测文件总长度，并把 {@link #rangeSupported} 设为源是否支持区间读取。
     * 长度拿不到时返回 0，基类会自动退化为单流下载
     *
     * @return 总字节数，未知返回 0
     * @throws IOException 探测失败
     */
    protected abstract long probe() throws IOException;

    /**
     * 子类实现：搬运这些分片。可以并发（不超过 {@link #threadCount}）也可以串行；
     * 每个分片用 {@link #openPart(Chunk)} 取写入端，写完 {@link Part#commit()}，
     * 出错或放弃时 {@link Part#abort()}
     *
     * @param chunks 待传分片，全部已完成时为空列表
     * @throws Exception 搬运失败
     */
    protected abstract void transfer(List<Chunk> chunks) throws Exception;

    /**
     * 子类实现：输出异常日志
     *
     * @param message 说明
     * @param t       异常
     */
    protected abstract void logFailure(String message, Throwable t);

    /**
     * 执行一次下载推进。首次启动、暂停恢复、失败重试都走这里，
     * 差别只在于本次算出的待传分片数量
     */
    @Override
    public final void run() {
        if (!inFlight.compareAndSet(false, true)) {
            return;
        }
        try {
            if (cancelled.get()) {
                status = Status.CANCELLED;
                return;
            }
            status = Status.RUNNING;
            this.errorMessage = null;
            this.failure = null;

            long probed = Math.max(0L, probe());
            this.totalBytes = probed;

            if (probed > 0) {
                this.chunkSize = rangeSupported ? planChunkSize(probed) : probed;
                List<Chunk> pending = planPending();
                // 已完成的分片先计入进度，界面一打开就能看到「之前下过一半」
                syncDownloaded(pending);
                if (pending.isEmpty()) {
                    finish();
                    return;
                }
                transfer(pending);
                if (cancelled.get()) {
                    status = Status.CANCELLED;
                    return;
                }
                if (paused) {
                    status = Status.PAUSED;
                    return;
                }
                List<Chunk> stillMissing = planPending();
                if (!stillMissing.isEmpty()) {
                    List<Integer> indexes = new ArrayList<>();
                    for (Chunk c : stillMissing) {
                        indexes.add(c.index);
                    }
                    throw new IOException("仍有 " + indexes.size() + " 个分片未完成: "
                            + compact(indexes) + "，可调用 resume 继续");
                }
                finish();
            } else {
                // 源不告知长度：无法切分也无法续传，整条流写进 0 号分片
                this.rangeSupported = false;
                this.chunkSize = 0L;
                fileService.dropParts(id);
                downloadedBytes.set(0L);
                List<Chunk> single = new ArrayList<>();
                single.add(new Chunk(0, 0L, 0L));
                transfer(single);
                if (cancelled.get()) {
                    status = Status.CANCELLED;
                    return;
                }
                if (paused) {
                    status = Status.PAUSED;
                    return;
                }
                long written = fileService.partBytes(id, 0);
                if (written <= 0) {
                    throw new IOException("未能读取到任何数据");
                }
                this.totalBytes = written;
                finish();
            }
        } catch (Throwable t) {
            if (cancelled.get()) {
                status = Status.CANCELLED;
            } else if (paused) {
                status = Status.PAUSED;
            } else {
                status = Status.FAILED;
                this.failure = t;
                this.errorMessage = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
                logFailure("下载任务失败: " + id, t);
            }
        } finally {
            inFlight.set(false);
            wakeWaiters();
        }
    }

    /**
     * 商定分片大小：让分片数略多于线程数以便负载均衡，但不小于阈值，
     * 也不切成上千个碎片
     *
     * @param total 文件总大小
     * @return 分片字节数
     */
    protected long planChunkSize(long total) {
        long min = Math.max(256 * 1024L, config.getMinSizeForMultiThread());
        if (total <= min) {
            return total;
        }
        long threads = Math.max(1, threadCount);
        long byThreads = (total + threads - 1) / threads;
        return Math.max(min, byThreads);
    }

    /**
     * 应传序号减去已完成序号，得到本次要下哪些片
     *
     * @return 待传分片，按序号升序；全部完成时为空
     */
    protected List<Chunk> planPending() {
        Set<Integer> done = new HashSet<>();
        for (Integer index : fileService.completedParts(id)) {
            done.add(index);
        }
        List<Chunk> pending = new ArrayList<>();
        int count = partCount();
        for (int i = 0; i < count; i++) {
            if (done.contains(i)) {
                continue;
            }
            long start = chunkSize > 0 ? (long) i * chunkSize : 0L;
            long end = chunkSize > 0 ? Math.min(totalBytes, start + chunkSize) : 0L;
            pending.add(new Chunk(i, start, end));
        }
        return pending;
    }

    /**
     * 分片总数
     *
     * @return 片数
     */
    protected int partCount() {
        if (totalBytes <= 0) {
            return 1;
        }
        long size = Math.max(1L, chunkSize);
        return (int) Math.min(Integer.MAX_VALUE, (totalBytes + size - 1) / size);
    }

    /**
     * 打开一个分片的写入端。必须由搬运该分片的线程调用，
     * 每个分片每轮尝试各开一次，避免上千分片同时占着文件句柄
     *
     * @param chunk 分片描述
     * @return 写入端
     * @throws IOException 打开失败
     */
    protected Part openPart(Chunk chunk) throws IOException {
        return new Part(chunk, fileService.beginPart(id, chunk.index));
    }

    /**
     * 把已完成分片的字节数直接计入进度
     *
     * @param pending 本次待传分片
     */
    private void syncDownloaded(List<Chunk> pending) {
        Set<Integer> pendingIdx = new HashSet<>();
        for (Chunk c : pending) {
            pendingIdx.add(c.index);
        }
        long sum = 0L;
        for (int i = 0; i < partCount(); i++) {
            if (pendingIdx.contains(i)) {
                continue;
            }
            long bytes = fileService.partBytes(id, i);
            if (bytes > 0) {
                sum += bytes;
            }
        }
        downloadedBytes.set(sum);
        sampleBytes = sum;
        sampleAt = System.currentTimeMillis();
    }

    /**
     * 合并分片、入库登记，并清理临时分片
     *
     * @throws IOException 入库失败
     */
    private void finish() throws IOException {
        if (published != null) {
            status = Status.COMPLETED;
            return;
        }
        FileMeta meta = new FileMeta();
        meta.setFilename(filename);
        meta.setSource("download");
        meta.setOriginUrl(originFilePath);
        meta.setContentType(FileNames.probeContentType(filename));
        meta.setSize(totalBytes);
        this.published = fileService.publishParts(id, meta);
        this.totalBytes = published.getSize();
        this.downloadedBytes.set(published.getSize());
        this.speedBps = 0L;
        this.status = Status.COMPLETED;
    }

    /**
     * 一个待下载分片的描述：序号 + 绝对字节区间 {@code [start, end)}。
     * 源不给长度时 start == end，表示「长度未知，写到流结束为止」
     */
    protected static final class Chunk {

        /**
         * 分片序号
         */
        public final int index;

        /**
         * 起始偏移（含）
         */
        public final long start;

        /**
         * 结束偏移（不含）
         */
        public final long end;

        Chunk(int index, long start, long end) {
            this.index = index;
            this.start = start;
            this.end = end;
        }

        /**
         * 本片字节数
         *
         * @return 字节数，未知返回 -1
         */
        public long length() {
            return end > start ? end - start : -1L;
        }
    }

    /**
     * 分片写入端 + 进度记账。commit 才算完成，abort 则半截数据不留痕
     */
    protected final class Part {

        /**
         * 分片序号
         */
        public final int index;

        /**
         * 起始偏移（含）
         */
        public final long start;

        /**
         * 结束偏移（不含）
         */
        public final long end;

        private final Chunk chunk;
        private final PartSink sink;
        /**
         * 已计入进度但尚未落定的字节数，abort 时回滚
         */
        private long counted;
        private boolean settled;

        private Part(Chunk chunk, PartSink sink) {
            this.chunk = chunk;
            this.index = chunk.index;
            this.start = chunk.start;
            this.end = chunk.end;
            this.sink = sink;
        }

        /**
         * 本片字节数
         *
         * @return 字节数，未知返回 -1
         */
        public long length() {
            return chunk.length();
        }

        /**
         * 写入一段数据，同时刷新任务进度
         *
         * @param buffer 数据
         * @param off    起始位
         * @param len    长度
         * @throws IOException 写入失败
         */
        public void write(byte[] buffer, int off, int len) throws IOException {
            if (settled) {
                throw new IOException("分片 " + index + " 已结束，不能继续写入");
            }
            sink.write(buffer, off, len);
            counted += len;
            recordProgress(len);
        }

        /**
         * 写完并提交本片。提交之后这片才算「已完成」，续传时才会被跳过
         *
         * @throws IOException 提交失败
         */
        public void commit() throws IOException {
            if (settled) {
                return;
            }
            settled = true;
            try {
                sink.commit();
            } catch (IOException e) {
                downloadedBytes.addAndGet(-counted);
                counted = 0L;
                throw e;
            }
        }

        /**
         * 放弃本片：半截数据不留痕，进度回滚，续传时重下这一片
         */
        public void abort() {
            if (settled) {
                return;
            }
            settled = true;
            sink.abort();
            downloadedBytes.addAndGet(-counted);
            counted = 0L;
        }

        /**
         * 本片已写字节数
         *
         * @return 字节数
         */
        public long written() {
            return sink.written();
        }
    }

    /**
     * 是否应当停止搬运（被取消或处于暂停）
     *
     * @return true 表示当前循环应退出
     */
    protected boolean shouldStop() {
        return cancelled.get() || paused;
    }

    /**
     * 当前是否已取消
     *
     * @return true 表示已取消
     */
    protected boolean isCancelled() {
        return cancelled.get();
    }

    /**
     * 当前是否处于暂停
     *
     * @return true 表示已暂停
     */
    protected boolean isPaused() {
        return paused;
    }

    /**
     * 暂停期间阻塞，恢复或取消后返回
     */
    protected void awaitWhilePaused() {
        if (!paused || cancelled.get()) {
            return;
        }
        pauseLock.lock();
        try {
            while (paused && !cancelled.get()) {
                try {
                    resumeSignal.await(500, TimeUnit.MILLISECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    cancelled.set(true);
                    break;
                }
            }
        } finally {
            pauseLock.unlock();
        }
    }

    /**
     * 重试前退避。子类在分片失败时调用
     *
     * @param attempt 第几次重试，从 1 开始
     * @return false 表示已取消，应放弃
     */
    protected boolean backoff(int attempt) {
        long delay = config.getRetryBackoff() * (1L << Math.min(6, Math.max(0, attempt - 1)));
        long until = System.currentTimeMillis() + delay;
        while (System.currentTimeMillis() < until) {
            if (cancelled.get()) {
                return false;
            }
            awaitWhilePaused();
            try {
                TimeUnit.MILLISECONDS.sleep(Math.min(100L, Math.max(1L, delay)));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return !cancelled.get();
    }

    private void recordProgress(long bytes) {
        if (bytes <= 0) {
            return;
        }
        long now = downloadedBytes.addAndGet(bytes);
        long at = System.currentTimeMillis();
        long elapsed = at - sampleAt;
        if (elapsed >= 500) {
            speedBps = (now - sampleBytes) * 1000L / Math.max(1L, elapsed);
            sampleBytes = now;
            sampleAt = at;
        }
    }

    private void wakeWaiters() {
        pauseLock.lock();
        try {
            resumeSignal.signalAll();
        } finally {
            pauseLock.unlock();
        }
    }

    /**
     * 暂停：保留已完成分片，恢复后只补剩下的
     */
    public void pause() {
        if (isFinished()) {
            return;
        }
        pauseLock.lock();
        try {
            this.paused = true;
            if (status == Status.RUNNING) {
                status = Status.PAUSED;
            }
        } finally {
            pauseLock.unlock();
        }
    }

    /**
     * 恢复或重试：清掉暂停标记。是否要重新提交线程池由 {@code DownloadManager} 判断
     */
    public void resume() {
        pauseLock.lock();
        try {
            this.paused = false;
            if (status == Status.PAUSED || status == Status.FAILED) {
                status = Status.RUNNING;
            }
            resumeSignal.signalAll();
        } finally {
            pauseLock.unlock();
        }
    }

    /**
     * 取消：删除所有已下载分片
     */
    public void cancel() {
        cancelled.set(true);
        status = Status.CANCELLED;
        wakeWaiters();
        fileService.dropParts(id);
    }

    /**
     * 入库后的文件元数据，未完成时为 null
     *
     * @return 元数据
     */
    public FileMeta getPublished() {
        return published;
    }

    /**
     * 入库后的文件 ID，可直接用于秒传与文件下载接口
     *
     * @return 文件 ID，未完成为 null
     */
    public String getFileId() {
        return published != null ? published.getFileId() : null;
    }

    /**
     * 是否已到终态
     *
     * @return true 表示不会再有进度
     */
    public boolean isFinished() {
        return status == Status.COMPLETED || status == Status.CANCELLED || status == Status.FAILED;
    }

    /**
     * 是否有线程正在搬运该任务
     *
     * @return true 表示执行中，重复提交会被忽略
     */
    public boolean isInFlight() {
        return inFlight.get();
    }

    public String getId() {
        return id;
    }

    public String getOriginFilePath() {
        return originFilePath;
    }

    public String getFilename() {
        return filename;
    }

    public int getThreadCount() {
        return threadCount;
    }

    public long getTotalBytes() {
        return Math.max(0L, totalBytes);
    }

    public long getChunkSize() {
        return chunkSize;
    }

    public long getDownloadedBytes() {
        return downloadedBytes.get();
    }

    public boolean isRangeSupported() {
        return rangeSupported;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    /**
     * 失败原因对象。任务没失败时返回 null
     *
     * @return 原始异常
     */
    public Throwable getFailure() {
        return failure;
    }

    public Status currentStatus() {
        return status;
    }

    /**
     * 状态字符串（小写），前端直接用
     *
     * @return pending / running / paused / completed / cancelled / failed
     */
    public String getStatus() {
        return status.name().toLowerCase();
    }

    /**
     * 进度百分比
     *
     * @return 0~100
     */
    public int getProgress() {
        if (status == Status.COMPLETED) {
            return 100;
        }
        if (totalBytes <= 0) {
            return 0;
        }
        return (int) Math.min(100L, downloadedBytes.get() * 100L / totalBytes);
    }

    /**
     * 进度快照，含速度、预估剩余时间与已完成分片
     *
     * @return 进度信息
     */
    public ProgressInfo getProgressInfo() {
        double ratio = totalBytes > 0 ? Math.min(1.0d, (double) downloadedBytes.get() / totalBytes) : 0d;
        double progress = ratio * 100d;
        long remaining = -1L;
        if (speedBps > 0 && totalBytes > downloadedBytes.get()) {
            remaining = (totalBytes - downloadedBytes.get()) / speedBps;
        }
        Collection<Integer> done = fileService.completedParts(id);
        return new ProgressInfo(id, originFilePath, filename, getStatus(), progress, Math.max(0L, totalBytes),
                downloadedBytes.get(), speedBps, remaining, chunkSize, resumable(),
                new ArrayList<>(done), getFileId(), errorMessage);
    }

    /**
     * 是否具备断点续传能力：源给了长度并按片存放，才谈得上续传
     *
     * @return true 表示可以续传
     */
    public boolean resumable() {
        return totalBytes > 0 && chunkSize > 0;
    }

    /**
     * 把一长串序号压成 {@code [0-3,7]} 这种可读形式
     */
    private static String compact(List<Integer> indexes) {
        if (indexes.isEmpty()) {
            return "[]";
        }
        StringBuilder sb = new StringBuilder("[");
        int runStart = indexes.get(0);
        int prev = runStart;
        for (int i = 1; i <= indexes.size(); i++) {
            int cur = i < indexes.size() ? indexes.get(i) : Integer.MIN_VALUE;
            if (cur != prev + 1) {
                if (sb.length() > 1) {
                    sb.append(',');
                }
                sb.append(runStart == prev ? String.valueOf(runStart) : runStart + "-" + prev);
                runStart = cur;
            }
            prev = cur;
        }
        return sb.append(']').toString();
    }

    /**
     * 进度快照，接口返回值
     */
    /**
     * 下载进度快照。{@code ignoreUnknown} 让宿主应用的旧客户端不被新增字段打断
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class ProgressInfo {

        private String taskId;
        private String originFilePath;
        private String filename;
        private String status;
        /**
         * 百分比，0~100。与 /status 接口、UploadSession.percent 同一量纲，
         * 免得前端把 1.0 读成 1%
         */
        private double progress;
        private long totalBytes;
        private long downloadedBytes;
        /**
         * 平均速度，字节/秒
         */
        private long speedBytesPerSecond;
        /**
         * 预估剩余秒数，无法估算为 -1
         */
        private long remainingSeconds;
        /**
         * 当前分片大小，0 表示未分片
         */
        private long chunkSize;
        /**
         * 是否支持断点续传
         */
        private boolean resumable;
        /**
         * 已完成分片序号
         */
        private List<Integer> completedParts = new ArrayList<>();
        /**
         * 完成后的文件 ID
         */
        private String fileId;
        private String errorMessage;

        public ProgressInfo() {
        }

        public ProgressInfo(String taskId, String originFilePath, String filename, String status, double progress,
                            long totalBytes, long downloadedBytes, long speedBytesPerSecond, long remainingSeconds,
                            long chunkSize, boolean resumable, List<Integer> completedParts, String fileId,
                            String errorMessage) {
            this.taskId = taskId;
            this.originFilePath = originFilePath;
            this.filename = filename;
            this.status = status;
            this.progress = progress;
            this.totalBytes = totalBytes;
            this.downloadedBytes = downloadedBytes;
            this.speedBytesPerSecond = speedBytesPerSecond;
            this.remainingSeconds = remainingSeconds;
            this.chunkSize = chunkSize;
            this.resumable = resumable;
            this.completedParts = completedParts;
            this.fileId = fileId;
            this.errorMessage = errorMessage;
        }

        public String getTaskId() {
            return taskId;
        }

        public void setTaskId(String taskId) {
            this.taskId = taskId;
        }

        public String getOriginFilePath() {
            return originFilePath;
        }

        public void setOriginFilePath(String originFilePath) {
            this.originFilePath = originFilePath;
        }

        public String getFilename() {
            return filename;
        }

        public void setFilename(String filename) {
            this.filename = filename;
        }

        public String getStatus() {
            return status;
        }

        public void setStatus(String status) {
            this.status = status;
        }

        public double getProgress() {
            return progress;
        }

        /**
         * 0~1 的比例值，需要精确小数时用它，不必自己除
         *
         * @return 完成比例
         */
        public double getRatio() {
            return progress / 100d;
        }

        public void setProgress(double progress) {
            this.progress = progress;
        }

        public long getTotalBytes() {
            return totalBytes;
        }

        public void setTotalBytes(long totalBytes) {
            this.totalBytes = totalBytes;
        }

        public long getDownloadedBytes() {
            return downloadedBytes;
        }

        public void setDownloadedBytes(long downloadedBytes) {
            this.downloadedBytes = downloadedBytes;
        }

        public long getSpeedBytesPerSecond() {
            return speedBytesPerSecond;
        }

        public void setSpeedBytesPerSecond(long speedBytesPerSecond) {
            this.speedBytesPerSecond = speedBytesPerSecond;
        }

        public long getRemainingSeconds() {
            return remainingSeconds;
        }

        public void setRemainingSeconds(long remainingSeconds) {
            this.remainingSeconds = remainingSeconds;
        }

        public long getChunkSize() {
            return chunkSize;
        }

        public void setChunkSize(long chunkSize) {
            this.chunkSize = chunkSize;
        }

        public boolean isResumable() {
            return resumable;
        }

        public void setResumable(boolean resumable) {
            this.resumable = resumable;
        }

        public List<Integer> getCompletedParts() {
            return completedParts;
        }

        public void setCompletedParts(List<Integer> completedParts) {
            this.completedParts = completedParts;
        }

        public String getFileId() {
            return fileId;
        }

        public void setFileId(String fileId) {
            this.fileId = fileId;
        }

        public String getErrorMessage() {
            return errorMessage;
        }

        public void setErrorMessage(String errorMessage) {
            this.errorMessage = errorMessage;
        }
    }
}
