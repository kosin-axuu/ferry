package cn.axuu.ferry.client;

import cn.axuu.ferry.config.FerryProperties;
import cn.axuu.ferry.model.FileMeta;
import cn.axuu.ferry.model.UploadSession;
import cn.axuu.ferry.support.Digests;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntConsumer;

/**
 * 远端 ferry 服务的调用端：把「算摘要 -&gt; 秒传探测 -&gt; 只补缺失分片 -&gt; 合并」整条流程
 * 收进一个方法，业务侧一句 {@code client.upload(path)} 就完事。
 * <p>
 * 只用 JDK 自带的 {@code java.net.http.HttpClient} 加已有的 Jackson，不额外拖 OkHttp / feign。
 * <p>
 * <b>为什么重传同一个文件不用从头再来</b>：init 带的是整文件摘要，服务端认得这个摘要就返回
 * 同一个 uploadId 和已收分片清单，客户端只补 {@code missingChunks} 里那几个序号。
 * 换台机器、隔一小时再传，只要内容没变，走的还是这条差集路径 —— 这就是上传侧的断点续传；
 * 而摘要早已登记过的情形直接 {@code instant=true}，一个字节都不用发，就是秒传。
 * <p>
 * 线程安全，适合作为长驻 Bean 复用。
 *
 * @author kosin
 */
public class FerryClient {

    private static final String BOUNDARY = "axuuFerryBoundary";
    private static final int MAX_ERROR_BODY = 8 * 1024;
    private static final int COPY_BUFFER = 64 * 1024;

    private final HttpClient http;
    private final ObjectMapper mapper;
    private final String baseUrl;
    private final long chunkSize;
    private final int parallelism;
    private final int maxRetries;
    private final int readTimeout;
    private final String digestAlgorithm;
    private final String apiPath;

    public FerryClient(FerryProperties.Client config, ObjectMapper objectMapper) {
        if (config == null || config.getBaseUrl() == null || config.getBaseUrl().isBlank()) {
            throw new IllegalArgumentException("axuu.ferry.client.base-url 不能为空");
        }
        this.baseUrl = config.getBaseUrl().replaceAll("/+$", "");
        this.chunkSize = config.getChunkSize();
        this.parallelism = config.getParallelism();
        this.maxRetries = config.getMaxRetries();
        this.readTimeout = Math.max(1000, config.getReadTimeout());
        this.digestAlgorithm = Digests.normalizeAlgorithm(config.getDigestAlgorithm());
        String api = config.getApiPath() == null || config.getApiPath().isBlank() ? "/api/file" : config.getApiPath();
        this.apiPath = "/" + api.replaceAll("^/+", "").replaceAll("/+$", "");
        // 副本并放宽未知字段：服务端将来加字段不该打断旧客户端
        this.mapper = (objectMapper == null ? new ObjectMapper() : objectMapper).copy()
                .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(Math.max(1000, config.getConnectTimeout())))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    /**
     * 只问一次「这个文件服务端有了吗」，命中就不必再传
     *
     * @param file 本地文件
     * @return 命中时返回服务端已登记的文件元数据
     * @throws IOException 读文件或请求失败
     */
    public Optional<FileMeta> findByDigest(Path file) throws IOException {
        String url = baseUrl + apiPath + "/check?digest=" + enc(Digests.hexOf(file, digestAlgorithm));
        HttpResponse<byte[]> resp = send(request(url).GET().build());
        if (resp.statusCode() == 404) {
            return Optional.empty();
        }
        require2xx(resp, "秒传查重失败");
        return Optional.of(mapper.readValue(resp.body(), FileMeta.class));
    }

    /**
     * 秒传检查兼上传初始化
     *
     * @param file     本地文件
     * @param filename 展示文件名，null 时取文件名
     * @return 会话，{@code instant} 决定是否还要传分片
     * @throws IOException 读文件或请求失败
     */
    public UploadSession init(Path file, String filename) throws IOException {
        long size = Files.size(file);
        String name = filename == null || filename.isBlank() ? file.getFileName().toString() : filename;
        String url = baseUrl + apiPath + "/upload/init"
                + "?digest=" + enc(Digests.hexOf(file, digestAlgorithm))
                + "&filename=" + enc(name)
                + "&size=" + size
                + "&chunkSize=" + chunkSize;
        HttpResponse<byte[]> resp = send(postEmpty(url));
        require2xx(resp, "初始化上传会话失败");
        return mapper.readValue(resp.body(), UploadSession.class);
    }

    /**
     * 查询某个会话已收到哪些分片，用于中断后重新取差集
     *
     * @param uploadId 会话 ID
     * @return 会话
     * @throws IOException 会话不存在或请求失败
     */
    public UploadSession status(String uploadId) throws IOException {
        String url = baseUrl + apiPath + "/upload/" + enc(uploadId);
        HttpResponse<byte[]> resp = send(request(url).GET().build());
        if (resp.statusCode() == 404) {
            throw new IOException("上传会话不存在或已过期: " + uploadId);
        }
        require2xx(resp, "查询上传进度失败");
        return mapper.readValue(resp.body(), UploadSession.class);
    }

    /**
     * 上传一个分片，失败按退避重试
     *
     * @param uploadId 会话 ID
     * @param index    分片序号，从 0 开始
     * @param data     分片内容
     * @throws IOException 重试耗尽仍失败
     */
    public void uploadChunk(String uploadId, int index, byte[] data) throws IOException {
        String url = baseUrl + apiPath + "/upload/" + enc(uploadId) + "/chunk?index=" + index;
        byte[] body = multipart("chunk", "part-" + index + ".bin", data);
        IOException last = null;
        for (int attempt = 0; attempt <= maxRetries; attempt++) {
            if (attempt > 0 && !sleepBackoff(attempt)) {
                throw new IOException("上传分片 " + index + " 被中断");
            }
            try {
                HttpResponse<byte[]> resp = send(postMultipart(url, body));
                require2xx(resp, "上传分片 " + index + " 失败");
                return;
            } catch (IOException e) {
                last = e;
            }
        }
        throw new IOException("上传分片 " + index + " 重试 " + (maxRetries + 1) + " 次仍失败", last);
    }

    /**
     * 通知服务端合并入库。服务端会复算整文件摘要，与声明不符即拒绝
     *
     * @param uploadId 会话 ID
     * @return 入库后的文件元数据
     * @throws IOException 合并失败
     */
    public FileMeta complete(String uploadId) throws IOException {
        HttpResponse<byte[]> resp = send(postEmpty(baseUrl + apiPath + "/upload/" + enc(uploadId) + "/complete"));
        require2xx(resp, "合并上传分片失败");
        return mapper.readValue(resp.body(), FileMeta.class);
    }

    /**
     * 放弃会话并让服务端清理已传分片
     *
     * @param uploadId 会话 ID
     * @throws IOException 请求失败
     */
    public void abort(String uploadId) throws IOException {
        HttpResponse<byte[]> resp = send(request(baseUrl + apiPath + "/upload/" + enc(uploadId)).DELETE().build());
        if (!is2xx(resp.statusCode())) {
            throw new IOException("放弃上传会话失败: HTTP " + resp.statusCode());
        }
    }

    /**
     * 上传本地文件：秒传命中直接返回，否则并发补齐缺失分片再合并
     *
     * @param file 本地文件
     * @return 服务端文件元数据
     * @throws IOException 任一步失败
     */
    public FileMeta upload(Path file) throws IOException {
        return upload(file, null);
    }

    /**
     * 同 {@link #upload(Path)}，额外把 0-100 的进度回抛给调用方以便刷新进度条
     *
     * @param file     本地文件
     * @param listener 进度监听，可为 null
     * @return 服务端文件元数据
     * @throws IOException 任一步失败
     */
    public FileMeta upload(Path file, IntConsumer listener) throws IOException {
        UploadSession session = init(file, null);
        if (session.isInstant() && session.getFile() != null) {
            report(listener, 100);
            return session.getFile();
        }
        try {
            transferMissing(file, session, listener);
            FileMeta meta = complete(session.getUploadId());
            report(listener, 100);
            return meta;
        } catch (IOException | RuntimeException e) {
            try {
                abort(session.getUploadId());
            } catch (IOException ignored) {
                // 清理失败交给服务端 TTL 回收，不能盖掉真正的失败原因
            }
            throw e;
        }
    }

    /**
     * 小文件直传，跳过切片流程；服务端同样登记摘要，供以后秒传
     *
     * @param file 本地文件
     * @return 服务端文件元数据
     * @throws IOException 请求失败
     */
    public FileMeta uploadSingle(Path file) throws IOException {
        String name = file.getFileName().toString();
        String url = baseUrl + apiPath + "/upload/single?filename=" + enc(name);
        HttpResponse<byte[]> resp = send(postMultipart(url, multipart("file", name, Files.readAllBytes(file))));
        require2xx(resp, "整文件直传失败");
        return mapper.readValue(resp.body(), FileMeta.class);
    }

    /**
     * 本客户端使用的分片大小
     *
     * @return 字节数
     */
    public long getChunkSize() {
        return chunkSize;
    }

    /**
     * 本客户端计算摘要的算法，需与服务端 ingest.digest-algorithm 一致
     *
     * @return 算法名
     */
    public String getDigestAlgorithm() {
        return digestAlgorithm;
    }

    /**
     * 并发补齐会话里缺失的分片
     *
     * @param file     本地文件
     * @param session  会话
     * @param listener 进度回调，可为 null
     * @throws IOException 任一分片失败
     */
    private void transferMissing(Path file, UploadSession session, IntConsumer listener) throws IOException {
        List<Integer> missing = session.getMissingChunks();
        if (missing == null || missing.isEmpty()) {
            return;
        }
        long size = session.getChunkSize() > 0 ? session.getChunkSize() : chunkSize;
        int total = Math.max(1, session.getTotalChunks());
        AtomicInteger done = new AtomicInteger(total - missing.size());
        ExecutorService pool = Executors.newFixedThreadPool(Math.min(parallelism, missing.size()), r -> {
            Thread t = new Thread(r, "ferry-upload");
            t.setDaemon(true);
            return t;
        });
        List<Future<?>> futures = new ArrayList<>();
        try {
            for (int index : missing) {
                futures.add(pool.submit(() -> {
                    uploadChunk(session.getUploadId(), index, slice(file, index, size));
                    report(listener, done.incrementAndGet() * 100 / total);
                    return null;
                }));
            }
            for (Future<?> f : futures) {
                try {
                    f.get();
                } catch (ExecutionException e) {
                    Throwable cause = e.getCause() == null ? e : e.getCause();
                    throw cause instanceof IOException io ? io : new IOException(cause.getMessage(), cause);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IOException("上传被中断", e);
                }
            }
        } finally {
            pool.shutdownNow();
            try {
                pool.awaitTermination(2, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /**
     * 按分片序号切出该片字节，末片短于 chunkSize
     *
     * @param file 本地文件
     * @param index 分片序号
     * @param size  分片大小
     * @return 分片内容
     * @throws IOException 读取失败
     */
    private static byte[] slice(Path file, int index, long size) throws IOException {
        long fileSize = Files.size(file);
        long off = (long) index * size;
        int len = (int) Math.max(0L, Math.min(size, fileSize - off));
        byte[] out = new byte[len];
        try (var in = Files.newInputStream(file)) {
            in.skipNBytes(off);
            in.readNBytes(out, 0, len);
        }
        return out;
    }

    /**
     * 拼一个只有一个文件部分的 multipart 请求体
     *
     * @param partName 表单字段名
     * @param filename 文件名
     * @param data     内容
     * @return 请求体
     * @throws IOException 拼装失败
     */
    private static byte[] multipart(String partName, String filename, byte[] data) throws IOException {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream(data.length + 256)) {
            out.write(("--" + BOUNDARY + "\r\n"
                    + "Content-Disposition: form-data; name=\"" + partName + "\"; filename=\"" + filename + "\"\r\n"
                    + "Content-Type: application/octet-stream\r\n\r\n").getBytes(StandardCharsets.UTF_8));
            out.write(data);
            out.write(("\r\n--" + BOUNDARY + "--\r\n").getBytes(StandardCharsets.UTF_8));
            return out.toByteArray();
        }
    }

    private HttpRequest.Builder request(String url) {
        return HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofMillis(readTimeout))
                .header("Accept", "application/json");
    }

    private HttpRequest postEmpty(String url) {
        return request(url).POST(HttpRequest.BodyPublishers.noBody()).build();
    }

    private HttpRequest postMultipart(String url, byte[] body) {
        return request(url)
                .header("Content-Type", "multipart/form-data; boundary=" + BOUNDARY)
                .POST(HttpRequest.BodyPublishers.ofByteArray(body))
                .build();
    }

    private HttpResponse<byte[]> send(HttpRequest request) throws IOException {
        try {
            return http.send(request, HttpResponse.BodyHandlers.ofByteArray());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("请求被中断: " + request.uri(), e);
        }
    }

    private static void report(IntConsumer listener, int percent) {
        if (listener != null) {
            listener.accept(Math.min(100, percent));
        }
    }

    private static boolean is2xx(int code) {
        return code >= 200 && code < 300;
    }

    private static void require2xx(HttpResponse<byte[]> resp, String what) throws IOException {
        if (is2xx(resp.statusCode())) {
            return;
        }
        byte[] body = resp.body() == null ? new byte[0] : resp.body();
        String text = new String(body, 0, Math.min(body.length, MAX_ERROR_BODY), StandardCharsets.UTF_8);
        throw new IOException(what + ": HTTP " + resp.statusCode() + " " + text);
    }

    /**
     * 去掉路径只留文件名
     */
    private static String baseName(Path file) {
        Path name = file.getFileName();
        return name == null ? "upload.bin" : name.toString();
    }

    private static String enc(String v) {
        return URLEncoder.encode(v, StandardCharsets.UTF_8);
    }

    /**
     * 重试前指数退避
     *
     * @param attempt 第几次重试，从 1 开始
     * @return false 表示被中断，应放弃
     */
    private static boolean sleepBackoff(int attempt) {
        try {
            Thread.sleep(Math.min(2000L, 200L << Math.min(4, attempt - 1)));
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}