package cn.axuu.featuresearch.example.controller;

import cn.axuu.featuresearch.example.dto.OrderSearchRequest;
import cn.axuu.featuresearch.example.dto.PageResult;
import cn.axuu.featuresearch.example.entity.DemoOrder;
import cn.axuu.featuresearch.example.service.DemoOrderService;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 示例订单列表搜索控制器。
 * <p>
 * 演示在同一套业务查询上，不同 HTTP 请求类型（JSON / GET Query / Form / Multipart 文件上传）
 * 如何与 {@code axuu-featuresearch} 请求缓存及高级搜索无缝协作。
 */
@RestController
@RequestMapping("/api/orders")
public class DemoOrderController {

    private final DemoOrderService demoOrderService;

    public DemoOrderController(DemoOrderService demoOrderService) {
        this.demoOrderService = demoOrderService;
    }

    /**
     * 1. 标准 POST JSON 列表高级搜索（最常见场景：页面普通搜索参数 + 无限递归 featureSearch JSON + 分页）。
     */
    @PostMapping(value = "/search", consumes = MediaType.APPLICATION_JSON_VALUE)
    public PageResult<DemoOrder> searchJson(@RequestBody(required = false) OrderSearchRequest request) {
        return demoOrderService.searchOrders(request);
    }

    /**
     * 2. GET Query 列表高级搜索（支持通过 URL 参数传入 keyword 与 featureSearch JSON 字符串）。
     */
    @GetMapping("/search")
    public PageResult<DemoOrder> searchGet(OrderSearchRequest request) {
        return demoOrderService.searchOrders(request);
    }

    /**
     * 3. application/x-www-form-urlencoded 表单提交搜索（验证表单参数不被请求缓存破坏）。
     */
    @PostMapping(value = "/search-form", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    public PageResult<DemoOrder> searchForm(@RequestParam(value = "keyword", required = false) String keyword,
                                            @RequestParam(value = "pageNum", defaultValue = "1") int pageNum,
                                            @RequestParam(value = "pageSize", defaultValue = "10") int pageSize) {
        OrderSearchRequest req = new OrderSearchRequest();
        req.setKeyword(keyword);
        req.setPageNum(pageNum);
        req.setPageSize(pageSize);
        return demoOrderService.searchOrders(req);
    }

    /**
     * 4. multipart/form-data 文件上传 + 高级搜索（验证文件流不被提前消费或 OOM，同时文本字段 featureSearch 依然生效）。
     */
    @PostMapping(value = "/upload-with-search", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Map<String, Object> uploadWithSearch(@RequestPart("file") MultipartFile file,
                                                @RequestParam(value = "keyword", required = false) String keyword) throws IOException {
        OrderSearchRequest req = new OrderSearchRequest();
        req.setKeyword(keyword);
        PageResult<DemoOrder> page = demoOrderService.searchOrders(req);

        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("fileName", file.getOriginalFilename());
        resp.put("fileSize", file.getSize());
        resp.put("filePreview", new String(file.getBytes(), StandardCharsets.UTF_8));
        resp.put("searchResult", page);
        return resp;
    }
}
