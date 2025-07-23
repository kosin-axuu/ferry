package cn.axuu.kosin.fileio.service;

import cn.axuu.kosin.fileio.service.abs.DownloadTask;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;

public class LocalDownloadTask extends DownloadTask {

    private final Logger log = LoggerFactory.getLogger(getClass());

    private final File localFile;

    public File getLocalFile() {
        return localFile;
    }

    private final AtomicBoolean cancelled = new AtomicBoolean(false);
    private final AtomicLong copiedBytes = new AtomicLong(0);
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

    public LocalDownloadTask(String id, String originFilePath, String filename, int threadCount) {
        super(id, originFilePath, filename, threadCount > 0 ? threadCount : 4);
        this.localFile = getDownloadFile(this.filename);
    }

    @Override
    public void run() {
        status = Status.RUNNING;
        threadPool = Executors.newFixedThreadPool(threadCount);

        File sourceFile = new File(originFilePath);
        if (!sourceFile.exists()) {
            status = Status.FAILED;
            return;
        }

        totalBytes = sourceFile.length();

        try {
            multiThreadCopy();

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

    private void multiThreadCopy() throws InterruptedException {
        long partSize = totalBytes / threadCount;
        CountDownLatch latch = new CountDownLatch(threadCount);

        for (int i = 0; i < threadCount; i++) {
            final int index = i;
            threadPool.submit(() -> {
                long start = index * partSize;
                long end = (index == threadCount - 1) ? totalBytes : start + partSize;

                try (RandomAccessFile src = new RandomAccessFile(originFilePath, "r");
                     RandomAccessFile dest = new RandomAccessFile(localFile, "rw")) {

                    src.seek(start);
                    dest.seek(start);

                    byte[] buffer = new byte[8192];
                    long bytesToCopy = end - start;
                    while (bytesToCopy > 0) {
                        if (cancelled.get()) break;
                        waitWhilePaused();

                        int len = src.read(buffer, 0, (int) Math.min(buffer.length, bytesToCopy));
                        if (len == -1) break;

                        dest.write(buffer, 0, len);
                        copiedBytes.addAndGet(len);
                        bytesToCopy -= len;
                    }

                } catch (IOException e) {
                    log.error(e.getMessage(), e);
                } finally {
                    latch.countDown();
                }
            });
        }
        latch.await();
    }

    /**
     * 添加暂停检查
     */
    public void waitWhilePaused() {
        lock.lock();
        try {
            while (paused) {
                pauseCondition.await();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            lock.unlock();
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

    public ProgressInfo getProgressInfo() {
        double progress = totalBytes > 0 ? (double) copiedBytes.get() / totalBytes : 0;
        return new ProgressInfo(id, originFilePath, filename, getStatus(), progress, totalBytes, copiedBytes.get());
    }

    public int getProgress() {
        if (completed) return 100;
        if (totalBytes == 0) return 0;
        return (int) ((copiedBytes.get() * 100) / totalBytes);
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
