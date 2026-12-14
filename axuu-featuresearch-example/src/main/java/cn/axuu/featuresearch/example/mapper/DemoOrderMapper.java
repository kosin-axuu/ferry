package cn.axuu.featuresearch.example.mapper;

import cn.axuu.featuresearch.annotation.RequireComplex;
import cn.axuu.featuresearch.example.dto.OrderSearchRequest;
import cn.axuu.featuresearch.example.entity.DemoOrder;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 示例业务订单 Mapper。
 * <p>
 * 仅需在列表查询方法上标注 {@link RequireComplex} 即可无缝接入高级动态搜索，业务 SQL 无需感知任何动态条件。
 */
public interface DemoOrderMapper {

    @RequireComplex(tableCode = "demo_order")
    List<DemoOrder> selectOrderList(@Param("req") OrderSearchRequest req);
}
