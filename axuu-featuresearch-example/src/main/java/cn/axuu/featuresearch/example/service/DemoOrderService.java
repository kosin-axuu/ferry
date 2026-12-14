package cn.axuu.featuresearch.example.service;

import cn.axuu.featuresearch.example.dto.OrderSearchRequest;
import cn.axuu.featuresearch.example.dto.PageResult;
import cn.axuu.featuresearch.example.entity.DemoOrder;
import cn.axuu.featuresearch.example.mapper.DemoOrderMapper;
import com.github.pagehelper.PageHelper;
import com.github.pagehelper.PageInfo;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 示例订单查询服务。
 */
@Service
public class DemoOrderService {

    private final DemoOrderMapper demoOrderMapper;

    public DemoOrderService(DemoOrderMapper demoOrderMapper) {
        this.demoOrderMapper = demoOrderMapper;
    }

    public PageResult<DemoOrder> searchOrders(OrderSearchRequest req) {
        OrderSearchRequest query = req != null ? req : new OrderSearchRequest();
        // 通过 PageHelper 指定外层 ORDER BY，确保子查询包装后在任意数据库下分页顺序都完全确定
        PageHelper.startPage(query.getPageNum(), query.getPageSize(), "id ASC");
        List<DemoOrder> rows = demoOrderMapper.selectOrderList(query);
        PageInfo<DemoOrder> pageInfo = new PageInfo<>(rows);
        return new PageResult<>(pageInfo.getTotal(), pageInfo.getPageNum(), pageInfo.getPageSize(), pageInfo.getList());
    }
}
