package cn.axuu.ferry.service;

import java.io.IOException;

/**
 * 分片写入端。刻意<b>不提供 close 即提交</b>的语义，而是要求调用方显式二选一：
 * <ul>
 *   <li>{@link #commit()} —— 本片完整，提交后可见、可参与合并；</li>
 *   <li>{@link #abort()} —— 本片作废（暂停、取消、出错、长度不符），
 *       不留任何痕迹，续传时会重下这一片。</li>
 * </ul>
 * 这样「分片存在」就严格等价于「分片完整」。如果靠 close 隐式提交，
 * 出错路径上一旦关流就会把半截数据伪装成已完成分片，拼出来即损坏文件。
 * <p>
 * 换到对象存储时，commit 对应 UploadPart 成功、abort 对应丢弃该 part。
 *
 * @author kosin
 */
public interface PartSink {

    /**
     * 写入一段数据
     *
     * @param buffer 数据
     * @param off    起始位
     * @param len    长度
     * @throws IOException 写入失败
     */
    void write(byte[] buffer, int off, int len) throws IOException;

    /**
     * 写完并提交本片
     *
     * @return 本片字节数
     * @throws IOException 提交失败
     */
    long commit() throws IOException;

    /**
     * 丢弃本片，已写数据不可见
     */
    void abort();

    /**
     * 本片已写字节数
     *
     * @return 字节数
     */
    long written();
}
