package cn.axuu.filesmith.config;

import cn.axuu.filesmith.factory.LocalDownloadTaskFactory;
import cn.axuu.filesmith.factory.WebDownloadTaskFactory;
import cn.axuu.filesmith.service.DownloadManager;
import cn.axuu.filesmith.service.LocalDownloadTask;
import cn.axuu.filesmith.service.WebDownloadTask;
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