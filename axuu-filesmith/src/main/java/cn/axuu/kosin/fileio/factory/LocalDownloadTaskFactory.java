package cn.axuu.kosin.fileio.factory;

import cn.axuu.kosin.fileio.service.LocalDownloadTask;

public class LocalDownloadTaskFactory implements DownloadTaskFactory<LocalDownloadTask> {

    @Override
    public LocalDownloadTask create(String id, String originPath, String filename, int threads) {
        return new LocalDownloadTask(id, originPath, filename, threads);
    }

}
