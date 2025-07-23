package cn.axuu.kosin.dbsearch.config.wrapper;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.multipart.MultipartHttpServletRequest;
import org.springframework.web.multipart.support.StandardServletMultipartResolver;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class CachedMultipartHttpServletRequest extends HttpServletRequestWrapper {

    private final Map<String, MultipartFile> multipartFileMap = new ConcurrentHashMap<>();

    public Map<String, MultipartFile> getMultipartFileMap() {
        return multipartFileMap;
    }

    /**
     * Constructs a request object wrapping the given request.
     *
     * @param request The request to wrap
     * @throws IllegalArgumentException if the request is null
     */
    public CachedMultipartHttpServletRequest(HttpServletRequest request) {
        super(request);
        parseMultipartFiles(request);
    }

    private void parseMultipartFiles(HttpServletRequest request) {
        MultipartHttpServletRequest multipartRequest = new StandardServletMultipartResolver().resolveMultipart(request);
        multipartRequest.getFileMap().forEach((key, file) -> {
            try {
                MultipartFile cachedFile = new CachedMultipartFile(
                        file.getName(),
                        file.getOriginalFilename(),
                        file.getContentType(),
                        file.getBytes()
                );
                multipartFileMap.put(key, cachedFile);
            } catch (IOException e) {
                throw new RuntimeException("缓存文件失败", e);
            }
        });
    }

    public MultipartFile getMultipartFile(String name) {
        return multipartFileMap.get(name);
    }

    // 自定义 MultipartFile 实现类
    static class CachedMultipartFile implements MultipartFile {
        private final String name;
        private final String originalFilename;
        private final String contentType;
        private final byte[] content;

        public CachedMultipartFile(String name, String originalFilename, String contentType, byte[] content) {
            this.name = name;
            this.originalFilename = originalFilename;
            this.contentType = contentType;
            this.content = content;
        }

        @Override
        public String getName() {
            return name;
        }

        @Override
        public String getOriginalFilename() {
            return originalFilename;
        }

        @Override
        public String getContentType() {
            return contentType;
        }

        @Override
        public boolean isEmpty() {
            return content.length == 0;
        }

        @Override
        public long getSize() {
            return content.length;
        }

        @Override
        public byte[] getBytes() throws IOException {
            return content;
        }

        @Override
        public java.io.InputStream getInputStream() throws IOException {
            return new ByteArrayInputStream(content);
        }

        @Override
        public void transferTo(java.io.File dest) throws IOException, IllegalStateException {
            org.apache.commons.io.FileUtils.writeByteArrayToFile(dest, content);
        }
    }

}
