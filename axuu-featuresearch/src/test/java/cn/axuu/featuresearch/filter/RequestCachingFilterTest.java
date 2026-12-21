package cn.axuu.featuresearch.filter;

import cn.axuu.featuresearch.abs.FeatureSearchThreadLocal;
import cn.axuu.featuresearch.config.wrapper.RepeatableReadHttpServletRequestWrapper;
import cn.axuu.featuresearch.interceptor.FeatureSearchHandlerInterceptor;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import javax.servlet.ServletRequest;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.util.StreamUtils;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class RequestCachingFilterTest {

    @Test
    void jsonPost_isCachedAndCanBeReadMultipleTimes() throws Exception {
        RequestCachingFilter filter = new RequestCachingFilter(1024);
        String payload = "{\"tableCode\":\"demo_order\",\"featureSearch\":[{\"column\":\"status\",\"operator\":\"=\",\"inputValue1\":\"PAID\"}]}";

        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/orders/search");
        request.setContentType("application/json;charset=UTF-8");
        request.setContent(payload.getBytes(StandardCharsets.UTF_8));

        AtomicReference<ServletRequest> captured = new AtomicReference<>();
        filter.doFilter(request, new MockHttpServletResponse(), (req, res) -> {
            captured.set(req);
            RepeatableReadHttpServletRequestWrapper wrapper = (RepeatableReadHttpServletRequestWrapper) req;
            assertThat(wrapper.isBodyCached()).isTrue();
            assertThat(wrapper.getCachedBodyAsString()).isEqualTo(payload);

            // 模拟下游控制器再次读取 InputStream 与 Reader
            String read1 = new String(StreamUtils.copyToByteArray(wrapper.getInputStream()), StandardCharsets.UTF_8);
            String read2 = wrapper.getReader().readLine();
            assertThat(read1).isEqualTo(payload);
            assertThat(read2).isEqualTo(payload);
        });
        assertThat(captured.get()).isInstanceOf(RepeatableReadHttpServletRequestWrapper.class);
    }

    @Test
    void formUrlEncodedMultipartGetAndBinary_bypassBodyCaching() throws Exception {
        RequestCachingFilter filter = new RequestCachingFilter(1024);

        // 1. application/x-www-form-urlencoded
        MockHttpServletRequest formReq = new MockHttpServletRequest("POST", "/api/form");
        formReq.setContentType("application/x-www-form-urlencoded");
        formReq.setParameter("featureSearch", "[]");
        filter.doFilter(formReq, new MockHttpServletResponse(), (req, res) -> {
            assertThat(req).isSameAs(formReq);
            assertThat(req.getParameter("featureSearch")).isEqualTo("[]");
        });

        // 2. multipart/form-data
        MockHttpServletRequest mpReq = new MockHttpServletRequest("POST", "/api/upload");
        mpReq.setContentType("multipart/form-data; boundary=----axuu");
        filter.doFilter(mpReq, new MockHttpServletResponse(), (req, res) -> assertThat(req).isSameAs(mpReq));

        // 3. GET
        MockHttpServletRequest getReq = new MockHttpServletRequest("GET", "/api/orders");
        filter.doFilter(getReq, new MockHttpServletResponse(), (req, res) -> assertThat(req).isSameAs(getReq));

        // 4. application/octet-stream
        MockHttpServletRequest binReq = new MockHttpServletRequest("POST", "/api/bin");
        binReq.setContentType("application/octet-stream");
        filter.doFilter(binReq, new MockHttpServletResponse(), (req, res) -> assertThat(req).isSameAs(binReq));
    }

    @Test
    void oversizedStreamingJson_fallsBackLosslesslyWithoutTruncatingBody() throws Exception {
        // 缓存上限设为 16 字节，故意模拟 chunked（Content-Length = -1）超出上限的场景
        RequestCachingFilter filter = new RequestCachingFilter(16);
        String largePayload = "{\"featureSearch\":[{\"column\":\"customerName\",\"operator\":\"LIKE\",\"inputValue1\":\"超长报文测试内容\"}]}";
        byte[] bytes = largePayload.getBytes(StandardCharsets.UTF_8);

        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/orders/search") {
            @Override
            public long getContentLengthLong() {
                return -1L;
            }
        };
        request.setContentType("application/json");
        request.setContent(bytes);

        filter.doFilter(request, new MockHttpServletResponse(), (req, res) -> {
            RepeatableReadHttpServletRequestWrapper wrapper = (RepeatableReadHttpServletRequestWrapper) req;
            assertThat(wrapper.isBodyCached()).isFalse();
            // 虽然未缓存在内存中，但下游仍能读取到 100% 完整的原始流
            String downstreamRead = new String(
                    StreamUtils.copyToByteArray(wrapper.getInputStream()), StandardCharsets.UTF_8);
            assertThat(downstreamRead).isEqualTo(largePayload);
        });
    }

    @Test
    void requireTriggerHeader_skipsCachingForNormalWriteRequestsAndCachesWhenHeaderPresent() throws Exception {
        RequestCachingFilter filter = new RequestCachingFilter(1024, true, "X-Feature-Search");
        byte[] body = "{\"orderNo\":\"ORD-1\"}".getBytes(StandardCharsets.UTF_8);

        // 无触发 Header -> 零拷贝直接透传
        MockHttpServletRequest normalReq = new MockHttpServletRequest("POST", "/api/orders/create");
        normalReq.setContentType("application/json");
        normalReq.setContent(body);
        filter.doFilter(normalReq, new MockHttpServletResponse(), (req, res) -> assertThat(req).isSameAs(normalReq));

        // 携带触发 Header -> 包装缓存
        MockHttpServletRequest searchReq = new MockHttpServletRequest("POST", "/api/orders/search");
        searchReq.setContentType("application/json");
        searchReq.addHeader("X-Feature-Search", "1");
        searchReq.setContent(body);
        filter.doFilter(searchReq, new MockHttpServletResponse(),
                (req, res) -> assertThat(req).isInstanceOf(RepeatableReadHttpServletRequestWrapper.class));
    }

    @Test
    void handlerInterceptor_shortCircuitsJsonWithoutFeatureSearchKey() throws Exception {
        AtomicInteger readTreeCalls = new AtomicInteger();
        ObjectMapper spyMapper = new ObjectMapper() {
            @Override
            public JsonNode readTree(String content) throws com.fasterxml.jackson.core.JsonProcessingException {
                readTreeCalls.incrementAndGet();
                return super.readTree(content);
            }
        };
        FeatureSearchHandlerInterceptor interceptor = new FeatureSearchHandlerInterceptor(spyMapper);

        MockHttpServletRequest normalJsonReq = new MockHttpServletRequest("POST", "/api/orders/create");
        normalJsonReq.setContentType("application/json");
        normalJsonReq.setContent("{\"customerName\":\"星辰科技\",\"amount\":999}".getBytes(StandardCharsets.UTF_8));
        RepeatableReadHttpServletRequestWrapper wrapped = new RepeatableReadHttpServletRequestWrapper(normalJsonReq, 1024);

        try {
            interceptor.preHandle(wrapped, new MockHttpServletResponse(), new Object());
            assertThat(readTreeCalls.get()).isZero();
            assertThat(FeatureSearchThreadLocal.getContext()).isNull();
        } finally {
            FeatureSearchThreadLocal.clearContext();
        }
    }
}
