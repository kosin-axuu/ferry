package cn.axuu.sharding.dialect;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class DatabaseDialectTest {

    @Test
    void detectsAllNineDatabasesFromJdbcUrl() {
        assertEquals(DatabaseDialect.MYSQL, DatabaseDialect.detectFromJdbcUrl("jdbc:mysql://127.0.0.1:3306/app"));
        assertEquals(DatabaseDialect.MARIADB, DatabaseDialect.detectFromJdbcUrl("jdbc:mariadb://127.0.0.1:3306/app"));
        assertEquals(DatabaseDialect.POSTGRESQL, DatabaseDialect.detectFromJdbcUrl("jdbc:postgresql://127.0.0.1:5432/app"));
        assertEquals(DatabaseDialect.SQLSERVER, DatabaseDialect.detectFromJdbcUrl("jdbc:sqlserver://127.0.0.1:1433;databaseName=app"));
        assertEquals(DatabaseDialect.ORACLE, DatabaseDialect.detectFromJdbcUrl("jdbc:oracle:thin:@127.0.0.1:1521/orcl"));
        assertEquals(DatabaseDialect.DM, DatabaseDialect.detectFromJdbcUrl("jdbc:dm://127.0.0.1:5236"));
        assertEquals(DatabaseDialect.KINGBASE, DatabaseDialect.detectFromJdbcUrl("jdbc:kingbase8://127.0.0.1:54321/app"));
        assertEquals(DatabaseDialect.OPENGAUSS, DatabaseDialect.detectFromJdbcUrl("jdbc:opengauss://127.0.0.1:5432/app"));
        assertEquals(DatabaseDialect.H2, DatabaseDialect.detectFromJdbcUrl("jdbc:h2:mem:test"));
    }

    @Test
    void resolvesExplicitAliasesAndQuotesIdentifiers() {
        assertEquals(DatabaseDialect.POSTGRESQL, DatabaseDialect.resolve("pgsql", null));
        assertEquals(DatabaseDialect.SQLSERVER, DatabaseDialect.resolve("mssql", null));
        assertEquals(DatabaseDialect.DM, DatabaseDialect.resolve("dameng", null));
        assertThrows(IllegalArgumentException.class, () -> DatabaseDialect.resolve("unknown_db", null));

        assertEquals("`order`", DatabaseDialect.MYSQL.quoteIdentifier("order"));
        assertEquals("\"order\"", DatabaseDialect.POSTGRESQL.quoteIdentifier("order"));
        assertEquals("[order]", DatabaseDialect.SQLSERVER.quoteIdentifier("order"));
        assertEquals("\"order\"", DatabaseDialect.ORACLE.quoteIdentifier("order"));
    }

    @Test
    void appendsDialectSpecificPagination() {
        String base = "SELECT id FROM statements_00 ORDER BY id ASC";
        assertEquals(base + " LIMIT 20 OFFSET 40",
                DatabaseDialect.MYSQL.appendPagination(base, 40, 20));
        assertEquals(base + " LIMIT 20 OFFSET 40",
                DatabaseDialect.POSTGRESQL.appendPagination(base, 40, 20));
        assertEquals(base + " OFFSET 40 ROWS FETCH NEXT 20 ROWS ONLY",
                DatabaseDialect.SQLSERVER.appendPagination(base, 40, 20));
        assertEquals(base + " OFFSET 40 ROWS FETCH NEXT 20 ROWS ONLY",
                DatabaseDialect.ORACLE.appendPagination(base, 40, 20));
    }
}
