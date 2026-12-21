package cn.axuu.file.service;

import cn.axuu.file.config.FileProperties;
import cn.axuu.file.factory.DownloadTaskFactory;
import cn.axuu.file.service.abs.DownloadTask;
import cn.axuu.file.service.abs.DownloadTask.Status;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * 下载任务管理器：创建任务、提交线程池、维护任务表，提供暂停/恢复/取消/查询。
 * <p>
 * 它持有全部 {@link DownloadTaskFactory}，按 {@code supports()} 自动路由，
 * 所以调用方只管丢一个地址进来，不必关心它是 http 还是服务器本机路径。
 * <p>
 * <b>断点续传的入口</b>是 {@link #start(String, String, String, int)}：任务 ID 允许调用方
 * 自己指定。已下载分片留在仓库目录里，因此应用重启后用同一个 ID 再提交一次，
 * 已完成分片会被自动跳过，只补差集。不指定 ID 则是一次全新下载。
 * <p>
 * 任务表只在内存，容量受 axuu.file.download.max-tracked-tasks 限制，
 * 超出后淘汰最早结束的任务（正在跑的一律保留）。要把历史落库，注册自定义
 * {@link DownloadTaskListener} 即可。
 *
 * @author kosin
 */
public class DownloadManager {

    private static final Logger log = LoggerFactory.getLogger(DownloadManager.class);

    private final Map<String, DownloadTask> tasks = new ConcurrentHashMap<>();

    /**
     * 提交顺序，仅用于超额淘汰时判断先后
     */
    private final Deque<String> submissionOrder = new ArrayDeque<>();

    private final List<DownloadTaskFactory<? extends DownloadTask>> factories;

    private final FileProperties.Download config;

    private final ExecutorService executor;

    /**
     * 事件监听器，按注册顺序回调；addListener 会整体替换，故不加 final
     */
    private List<DownloadTaskListener> listeners;

    public DownloadManager(List<DownloadTaskFactory<? extends DownloadTask>> factories,
                           FileProperties properties) {
        this(factories, properties, Collections.<DownloadTaskListener>emptyList());
    }

    public DownloadManager(List<DownloadTaskFactory<? extends DownloadTask>> factories,
                           FileProperties properties,
                           List<DownloadTaskListener> listeners) {
        this.factories = Collections.unmodifiableList(new ArrayList<>(factories));
        this.listeners = Collections.unmodifiableList(new ArrayList<>(listeners));
        this.config = properties.getDownload();
        this.executor = Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "file-download");
            t.setDaemon(true);
            return t;
        });
    }

    /**
     * 发起一次全新下载
     *
     * @param originFilePath 源地址，http/https 或服务器本机路径
     * @param filename       目标文件名，null 时由工厂推断
     * @param threads        分片线程数，小于等于 0 用配置默认值
     * @return 任务 ID
     */
    public String start(String originFilePath, String filename, int threads) {
        String id = UUID.randomUUID().toString().replace("-", "");
        start(id, originFilePath, filename, threads);
        return id;
    }

    /**
     * 发起或续传一次下载。ID 对应的分片还在磁盘上时会自动跳过已完成部分
     *
     * @param id             任务 ID，调用方自己保管以便重启后续传
     * @param originFilePath 源地址
     * @param filename       目标文件名，null 时由工厂推断
     * @param threads        分片线程数
     * @return 已提交的任务
     */
    public DownloadTask start(String id, String originFilePath, String filename, int threads) {
        if (id == null || id.trim().isEmpty()) {
            throw new IllegalArgumentException("任务 ID 不能为空");
        }
        if (originFilePath == null || originFilePath.trim().isEmpty()) {
            throw new IllegalArgumentException("源地址不能为空");
        }
        DownloadTaskFactory<? extends DownloadTask> factory = route(originFilePath);
        String name = (filename != null && !filename.trim().isEmpty())
                ? filename : factory.resolveFilename(originFilePath);
        synchronized (this) {
            DownloadTask existing = tasks.get(id);
            if (existing != null && !existing.isFinished()) {
                throw new IllegalStateException("任务已在进行中: " + id + " (" + existing.getStatus() + ")");
            }
            DownloadTask task = factory.create(id, originFilePath, name, threads);
            tasks.put(id, task);
            submissionOrder.remove(id);
            submissionOrder.addLast(id);
            evictIfNeeded();
            submit(task);
            return task;
        }
    }

    /**
     * 提交任务执行。暂停或失败后继续下载同样走这里
     *
     * @param task 任务
     */
    public void submit(DownloadTask task) {
        executor.submit(() -> {
            try {
                task.run();
            } catch (Throwable t) {
                log.error("下载任务执行异常: {}", task.getId(), t);
            } finally {
                dispatch(task);
            }
        });
    }

    /**
     * 注册监听器，用于把下载历史落库、发通知、写审计。
     * 自动装配已把容器里的全部实现按 @Order 收集好，这里再手动加也不会重复
     *
     * @param listener 监听器，null 忽略
     */
    public void addListener(DownloadTaskListener listener) {
        if (listener == null) {
            return;
        }
        List<DownloadTaskListener> next = new ArrayList<>(listeners);
        next.add(listener);
        this.listeners = Collections.unmodifiableList(next);
    }

    /**
     * 任务进入终态后回调监听器。监听器自身出错不能影响任务状态
     *
     * @param task 结束的任务
     */
    private void dispatch(DownloadTask task) {
        Status status = task.currentStatus();
        if (status == Status.RUNNING || status == Status.PENDING || status == Status.PAUSED) {
            return;
        }
        for (DownloadTaskListener listener : listeners) {
            try {
                if (status == Status.COMPLETED) {
                    listener.onCompleted(task, task.getPublished());
                } else if (status == Status.FAILED) {
                    listener.onFailed(task, task.getFailure());
                } else {
                    listener.onCancelled(task);
                }
            } catch (RuntimeException e) {
                log.warn("下载监听器回调出错: {}", listener.getClass().getName(), e);
            }
        }
    }

    /**
     * 按 ID 取任务
     *
     * @param id 任务 ID
     * @return 任务，不存在返回 null
     */
    public DownloadTask getTask(String id) {
        return id == null ? null : tasks.get(id);
    }

    /**
     * 全部任务，按提交先后排列
     *
     * @return 任务集合
     */
    public Collection<DownloadTask> getTasks() {
        List<DownloadTask> out = new ArrayList<>();
        for (String id : new ArrayList<>(submissionOrder)) {
            DownloadTask task = tasks.get(id);
            if (task != null) {
                out.add(task);
            }
        }
        return out;
    }

    /**
     * 暂停下载，已完成分片保留在磁盘上
     *
     * @param id 任务 ID
     * @return 是否操作成功
     */
    public boolean pause(String id) {
        DownloadTask task = getTask(id);
        if (task == null || task.isFinished()) {
            return false;
        }
        task.pause();
        return true;
    }

    /**
     * 恢复或重试。搬运线程已退出时重新提交，从已完成分片之后继续
     *
     * @param id 任务 ID
     * @return 是否操作成功
     */
    public boolean resume(String id) {
        DownloadTask task = getTask(id);
        if (task == null) {
            return false;
        }
        DownloadTask.Status status = task.currentStatus();
        if (status == DownloadTask.Status.COMPLETED || status == DownloadTask.Status.CANCELLED) {
            return false;
        }
        task.resume();
        synchronized (this) {
            if (!task.isInFlight()) {
                submit(task);
            }
        }
        return true;
    }

    /**
     * 取消下载并删除已下载内容
     *
     * @param id 任务 ID
     * @return 是否操作成功
     */
    public boolean cancel(String id) {
        DownloadTask task = getTask(id);
        if (task == null) {
            return false;
        }
        task.cancel();
        return true;
    }

    /**
     * 从任务表移除记录。仍在执行的任务不会被移除，避免留下孤儿线程
     *
     * @param id 任务 ID
     * @return 是否移除成功
     */
    public boolean remove(String id) {
        DownloadTask task = getTask(id);
        if (task == null || !task.isFinished()) {
            return false;
        }
        synchronized (this) {
            tasks.remove(id);
            submissionOrder.remove(id);
        }
        return true;
    }

    /**
     * 任务数量
     *
     * @return 数量
     */
    public int size() {
        return tasks.size();
    }

    /**
     * 关闭线程池。容器停止时调用，否则在跑的任务会拖住进程退出
     */
    public void shutdown() {
        executor.shutdownNow();
        try {
            if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                log.warn("下载线程池未在 5 秒内结束");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private DownloadTaskFactory<? extends DownloadTask> route(String originFilePath) {
        RuntimeException last = null;
        for (DownloadTaskFactory<? extends DownloadTask> factory : factories) {
            try {
                if (factory.supports(originFilePath)) {
                    return factory;
                }
            } catch (RuntimeException e) {
                last = e;
            }
        }
        if (last != null) {
            throw new IllegalArgumentException("判断源地址类型时出错: " + originFilePath, last);
        }
        throw new IllegalArgumentException("源地址不可用或没有对应的处理工厂: " + originFilePath);
    }

    /**
     * 超出上限时淘汰最早结束的任务
     */
    private void evictIfNeeded() {
        int limit = config.getMaxTrackedTasks();
        if (tasks.size() <= limit) {
            return;
        }
        for (String id : new ArrayList<>(submissionOrder)) {
            if (tasks.size() <= limit) {
                return;
            }
            DownloadTask task = tasks.get(id);
            if (task == null) {
                submissionOrder.remove(id);
            } else if (task.isFinished()) {
                tasks.remove(id);
                submissionOrder.remove(id);
            }
        }
    }
}