-- 初始化 10 条示例订单数据
DELETE FROM demo_order;
INSERT INTO demo_order (id, order_no, customer_name, region, category, status, total_amount, quantity, created_at, remark) VALUES
(1,  'ORD-20260101', '星辰科技有限公司', '华东', 'SAAS',     'PAID',      1800.00, 3,  '2026-01-10', '重点大客户'),
(2,  'ORD-20260102', '远航国际贸易',     '华东', 'HARDWARE', 'PAID',      420.00,  2,  '2026-01-15', NULL),
(3,  'ORD-20260103', '云帆智能科技',     '华南', 'SAAS',     'SHIPPED',   960.00,  5,  '2026-02-01', '续费订单'),
(4,  'ORD-20260104', '晨曦跨境物流',     '华北', 'SERVICE',  'CANCELLED', 1500.00, 1,  '2026-02-12', '客户主动取消'),
(5,  'ORD-20260105', '极光数据科技',     '华东', 'SAAS',     'SHIPPED',   3200.00, 8,  '2026-02-20', '年度企业版'),
(6,  'ORD-20260106', '蓝海医疗器械',     '西南', 'HARDWARE', 'PAID',      680.00,  4,  '2026-03-05', NULL),
(7,  'ORD-20260107', '华盛新能源科技',   '华南', 'SERVICE',  'PAID',      2450.00, 6,  '2026-03-18', '含实施服务'),
(8,  'ORD-20260108', '鼎盛精密制造',     '华北', 'HARDWARE', 'PENDING',   1100.00, 2,  '2026-04-02', NULL),
(9,  'ORD-20260109', '天枢云计算科技',   '华东', 'SAAS',     'PAID',      5200.00, 12, '2026-04-11', '旗舰集群包'),
(10, 'ORD-20260110', '明远供应链管理',   '华南', 'SERVICE',  'SHIPPED',   310.00,  1,  '2026-04-20', '标准咨询');

-- 初始化三张元数据表：1 个表单配置 + 9 个字段配置 + 2 条预设搜索配置记录
DELETE FROM axuu_config_record;
DELETE FROM axuu_form_field_config;
DELETE FROM axuu_form_config;

INSERT INTO axuu_form_config (code, name, database_name, table_name, enabled, remark)
VALUES ('demo_order', '订单列表', 'axuu_featuresearch_demo', 'demo_order', 1, '订单列表页面高级搜索表单配置');

INSERT INTO axuu_form_field_config (main_id, attr_show_code, attr_code, attr_name, catelog, data_type, operators, sort_order, enabled) VALUES
((SELECT id FROM axuu_form_config WHERE code = 'demo_order'), 'orderNo',      'order_no',      '订单编号', 1, 'TEXT',   '=,!=,LIKE,LEFT LIKE,RIGHT LIKE,IN', 1, 1),
((SELECT id FROM axuu_form_config WHERE code = 'demo_order'), 'customerName', 'customer_name', '客户名称', 1, 'TEXT',   '=,!=,LIKE,NOT LIKE',                2, 1),
((SELECT id FROM axuu_form_config WHERE code = 'demo_order'), 'region',       'region',        '所属大区', 1, 'ENUM',   '=,!=,IN,NOT IN',                    3, 1),
((SELECT id FROM axuu_form_config WHERE code = 'demo_order'), 'category',     'category',      '业务分类', 1, 'ENUM',   '=,!=,IN,NOT IN',                    4, 1),
((SELECT id FROM axuu_form_config WHERE code = 'demo_order'), 'status',       'status',        '订单状态', 1, 'ENUM',   '=,!=,IN,NOT IN',                    5, 1),
((SELECT id FROM axuu_form_config WHERE code = 'demo_order'), 'totalAmount',  'total_amount',  '订单金额', 1, 'NUMBER', '=,!=,>,>=,<,<=,BETWEEN',            6, 1),
((SELECT id FROM axuu_form_config WHERE code = 'demo_order'), 'quantity',     'quantity',      '采购数量', 1, 'NUMBER', '=,!=,>,>=,<,<=,IN,BETWEEN',         7, 1),
((SELECT id FROM axuu_form_config WHERE code = 'demo_order'), 'createdAt',    'created_at',    '下单日期', 1, 'DATE',   '=,>,>=,<,<=,BETWEEN',               8, 1),
((SELECT id FROM axuu_form_config WHERE code = 'demo_order'), 'remark',       'remark',        '订单备注', 1, 'TEXT',   'LIKE,IS NULL,IS NOT NULL',          9, 1);

INSERT INTO axuu_config_record (main_id, name, catelog, data, is_default, owner) VALUES
((SELECT id FROM axuu_form_config WHERE code = 'demo_order'), '华东高金额科技客户', 1,
 '[{"column":"region","operator":"=","inputValue1":"华东","associationCondition":"AND"},{"column":"totalAmount","operator":">=","inputValue1":1500,"associationCondition":"AND"},{"column":"customerName","operator":"LIKE","inputValue1":"科技"}]',
 1, 'admin'),
((SELECT id FROM axuu_form_config WHERE code = 'demo_order'), '已支付或已发货且有备注', 1,
 '[{"column":"status","operator":"IN","inputValue1":["PAID","SHIPPED"],"associationCondition":"AND"},{"column":"remark","operator":"IS NOT NULL"}]',
 0, 'admin');
