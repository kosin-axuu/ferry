package cn.axuu.featuresearch.config.wrapper;

import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.SequenceInputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

/**
 * 有界可重复读取请求体包装器。
 * <p>
 * 在读取原始 {@link HttpServletRequest#getInputStream()} 时严格限制最多缓存在内存中的字节数（{@code maxCacheBytes}）：
 * <ul>
 *     <li>若请求体大小未超过上限：完整缓存在内存字节数组中，{@link #isBodyCached()} 返回 {@code true}，
 *         后续拦截器与 Controller 可无限次重复调用 {@link #getInputStream()} / {@link #getReader()}；</li>
 *     <li>若请求体大小超过上限（例如分块传输的大报文）：立即停止继续缓存，{@link #isBodyCached()} 返回 {@code false}，
 *         并通过拼接流将已预读前缀与原始剩余流无损透传给下游，既防止 OOM 又不截断请求体。</li>
 * </ul>
 */
public class RepeatableReadHttpServletRequestWrapper extends HttpServletRequestWrapper {

    private final byte[] cachedBody;
    private final boolean bodyCached;
    private final InputStream fallbackStream;

    public RepeatableReadHttpServletRequestWrapper(HttpServletRequest request, int maxCacheBytes) throws IOException {
        super(request);
        int limit = Math.max(maxCacheBytes, 0);
        ServletInputStream rawStream = request.getInputStream();
        ByteArrayOutputStream buffer = new ByteArrayOutputStream(Math.min(limit, 8192));
        byte[] chunk = new byte[4096];
        int totalRead = 0;
        boolean exceeded = false;

        int n;
        while ((n = rawStream.read(chunk)) != -1) {
            buffer.write(chunk, 0, n);
            totalRead += n;
            if (totalRead > limit) {
                exceeded = true;
                break;
            }
        }

        if (exceeded) {
            this.bodyCached = false;
            this.cachedBody = null;
            this.fallbackStream = new SequenceInputStream(new ByteArrayInputStream(buffer.toByteArray()), rawStream);
        } else {
            this.bodyCached = true;
            this.cachedBody = buffer.toByteArray();
            this.fallbackStream = null;
        }
    }

    /**
     * 是否已成功将完整请求体缓存在内存中。
     */
    public boolean isBodyCached() {
        return bodyCached;
    }

    /**
     * 获取缓存的原始字节副本；未缓存时返回空数组。
     */
    public byte[] getCachedBody() {
        if (!bodyCached || cachedBody == null) {
            return new byte[0];
        }
        return cachedBody.clone();
    }

    /**
     * 按请求字符集（默认 UTF-8）读取缓存的请求体文本；未缓存时返回空串。
     */
    public String getCachedBodyAsString() {
        if (!bodyCached || cachedBody == null || cachedBody.length == 0) {
            return "";
        }
        return new String(cachedBody, resolveCharset());
    }

    @Override
    public ServletInputStream getInputStream() {
        InputStream delegate = bodyCached ? new ByteArrayInputStream(cachedBody) : fallbackStream;
        return new DelegatingServletInputStream(delegate);
    }

    @Override
    public BufferedReader getReader() {
        return new BufferedReader(new InputStreamReader(getInputStream(), resolveCharset()));
    }

    private Charset resolveCharset() {
        String encoding = getCharacterEncoding();
        if (encoding == null || encoding.isBlank()) {
            return StandardCharsets.UTF_8;
        }
        try {
            return Charset.forName(encoding);
        } catch (Exception ignored) {
            return StandardCharsets.UTF_8;
        }
    }

    private static final class DelegatingServletInputStream extends ServletInputStream {

        private final InputStream delegate;
        private boolean finished = false;

        DelegatingServletInputStream(InputStream delegate) {
            this.delegate = delegate;
        }

        @Override
        public int read() throws IOException {
            int data = delegate.read();
            if (data == -1) {
                finished = true;
            }
            return data;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            int count = delegate.read(b, off, len);
            if (count == -1) {
                finished = true;
            }
            return count;
        }

        @Override
        public boolean isFinished() {
            return finished;
        }

        @Override
        public boolean isReady() {
            return true;
        }

        @Override
        public void setReadListener(ReadListener readListener) {
            throw new UnsupportedOperationException("RepeatableReadHttpServletRequestWrapper does not support async ReadListener");
        }
    }
}
