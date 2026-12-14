package cn.axuu.featuresearch.example.dto;

import java.util.List;

/**
 * 统一分页返回结构。
 */
public record PageResult<T>(
        long total,
        int pageNum,
        int pageSize,
        List<T> list
) {
}
