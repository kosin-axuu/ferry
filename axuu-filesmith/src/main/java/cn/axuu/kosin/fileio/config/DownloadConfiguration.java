package cn.axuu.kosin.fileio.config;

import cn.axuu.kosin.fileio.factory.LocalDownloadTaskFactory;
import cn.axuu.kosin.fileio.factory.WebDownloadTaskFactory;
import cn.axuu.kosin.fileio.service.DownloadManager;
import cn.axuu.kosin.fileio.service.LocalDownloadTask;
import cn.axuu.kosin.fileio.service.WebDownloadTask;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class DownloadConfiguration {


    @Bean
    public WebDownloadTaskFactory webDownloadTaskFactory() {
        return new WebDownloadTaskFactory();
    }

    @Bean
    public LocalDownloadTaskFactory localDownloadTaskFactory() {
        return new LocalDownloadTaskFactory();
    }

    @Bean
    public DownloadManager<WebDownloadTask> webDownloadManager(@Qualifier("webDownloadTaskFactory") WebDownloadTaskFactory factory) {
        return new DownloadManager<>(factory);
    }

    @Bean
    public DownloadManager<LocalDownloadTask> localDownloadManager(@Qualifier("localDownloadTaskFactory") LocalDownloadTaskFactory factory) {
        return new DownloadManager<>(factory);
    }

}