package cn.axuu.file.verify;

import cn.axuu.file.config.FileProperties;
import cn.axuu.file.factory.LocalDownloadTaskFactory;
import cn.axuu.file.factory.WebDownloadTaskFactory;
import cn.axuu.file.model.FileMeta;
import cn.axuu.file.model.UploadSession;
import cn.axuu.file.service.DownloadManager;
import cn.axuu.file.service.DownloadTaskListener;
import cn.axuu.file.service.FileService;
import cn.axuu.file.service.IngestService;
import cn.axuu.file.service.abs.DownloadTask;
import cn.axuu.file.service.impl.LocalFileService;
import cn.axuu.file.support.Digests;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * axuu-file 端到端验证：真 HTTP 服务器 + 真磁盘，覆盖分片下载、断点续传（含重启）、
 * 秒传、分片上传续传、摘要复核、整文件直传。
 */
public class FileVerify {

    static final ObjectMapper OM = new ObjectMapper();
    static final AtomicInteger RANGE_HITS = new AtomicInteger();
    /**
     * 断线阈值：区间请求的起始偏移 >= 此值时直接掐断连接，-1 表示不断
     */
    static volatile long blockFrom = -1L;
    static long lastChunkSize;
    static int lastProbeHits;
    static int port;
    static HttpServer server;
    static byte[] bigData;
    static int passed;
    static int failures;
    static FileProperties props;
    static Path base;

    public static void main(String[] args) throws Exception {
        base = Files.createTempDirectory("file-verify");
        props = props(base);
        startServer();

        testChunkedDownload();
        testResumeAcrossRestart();
        testInstantUpload();
        testUploadResumeAcrossRestart();
        testDigestMismatch();
        testSingleUpload();
        testListenerCallbacks();

        server.stop(0);
        deleteTree(base);
        System.out.println();
        System.out.println("==== passed=" + passed + " failed=" + failures + " ====");
        if (failures > 0) {
            System.exit(1);
        }
    }

    // ---------- 1. 分片下载 ----------

    static void testChunkedDownload() throws Exception {
        section("1. 大文件分片下载");
        DownloadManager m = manager();
        blockFrom = -1L;
        RANGE_HITS.set(0);
        m.start("dl-full", url(), "big.bin", 0);
        DownloadTask t = await(m, "dl-full", 20000);
        check("status completed", "completed".equals(t.getStatus()), t.getErrorMessage());
        check("split into multiple parts", RANGE_HITS.get() > 1, "requests=" + RANGE_HITS.get());
        check("chunkSize chosen by config", t.getChunkSize() > 0, "chunkSize=" + t.getChunkSize());
        check("progress 100", t.getProgress() == 100, "progress=" + t.getProgress());
        byte[] got = Files.readAllBytes(new File(t.getFileId() == null ? "" : pathOf(m, t)).toPath());
        check("content byte-identical", Arrays.equals(got, bigData), got.length + " vs " + bigData.length);
        check("published file id present", t.getFileId() != null);
        check("digest registered for instant", t.getPublished().getDigest() != null
                && t.getPublished().getDigest().length() == 32, t.getPublished().getDigest());
        m.shutdown();
    }

    // ---------- 2. 断点续传（含进程重启） ----------

    static void testResumeAcrossRestart() throws Exception {
        section("2. 断点续传：中断后重启进程继续");
        DownloadManager m = manager();
        // 先算出这次会被切成几片：让全部成功跑一遍已知分片数
        int chunks = partsFor(url());
        long cs = lastChunkSize;
        // 按偏移断线：后半部分片的区间请求全部掐断，模拟网络中断
        blockFrom = (chunks / 2L) * cs;
        int hits0 = RANGE_HITS.get();
        m.start("dl-resume", url(), "big.bin", 0);
        DownloadTask first = await(m, "dl-resume", 20000);
        check("first attempt failed as expected", "failed".equals(first.getStatus()), first.getStatus());
        System.out.println("    (requestsDuringAttempt1=" + (RANGE_HITS.get() - hits0)
                + " status=" + first.getStatus() + " err=" + first.getErrorMessage() + ")");
        int done1 = (int) (first.getDownloadedBytes() / cs);
        check("committed parts survived the outage", done1 > 0 && done1 < chunks,
                "done=" + done1 + " of " + chunks);
        check("progress between 0 and 100", first.getProgress() > 0 && first.getProgress() < 100,
                "progress=" + first.getProgress());
        check("resumable flag set", first.resumable());
        if ("completed".equals(first.getStatus())) {
            System.out.println("    (NOTE: outage simulation did not trigger; resume test inconclusive)");
        }
        m.shutdown();

        // 新进程：只有磁盘还在
        DownloadManager m2 = manager();
        blockFrom = -1L;
        int before = RANGE_HITS.get();
        m2.start("dl-resume", url(), "big.bin", 0);
        DownloadTask second = await(m2, "dl-resume", 25000);
        int newHits = RANGE_HITS.get() - before;
        check("resumed to completed", "completed".equals(second.getStatus()), second.getErrorMessage());
        check("resume requested fewer parts than a full download", newHits < lastProbeHits,
                "resumeRequests=" + newHits + " fullDownloadRequests=" + lastProbeHits + " chunks=" + chunks);
        byte[] got = Files.readAllBytes(new File(pathOf(m2, second)).toPath());
        check("resumed content byte-identical", Arrays.equals(got, bigData),
                got.length + " vs " + bigData.length);
        m2.shutdown();
    }

    // ---------- 3. 秒传 ----------

    static void testInstantUpload() throws Exception {
        section("3. 秒传");
        FileService store = fileService();
        IngestService ingest = new IngestService(props, store);
        byte[] data = repeat("same-content-for-instant", 400).getBytes(StandardCharsets.UTF_8);
        String digest = Digests.hexOf(data, store.digestAlgorithm());

        UploadSession first = ingest.init(digest, "instant.bin", data.length, 0);
        check("first upload not instant", !first.isInstant());
        check("chunk plan returned", first.getTotalChunks() >= 1
                && first.getMissingChunks().size() == first.getTotalChunks(), "chunks=" + first.getTotalChunks());
        uploadAll(ingest, first, data);
        FileMeta saved = ingest.complete(first.getUploadId());
        check("stored size matches", saved.getSize() == data.length, "size=" + saved.getSize());
        check("server digest == client digest", digest.equals(saved.getDigest()), saved.getDigest());
        byte[] stored = Files.readAllBytes(new File(saved.getStoragePath()).toPath());
        check("stored content identical", Arrays.equals(stored, data));

        int countBefore = store.list().size();
        UploadSession second = ingest.init(digest, "instant-copy.bin", data.length, 0);
        check("second upload is instant hit", second.isInstant());
        check("instant hit returns existing file",
                second.getFile() != null && saved.getFileId().equals(second.getFile().getFileId()));
        check("instant hit needs zero chunks", second.getMissingChunks().isEmpty(),
                "missing=" + second.getMissingChunks());
        check("no duplicate registered", store.list().size() == countBefore,
                countBefore + " -> " + store.list().size());
    }

    // ---------- 4. 上传中断后重连续传 ----------

    static void testUploadResumeAcrossRestart() throws Exception {
        section("4. 分片上传：写坏一片 + 重启后续传");
        FileService store = fileService();
        IngestService ingest = new IngestService(props, store);
        byte[] data = new byte[900 * 1024];
        for (int i = 0; i < data.length; i++) {
            data[i] = (byte) (i * 31);
        }
        String digest = Digests.hexOf(data, store.digestAlgorithm());
        UploadSession s1 = ingest.init(digest, "resume.bin", data.length, 0);
        int total = s1.getTotalChunks();
        check("multi-part session", total >= 3, "total=" + total);

        int half = total / 2;
        upload(ingest, s1.getUploadId(), s1.getChunkSize(), data, 0, half);
        long brokenOff = half * s1.getChunkSize();
        byte[] brokenSlice = Arrays.copyOfRange(data, (int) brokenOff, data.length);
        try {
            ingest.uploadChunk(s1.getUploadId(), half, new CutAfterSecondRead(brokenSlice));
            check("broken part rejected", false, "uploadChunk should have thrown");
        } catch (IOException expected) {
            check("broken part rejected", true);
        }
        UploadSession mid = ingest.status(s1.getUploadId());
        check("broken part not counted as uploaded", !mid.getUploadedChunks().contains(half),
                "uploaded=" + mid.getUploadedChunks());
        check("broken part listed as missing", mid.getMissingChunks().contains(half),
                "missing=" + mid.getMissingChunks());

        IngestService reborn = new IngestService(props, fileService());
        UploadSession s2 = reborn.init(digest, "resume.bin", data.length, 0);
        check("same session id after restart", s1.getUploadId().equals(s2.getUploadId()),
                s1.getUploadId() + " vs " + s2.getUploadId());
        check("only truly missing parts requested", s2.getMissingChunks().size() == total - half,
                "missing=" + s2.getMissingChunks().size() + " expected=" + (total - half));
        for (int i = 0; i < total; i++) {
            if (!s2.getUploadedChunks().contains(i)) {
                long off = i * s2.getChunkSize();
                int len = (int) Math.min(s2.getChunkSize(), data.length - off);
                reborn.uploadChunk(s2.getUploadId(), i,
                        new ByteArrayInputStream(Arrays.copyOfRange(data, (int) off, (int) off + len)));
            }
        }
        FileMeta meta = reborn.complete(s2.getUploadId());
        byte[] stored = Files.readAllBytes(new File(meta.getStoragePath()).toPath());
        check("resumed upload content identical", Arrays.equals(stored, data),
                stored.length + " vs " + data.length);
    }

    // ---------- 5. 摘要不符 ----------

    static void testDigestMismatch() throws Exception {
        section("5. 客户端谎报摘要时拒绝入库");
        IngestService ingest = new IngestService(props, fileService());
        byte[] data = repeat("honest-bytes", 3000).getBytes(StandardCharsets.UTF_8);
        String wrong = Digests.hexOf("totally-different".getBytes(StandardCharsets.UTF_8), "MD5");
        UploadSession s = ingest.init(wrong, "liar.bin", data.length, 0);
        uploadAll(ingest, s, data);
        boolean rejected = false;
        String why = "";
        try {
            ingest.complete(s.getUploadId());
        } catch (RuntimeException e) {
            why = String.valueOf(e.getMessage());
            rejected = why.contains("摘要");
        }
        check("complete() rejects digest mismatch", rejected, why);
        check("liar file not registered", ingest.findByDigest(wrong) == null);
    }

    // ---------- 6. 整文件直传 ----------

    static void testSingleUpload() throws Exception {
        section("6. 整文件直传");
        IngestService ingest = new IngestService(props, fileService());
        byte[] data = repeat("single-shot-upload-payload", 500).getBytes(StandardCharsets.UTF_8);
        FileMeta meta = ingest.store("single.bin", data.length, new ByteArrayInputStream(data));
        check("stored full size", meta.getSize() == data.length, "size=" + meta.getSize());
        byte[] stored = Files.readAllBytes(new File(meta.getStoragePath()).toPath());
        check("content identical", Arrays.equals(stored, data));
        check("registered for instant", ingest.findByDigest(meta.getDigest()) != null);
    }

    // ---------- helpers ----------

    static FileProperties props(Path root) {
        FileProperties p = new FileProperties();
        p.getIngest().setBaseDir(root.resolve("store").toString());
        p.getIngest().setDefaultChunkSize(256 * 1024);
        p.getIngest().setMaxFileSize(64L * 1024 * 1024);
        p.getIngest().setSessionTtl(600000);
        p.getIngest().setMaxChunkCount(1000);
        p.getDownload().setThreadCount(4);
        p.getDownload().setMinSizeForMultiThread(128 * 1024);
        p.getDownload().setBufferSize(16 * 1024);
        p.getDownload().setMaxRetries(2);
        p.getDownload().setRetryBackoff(5);
        return p;
    }

    // ---------- 7. 下载事件监听器 ----------

    static void testListenerCallbacks() throws Exception {
        section("7. DownloadTaskListener 回调");
        final List<String> events = new ArrayList<>();
        final List<Throwable> errs = new ArrayList<>();
        FileService store = fileService();
        DownloadManager m = new DownloadManager(
                Arrays.asList(new WebDownloadTaskFactory(props, store), new LocalDownloadTaskFactory(props, store)),
                props,
                Arrays.asList(new DownloadTaskListener() {
                    @Override
                    public void onCompleted(DownloadTask task, FileMeta file) {
                        events.add("completed:" + (file == null ? "null" : file.getFileId()));
                    }

                    @Override
                    public void onFailed(DownloadTask task, Throwable error) {
                        events.add("failed");
                        errs.add(error);
                    }
                }));
        blockFrom = -1L;
        m.start("evt-ok", url(), "evt.bin", 0);
        await(m, "evt-ok", 20000);
        waitEvent(events, "completed", 3000);
        check("onCompleted fired once", events.size() == 1 && events.get(0).startsWith("completed:")
                && !"completed:null".equals(events.get(0)), events.toString());

        m.start("evt-bad", "http://127.0.0.1:1/nope.bin", "bad.bin", 0);
        DownloadTask bad = await(m, "evt-bad", 20000);
        waitEvent(events, "failed", 3000);
        check("failure callback fired", "failed".equals(bad.getStatus()) && events.contains("failed"),
                "status=" + bad.getStatus() + " events=" + events);
        check("failure carried the throwable for logging", !errs.isEmpty() && errs.get(0) != null,
                errs.isEmpty() ? "none" : errs.get(0).getClass().getName());
        m.shutdown();
    }

    static FileService fileService() {
        return new LocalFileService(props, OM);
    }

    static DownloadManager manager() {
        FileService store = fileService();
        return new DownloadManager(Arrays.asList(new WebDownloadTaskFactory(props, store),
                new LocalDownloadTaskFactory(props, store)), props);
    }

    static String url() {
        return "http://127.0.0.1:" + port + "/dl/big.bin";
    }

    static String repeat(String value, int times) {
        StringBuilder out = new StringBuilder(value.length() * times);
        for (int i = 0; i < times; i++) {
            out.append(value);
        }
        return out.toString();
    }

    /**
     * 跑一次完整下载，只为知道会被切成几片，从而把中断点设在中间
     */
    static int partsFor(String where) throws Exception {
        DownloadManager m = manager();
        blockFrom = -1L;
        int before = RANGE_HITS.get();
        m.start("parts-probe", where, "probe.bin", 0);
        DownloadTask t = await(m, "parts-probe", 20000);
        // 一次完整下载 = 1 次 bytes=0-0 实测 + N 次分片请求
        lastProbeHits = RANGE_HITS.get() - before;
        check("probe download completed", "completed".equals(t.getStatus()), t.getStatus());
        check("download split into parts", lastProbeHits > 2, "requests=" + lastProbeHits);
        lastChunkSize = t.getChunkSize();
        int chunks = (int) ((t.getTotalBytes() + lastChunkSize - 1) / lastChunkSize);
        m.shutdown();
        return chunks;
    }

    static String pathOf(DownloadManager m, DownloadTask t) {
        FileMeta meta = t.getPublished();
        if (meta == null) {
            meta = m.getTask(t.getId()).getPublished();
        }
        return meta == null ? "" : meta.getStoragePath();
    }

    static void uploadAll(IngestService ingest, UploadSession s, byte[] data) throws IOException {
        upload(ingest, s.getUploadId(), s.getChunkSize(), data, 0, s.getTotalChunks());
    }

    static void upload(IngestService ingest, String uploadId, long chunkSize, byte[] data, int from, int to)
            throws IOException {
        for (int i = from; i < to; i++) {
            long off = i * chunkSize;
            int len = (int) Math.min(chunkSize, data.length - off);
            if (len <= 0) {
                continue;
            }
            ingest.uploadChunk(uploadId, i,
                    new ByteArrayInputStream(Arrays.copyOfRange(data, (int) off, (int) off + len)));
        }
    }

    static void startServer() throws Exception {
        StringBuilder sb = new StringBuilder();
        String line = "the-quick-brown-fox-jumps-over-the-lazy-dog-0123456789\n";
        while (sb.length() < 1600 * 1024) {
            sb.append(line);
        }
        bigData = sb.toString().getBytes(StandardCharsets.UTF_8);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        port = server.getAddress().getPort();
        server.createContext("/dl/big.bin", ex -> {
            String range = ex.getRequestHeaders().getFirst("Range");
            if (range == null) {
                ex.getResponseHeaders().add("Accept-Ranges", "bytes");
                ex.sendResponseHeaders(200, bigData.length);
                try (OutputStream os = ex.getResponseBody()) {
                    os.write(bigData);
                }
                return;
            }
            String body = range.substring(range.indexOf('=') + 1);
            String[] parts = body.split("-");
            long start = Long.parseLong(parts[0].trim());
            long end = parts.length > 1 && !parts[1].trim().isEmpty()
                    ? Math.min(Long.parseLong(parts[1].trim()), bigData.length - 1) : bigData.length - 1;
            RANGE_HITS.incrementAndGet();
            if (blockFrom >= 0 && start >= blockFrom) {
                ex.close();
                return;
            }
            byte[] slice = Arrays.copyOfRange(bigData, (int) start, (int) end + 1);
            ex.getResponseHeaders().add("Accept-Ranges", "bytes");
            ex.getResponseHeaders().add("Content-Range", "bytes " + start + "-" + end + "/" + bigData.length);
            ex.sendResponseHeaders(206, slice.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(slice);
            }
        });
        server.start();
        System.out.println("server 127.0.0.1:" + port + "  big.bin=" + bigData.length + " bytes");
    }

    /**
     * 监听器回调是在任务线程 run() 返回之后才发出的，await() 可能抢在它前面返回，
     * 因此断言前先等事件落地
     */
    static void waitEvent(List<String> events, String prefix, long timeoutMs) throws InterruptedException {
        long until = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < until) {
            boolean hit = events.stream().anyMatch(e -> e.startsWith(prefix));
            if (hit) {
                return;
            }
            Thread.sleep(20);
        }
    }

    static DownloadTask await(DownloadManager m, String id, long timeoutMs) throws InterruptedException {
        long until = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < until) {
            DownloadTask t = m.getTask(id);
            if (t != null && t.isFinished() && !t.isInFlight()) {
                return t;
            }
            Thread.sleep(20);
        }
        throw new IllegalStateException("timeout waiting for " + id);
    }

    static void section(String title) {
        System.out.println();
        System.out.println("--- " + title);
    }

    static void check(String what, boolean ok) {
        check(what, ok, "");
    }

    static void check(String what, boolean ok, String detail) {
        if (ok) {
            passed++;
            System.out.println("  [OK]   " + what);
        } else {
            failures++;
            System.out.println("  [FAIL] " + what + (detail.isEmpty() ? "" : "  <- " + detail));
        }
    }

    static void deleteTree(Path p) throws IOException {
        if (!Files.exists(p)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(p)) {
            for (Path q : walk.sorted(java.util.Comparator.reverseOrder()).collect(Collectors.toList())) {
                Files.deleteIfExists(q);
            }
        }
    }

    /**
     * 第二次读取即抛异常，模拟上传中途连接被重置
     */
    static final class CutAfterSecondRead extends java.io.InputStream {

        private final ByteArrayInputStream delegate;
        private int reads;

        CutAfterSecondRead(byte[] data) {
            this.delegate = new ByteArrayInputStream(data);
        }

        @Override
        public int read() throws IOException {
            return read(new byte[1], 0, 1) == -1 ? -1 : 0;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (++reads == 2) {
                throw new IOException("connection reset by peer");
            }
            return delegate.read(b, off, Math.min(len, 4096));
        }
    }
}