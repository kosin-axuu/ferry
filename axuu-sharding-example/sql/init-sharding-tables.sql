-- ============================================================================
-- axuu-sharding-example 建表脚本（PostgreSQL，2 库 × 10 表 contract_ocr_00..09）
-- 分别在 complex_shard_0 与 complex_shard_1 中执行
-- ============================================================================

DO $$
DECLARE
    i INT;
    tbl TEXT;
BEGIN
    FOR i IN 0..9 LOOP
        tbl := 'contract_ocr_' || lpad(i::text, 2, '0');
        EXECUTE format($ddl$
            CREATE TABLE IF NOT EXISTS %I (
                id            bigint       NOT NULL PRIMARY KEY,
                contract_code varchar(128) NOT NULL,
                name          varchar(255),
                "value"       varchar(512),
                file_id       varchar(128) NOT NULL,
                contract_date varchar(32),
                created_ts    timestamp    NOT NULL DEFAULT CURRENT_TIMESTAMP
            )
        $ddl$, tbl);
        EXECUTE format('CREATE INDEX IF NOT EXISTS %I ON %I (file_id)', 'idx_' || tbl || '_file_id', tbl);
    END LOOP;
END $$;
