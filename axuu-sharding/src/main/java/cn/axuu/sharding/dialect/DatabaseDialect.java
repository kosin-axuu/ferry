package cn.axuu.sharding.dialect;

import java.util.Locale;

/**
 * {@code axuu-sharding} 支持的主流数据库方言枚举。
 * <p>
 * 统一封装 JDBC URL 自动识别、默认驱动类名、标识符转义、分页语句拼装与连通性校验 SQL，
 * 使物理分片直连模板（{@code ShardingPhysicalTemplate}）与连接池初始化可无缝跨库运行。
 */
public enum DatabaseDialect {

    MYSQL("mysql", "com.mysql.cj.jdbc.Driver", "`", "`", "SELECT 1", PaginationStyle.LIMIT_OFFSET),
    MARIADB("mariadb", "org.mariadb.jdbc.Driver", "`", "`", "SELECT 1", PaginationStyle.LIMIT_OFFSET),
    POSTGRESQL("postgresql", "org.postgresql.Driver", "\"", "\"", "SELECT 1", PaginationStyle.LIMIT_OFFSET),
    SQLSERVER("sqlserver", "com.microsoft.sqlserver.jdbc.SQLServerDriver", "[", "]", "SELECT 1", PaginationStyle.OFFSET_FETCH),
    ORACLE("oracle", "oracle.jdbc.OracleDriver", "\"", "\"", "SELECT 1 FROM DUAL", PaginationStyle.OFFSET_FETCH),
    DM("dm", "dm.jdbc.driver.DmDriver", "\"", "\"", "SELECT 1 FROM DUAL", PaginationStyle.LIMIT_OFFSET),
    KINGBASE("kingbase8", "com.kingbase8.Driver", "\"", "\"", "SELECT 1", PaginationStyle.LIMIT_OFFSET),
    OPENGAUSS("opengauss", "org.opengauss.Driver", "\"", "\"", "SELECT 1", PaginationStyle.LIMIT_OFFSET),
    H2("h2", "org.h2.Driver", "\"", "\"", "SELECT 1", PaginationStyle.LIMIT_OFFSET);

    public enum PaginationStyle {
        /** {@code LIMIT <limit> OFFSET <offset>}（MySQL / MariaDB / PostgreSQL / DM / Kingbase / openGauss / H2） */
        LIMIT_OFFSET,
        /** {@code OFFSET <offset> ROWS FETCH NEXT <limit> ROWS ONLY}（SQL Server 2012+ / Oracle 12c+） */
        OFFSET_FETCH
    }

    private final String jdbcSubProtocol;
    private final String defaultDriverClassName;
    private final String quoteStart;
    private final String quoteEnd;
    private final String validationQuery;
    private final PaginationStyle paginationStyle;

    DatabaseDialect(String jdbcSubProtocol,
                    String defaultDriverClassName,
                    String quoteStart,
                    String quoteEnd,
                    String validationQuery,
                    PaginationStyle paginationStyle) {
        this.jdbcSubProtocol = jdbcSubProtocol;
        this.defaultDriverClassName = defaultDriverClassName;
        this.quoteStart = quoteStart;
        this.quoteEnd = quoteEnd;
        this.validationQuery = validationQuery;
        this.paginationStyle = paginationStyle;
    }

    public String getJdbcSubProtocol() {
        return jdbcSubProtocol;
    }

    public String getDefaultDriverClassName() {
        return defaultDriverClassName;
    }

    public String getValidationQuery() {
        return validationQuery;
    }

    public PaginationStyle getPaginationStyle() {
        return paginationStyle;
    }

    /**
     * 按当前数据库方言转义表名或保留字列名（如 {@code order} → MySQL {@code `order`} / PG {@code "order"} / SQLServer {@code [order]}）。
     */
    public String quoteIdentifier(String identifier) {
        if (identifier == null || identifier.trim().isEmpty()) {
            return identifier;
        }
        String trimmed = identifier.trim();
        if (trimmed.startsWith(quoteStart) && trimmed.endsWith(quoteEnd)) {
            return trimmed;
        }
        return quoteStart + trimmed + quoteEnd;
    }

    /**
     * 为已包含 {@code ORDER BY} 的查询语句追加当前方言兼容的分页子句。
     *
     * @param baseSelectSql 基础 SELECT 语句（SQL Server / Oracle 要求必须包含 ORDER BY）
     * @param offset        起始偏移（>= 0）
     * @param limit         返回条数（>= 1）
     */
    public String appendPagination(String baseSelectSql, long offset, int limit) {
        long safeOffset = Math.max(0L, offset);
        int safeLimit = Math.max(1, limit);
        if (paginationStyle == PaginationStyle.OFFSET_FETCH) {
            return baseSelectSql + " OFFSET " + safeOffset + " ROWS FETCH NEXT " + safeLimit + " ROWS ONLY";
        }
        return baseSelectSql + " LIMIT " + safeLimit + " OFFSET " + safeOffset;
    }

    /**
     * 生成参数化分页 SQL 片段（参数顺序：LIMIT_OFFSET 为 {@code limit, offset}；OFFSET_FETCH 为 {@code offset, limit}）。
     */
    public String paginationClause() {
        if (paginationStyle == PaginationStyle.OFFSET_FETCH) {
            return "OFFSET ? ROWS FETCH NEXT ? ROWS ONLY";
        }
        return "LIMIT ? OFFSET ?";
    }

    /**
     * 根据显式配置名或 JDBC URL 自动识别数据库方言。
     */
    public static DatabaseDialect resolve(String explicitName, String jdbcUrl) {
        if (explicitName != null && !explicitName.trim().isEmpty()) {
            String normalized = explicitName.trim().toUpperCase(Locale.ROOT)
                    .replace("-", "")
                    .replace("_", "");
            switch (normalized) {
                case "MYSQL":
                    return MYSQL;
                case "MARIADB":
                    return MARIADB;
                case "PG":
                case "PGSQL":
                case "POSTGRES":
                case "POSTGRESQL":
                    return POSTGRESQL;
                case "MSSQL":
                case "SQLSERVER":
                case "MICROSOFTSQLSERVER":
                    return SQLSERVER;
                case "ORACLE":
                    return ORACLE;
                case "DM":
                case "DAMENG":
                    return DM;
                case "KINGBASE":
                case "KINGBASE8":
                case "KINGBASEES":
                    return KINGBASE;
                case "OPENGAUSS":
                case "GAUSS":
                    return OPENGAUSS;
                case "H2":
                    return H2;
                default:
                    throw new IllegalArgumentException("不支持的数据库类型配置: " + explicitName
                            + "（可选: MYSQL, MARIADB, POSTGRESQL, SQLSERVER, ORACLE, DM, KINGBASE, OPENGAUSS, H2）");
            }
        }
        return detectFromJdbcUrl(jdbcUrl);
    }

    /**
     * 从 JDBC URL 自动识别数据库方言（无法识别时回退为 {@link #MYSQL}）。
     */
    public static DatabaseDialect detectFromJdbcUrl(String jdbcUrl) {
        if (jdbcUrl == null || jdbcUrl.trim().isEmpty()) {
            return MYSQL;
        }
        String lower = jdbcUrl.trim().toLowerCase(Locale.ROOT);
        if (lower.startsWith("jdbc:postgresql:") || lower.startsWith("jdbc:pgsql:")) {
            return POSTGRESQL;
        }
        if (lower.startsWith("jdbc:mysql:")) {
            return MYSQL;
        }
        if (lower.startsWith("jdbc:mariadb:")) {
            return MARIADB;
        }
        if (lower.startsWith("jdbc:sqlserver:") || lower.startsWith("jdbc:microsoft:sqlserver:")) {
            return SQLSERVER;
        }
        if (lower.startsWith("jdbc:oracle:")) {
            return ORACLE;
        }
        if (lower.startsWith("jdbc:dm:")) {
            return DM;
        }
        if (lower.startsWith("jdbc:kingbase")) {
            return KINGBASE;
        }
        if (lower.startsWith("jdbc:opengauss:")) {
            return OPENGAUSS;
        }
        if (lower.startsWith("jdbc:h2:")) {
            return H2;
        }
        return MYSQL;
    }
}
