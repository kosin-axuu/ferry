package cn.axuu.ferry.factory;

import cn.axuu.ferry.service.abs.DownloadTask;

/**
 * 下载任务工厂。Manager 通过它创建任务、判断地址是否归自己管、以及在调用方没给
 * 文件名时做推断，「远程」与「本地」的差异因此全部收敛在实现里。
 *
 * @param <T> 任务类型
 * @author kosin
 */
public interface DownloadTaskFactory<T extends DownloadTask> {

    /**
     * 能否处理这个源地址
     *
     * @param originPath 源地址
     * @return true 表示归本工厂管
     */
    boolean supports(String originPath);

    /**
     * 创建一个尚未启动的任务
     *
     * @param id         任务 ID
     * @param originPath 源地址
     * @param filename   目标文件名，可能为 null
     * @param threads    分片线程数，&lt;=0 表示用配置默认值
     * @return 任务
     */
    T create(String id, String originPath, String filename, int threads);

    /**
     * 调用方未指定文件名时推断一个。默认不推断，由任务落兜底名
     *
     * @param originPath 源地址
     * @return 文件名，推断不到返回 null
     */
    default String resolveFilename(String originPath) {
        return null;
    }
}
