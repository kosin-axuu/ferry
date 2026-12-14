-- 示例业务表：平台订单列表（供演示普通搜索 + 无限递归高级搜索）
CREATE TABLE IF NOT EXISTS demo_order (
    id            INT PRIMARY KEY,
    order_no      VARCHAR(32)    NOT NULL,
    customer_name VARCHAR(128)   NOT NULL,
    region        VARCHAR(32)    NOT NULL,
    category      VARCHAR(32)    NOT NULL,
    status        VARCHAR(32)    NOT NULL,
    total_amount  DECIMAL(12, 2) NOT NULL,
    quantity      INT            NOT NULL,
    created_at    VARCHAR(32)    NOT NULL,
    remark        VARCHAR(255)
);
