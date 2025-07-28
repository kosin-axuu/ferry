package cn.axuu.filesmith.factory;

import cn.axuu.filesmith.service.LocalDownloadTask;

public class LocalDownloadTaskFactory implements DownloadTaskFactory<LocalDownloadTask> {

    @Override
    public LocalDownloadTask create(String id, String originPath, String filename, int threads) {
        return new LocalDownloadTask(id, originPath, filename, threads);
    }

}
