package cn.axuu.featuresearch.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

/**
 * 高级搜索无限递归条件树节点。
 * <p>
 * 每个节点既可以是叶子条件（指定 {@code column}、{@code operator}、{@code inputValue1}、{@code inputValue2}），
 * 也可以是嵌套条件分组（指定 {@code data} 子节点列表），支持任意层级的括号组合。
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public class FeatureSearchNode {

    /**
     * 字段名（支持前端展示驼峰名如 {@code customerName} 或数据库列名 {@code customer_name}）。
     */
    private String column;

    /**
     * 比较操作符：
     * {@code =}, {@code !=}, {@code <>}, {@code >}, {@code >=}, {@code <}, {@code <=},
     * {@code LIKE}, {@code NOT LIKE}, {@code LEFT LIKE}, {@code RIGHT LIKE},
     * {@code IN}, {@code NOT IN}, {@code BETWEEN}, {@code NOT BETWEEN},
     * {@code IS NULL}, {@code IS NOT NULL}（并兼容 {@code IS} + {@code NULL}/{@code NOT NULL}）。
     */
    private String operator;

    /**
     * 主参数值：可为标量（String / Number / Boolean）或集合（用于 IN / NOT IN / 多值 LIKE）。
     */
    private Object inputValue1;

    /**
     * 区间结束值（用于 BETWEEN / NOT BETWEEN）。
     */
    private Object inputValue2;

    /**
     * 与同级下一个节点之间的逻辑连接符（{@code AND} / {@code OR}，为空时默认 {@code AND}）。
     */
    private String associationCondition;

    /**
     * 子条件列表（非空时表示当前节点是一个递归括号分组）。
     */
    private List<FeatureSearchNode> data;

    public String getColumn() {
        return column;
    }

    public void setColumn(String column) {
        this.column = column;
    }

    public String getOperator() {
        return operator;
    }

    public void setOperator(String operator) {
        this.operator = operator;
    }

    public Object getInputValue1() {
        return inputValue1;
    }

    public void setInputValue1(Object inputValue1) {
        this.inputValue1 = inputValue1;
    }

    public Object getInputValue2() {
        return inputValue2;
    }

    public void setInputValue2(Object inputValue2) {
        this.inputValue2 = inputValue2;
    }

    public String getAssociationCondition() {
        return associationCondition;
    }

    public void setAssociationCondition(String associationCondition) {
        this.associationCondition = associationCondition;
    }

    public List<FeatureSearchNode> getData() {
        return data;
    }

    public void setData(List<FeatureSearchNode> data) {
        this.data = data;
    }
}
