package cn.axuu.sharding.example.mapper;

import cn.axuu.sharding.example.entity.ContractOcr;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 合同 OCR 原生 MyBatis Mapper（经 @EnableShardingMyBatis 绑定至 axuu-sharding 数据源）。
 */
public interface ContractOcrMapper {

    int insert(ContractOcr record);

    List<ContractOcr> selectByFileId(@Param("fileId") String fileId);
}
