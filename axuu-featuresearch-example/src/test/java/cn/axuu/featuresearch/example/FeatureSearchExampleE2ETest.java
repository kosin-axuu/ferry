package cn.axuu.featuresearch.example;

import cn.axuu.featuresearch.filter.RequestCachingFilter;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * {@code axuu-featuresearch-example} 离线端到端集成测试。
 * <p>
 * 真实挂载 {@link RequestCachingFilter} + Spring MVC 拦截器 + MyBatis 拦截器 + PageHelper + H2，
 * 验证：无限递归 JSON 高级搜索、普通搜索框 + XML {@code <foreach>} 叠加、多 Content-Type 请求、
 * SQL 注入/白名单拦截以及三张元数据配置表完整 CRUD。
 */
@SpringBootTest
class FeatureSearchExampleE2ETest {

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private FilterRegistrationBean<RequestCachingFilter> requestCachingFilterRegistration;

    private MockMvc mockMvc;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @BeforeEach
    void setUpMockMvc() {
        this.mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
                .addFilters(requestCachingFilterRegistration.getFilter())
                .build();
    }

    @Test
    void postJson_recursiveFeatureSearchCombinedWithNormalFiltersAndPagination() throws Exception {
        // 普通条件：categories=['SAAS','SERVICE']（验证 XML <foreach> 参数保留）
        // 高级条件：(status IN ['PAID','SHIPPED']) AND ((region='华东' AND totalAmount>=1500) OR (region='华南' AND quantity>=5))
        // 命中应为：ID 1 (华东,SAAS,PAID,1800), ID 3 (华南,SAAS,SHIPPED,qty=5), ID 5 (华东,SAAS,SHIPPED,3200),
        //          ID 7 (华南,SERVICE,PAID,qty=6), ID 9 (华东,SAAS,PAID,5200) -> 共 5 条，第 1 页取 2 条
        String body = """
                {
                  "pageNum": 1,
                  "pageSize": 2,
                  "categories": ["SAAS", "SERVICE"],
                  "tableCode": "demo_order",
                  "databaseName": "axuu_featuresearch_demo",
                  "tableName": "demo_order",
                  "featureSearch": [
                    {
                      "column": "status",
                      "operator": "IN",
                      "inputValue1": ["PAID", "SHIPPED"],
                      "associationCondition": "AND"
                    },
                    {
                      "data": [
                        {
                          "associationCondition": "OR",
                          "data": [
                            { "column": "region", "operator": "=", "inputValue1": "华东", "associationCondition": "AND" },
                            { "column": "totalAmount", "operator": ">=", "inputValue1": 1500 }
                          ]
                        },
                        {
                          "data": [
                            { "column": "region", "operator": "=", "inputValue1": "华南", "associationCondition": "AND" },
                            { "column": "quantity", "operator": ">=", "inputValue1": 5 }
                          ]
                        }
                      ]
                    }
                  ]
                }
                """;

        mockMvc.perform(post("/api/orders/search")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(5))
                .andExpect(jsonPath("$.list.length()").value(2))
                .andExpect(jsonPath("$.list[0].orderNo").value("ORD-20260101"))
                .andExpect(jsonPath("$.list[1].orderNo").value("ORD-20260103"));
    }

    @Test
    void getQuery_formUrlEncoded_and_multipartUpload_allWorkWithFeatureSearch() throws Exception {
        String featureJson = "[{\"column\":\"region\",\"operator\":\"=\",\"inputValue1\":\"华东\",\"associationCondition\":\"AND\"},{\"column\":\"remark\",\"operator\":\"IS NOT NULL\"}]";

        // 1. GET Query（华东且有备注：ID 1, 5, 9 共 3 条）
        mockMvc.perform(get("/api/orders/search")
                        .param("tableCode", "demo_order")
                        .param("featureSearch", featureJson))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(3));

        // 2. application/x-www-form-urlencoded（加 keyword="天枢"，只命中 ID 9）
        mockMvc.perform(post("/api/orders/search-form")
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("keyword", "天枢")
                        .param("tableCode", "demo_order")
                        .param("featureSearch", featureJson))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.list[0].orderNo").value("ORD-20260109"));

        // 3. multipart/form-data 文件上传 + featureSearch 文本字段（文件字节不丢失，同时过滤命中 3 条）
        MockMultipartFile file = new MockMultipartFile(
                "file", "batch-check.txt", MediaType.TEXT_PLAIN_VALUE,
                "hello-axuu-multipart".getBytes(StandardCharsets.UTF_8)
        );
        mockMvc.perform(multipart("/api/orders/upload-with-search")
                        .file(file)
                        .param("tableCode", "demo_order")
                        .param("featureSearch", featureJson))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fileName").value("batch-check.txt"))
                .andExpect(jsonPath("$.filePreview").value("hello-axuu-multipart"))
                .andExpect(jsonPath("$.searchResult.total").value(3));
    }

    @Test
    void sqlInjectionAndUnwhitelistedField_returnHttp400() throws Exception {
        // 恶意操作符尝试 SQL 注入 -> 400
        String sqliBody = """
                {
                  "tableCode": "demo_order",
                  "featureSearch": [
                    { "column": "status", "operator": "= 'PAID' OR 1=1 --", "inputValue1": "x" }
                  ]
                }
                """;
        mockMvc.perform(post("/api/orders/search")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(sqliBody))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("INVALID_FEATURE_SEARCH"));

        // 严格白名单模式开启，请求未在 axuu_form_field_config 配置的字段 -> 400
        String unwhitelistedBody = """
                {
                  "tableCode": "demo_order",
                  "featureSearch": [
                    { "column": "id", "operator": "=", "inputValue1": 1 }
                  ]
                }
                """;
        mockMvc.perform(post("/api/orders/search")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(unwhitelistedBody))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("INVALID_FEATURE_SEARCH"));

        // 服务端操作符强校验开启：region 仅允许 =,!=,IN,NOT IN，尝试传入 LIKE -> 400
        String disallowedOpBody = """
                {
                  "tableCode": "demo_order",
                  "featureSearch": [
                    { "column": "region", "operator": "LIKE", "inputValue1": "华" }
                  ]
                }
                """;
        mockMvc.perform(post("/api/orders/search")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(disallowedOpBody))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("INVALID_FEATURE_SEARCH"));
    }

    @Test
    void metadataTablesCrudAndSchemaEndpoint_workEndToEnd() throws Exception {
        // 1. 拉取预置的 demo_order 完整前端 Schema（1 表单 + 9 字段 + 2 配置记录）
        mockMvc.perform(get("/axuu/featuresearch/forms/demo_order/schema"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.form.code").value("demo_order"))
                .andExpect(jsonPath("$.fields.length()").value(9))
                .andExpect(jsonPath("$.records.length()").value(2));

        // 2. 新增一个新表单配置 + 字段 + 搜索方案记录，并设为默认，最后清理
        MvcResult createFormRes = mockMvc.perform(post("/axuu/featuresearch/forms")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"demo_contract\",\"name\":\"合同列表\",\"tableName\":\"demo_contract\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").isNumber())
                .andReturn();
        int formId = objectMapper.readTree(createFormRes.getResponse().getContentAsString()).get("id").asInt();

        mockMvc.perform(post("/axuu/featuresearch/fields")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mainId\":" + formId + ",\"attrShowCode\":\"contractNo\",\"attrCode\":\"contract_no\",\"attrName\":\"合同编号\",\"catelog\":1,\"dataType\":\"TEXT\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.attrCode").value("contract_no"));

        MvcResult createRecRes = mockMvc.perform(post("/axuu/featuresearch/records")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mainId\":" + formId + ",\"name\":\"我的默认合同筛选\",\"catelog\":1,\"data\":\"[]\",\"isDefault\":0}"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode recNode = objectMapper.readTree(createRecRes.getResponse().getContentAsString());
        int recId = recNode.get("id").asInt();

        mockMvc.perform(put("/axuu/featuresearch/records/" + recId + "/default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.defaultId").value(recId));

        MvcResult schemaRes = mockMvc.perform(get("/axuu/featuresearch/forms/demo_contract/schema"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode schemaJson = objectMapper.readTree(schemaRes.getResponse().getContentAsString());
        assertThat(schemaJson.get("fields").size()).isEqualTo(1);
        assertThat(schemaJson.get("records").get(0).get("isDefault").asInt()).isEqualTo(1);

        // 删除表单配置（级联删除字段和配置记录）
        mockMvc.perform(delete("/axuu/featuresearch/forms/" + formId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deleted").value(true));
    }
}
