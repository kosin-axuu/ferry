package cn.axuu.ferry.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * ferry 全部可配置项，前缀 <code>axuu.ferry</code>。
 *
 * <pre>
 * axuu:
 *   ferry:
 *     enabled: true
 *     download:
 *       thread-count: 4
 *       max-retries: 3
 *     ingest:
 *       base-dir: ./ferry-store
 *       default-chunk-size: 4MB
 *     client:
 *       base-url: http://127.0.0.1:9080
 *       parallelism: 4
 * </pre>
 *
 * @author kosin
 */
@ConfigurationProperties(prefix = "axuu.ferry")
public class FerryProperties {

    /**
     * 总开关，false 时自动装配全部失效
     */
    private boolean enabled = true;

    private final Download download = new Download();

    private final Ingest ingest = new Ingest();

    private final Client client = new Client();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public Download getDownload() {
        return download;
    }

    public Ingest getIngest() {
        return ingest;
    }

    public Client getClient() {
        return client;
    }

    /**
     * 下载端（服务端去拉取远程/本地文件）配置
     */
    public static class Download {

        /**
         * 是否启用下载 REST 接口
         */
        private boolean enabled = true;

        /**
         * 默认分片线程数
         */
        private int threadCount = 4;

        /**
         * 小于该字节数的文件不分片，单线程下载更划算
         */
        private long minSizeForMultiThread = 4 * 1024 * 1024L;

        /**
         * 读写缓冲区大小
         */
        private int bufferSize = 64 * 1024;

        /**
         * 连接超时（毫秒）
         */
        private int connectTimeout = 15000;

        /**
         * 读取超时（毫秒）
         */
        private int readTimeout = 30000;

        /**
         * 单个分片失败后的重试次数，断点续传靠它从已下载位置接着拉
         */
        private int maxRetries = 3;

        /**
         * 重试间隔（毫秒），逐次翻倍
         */
        private long retryBackoff = 1000L;

        /**
         * 内存中保留的任务数量上限，超出后淘汰最早完成的任务。任务本身不落库
         */
        private int maxTrackedTasks = 512;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public int getThreadCount() {
            return Math.max(1, threadCount);
        }

        public void setThreadCount(int threadCount) {
            this.threadCount = threadCount;
        }

        public long getMinSizeForMultiThread() {
            return minSizeForMultiThread;
        }

        public void setMinSizeForMultiThread(long minSizeForMultiThread) {
            this.minSizeForMultiThread = minSizeForMultiThread;
        }

        public int getBufferSize() {
            return bufferSize >= 1024 ? bufferSize : 8192;
        }

        public void setBufferSize(int bufferSize) {
            this.bufferSize = bufferSize;
        }

        public int getConnectTimeout() {
            return connectTimeout;
        }

        public void setConnectTimeout(int connectTimeout) {
            this.connectTimeout = connectTimeout;
        }

        public int getReadTimeout() {
            return readTimeout;
        }

        public void setReadTimeout(int readTimeout) {
            this.readTimeout = readTimeout;
        }

        public int getMaxRetries() {
            return Math.max(0, maxRetries);
        }

        public void setMaxRetries(int maxRetries) {
            this.maxRetries = maxRetries;
        }

        public long getRetryBackoff() {
            return Math.max(0L, retryBackoff);
        }

        public void setRetryBackoff(long retryBackoff) {
            this.retryBackoff = retryBackoff;
        }

        public int getMaxTrackedTasks() {
            return maxTrackedTasks <= 0 ? 512 : maxTrackedTasks;
        }

        public void setMaxTrackedTasks(int maxTrackedTasks) {
            this.maxTrackedTasks = maxTrackedTasks;
        }
    }

    /**
     * 入库端（客户端上传到本服务）配置，秒传与分片上传都归这里
     */
    public static class Ingest {

        /**
         * 是否启用上传/秒传 REST 接口
         */
        private boolean enabled = true;

        /**
         * 文件仓库根目录。相对路径基于应用工作目录
         */
        private String baseDir = "./ferry-store";

        /**
         * 秒传使用的摘要算法，需与客户端算法一致
         */
        private String digestAlgorithm = "MD5";

        /**
         * 服务端建议给客户端的分片大小，客户端可自行覆盖
         */
        private long defaultChunkSize = 4 * 1024 * 1024L;

        /**
         * 单次上传允许的最大分片数，防滥用
         */
        private int maxChunkCount = 10000;

        /**
         * 单个文件允许的最大字节数，0 表示不限制
         */
        private long maxFileSize = 0L;

        /**
         * 允许的扩展名白名单（小写、不含点）。为空表示不限制
         */
        private String[] allowedExtensions = new String[0];

        /**
         * 未完成的上传会话多久后回收临时分片
         */
        private long sessionTtl = 7200000L;

        /**
         * 是否允许同名文件重复入库。false 时重名会自动追加序号
         */
        private boolean overwriteSameName = false;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public String getBaseDir() {
            return baseDir;
        }

        public void setBaseDir(String baseDir) {
            this.baseDir = baseDir;
        }

        public String getDigestAlgorithm() {
            return digestAlgorithm;
        }

        public void setDigestAlgorithm(String digestAlgorithm) {
            this.digestAlgorithm = digestAlgorithm;
        }

        public long getDefaultChunkSize() {
            return defaultChunkSize >= 1024 ? defaultChunkSize : 4 * 1024 * 1024L;
        }

        public void setDefaultChunkSize(long defaultChunkSize) {
            this.defaultChunkSize = defaultChunkSize;
        }

        public int getMaxChunkCount() {
            return maxChunkCount <= 0 ? 10000 : maxChunkCount;
        }

        public void setMaxChunkCount(int maxChunkCount) {
            this.maxChunkCount = maxChunkCount;
        }

        public long getMaxFileSize() {
            return Math.max(0L, maxFileSize);
        }

        public void setMaxFileSize(long maxFileSize) {
            this.maxFileSize = maxFileSize;
        }

        public String[] getAllowedExtensions() {
            return allowedExtensions;
        }

        public void setAllowedExtensions(String[] allowedExtensions) {
            this.allowedExtensions = allowedExtensions;
        }

        public long getSessionTtl() {
            return sessionTtl > 0 ? sessionTtl : 7200000L;
        }

        public void setSessionTtl(long sessionTtl) {
            this.sessionTtl = sessionTtl;
        }

        public boolean isOverwriteSameName() {
            return overwriteSameName;
        }

        public void setOverwriteSameName(boolean overwriteSameName) {
            this.overwriteSameName = overwriteSameName;
        }
    }

    /**
     * 客户端（当前应用作为调用方去访问远端 ferry 服务）配置
     */
    public static class Client {

        /**
         * 是否注册 FerryClient。留空 base-url 时即使开关为 true 也不会注册
         */
        private boolean enabled = false;

        /**
         * 远端服务地址，例如 http://192.168.100.101:8080
         */
        private String baseUrl;

        /**
         * 上传分片大小
         */
        private long chunkSize = 4 * 1024 * 1024L;

        /**
         * 分片并发上传线程数
         */
        private int parallelism = 4;

        /**
         * 整文件摘要算法，必须与目标服务端的 axuu.ferry.ingest.digest-algorithm 一致，
         * 否则秒传永远查不中
         */
        private String digestAlgorithm = "MD5";

        /**
         * 服务端接口根路径，网关加了前缀时改这里
         */
        private String apiPath = "/api/file";

        /**
         * 单个分片失败重试次数
         */
        private int maxRetries = 3;

        /**
         * 连接超时（毫秒）
         */
        private int connectTimeout = 15000;

        /**
         * 读取超时（毫秒）
         */
        private int readTimeout = 60000;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public String getBaseUrl() {
            return baseUrl;
        }

        public void setBaseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
        }

        public long getChunkSize() {
            return chunkSize >= 1024 ? chunkSize : 4 * 1024 * 1024L;
        }

        public void setChunkSize(long chunkSize) {
            this.chunkSize = chunkSize;
        }

        public int getParallelism() {
            return parallelism <= 0 ? 4 : parallelism;
        }

        public String getDigestAlgorithm() {
            return digestAlgorithm;
        }

        public void setDigestAlgorithm(String digestAlgorithm) {
            this.digestAlgorithm = digestAlgorithm;
        }

        public String getApiPath() {
            return apiPath;
        }

        public void setApiPath(String apiPath) {
            this.apiPath = apiPath;
        }

        public void setParallelism(int parallelism) {
            this.parallelism = parallelism;
        }

        public int getMaxRetries() {
            return Math.max(0, maxRetries);
        }

        public void setMaxRetries(int maxRetries) {
            this.maxRetries = maxRetries;
        }

        public int getConnectTimeout() {
            return connectTimeout;
        }

        public void setConnectTimeout(int connectTimeout) {
            this.connectTimeout = connectTimeout;
        }

        public int getReadTimeout() {
            return readTimeout;
        }

        public void setReadTimeout(int readTimeout) {
            this.readTimeout = readTimeout;
        }
    }
}
