package cn.axuu.ferry.service;

import cn.axuu.ferry.model.FileMeta;
import cn.axuu.ferry.service.abs.DownloadTask;

/**
 * 下载事件回调。内置实现只在内存里记任务，需要落库、发通知、写审计时注册一个本接口 Bean。
 * <p>
 * 自动装配会把容器里所有实现按顺序收集起来逐个回调；不做任何实现也不影响下载功能。
 *
 * @author kosin
 */
public interface DownloadTaskListener {

    /**
     * 任务下载完成并已入库
     *
     * @param task 任务
     * @param file 入库后的文件元数据
     */
    default void onCompleted(DownloadTask task, FileMeta file) {
    }

    /**
     * 任务失败
     *
     * @param task 任务
     * @param error 失败原因
     */
    default void onFailed(DownloadTask task, Throwable error) {
    }

    /**
     * 任务被取消，已下载分片不会被发布
     *
     * @param task 任务
     */
    default void onCancelled(DownloadTask task) {
    }
}