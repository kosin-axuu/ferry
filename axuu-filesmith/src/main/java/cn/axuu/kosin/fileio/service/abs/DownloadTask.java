package cn.axuu.kosin.fileio.service.abs;

import cn.hutool.core.date.DateUtil;
import cn.hutool.core.io.FileUtil;

import java.io.File;
import java.io.Serializable;
import java.util.Date;

public abstract class DownloadTask implements Runnable, Serializable {

    protected enum Status {
        PENDING, RUNNING, PAUSED, COMPLETED, CANCELLED, FAILED
    }

    protected String id, originFilePath, filename;
    protected int threadCount;

    public DownloadTask(String id, String originFilePath, String filename, int threadCount) {
        this.id = id;
        this.originFilePath = originFilePath;
        this.filename = filename;
        this.threadCount = threadCount;
    }

    /**
     * 本地下载地址
     *
     * @param fileName 文件名称
     * @return 文件
     */
    protected File getDownloadFile(String fileName) {
        String userHome = System.getProperty("user.home");
        String formatDate = DateUtil.formatDate(new Date());
        String downloadsPath = FileUtil.normalize(userHome + "/Downloads" + File.separator + formatDate);
        if (!FileUtil.isDirectory(downloadsPath)) {
            FileUtil.mkdir(downloadsPath);
        }
        return new File(downloadsPath + File.separator + fileName);
    }

    /**
     * 暂停下载
     */
    public abstract void pause();

    /**
     * 恢复下载
     */
    public abstract void resume();

    /**
     * 取消下载
     */
    public abstract void cancel();

    public static class ProgressInfo {
        private String taskId;
        private String originFilePath;
        private String filename;
        private String status;
        private double progress; // 0~1
        private long totalBytes;
        private long downloadedBytes;

        public ProgressInfo(String taskId, String originFilePath, String filename, String status, double progress, long totalBytes, long downloadedBytes) {
            this.taskId = taskId;
            this.originFilePath = originFilePath;
            this.filename = filename;
            this.status = status;
            this.progress = progress;
            this.totalBytes = totalBytes;
            this.downloadedBytes = downloadedBytes;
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
    }
}
