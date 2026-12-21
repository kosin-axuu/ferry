package cn.axuu.featuresearch.example.dto;

import java.util.List;
import java.util.Objects;

/**
 * 统一分页返回结构。
 */
public final class PageResult<T> {

    private final long total;
    private final int pageNum;
    private final int pageSize;
    private final List<T> list;

    public PageResult(long total, int pageNum, int pageSize, List<T> list) {
        this.total = total;
        this.pageNum = pageNum;
        this.pageSize = pageSize;
        this.list = list;
    }

    public long total() {
        return total;
    }

    public int pageNum() {
        return pageNum;
    }

    public int pageSize() {
        return pageSize;
    }

    public List<T> list() {
        return list;
    }

    public long getTotal() {
        return total;
    }

    public int getPageNum() {
        return pageNum;
    }

    public int getPageSize() {
        return pageSize;
    }

    public List<T> getList() {
        return list;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof PageResult)) {
            return false;
        }
        PageResult<?> that = (PageResult<?>) o;
        return total == that.total
                && pageNum == that.pageNum
                && pageSize == that.pageSize
                && Objects.equals(list, that.list);
    }

    @Override
    public int hashCode() {
        return Objects.hash(total, pageNum, pageSize, list);
    }

    @Override
    public String toString() {
        return "PageResult{" +
                "total=" + total +
                ", pageNum=" + pageNum +
                ", pageSize=" + pageSize +
                ", list=" + list +
                '}';
    }
}
