package cn.axuu.file.service;

import cn.axuu.file.model.FileMeta;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collection;
import java.util.Optional;

/**
 * 文件仓库服务：分片暂存 + 正式入库 + 秒传索引。
 * <p>
 * 下载与上传共用同一套「分片(scope, index)」原语，于是四种场景走同一条代码路径：
 * 下载续传（scope = 任务 ID）、上传续传（scope = 会话 ID）、
 * 分片合并入库（{@link #publishParts}）、内容去重（同摘要不重复落盘）。
 * <p>
 * 内置实现是本地磁盘目录 + JSON 索引。换成数据库 / Redis / 对象存储时注册一个
 * 同类型 Bean 覆盖即可：{@code beginPart} 对应分片上传句柄、
 * {@code publishParts} 对应 CompleteMultipartUpload，语义是一一对得上的。
 *
 * @author kosin
 */
public interface FileService {

    /**
     * 摘要算法（大写）。秒传两侧必须使用同一算法，否则永远命中不了
     *
     * @return 算法名
     */
    String digestAlgorithm();

    /**
     * 打开一个分片写入端。提交与否由调用方显式决定（见 {@link PartSink}），
     * 因此「分片可见」严格等价于「分片完整」—— 断点续传据此判断即可，
     * 不需要额外记账文件
     *
     * @param scope 分片归属（下载任务 ID 或上传会话 ID）
     * @param index 分片序号，从 0 开始
     * @return 写入端
     * @throws IOException 打开失败
     */
    PartSink beginPart(String scope, int index) throws IOException;

    /**
     * 已提交的完整分片序号，即断点续传的「已完成清单」
     *
     * @param scope 分片归属
     * @return 序号升序列表，无分片时为空
     */
    Collection<Integer> completedParts(String scope);

    /**
     * 单个分片的字节数
     *
     * @param scope 分片归属
     * @param index 分片序号
     * @return 字节数，分片不存在返回 -1
     */
    long partBytes(String scope, int index);

    /**
     * 丢弃整个 scope 的分片
     *
     * @param scope 分片归属
     */
    void dropParts(String scope);

    /**
     * 按序号合并 scope 下的全部分片并入库：分配 fileId、算摘要、登记索引。
     * <b>缺号即抛异常</b>，绝不静默拼出损坏文件。
     * 若摘要与已有文件相同则丢弃新数据直接复用旧文件（内容去重）
     *
     * @param scope 分片归属
     * @param meta  元数据，需已设置 filename / source / contentType
     * @return 入库后的元数据（含 fileId 与 digest）
     * @throws IOException 分片缺失或入库失败
     */
    FileMeta publishParts(String scope, FileMeta meta) throws IOException;

    /**
     * 入库一个已在磁盘上的完整文件（整文件直传、外部导入用）
     *
     * @param source 源文件，实现负责移动或复制后清理
     * @param meta   元数据，需已设置 filename / source
     * @return 入库后的元数据
     * @throws IOException 入库失败
     */
    FileMeta publish(Path source, FileMeta meta) throws IOException;

    /**
     * 登记一个仓库外已存在的文件（例如把服务器上已有大文件纳入秒传索引，不复制数据）
     *
     * @param meta 元数据，需已设置 storagePath；digest 缺失时由实现计算
     * @return 带 fileId 与 digest 的元数据
     * @throws IOException 文件不存在或摘要计算失败
     */
    FileMeta register(FileMeta meta) throws IOException;

    /**
     * 按摘要查已存在的文件（秒传命中判据）
     *
     * @param digest 文件摘要
     * @return 命中的文件元数据
     */
    Optional<FileMeta> findByDigest(String digest);

    /**
     * 按 ID 取文件元数据
     *
     * @param fileId 文件 ID
     * @return 文件元数据
     */
    Optional<FileMeta> get(String fileId);

    /**
     * 全部已登记文件
     *
     * @return 元数据集合
     */
    Collection<FileMeta> list();

    /**
     * 删除一个已登记文件（连同数据与索引）
     *
     * @param fileId 文件 ID
     * @return 是否删除成功
     */
    boolean delete(String fileId);

    /**
     * 取文件在磁盘上的真实路径
     *
     * @param meta 文件元数据
     * @return 路径
     */
    default Path resolve(FileMeta meta) {
        return Paths.get(meta.getStoragePath()).toAbsolutePath().normalize();
    }

    /**
     * 打开文件用于读取
     *
     * @param meta 文件元数据
     * @return 输入流
     * @throws IOException 打开失败
     */
    default InputStream openRead(FileMeta meta) throws IOException {
        return Files.newInputStream(resolve(meta));
    }

    /**
     * 容器停止时回调，实现可在此把内存索引刷回磁盘。默认什么都不做，
     * 方便数据库或对象存储的实现直接复用
     */
    default void shutdown() {
    }
}
