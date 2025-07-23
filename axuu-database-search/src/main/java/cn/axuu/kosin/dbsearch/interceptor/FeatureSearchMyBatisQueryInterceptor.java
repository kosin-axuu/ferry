package cn.axuu.kosin.dbsearch.interceptor;

import cn.axuu.kosin.dbsearch.abs.FeatureSearchThreadLocal;
import cn.axuu.kosin.dbsearch.annotation.RequireComplexQuery;
import cn.axuu.kosin.dbsearch.util.FieldUtil;
import cn.hutool.core.util.ReflectUtil;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.lang3.StringUtils;
import org.apache.ibatis.cache.CacheKey;
import org.apache.ibatis.executor.Executor;
import org.apache.ibatis.mapping.BoundSql;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.plugin.*;
import org.apache.ibatis.session.ResultHandler;
import org.apache.ibatis.session.RowBounds;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.lang.reflect.Method;
import java.util.*;

/**
 * 自定义 MyBatis 拦截器
 *
 * @Intercepts: 标识该类是一个拦截器
 * @Signature: 指明自定义拦截器需要拦截哪一个类型:
 * ----------------type: 拦截类型
 * ----------------------1、Executor：拦截执行器的方法。
 * ----------------------2、StatementHandler：拦截Sql语法构建的处理，绝大部分我们是在这里设置我们的拦截器。
 * ----------------------3、ParameterHandler：拦截参数的处理。
 * ----------------------4、ResultHandler：拦截结果集的处理。
 * ----------------method：对应接口中的方法
 * ----------------args：对应接口中得方法上得参数
 */
@Intercepts({
        @Signature(type = Executor.class, method = "query", args = {MappedStatement.class, Object.class, RowBounds.class, ResultHandler.class}),
})
@SuppressWarnings("all")
public class FeatureSearchMyBatisQueryInterceptor extends FeatureSearchThreadLocal implements Interceptor {

    private final Logger log = LoggerFactory.getLogger(getClass());

    @Override
    public Object intercept(Invocation invocation) throws Throwable {
        Object[] args = invocation.getArgs();
        MappedStatement ms = (MappedStatement) args[0];
        Object parameter = args[1];
        RowBounds rowBounds = (RowBounds) args[2];
        ResultHandler resultHandler = (ResultHandler) args[3];
        Executor executor = (Executor) invocation.getTarget();
        CacheKey cacheKey;
        BoundSql boundSql;
        //由于逻辑关系，只会进入一次
        if (args.length == 4) {
            //4 个参数时
            boundSql = ms.getBoundSql(parameter);
            cacheKey = executor.createCacheKey(ms, parameter, rowBounds, boundSql);
        } else {
            //6 个参数时
            cacheKey = (CacheKey) args[4];
            boundSql = (BoundSql) args[5];
        }

        // 获取拦截方法的全路径名
        String id = ms.getId();
        // 获取 Mapper 类文件
        Class<?> clazz = Class.forName(StringUtils.substring(id, 0, StringUtils.lastIndexOf(id, ".")));
        // 拦截的方法名称
        String methodName = StringUtils.substringAfterLast(id, ".");
        for (Method method : clazz.getMethods()) {
            if (method.isAnnotationPresent(RequireComplexQuery.class) && StringUtils.equals(methodName, method.getName())) {
                String data = super.getData();
                if (StringUtils.isNotBlank(data)) {
                    String sql = assembleStatement(boundSql.getSql(), data);
                    // 将sql注入boundSql
                    ReflectUtil.setFieldValue(boundSql, "sql", sql);
                }
            }
        }
        return executor.query(ms, parameter, rowBounds, resultHandler, cacheKey, boundSql);
    }

    @Override
    public Object plugin(Object target) {
        return Interceptor.super.plugin(target);
    }

    @Override
    public void setProperties(Properties properties) {
        Interceptor.super.setProperties(properties);
    }

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private static final String ALIAS = "dataperm";

    /**
     * sql组装
     *
     * @param origin 拦截到的原始sql
     * @return
     */
    private String assembleStatement(String origin, String data) {
        String featureSearchParamJson = null;
        try {
            Map<String, Object> map = OBJECT_MAPPER.readValue(data, Map.class);
            Object featureSearch = map.get("featureSearch");
            if (Objects.isNull(featureSearch)) {
                return origin;
            }
            featureSearchParamJson = OBJECT_MAPPER.writeValueAsString(featureSearch);
        } catch (Exception e) {
            log.error("高级查询失败: {}", e.getMessage(), e);
        }
        if (StringUtils.isBlank(featureSearchParamJson)) {
            return origin;
        }
        return "SELECT * FROM (" + origin + " ) AS " + ALIAS + " WHERE " + assembleStatementWhere(featureSearchParamJson);
    }

    /**
     * where 条件拼装
     *
     * @param data 条件数据
     * @return
     */
    private String assembleStatementWhere(String featureSearchParamJson) {
        StringBuilder returnStatement = new StringBuilder();
        try {
            jsonConvertSql(featureSearchParamJson, returnStatement);
        } catch (IOException e) {
            e.printStackTrace();
            log.error("JSON 转换失败");
        }
        return returnStatement.toString();
    }

    /**
     * json 转换 sql
     *
     * @param json            json
     * @param returnStatement sql
     * @throws IOException
     */
    private void jsonConvertSql(String json, StringBuilder returnStatement) throws IOException {
        if (StringUtils.isBlank(json)) {
            return;
        }
        List<Map<String, Object>> groupList = OBJECT_MAPPER.readValue(json, List.class);
        for (int i = 0; i < groupList.size(); i++) {
            Object group = groupList.get(i);

            String valueAsString = OBJECT_MAPPER.writeValueAsString(group);
            Map<String, Object> groupJsonMap = OBJECT_MAPPER.readValue(valueAsString, Map.class);

            /* 字段 */
            String column = "";
            Object columnObject = groupJsonMap.get("column");
            if (!Objects.isNull(columnObject)) {
                String attrShowCode = Optional.of(columnObject).orElse("").toString();
                column = FieldUtil.humpToUnderline(attrShowCode);
            }
            /* 操作符 */
            String operator = "";
            Object operatorObject = groupJsonMap.get("operator");
            if (!Objects.isNull(operatorObject)) {
                operator = Optional.of(operatorObject).orElse("").toString();
            }
            /* 输入值1 */
            String inputValue1Str = "";
            Object inputValue1Obj = groupJsonMap.get("inputValue1");
            List<String> inputValue1List = null;
            if (inputValue1Obj instanceof String || inputValue1Obj instanceof Number) {
                inputValue1Str = Optional.of(inputValue1Obj).orElse("").toString();
            }
            if (inputValue1Obj instanceof List) {
                String writtenValueAsString = OBJECT_MAPPER.writeValueAsString(inputValue1Obj);
                inputValue1List = OBJECT_MAPPER.readValue(writtenValueAsString, List.class);
            }
            /* 输入值2 */
            String inputValue2 = "";
            Object inputValue2Object = groupJsonMap.get("inputValue2");
            if (!Objects.isNull(inputValue2Object)) {
                inputValue2 = Optional.of(inputValue2Object).orElse("").toString();
            }
            /* 组连接符 */
            String associationCondition = "";
            Object associationConditionObject = groupJsonMap.get("associationCondition");
            if (!Objects.isNull(associationConditionObject)) {
                associationCondition = Optional.of(associationConditionObject).orElse("").toString();
            }
            /* 嵌套组 */
            Object data = groupJsonMap.get("data");

            returnStatement.append(" (");
            if (!Objects.isNull(data)) {
                json = OBJECT_MAPPER.writeValueAsString(data);
                jsonConvertSql(json, returnStatement);
            } else {
                append(returnStatement, column, operator, inputValue1Str, inputValue1List, inputValue2);
            }
            returnStatement.append(") ");

            if (i != groupList.size() - 1) {
                returnStatement.append(associationCondition);
            }
        }
    }

    /**
     * 追加 where 条件
     *
     * @param returnStr       拼接完成 where 条件
     * @param column          字段
     * @param operator        操作符
     * @param inputValue1Str  value1-字符串
     * @param inputValue1List value1-集合
     * @param inputValue2     value2-区间
     */
    private void append(StringBuilder returnStr, String column, String operator, String inputValue1Str, List<String> inputValue1List, String inputValue2) {
        if (StringUtils.isNotBlank(column) && StringUtils.isNotBlank(operator)
                && (StringUtils.isNotBlank(inputValue1Str) || CollectionUtils.isNotEmpty(inputValue1List))) {
            if (CollectionUtils.isNotEmpty(inputValue1List)) {
                inputValue1Str = String.join("','", inputValue1List);
                if (StringUtils.containsIgnoreCase(operator, "LIKE")) {
                    returnStr.append(" (");
                    for (int j = 0; j < inputValue1List.size(); j++) {
                        String item = inputValue1List.get(j);
                        returnStr.append(ALIAS).append(".").append(column).append(" ").append(operator);
                        returnStr.append(" '%");
                        returnStr.append(item);
                        returnStr.append("%' ");
                        if (j < inputValue1List.size() - 1) {
                            returnStr.append(" or ");
                        }
                    }
                    returnStr.append(") ");
                } else if (StringUtils.containsIgnoreCase(operator, "!=")) {
                    returnStr.append(ALIAS).append(".").append(column);
                    returnStr.append(" not in ('").append(inputValue1Str).append("') ");
                } else if (StringUtils.containsIgnoreCase(operator, "=")) {
                    returnStr.append(ALIAS).append(".").append(column);
                    returnStr.append(" in ('").append(inputValue1Str).append("') ");
                }
            } else {
                returnStr.append(ALIAS).append(".").append(column).append(" ");
                if (StringUtils.containsIgnoreCase(operator, "LIKE")) {
                    returnStr.append(operator);
                    returnStr.append(" '%");
                    returnStr.append(inputValue1Str);
                    returnStr.append("%' ");
                } else if (StringUtils.containsIgnoreCase(operator, "BETWEEN")) {
                    if (StringUtils.isNotBlank(inputValue2)) {
                        returnStr.append(operator);
                        returnStr.append(" '").append(inputValue1Str).append("' ");
                        returnStr.append(" and ");
                        returnStr.append(" '").append(inputValue2).append("' ");
                    }
                } else if (StringUtils.containsIgnoreCase(operator, "is")) {
                    returnStr.append(operator).append(" ").append(inputValue1Str);
                } else {
                    returnStr.append(operator).append(" '").append(inputValue1Str).append("' ");
                }
            }
        }
    }


}
