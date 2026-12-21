package cn.axuu.featuresearch.interceptor;

import cn.axuu.featuresearch.abs.FeatureSearchThreadLocal;
import cn.axuu.featuresearch.config.wrapper.RepeatableReadHttpServletRequestWrapper;
import cn.axuu.featuresearch.exception.InvalidFeatureSearchException;
import cn.axuu.featuresearch.model.FeatureSearchContext;
import cn.axuu.featuresearch.model.FeatureSearchNode;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.util.WebUtils;

import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Spring MVC 高级搜索拦截器。
 * <p>
 * 在控制器执行前（{@code preHandle}）从缓存的 JSON 请求体、表单参数、Multipart 文本字段或 Query 参数中提取
 * {@code featureSearch}、{@code tableCode}、{@code databaseName}、{@code tableName} 等上下文并写入 {@link FeatureSearchThreadLocal}；
 * 在请求结束时（{@code afterCompletion}）强制清理，避免线程池复用导致条件串扰。
 */
public class FeatureSearchHandlerInterceptor extends FeatureSearchThreadLocal implements HandlerInterceptor {

    public static final String KEY_FEATURE_SEARCH = "featureSearch";
    public static final String KEY_TABLE_CODE = "tableCode";
    public static final String KEY_DATABASE_NAME = "databaseName";
    public static final String KEY_TABLE_NAME = "tableName";
    public static final String KEY_EXTRAS = "extraParams";

    private static final Logger log = LoggerFactory.getLogger(FeatureSearchHandlerInterceptor.class);

    private static final TypeReference<List<FeatureSearchNode>> NODE_LIST_TYPE = new TypeReference<List<FeatureSearchNode>>() {
    };
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<Map<String, Object>>() {
    };

    private final ObjectMapper objectMapper;

    public FeatureSearchHandlerInterceptor() {
        this(new ObjectMapper());
    }

    public FeatureSearchHandlerInterceptor(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper != null ? objectMapper : new ObjectMapper();
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        // 防御性清理，避免上游未清理的线程脏数据
        clearData();

        FeatureSearchContext context = extractFromCachedJsonBody(request);
        if (context == null) {
            context = extractFromParameters(request);
        }

        if (context != null && context.hasConditions()) {
            setData(context);
            log.debug("已解析高级搜索上下文: tableCode={}, databaseName={}, tableName={}, nodes={}",
                    context.getTableCode(), context.getDatabaseName(), context.getTableName(),
                    context.getFeatureSearch().size());
        }
        return true;
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler, Exception ex) {
        clearData();
    }

    private FeatureSearchContext extractFromCachedJsonBody(HttpServletRequest request) {
        RepeatableReadHttpServletRequestWrapper cached =
                WebUtils.getNativeRequest(request, RepeatableReadHttpServletRequestWrapper.class);
        if (cached == null || !cached.isBodyCached()) {
            return null;
        }
        String body = cached.getCachedBodyAsString();
        if (StringUtils.isBlank(body)) {
            return null;
        }
        String trimmed = body.trim();
        if (!trimmed.startsWith("{")) {
            return null;
        }
        // 快速子串短路：绝大多数不包含 featureSearch 键的普通 JSON 写请求直接跳过反序列化
        if (!trimmed.contains("\"" + KEY_FEATURE_SEARCH + "\"")) {
            return null;
        }
        JsonNode root;
        try {
            root = objectMapper.readTree(trimmed);
        } catch (Exception e) {
            // 非法 JSON 交给下游 Spring HttpMessageConverter 按标准流程报错，不在此抢先吞掉非搜索接口的报错
            log.debug("请求体不是合法 JSON 对象，跳过高级搜索提取: {}", e.getMessage());
            return null;
        }
        if (root == null || !root.isObject() || !root.has(KEY_FEATURE_SEARCH)) {
            return null;
        }

        JsonNode featureNode = root.get(KEY_FEATURE_SEARCH);
        if (featureNode == null || featureNode.isNull()) {
            return null;
        }
        List<FeatureSearchNode> nodes = parseFeatureSearchNode(featureNode);
        if (nodes.isEmpty()) {
            return null;
        }

        String tableCode = readTextField(root, KEY_TABLE_CODE);
        String databaseName = readTextField(root, KEY_DATABASE_NAME);
        String tableName = readTextField(root, KEY_TABLE_NAME);
        Map<String, Object> extras = readExtras(root);
        return new FeatureSearchContext(tableCode, databaseName, tableName, nodes, extras);
    }

    private FeatureSearchContext extractFromParameters(HttpServletRequest request) {
        String rawFeatureSearch = request.getParameter(KEY_FEATURE_SEARCH);
        if (StringUtils.isBlank(rawFeatureSearch)) {
            return null;
        }
        JsonNode featureNode;
        try {
            featureNode = objectMapper.readTree(rawFeatureSearch.trim());
        } catch (Exception e) {
            throw new InvalidFeatureSearchException("featureSearch 参数不是合法的 JSON: " + e.getMessage(), e);
        }
        List<FeatureSearchNode> nodes = parseFeatureSearchNode(featureNode);
        if (nodes.isEmpty()) {
            return null;
        }
        String tableCode = StringUtils.trimToNull(request.getParameter(KEY_TABLE_CODE));
        String databaseName = StringUtils.trimToNull(request.getParameter(KEY_DATABASE_NAME));
        String tableName = StringUtils.trimToNull(request.getParameter(KEY_TABLE_NAME));
        return new FeatureSearchContext(tableCode, databaseName, tableName, nodes, Collections.emptyMap());
    }

    private List<FeatureSearchNode> parseFeatureSearchNode(JsonNode featureNode) {
        try {
            if (featureNode.isTextual()) {
                String text = featureNode.asText();
                if (StringUtils.isBlank(text)) {
                    return Collections.emptyList();
                }
                featureNode = objectMapper.readTree(text);
            }
            if (featureNode.isArray()) {
                return objectMapper.convertValue(featureNode, NODE_LIST_TYPE);
            }
            if (featureNode.isObject()) {
                FeatureSearchNode single = objectMapper.convertValue(featureNode, FeatureSearchNode.class);
                return single == null ? Collections.emptyList() : Collections.singletonList(single);
            }
            throw new InvalidFeatureSearchException("featureSearch 必须是 JSON 数组或 JSON 对象");
        } catch (InvalidFeatureSearchException e) {
            throw e;
        } catch (Exception e) {
            throw new InvalidFeatureSearchException("解析 featureSearch 结构失败: " + e.getMessage(), e);
        }
    }

    private String readTextField(JsonNode root, String fieldName) {
        JsonNode node = root.get(fieldName);
        if (node == null || node.isNull()) {
            return null;
        }
        String text = node.asText();
        return StringUtils.trimToNull(text);
    }

    private Map<String, Object> readExtras(JsonNode root) {
        JsonNode extrasNode = root.get(KEY_EXTRAS);
        if (extrasNode == null || !extrasNode.isObject()) {
            return Collections.emptyMap();
        }
        return objectMapper.convertValue(extrasNode, MAP_TYPE);
    }
}
