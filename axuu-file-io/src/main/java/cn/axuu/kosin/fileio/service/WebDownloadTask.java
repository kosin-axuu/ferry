package cn.axuu.kosin.fileio.service;

import cn.axuu.kosin.fileio.service.abs.DownloadTask;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;

public class WebDownloadTask extends DownloadTask {

    private final Logger log = LoggerFactory.getLogger(getClass());

    private final File localFile;

    public File getLocalFile() {
        return localFile;
    }

    /**
     * 是否取消了
     */
    private final AtomicBoolean cancelled = new AtomicBoolean(false);
    /**
     * 下载的字节数
     */
    private final AtomicLong downloadedBytes = new AtomicLong(0);
    /**
     * 文件总大小
     */
    private long totalBytes = 0;

    private final Lock lock = new ReentrantLock();
    private final Condition pauseCondition = lock.newCondition();

    private volatile boolean paused = false;
    private volatile boolean completed = false;

    private volatile Status status = Status.PENDING;

    private ExecutorService threadPool;

    public enum Status {
        PENDING, RUNNING, PAUSED, COMPLETED, CANCELLED, FAILED
    }

    public WebDownloadTask(String id, String originFilePath, String filename, int threadCount) {
        super(id, originFilePath, filename, threadCount > 0 ? threadCount : 4);
        this.localFile = getDownloadFile(this.filename);
    }

    @Override
    public void run() {
        status = Status.RUNNING;
        threadPool = Executors.newFixedThreadPool(threadCount);

        try {
            HttpURLConnection conn = (HttpURLConnection) new URL(originFilePath).openConnection();
            conn.setRequestMethod("HEAD");
            conn.connect();

            totalBytes = conn.getContentLengthLong();
            String acceptRanges = conn.getHeaderField("Accept-Ranges");
            boolean supportRange = acceptRanges != null && acceptRanges.equalsIgnoreCase("bytes");

            if (!supportRange) {
                // 单线程下载
                singleThreadDownload();
            } else {
                // 多线程下载
                multiThreadDownload();
            }

            if (!cancelled.get()) {
                status = Status.COMPLETED;
            } else {
                status = Status.CANCELLED;
            }

            // 所有线程完成后标记 completed
            if (getProgress() >= 100) {
                completed = true;
            }
        } catch (Exception e) {
            status = Status.FAILED;
            log.error(e.getMessage(), e);
        } finally {
            if (threadPool != null) threadPool.shutdown();
        }
    }

    /**
     * 单线程下载
     *
     * @throws IOException
     */
    private void singleThreadDownload() throws IOException {
        try (InputStream in = new URL(originFilePath).openStream();
             OutputStream out = new FileOutputStream(localFile)) {

            byte[] buffer = new byte[8192];
            int len;
            while ((len = in.read(buffer)) != -1) {
                if (cancelled.get()) break;
                out.write(buffer, 0, len);
                downloadedBytes.addAndGet(len);
            }
        }
    }

    /**
     * 多线程下载
     *
     * @throws InterruptedException
     * @throws IOException
     */
    private void multiThreadDownload() throws InterruptedException, IOException {
        long partSize = totalBytes / threadCount;
        CountDownLatch latch = new CountDownLatch(threadCount);

        for (int i = 0; i < threadCount; i++) {
            final int index = i;
            threadPool.submit(() -> {
                long start = index * partSize;
                long end = (index == threadCount - 1) ? totalBytes - 1 : start + partSize - 1;
                File partFile = new File(localFile.getAbsolutePath() + ".part" + index);

                try (RandomAccessFile raf = new RandomAccessFile(partFile, "rw")) {
                    long existingLen = partFile.exists() ? partFile.length() : 0;
                    if (existingLen > 0) {
                        start += existingLen;
                        raf.seek(existingLen);
                    }

                    HttpURLConnection conn = (HttpURLConnection) new URL(originFilePath).openConnection();
                    conn.setRequestProperty("Range", "bytes=" + start + "-" + end);
                    conn.connect();

                    try (InputStream is = conn.getInputStream()) {
                        byte[] buffer = new byte[8192];
                        int len;
                        while ((len = is.read(buffer)) != -1) {
                            if (cancelled.get()) break;
                            waitWhilePaused();

                            raf.write(buffer, 0, len);
                            downloadedBytes.addAndGet(len);
                        }
                    }
                } catch (IOException e) {
                    log.error(e.getMessage(), e);
                } finally {
                    latch.countDown();
                }
            });
        }
        latch.await();

        if (!cancelled.get()) {
            mergeParts();
            // 删除文件
            for (int i = 0; i < threadCount; i++) {
                boolean delete = new File(localFile.getAbsolutePath() + ".part" + i).delete();
                if (!delete) {
                    log.error("Failed to delete file: {}", localFile.getAbsolutePath());
                }
            }
        }
    }

    /**
     * 添加暂停检查
     */
    private void waitWhilePaused() {
        lock.lock();
        try {
            while (paused) {
                pauseCondition.await();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt(); // 保持中断状态
        } finally {
            lock.unlock();
        }
    }

    /**
     * 分片合并
     *
     * @throws IOException ex
     */
    private void mergeParts() throws IOException {
        try (OutputStream os = new BufferedOutputStream(new FileOutputStream(localFile))) {
            for (int i = 0; i < threadCount; i++) {
                File partFile = new File(localFile.getAbsolutePath() + ".part" + i);
                if (!partFile.exists()) continue;
                try (InputStream is = new BufferedInputStream(new FileInputStream(partFile))) {
                    byte[] buffer = new byte[8192];
                    int len;
                    while ((len = is.read(buffer)) != -1) {
                        os.write(buffer, 0, len);
                    }
                }
            }
        }
    }

    /**
     * 查询状态
     *
     * @return
     */
    public String getStatus() {
        if (completed) return "completed";
        if (paused) return "paused";
        return "downloading";
    }

    /**
     * 查询进度
     *
     * @return
     */
    public int getProgress() {
        if (completed) return 100;
        if (totalBytes == 0) return 0;
        return (int) ((downloadedBytes.get() * 100) / totalBytes);
    }

    /**
     * 获取文件进度
     *
     * @return
     */
    public ProgressInfo getProgressInfo() {
        double progress = totalBytes > 0 ? (double) downloadedBytes.get() / totalBytes : 0;
        return new ProgressInfo(id, originFilePath, filename, status.name(), progress, totalBytes, downloadedBytes.get());
    }

    /**
     * 暂停下载
     */
    public void pause() {
        lock.lock();
        try {
            this.paused = true;
            this.status = Status.PAUSED;
        } finally {
            lock.unlock();
        }
    }

    /**
     * 恢复下载
     */
    public void resume() {
        lock.lock();
        try {
            this.paused = false;
            this.status = Status.RUNNING;
            pauseCondition.signalAll();
        } finally {
            lock.unlock();
        }
    }

    /**
     * 取消下载
     */
    public void cancel() {
        this.cancelled.set(true);
        this.status = Status.CANCELLED;
    }

}
