package cn.axuu.featuresearch.util;

/**
 * 字段名与 Java 属性名转换工具类（驼峰与下划线互转）。
 */
public final class FieldUtil {

    private FieldUtil() {
    }

    /**
     * 驼峰命名转下划线小写。
     * <p>
     * 示例：{@code customerName -> customer_name}、{@code OrderAmount -> order_amount}、
     * {@code userID -> user_id}、{@code order_no -> order_no}。
     */
    public static String humpToUnderline(String str) {
        if (str == null || str.isEmpty()) {
            return str;
        }
        StringBuilder sb = new StringBuilder(str.length() + 4);
        int len = str.length();
        for (int i = 0; i < len; i++) {
            char c = str.charAt(i);
            if (Character.isUpperCase(c)) {
                boolean hasPrev = i > 0;
                boolean prevIsLowerOrDigit = hasPrev && (Character.isLowerCase(str.charAt(i - 1)) || Character.isDigit(str.charAt(i - 1)));
                boolean prevIsUpper = hasPrev && Character.isUpperCase(str.charAt(i - 1));
                boolean nextIsLower = (i + 1 < len) && Character.isLowerCase(str.charAt(i + 1));
                boolean prevIsUnderscore = hasPrev && str.charAt(i - 1) == '_';
                if (!prevIsUnderscore && (prevIsLowerOrDigit || (prevIsUpper && nextIsLower))) {
                    sb.append('_');
                }
                sb.append(Character.toLowerCase(c));
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    /**
     * 下划线命名转小驼峰。
     * <p>
     * 示例：{@code customer_name -> customerName}、{@code order_no -> orderNo}。
     * 采用逐字符遍历而非正则替换，避免特殊字符触发正则异常。
     */
    public static String underlineToHump(String str) {
        if (str == null || str.isEmpty()) {
            return str;
        }
        StringBuilder sb = new StringBuilder(str.length());
        boolean upperNext = false;
        for (int i = 0; i < str.length(); i++) {
            char c = str.charAt(i);
            if (c == '_') {
                if (sb.length() > 0) {
                    upperNext = true;
                }
            } else if (upperNext) {
                sb.append(Character.toUpperCase(c));
                upperNext = false;
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }
}
