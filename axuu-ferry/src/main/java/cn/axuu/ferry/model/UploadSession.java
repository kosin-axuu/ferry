package cn.axuu.ferry.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

/**
 * 一次分片上传的会话，同时是「秒传检查」与「查询已传分片」两个接口的返回值。
 * <p>
 * 客户端流程：
 * <ol>
 *   <li>init 上报文件名、大小、整文件摘要，拿到本对象；</li>
 *   <li><code>instant=true</code> 表示秒传命中，一个字节都不用传，<code>file</code> 就是结果；</li>
 *   <li>否则只上传 <code>missingChunks</code> 列出的分片（断点续传就是这个差集）；</li>
 *   <li>调用 complete 合并入库。</li>
 * </ol>
 * 断网或应用重启后重新 init 会拿到<b>同一个</b> uploadId（由摘要派生），
 * 已上传的分片直接复用，missingChunks 自动变成剩余清单。
 *
 * @author kosin
 */

/**
 * 上传会话，同时也是 {@code /api/file/upload/*} 的响应体。
 * <p>
 * {@code ignoreUnknown} 是刻意的：{@code percent} / {@code ready} 这类派生字段会被一并序列化出去，
 * 而调用方未必用 Spring 那套宽容的 ObjectMapper。加上它以后新增字段不会打断老客户端。
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public class UploadSession implements Serializable {

    private static final long serialVersionUID = 1L;

    private String uploadId;
    /**
     * 服务端约定的分片大小。客户端必须按它切片，否则合并后字节对不上
     */
    private long chunkSize;
    private int totalChunks;
    private long fileSize;
    /**
     * 摘要算法（大写），客户端需用同一算法计算摘要
     */
    private String digestAlgorithm;
    private String digest;
    private String filename;
    /**
     * 秒传是否命中，true 表示仓库里已有同内容文件
     */
    private boolean instant;
    private List<Integer> uploadedChunks = new ArrayList<>();
    private List<Integer> missingChunks = new ArrayList<>();
    /**
     * 秒传命中或合并完成后的文件元数据，未完成时为 null
     */
    private FileMeta file;

    public UploadSession() {
    }

    /**
     * 分片是否已收齐
     *
     * @return true 表示可以合并入库
     */
    public boolean isReady() {
        return file != null || (totalChunks > 0 && missingChunks.isEmpty());
    }

    /**
     * 进度百分比
     *
     * @return 0~100
     */
    public int getPercent() {
        if (instant || file != null) {
            return 100;
        }
        if (totalChunks <= 0) {
            return 0;
        }
        return (int) Math.min(100L, uploadedChunks.size() * 100L / totalChunks);
    }

    public String getUploadId() {
        return uploadId;
    }

    public void setUploadId(String uploadId) {
        this.uploadId = uploadId;
    }

    public long getChunkSize() {
        return chunkSize;
    }

    public void setChunkSize(long chunkSize) {
        this.chunkSize = chunkSize;
    }

    public int getTotalChunks() {
        return totalChunks;
    }

    public void setTotalChunks(int totalChunks) {
        this.totalChunks = totalChunks;
    }

    public long getFileSize() {
        return fileSize;
    }

    public void setFileSize(long fileSize) {
        this.fileSize = fileSize;
    }

    public String getDigestAlgorithm() {
        return digestAlgorithm;
    }

    public void setDigestAlgorithm(String digestAlgorithm) {
        this.digestAlgorithm = digestAlgorithm;
    }

    public String getDigest() {
        return digest;
    }

    public void setDigest(String digest) {
        this.digest = digest;
    }

    public String getFilename() {
        return filename;
    }

    public void setFilename(String filename) {
        this.filename = filename;
    }

    public boolean isInstant() {
        return instant;
    }

    public void setInstant(boolean instant) {
        this.instant = instant;
    }

    public List<Integer> getUploadedChunks() {
        return uploadedChunks;
    }

    public void setUploadedChunks(List<Integer> uploadedChunks) {
        this.uploadedChunks = uploadedChunks;
    }

    public List<Integer> getMissingChunks() {
        return missingChunks;
    }

    public void setMissingChunks(List<Integer> missingChunks) {
        this.missingChunks = missingChunks;
    }

    public FileMeta getFile() {
        return file;
    }

    public void setFile(FileMeta file) {
        this.file = file;
    }

    @Override
    public String toString() {
        return "UploadSession{uploadId=" + uploadId + ", filename=" + filename + ", fileSize=" + fileSize
                + ", chunkSize=" + chunkSize + ", totalChunks=" + totalChunks + ", instant=" + instant
                + ", uploaded=" + uploadedChunks.size() + ", missing=" + missingChunks.size() + "}";
    }
}