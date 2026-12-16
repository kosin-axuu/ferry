-- axuu-featuresearch 高级搜索四张元数据配置表标准 DDL（兼容 MySQL 8+ / H2，不建物理外键，均按 ID 逻辑关联）

-- 1. 表单配置表：定义前端哪些列表/页面开启高级搜索
CREATE TABLE IF NOT EXISTS axuu_form_config (
    id            INT AUTO_INCREMENT PRIMARY KEY,
    code          VARCHAR(64)  NOT NULL UNIQUE,
    name          VARCHAR(128) NOT NULL,
    database_name VARCHAR(64),
    table_name    VARCHAR(128),
    enabled       INT          NOT NULL DEFAULT 1,
    remark        VARCHAR(255)
);

-- 2. 表单字段配置表：定义每个表单可搜索/展示/导出的字段及映射（同时作为防 SQL 注入白名单）
CREATE TABLE IF NOT EXISTS axuu_form_field_config (
    id             INT AUTO_INCREMENT PRIMARY KEY,
    main_id        INT          NOT NULL,
    attr_show_code VARCHAR(64)  NOT NULL,
    attr_code      VARCHAR(64)  NOT NULL,
    attr_name      VARCHAR(128) NOT NULL,
    catelog        INT          NOT NULL DEFAULT 1,
    data_type      VARCHAR(32)  NOT NULL DEFAULT 'TEXT',
    operators      VARCHAR(255) DEFAULT '=,!=,LIKE,IN',
    sort_order     INT          NOT NULL DEFAULT 0,
    enabled        INT          NOT NULL DEFAULT 1
);

CREATE INDEX IF NOT EXISTS idx_axuu_field_main ON axuu_form_field_config (main_id, catelog);

-- 3. 配置记录表：保存用户的常用高级搜索方案（JSON）、表头方案、导出方案
CREATE TABLE IF NOT EXISTS axuu_config_record (
    id         INT AUTO_INCREMENT PRIMARY KEY,
    main_id    INT          NOT NULL,
    name       VARCHAR(128) NOT NULL,
    catelog    INT          NOT NULL DEFAULT 1,
    data       TEXT         NOT NULL,
    is_default INT          NOT NULL DEFAULT 0,
    owner      VARCHAR(64)
);

CREATE INDEX IF NOT EXISTS idx_axuu_record_main ON axuu_config_record (main_id, catelog);

-- 4. 表单字段值选项映射表：维护枚举/字典字段的「实际值 -> 展示汉字」映射（逻辑关联 axuu_form_field_config.id，不建外键）
CREATE TABLE IF NOT EXISTS axuu_form_field_option (
    id           INT AUTO_INCREMENT PRIMARY KEY,
    field_id     INT          NOT NULL,
    option_value VARCHAR(128) NOT NULL,
    option_label VARCHAR(128) NOT NULL,
    sort_order   INT          NOT NULL DEFAULT 0,
    enabled      INT          NOT NULL DEFAULT 1,
    CONSTRAINT uk_axuu_field_opt UNIQUE (field_id, option_value)
);

CREATE INDEX IF NOT EXISTS idx_axuu_opt_field ON axuu_form_field_option (field_id);
