package cn.axuu.ferry.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.io.Serializable;
import java.util.Objects;

/**
 * 文件元数据：文件仓库里的一份文件的完整描述，同时也是接口返回值。
 * <p>
 * {@code digest} 是秒传的唯一键；{@code storagePath} 是磁盘真实位置，
 * 换对象存储时把它改成 URL 即可，其余字段不用动。
 *
 * @author kosin
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public class FileMeta implements Serializable {

    private static final long serialVersionUID = 1L;

    /**
     * 文件 ID，服务端生成
     */
    private String fileId;

    /**
     * 对外展示的文件名
     */
    private String filename;

    /**
     * 摘要（小写十六进制），秒传判据
     */
    private String digest;

    /**
     * 摘要算法（大写）
     */
    private String digestAlgorithm;

    /**
     * 文件字节数
     */
    private long size;

    /**
     * MIME 类型，取不到时为 application/octet-stream
     */
    private String contentType;

    /**
     * 磁盘路径或对象存储 Key
     */
    private String storagePath;

    /**
     * 来源：upload（客户端分片上传）、upload-single（整文件直传）、download（服务端拉取入库）、local（本地文件登记）
     */
    private String source;

    /**
     * 下载来源地址，source 为 download 时有值
     */
    private String originUrl;

    private long createdAt;

    private long updatedAt;

    public FileMeta() {
    }

    public FileMeta(String fileId, String filename, String digest, String digestAlgorithm, long size,
                    String contentType, String storagePath, String source, String originUrl) {
        this.fileId = fileId;
        this.filename = filename;
        this.digest = digest;
        this.digestAlgorithm = digestAlgorithm;
        this.size = size;
        this.contentType = contentType;
        this.storagePath = storagePath;
        this.source = source;
        this.originUrl = originUrl;
        long now = System.currentTimeMillis();
        this.createdAt = now;
        this.updatedAt = now;
    }

    public String getFileId() {
        return fileId;
    }

    public void setFileId(String fileId) {
        this.fileId = fileId;
    }

    public String getFilename() {
        return filename;
    }

    public void setFilename(String filename) {
        this.filename = filename;
    }

    public String getDigest() {
        return digest;
    }

    public void setDigest(String digest) {
        this.digest = digest;
    }

    public String getDigestAlgorithm() {
        return digestAlgorithm;
    }

    public void setDigestAlgorithm(String digestAlgorithm) {
        this.digestAlgorithm = digestAlgorithm;
    }

    public long getSize() {
        return size;
    }

    public void setSize(long size) {
        this.size = size;
    }

    public String getContentType() {
        return contentType;
    }

    public void setContentType(String contentType) {
        this.contentType = contentType;
    }

    public String getStoragePath() {
        return storagePath;
    }

    public void setStoragePath(String storagePath) {
        this.storagePath = storagePath;
    }

    public String getSource() {
        return source;
    }

    public void setSource(String source) {
        this.source = source;
    }

    public String getOriginUrl() {
        return originUrl;
    }

    public void setOriginUrl(String originUrl) {
        this.originUrl = originUrl;
    }

    public long getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(long createdAt) {
        this.createdAt = createdAt;
    }

    public long getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(long updatedAt) {
        this.updatedAt = updatedAt;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof FileMeta)) {
            return false;
        }
        return Objects.equals(fileId, ((FileMeta) o).fileId);
    }

    @Override
    public int hashCode() {
        return Objects.hashCode(fileId);
    }

    @Override
    public String toString() {
        return "FileMeta{fileId=" + fileId + ", filename=" + filename + ", size=" + size
                + ", digest=" + digestAlgorithm + ":" + digest + ", source=" + source + "}";
    }
}
