package cn.axuu.file.client;

import cn.axuu.file.config.FileProperties;
import cn.axuu.file.model.FileMeta;
import cn.axuu.file.model.UploadSession;
import cn.axuu.file.support.Digests;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.io.UnsupportedEncodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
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
 * 远端 axuu-file 服务的调用端：把「算摘要 -&gt; 秒传探测 -&gt; 只补缺失分片 -&gt; 合并」整条流程
 * 收进一个方法，业务侧一句 {@code client.upload(path)} 就完事。
 * <p>
 * 只用 JDK 8 自带的 {@link HttpURLConnection} 加已有的 Jackson，不额外拖 OkHttp / feign。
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
public class FileClient {

    private static final String BOUNDARY = "axuuFileBoundary";
    private static final int MAX_ERROR_BODY = 8 * 1024;
    private static final int COPY_BUFFER = 64 * 1024;

    private final ObjectMapper mapper;
    private final String baseUrl;
    private final long chunkSize;
    private final int parallelism;
    private final int maxRetries;
    private final int connectTimeout;
    private final int readTimeout;
    private final String digestAlgorithm;
    private final String apiPath;

    public FileClient(FileProperties.Client config, ObjectMapper objectMapper) {
        if (config == null || config.getBaseUrl() == null || config.getBaseUrl().trim().isEmpty()) {
            throw new IllegalArgumentException("axuu.file.client.base-url 不能为空");
        }
        this.baseUrl = config.getBaseUrl().replaceAll("/+$", "");
        this.chunkSize = config.getChunkSize();
        this.parallelism = config.getParallelism();
        this.maxRetries = config.getMaxRetries();
        this.connectTimeout = Math.max(1000, config.getConnectTimeout());
        this.readTimeout = Math.max(1000, config.getReadTimeout());
        this.digestAlgorithm = Digests.normalizeAlgorithm(config.getDigestAlgorithm());
        String api = config.getApiPath() == null || config.getApiPath().trim().isEmpty() ? "/api/file" : config.getApiPath();
        this.apiPath = "/" + api.replaceAll("^/+", "").replaceAll("/+$", "");
        // 副本并放宽未知字段：服务端将来加字段不该打断旧客户端
        this.mapper = (objectMapper == null ? new ObjectMapper() : objectMapper).copy()
                .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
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
        Response resp = sendGet(url);
        if (resp.status == 404) {
            return Optional.empty();
        }
        require2xx(resp, "秒传查重失败");
        return Optional.of(mapper.readValue(resp.body, FileMeta.class));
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
        String name = filename == null || filename.trim().isEmpty() ? file.getFileName().toString() : filename;
        String url = baseUrl + apiPath + "/upload/init"
                + "?digest=" + enc(Digests.hexOf(file, digestAlgorithm))
                + "&filename=" + enc(name)
                + "&size=" + size
                + "&chunkSize=" + chunkSize;
        Response resp = postEmpty(url);
        require2xx(resp, "初始化上传会话失败");
        return mapper.readValue(resp.body, UploadSession.class);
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
        Response resp = sendGet(url);
        if (resp.status == 404) {
            throw new IOException("上传会话不存在或已过期: " + uploadId);
        }
        require2xx(resp, "查询上传进度失败");
        return mapper.readValue(resp.body, UploadSession.class);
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
                Response resp = postMultipart(url, body);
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
        Response resp = postEmpty(baseUrl + apiPath + "/upload/" + enc(uploadId) + "/complete");
        require2xx(resp, "合并上传分片失败");
        return mapper.readValue(resp.body, FileMeta.class);
    }

    /**
     * 放弃会话并让服务端清理已传分片
     *
     * @param uploadId 会话 ID
     * @throws IOException 请求失败
     */
    public void abort(String uploadId) throws IOException {
        Response resp = send("DELETE", baseUrl + apiPath + "/upload/" + enc(uploadId), null, null);
        if (!is2xx(resp.status)) {
            throw new IOException("放弃上传会话失败: HTTP " + resp.status);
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
        Response resp = postMultipart(url, multipart("file", name, Files.readAllBytes(file)));
        require2xx(resp, "整文件直传失败");
        return mapper.readValue(resp.body, FileMeta.class);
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
            Thread t = new Thread(r, "file-upload");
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
                    throw cause instanceof IOException
                            ? (IOException) cause
                            : new IOException(cause.getMessage(), cause);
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
        try (RandomAccessFile in = new RandomAccessFile(file.toFile(), "r")) {
            in.seek(off);
            in.readFully(out);
        } catch (EOFException e) {
            throw new IOException("文件在分片读取期间被截断: " + file, e);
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

    private Response sendGet(String url) throws IOException {
        return send("GET", url, null, null);
    }

    private Response postEmpty(String url) throws IOException {
        return send("POST", url, null, null);
    }

    private Response postMultipart(String url, byte[] body) throws IOException {
        return send("POST", url, "multipart/form-data; boundary=" + BOUNDARY, body);
    }

    private Response send(String method, String url, String contentType, byte[] requestBody) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        try {
            connection.setRequestMethod(method);
            connection.setConnectTimeout(connectTimeout);
            connection.setReadTimeout(readTimeout);
            connection.setInstanceFollowRedirects(true);
            connection.setRequestProperty("Accept", "application/json");
            if (contentType != null) {
                connection.setRequestProperty("Content-Type", contentType);
            }
            if (requestBody != null) {
                connection.setDoOutput(true);
                connection.setFixedLengthStreamingMode(requestBody.length);
                try (OutputStream out = connection.getOutputStream()) {
                    out.write(requestBody);
                }
            }
            int status = connection.getResponseCode();
            InputStream stream = status >= 400 ? connection.getErrorStream() : connection.getInputStream();
            return new Response(status, readAll(stream));
        } finally {
            connection.disconnect();
        }
    }

    private static byte[] readAll(InputStream in) throws IOException {
        if (in == null) {
            return new byte[0];
        }
        try (InputStream input = in; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[COPY_BUFFER];
            int read;
            while ((read = input.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
            return out.toByteArray();
        }
    }

    private static final class Response {

        private final int status;
        private final byte[] body;

        private Response(int status, byte[] body) {
            this.status = status;
            this.body = body;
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

    private static void require2xx(Response resp, String what) throws IOException {
        if (is2xx(resp.status)) {
            return;
        }
        byte[] body = resp.body == null ? new byte[0] : resp.body;
        String text = new String(body, 0, Math.min(body.length, MAX_ERROR_BODY), StandardCharsets.UTF_8);
        throw new IOException(what + ": HTTP " + resp.status + " " + text);
    }

    /**
     * 去掉路径只留文件名
     */
    private static String baseName(Path file) {
        Path name = file.getFileName();
        return name == null ? "upload.bin" : name.toString();
    }

    private static String enc(String v) {
        try {
            return URLEncoder.encode(v, StandardCharsets.UTF_8.name());
        } catch (UnsupportedEncodingException e) {
            throw new AssertionError("JVM 不支持 UTF-8", e);
        }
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