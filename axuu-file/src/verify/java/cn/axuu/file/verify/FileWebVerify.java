package cn.axuu.file.verify;

import cn.axuu.file.client.FileClient;
import cn.axuu.file.config.FileAutoConfiguration;
import cn.axuu.file.config.FileProperties;
import cn.axuu.file.model.FileMeta;
import cn.axuu.file.model.UploadSession;
import cn.axuu.file.service.DownloadManager;
import cn.axuu.file.service.IngestService;
import cn.axuu.file.service.abs.DownloadTask;
import cn.axuu.file.support.Digests;
import cn.axuu.file.web.DownloadController;
import cn.axuu.file.web.IngestController;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import javax.servlet.MultipartConfigElement;
import org.apache.catalina.Context;
import org.apache.catalina.Wrapper;
import org.apache.catalina.startup.Tomcat;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.MapPropertySource;

import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.DispatcherServlet;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UnsupportedEncodingException;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 真容器端到端验证：嵌入式 Tomcat + 真 DispatcherServlet + 真 multipart，
 * 让 FileClient 通过 HTTP 调用本 starter 自己注册的 REST 接口。
 * 重点回归两件事：自动装配是否真的注册了 controller（最初的致命 bug），
 * 以及客户端与服务端的接口契约是否对得上。
 */
@EnableWebMvc
@Import(FileAutoConfiguration.class)
public class FileWebVerify {

    static final ObjectMapper OM = new ObjectMapper();
    static int passed;
    static int failed;
    static byte[] payload;
    static int srcPort;
    static HttpServer src;
    static Tomcat tomcat;
    static FileProperties.Client clientCfg;

    public static void main(String[] args) throws Exception {
        Path base = Files.createTempDirectory("file-web");
        StringBuilder sb = new StringBuilder();
        String line = "axuu-file-web-verify-line-0123456789\n";
        while (sb.length() < 900 * 1024) {
            sb.append(line);
        }
        payload = sb.toString().getBytes(StandardCharsets.UTF_8);
        startSource();

        Map<String, Object> env = new HashMap<>();
        env.put("axuu.file.ingest.base-dir", base.resolve("store").toString());
        env.put("axuu.file.ingest.default-chunk-size", 64 * 1024);
        env.put("axuu.file.download.thread-count", 3);
        env.put("axuu.file.download.min-size-for-multi-thread", 64 * 1024);
        env.put("axuu.file.client.enabled", true);
        env.put("axuu.file.client.base-url", "http://127.0.0.1:1"); // 端口此时未知，仅证明该 Bean 能被装配
        env.put("axuu.file.client.chunk-size", 64 * 1024);

        AnnotationConfigWebApplicationContext wac = new AnnotationConfigWebApplicationContext();
        wac.register(FileWebVerify.class);
        wac.getEnvironment().getPropertySources().addFirst(new MapPropertySource("verify", env));
        int port = boot(wac);
        String root = "http://127.0.0.1:" + port;
        System.out.println("web app on " + root);

        beans(wac);
        FileProperties props = wac.getBean(FileProperties.class);
        clientCfg = realClient(props, root);
        FileClient client = new FileClient(clientCfg, OM);
        try {
            instantUpload(client, base);
            clientResumesUpload(client, base);
            restDownload(root, wac.getBean(DownloadManager.class));
            restFileLookup(root);
            refusesMissingBaseUrl(base);
        } finally {
            src.stop(0);
            wac.close();
            stopTomcat();
        }
        System.out.println();
        System.out.println("==== web passed=" + passed + " failed=" + failed + " ====");
        System.out.flush();
        // Tomcat 的工作线程不是守护线程，不显式退出会一直挂着 JVM
        System.exit(failed > 0 ? 1 : 0);
    }

    static void stopTomcat() {
        try {
            if (tomcat != null) {
                tomcat.stop();
                tomcat.destroy();
            }
        } catch (Exception ignored) {
            // 收尾失败不影响验证结论
        }
    }

    // ---------- 8. 自动装配是否真的把 controller 注册进容器 ----------

    static void beans(AnnotationConfigWebApplicationContext wac) {
        section("8. 自动装配注册 Bean");
        check("DownloadController bean present", nonNull(wac, DownloadController.class));
        check("IngestController bean present", nonNull(wac, IngestController.class));
        check("DownloadManager bean present", nonNull(wac, DownloadManager.class));
        check("IngestService bean present", nonNull(wac, IngestService.class));
        check("FileClient bean present when client enabled", nonNull(wac, FileClient.class));
        FileProperties p = wac.getBean(FileProperties.class);
        check("config properties bound from environment", p.getIngest().getDefaultChunkSize() == 64 * 1024
                && p.getDownload().getThreadCount() == 3,
                "chunk=" + p.getIngest().getDefaultChunkSize() + " threads=" + p.getDownload().getThreadCount());
    }

    // ---------- 9. 客户端调用服务端：秒传 ----------

    static void instantUpload(FileClient client, Path base) throws Exception {
        section("9. FileClient 秒传（真 HTTP + 真 multipart）");
        Path file = base.resolve("hello.bin");
        Files.write(file, payload);
        Optional<FileMeta> before = client.findByDigest(file);
        check("unknown digest misses", !before.isPresent(), before.toString());
        FileMeta meta = client.upload(file);
        check("upload returned file id", meta != null && meta.getFileId() != null, String.valueOf(meta));
        check("server size matches", meta.getSize() == payload.length, meta.getSize() + " vs " + payload.length);
        check("digest recorded", meta.getDigest() != null && meta.getDigest().length() == 32, meta.getDigest());
        FileMeta again = client.upload(file);
        check("second upload hits instant", again.getFileId().equals(meta.getFileId()),
                again.getFileId() + " vs " + meta.getFileId());
        byte[] stored = Files.readAllBytes(Paths.get(meta.getStoragePath()));
        check("stored bytes identical", Arrays.equals(stored, payload), stored.length + " bytes");
    }

    // ---------- 10. 上传中断后重传：只补缺失分片 ----------

    static void clientResumesUpload(FileClient client, Path base) throws Exception {
        section("10. 分片上传断点续传（换客户端实例，等同重启）");
        Path file = base.resolve("resume.bin");
        byte[] data = new byte[300 * 1024];
        for (int i = 0; i < data.length; i++) {
            data[i] = (byte) (i * 31 + 7);
        }
        Files.write(file, data);
        UploadSession s1 = client.init(file, null);
        check("session not instant", !s1.isInstant());
        check("planned multiple chunks", s1.getTotalChunks() >= 4, "chunks=" + s1.getTotalChunks());
        int half = s1.getTotalChunks() / 2;
        for (int i = 0; i < half; i++) {
            client.uploadChunk(s1.getUploadId(), i, slice(data, i, s1.getChunkSize(), data.length));
        }
        // 换一个客户端实例，模拟进程重启后继续
        FileClient reborn = new FileClient(clientCfg, OM);
        UploadSession s2 = reborn.init(file, null);
        check("re-init reuses same uploadId", s2.getUploadId().equals(s1.getUploadId()),
                s2.getUploadId() + " vs " + s1.getUploadId());
        check("only missing chunks requested", s2.getMissingChunks().size() == s1.getTotalChunks() - half,
                "missing=" + s2.getMissingChunks());
        for (int i : s2.getMissingChunks()) {
            reborn.uploadChunk(s2.getUploadId(), i, slice(data, i, s2.getChunkSize(), data.length));
        }
        FileMeta meta = reborn.complete(s2.getUploadId());
        check("merged size matches", meta.getSize() == data.length, meta.getSize() + " vs " + data.length);
        byte[] stored = Files.readAllBytes(Paths.get(meta.getStoragePath()));
        check("resumed upload identical", Arrays.equals(stored, data), stored.length + " bytes");
    }

    // ---------- 11. REST 下载 + Range ----------

    static void restDownload(String root, DownloadManager manager) throws Exception {
        section("11. REST 下载与 Range 取回");
        String url = "http://127.0.0.1:" + srcPort + "/big.bin";
        Response<String> start = postForm(root + "/api/download/start?originFilePath=" + enc(url)
                + "&filename=" + enc("从服务端.bin") + "&taskId=web-dl-1");
        check("start accepted", start.status == 200, "HTTP " + start.status + " " + start.body);
        String id = OM.readTree(start.body()).path("taskId").asText();
        check("taskId echoed", "web-dl-1".equals(id), id);
        String status = "";
        for (int i = 0; i < 200; i++) {
            status = OM.readTree(get(root + "/api/download/" + id + "/status").body()).path("status").asText();
            if (!"running".equals(status) && !"pending".equals(status)) {
                break;
            }
            Thread.sleep(100);
        }
        check("download completed", "completed".equals(status), status);
        Response<byte[]> full = getBytes(root + "/api/download/" + id + "/file");
        check("full file 200", full.status == 200, "HTTP " + full.status);
        check("full bytes identical", Arrays.equals(full.body(), payload),
                full.body().length + " vs " + payload.length);
        check("filename not mangled", header(full, "Content-Disposition").contains("%E4%BB%8E"),
                header(full, "Content-Disposition"));
        Response<byte[]> ranged = getWith(root + "/api/download/" + id + "/file", "bytes=1000-1999");
        check("range returns 206", ranged.status == 206, "HTTP " + ranged.status);
        check("Content-Range echoes the window", header(ranged, "Content-Range")
                .equals("bytes 1000-1999/" + payload.length), header(ranged, "Content-Range"));
        check("Content-Length matches slice", header(ranged, "Content-Length").equals("1000"),
                header(ranged, "Content-Length"));
        check("range slice identical", Arrays.equals(ranged.body(), Arrays.copyOfRange(payload, 1000, 2000)),
                ranged.body().length + " bytes");
        Response<byte[]> unsat = getWith(root + "/api/download/" + id + "/file", "bytes=99999999999-");
        check("out-of-range rejected", unsat.status == 416, "HTTP " + unsat.status);
        Response<String> prog = get(root + "/api/download/" + id + "/progress");
        check("progress dto exposed", prog.status == 200
                && OM.readTree(prog.body()).path("progress").asInt() == 100, prog.body());
    }

    static void restFileLookup(String root) throws Exception {
        section("12. 仓库查询接口");
        Response<String> list = get(root + "/api/file/list");
        check("file list ok", list.status == 200, "HTTP " + list.status);
        check("uploaded files listed", list.body().contains("hello.bin") && list.body().contains("resume.bin"),
                list.body().length() + " chars");
        String digest;
        try {
            digest = OM.readTree(list.body()).get(0).path("digest").asText();
        } catch (Exception e) {
            digest = "";
        }
        Response<String> check2 = get(root + "/api/file/check?digest=" + enc(digest));
        check("check by digest found", check2.status == 200, "HTTP " + check2.status);
        Response<String> miss = get(root + "/api/file/check?digest=" + enc("deadbeef"));
        check("check by unknown digest 404", miss.status == 404, "HTTP " + miss.status);
    }

    // ---------- 13. 配置错误要在启动时炸，而不是运行时 NPE ----------

    static void refusesMissingBaseUrl(Path base) {
        section("13. client.enabled 但没配 base-url");
        Map<String, Object> env = new HashMap<>();
        env.put("axuu.file.ingest.base-dir", base.resolve("badcfg").toString());
        env.put("axuu.file.client.enabled", true);
        // 用非 Web 容器：这里只关心属性校验会不会按时炸，不需要 MVC 基础设施
        AnnotationConfigApplicationContext ctx = new AnnotationConfigApplicationContext();
        ctx.register(BareConfig.class);
        ctx.getEnvironment().getPropertySources().addFirst(new MapPropertySource("bad", env));
        try {
            ctx.refresh();
            check("startup fails fast", false, "context refreshed anyway");
        } catch (RuntimeException e) {
            String msg = rootMessage(e);
            check("startup fails fast", msg.contains("base-url"), msg);
        } finally {
            ctx.close();
        }
    }

    /**
     * 只装配本 starter，不带 {@code @EnableWebMvc}，避开对 ServletContext 的依赖
     */
    @Configuration
    @Import(FileAutoConfiguration.class)
    static class BareConfig {
    }

    // ---------- plumbing ----------

    static int boot(AnnotationConfigWebApplicationContext wac) throws Exception {
        tomcat = new Tomcat();
        Path tmp = Files.createTempDirectory("file-tomcat");
        Files.createDirectories(tmp.resolve("webapps"));
        tomcat.setBaseDir(tmp.toString());
        tomcat.setPort(0);
        tomcat.getConnector();
        Context ctx = tomcat.addContext("", tmp.resolve("webapps").toString());
        Wrapper w = Tomcat.addServlet(ctx, "dispatcher", new DispatcherServlet(wac));
        w.setLoadOnStartup(1);
        w.setMultipartConfigElement(new MultipartConfigElement(""));
        ctx.addServletMappingDecoded("/*", "dispatcher");
        tomcat.start();
        return tomcat.getConnector().getLocalPort();
    }

    static void startSource() throws Exception {
        AtomicInteger hits = new AtomicInteger();
        src = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        srcPort = src.getAddress().getPort();
        src.createContext("/big.bin", ex -> {
            String range = ex.getRequestHeaders().getFirst("Range");
            hits.incrementAndGet();
            if (range == null) {
                ex.getResponseHeaders().add("Accept-Ranges", "bytes");
                ex.sendResponseHeaders(200, payload.length);
                try (OutputStream os = ex.getResponseBody()) {
                    os.write(payload);
                }
                return;
            }
            String body = range.substring(range.indexOf('=') + 1);
            String[] pair = body.split("-");
            long s = Long.parseLong(pair[0].trim());
            long e = pair.length > 1 && !pair[1].trim().isEmpty()
                    ? Math.min(Long.parseLong(pair[1].trim()), payload.length - 1) : payload.length - 1;
            byte[] slice = Arrays.copyOfRange(payload, (int) s, (int) e + 1);
            ex.getResponseHeaders().add("Accept-Ranges", "bytes");
            ex.getResponseHeaders().add("Content-Range", "bytes " + s + "-" + e + "/" + payload.length);
            ex.sendResponseHeaders(206, slice.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(slice);
            }
        });
        src.start();
    }

    static FileProperties.Client realClient(FileProperties props, String root) {
        FileProperties.Client c = props.getClient();
        c.setBaseUrl(root);
        return c;
    }

    static byte[] slice(byte[] data, int index, long size, int total) {
        long off = index * size;
        int len = (int) Math.min(size, total - off);
        return Arrays.copyOfRange(data, (int) off, (int) off + Math.max(0, len));
    }

    static Response<String> get(String url) throws Exception {
        RawResponse raw = execute("GET", url, null);
        return new Response<>(raw.status, new String(raw.body, StandardCharsets.UTF_8), raw.headers);
    }

    static Response<byte[]> getBytes(String url) throws Exception {
        RawResponse raw = execute("GET", url, null);
        return new Response<>(raw.status, raw.body, raw.headers);
    }

    static Response<byte[]> getWith(String url, String range) throws Exception {
        RawResponse raw = execute("GET", url, range);
        return new Response<>(raw.status, raw.body, raw.headers);
    }

    static Response<String> postForm(String url) throws Exception {
        RawResponse raw = execute("POST", url, null);
        return new Response<>(raw.status, new String(raw.body, StandardCharsets.UTF_8), raw.headers);
    }

    static String header(Response<?> resp, String name) {
        for (Map.Entry<String, List<String>> entry : resp.headers.entrySet()) {
            if (entry.getKey() != null && entry.getKey().equalsIgnoreCase(name)
                    && entry.getValue() != null && !entry.getValue().isEmpty()) {
                return entry.getValue().get(0);
            }
        }
        return "";
    }

    private static RawResponse execute(String method, String url, String range) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        try {
            connection.setRequestMethod(method);
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(15000);
            connection.setInstanceFollowRedirects(true);
            if (range != null) {
                connection.setRequestProperty("Range", range);
            }
            if ("POST".equals(method)) {
                connection.setDoOutput(true);
                connection.setFixedLengthStreamingMode(0);
            }
            int status = connection.getResponseCode();
            InputStream stream = status >= 400 ? connection.getErrorStream() : connection.getInputStream();
            return new RawResponse(status, readAll(stream), connection.getHeaderFields());
        } finally {
            connection.disconnect();
        }
    }

    private static byte[] readAll(InputStream in) throws IOException {
        if (in == null) {
            return new byte[0];
        }
        try (InputStream input = in; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = input.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
            return out.toByteArray();
        }
    }

    private static final class RawResponse {
        private final int status;
        private final byte[] body;
        private final Map<String, List<String>> headers;

        private RawResponse(int status, byte[] body, Map<String, List<String>> headers) {
            this.status = status;
            this.body = body;
            this.headers = headers;
        }
    }

    private static final class Response<T> {
        private final int status;
        private final T body;
        private final Map<String, List<String>> headers;

        private Response(int status, T body, Map<String, List<String>> headers) {
            this.status = status;
            this.body = body;
            this.headers = headers;
        }

        private T body() {
            return body;
        }
    }

    static boolean nonNull(AnnotationConfigWebApplicationContext wac, Class<?> type) {
        try {
            return wac.getBean(type) != null;
        } catch (RuntimeException e) {
            return false;
        }
    }

    static String rootMessage(Throwable t) {
        Throwable cur = t;
        StringBuilder sb = new StringBuilder();
        while (cur != null && cur != cur.getCause()) {
            if (cur.getMessage() != null) {
                sb.append(cur.getMessage()).append(' ');
            }
            cur = cur.getCause();
        }
        return sb.toString();
    }

    static String enc(String v) {
        try {
            return URLEncoder.encode(v, StandardCharsets.UTF_8.name());
        } catch (UnsupportedEncodingException e) {
            throw new AssertionError("JVM 不支持 UTF-8", e);
        }
    }

    static void section(String title) {
        System.out.println();
        System.out.println("--- " + title);
    }

    static void check(String what, boolean ok, String detail) {
        if (ok) {
            passed++;
            System.out.println("  [OK]   " + what);
        } else {
            failed++;
            System.out.println("  [FAIL] " + what + (detail.isEmpty() ? "" : "  <- " + detail));
        }
    }

    static void check(String what, boolean ok) {
        check(what, ok, "");
    }
}