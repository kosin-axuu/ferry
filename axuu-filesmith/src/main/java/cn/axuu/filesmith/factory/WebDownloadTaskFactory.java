package cn.axuu.filesmith.factory;

import cn.axuu.filesmith.service.WebDownloadTask;

public class WebDownloadTaskFactory implements DownloadTaskFactory<WebDownloadTask> {

    @Override
    public WebDownloadTask create(String id, String originPath, String filename, int threads) {
        return new WebDownloadTask(id, originPath, filename, threads);
    }

}
