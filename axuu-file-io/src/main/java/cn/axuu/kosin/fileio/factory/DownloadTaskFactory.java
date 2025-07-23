package cn.axuu.kosin.fileio.factory;

public interface DownloadTaskFactory<T> {

    T create(String id, String originPath, String filename, int threads);

}
