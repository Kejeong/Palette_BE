-- 재고 정합성 확인. 구매자는 load-{run}-{번호}@test.com 형식만 센다 (run=stock-try는 run=stock에 섞이지 않는다)
-- 사용법: docker exec -i palette-postgres psql -U palette -d palette -v run=stock -v stock=100 -v option=1460 -f - < check.sql
--   run: prepare.py의 RUN_ID, stock: 시작 재고, option: 대상 옵션 id

WITH buyers AS (
    SELECT id FROM member.member WHERE email ~ ('^load-' || :'run' || '-[0-9]+@test\.com$')
), orders AS (
    SELECT o.id FROM market.market_order o JOIN buyers b ON b.id = o.buyer_id
), sold AS (
    SELECT COALESCE(sum(i.quantity), 0) AS qty, count(*) AS items
    FROM market.market_order_item i JOIN orders o ON o.id = i.order_id WHERE i.option_id = :option
), hist AS (
    SELECT count(*) AS cnt, COALESCE(sum(-change_qty), 0) AS qty
    FROM market.stock_history h JOIN orders o ON o.id = h.order_id
    WHERE h.option_id = :option AND h.change_type = 'ORDER_DEDUCT'
), cpn AS (
    SELECT count(*) AS cnt FROM market.coupon_usage u JOIN orders o ON o.id = u.order_id WHERE u.status = 'RESERVED'
), cur AS (
    SELECT stock FROM market.option_stock WHERE option_id = :option
)
SELECT '성공한 주문 수'                       AS 항목, (SELECT count(*) FROM orders)::text AS 값, '기대: ' || :stock AS 기대
UNION ALL SELECT '주문으로 판매된 수량',        (SELECT qty FROM sold)::text,                      '기대: ' || :stock
UNION ALL SELECT '현재 재고',                  (SELECT stock FROM cur)::text,                     '기대: 0'
UNION ALL SELECT '차감 이력 건수',              (SELECT cnt FROM hist)::text,                      '기대: ' || :stock
UNION ALL SELECT '이력의 차감 수량 합',          (SELECT qty FROM hist)::text,                      '기대: ' || :stock
UNION ALL SELECT '쿠폰 예약 기록 수',          (SELECT cnt FROM cpn)::text,                       '기대: 쿠폰 사용 시 주문 수와 같음'
UNION ALL SELECT '재고가 음수인 옵션 수',        (SELECT count(*) FROM market.option_stock WHERE stock < 0)::text, '기대: 0'
UNION ALL SELECT '재고 합계 검증(시작-판매=현재)', CASE WHEN :stock - (SELECT qty FROM sold) = (SELECT stock FROM cur) THEN 'OK' ELSE 'FAIL' END, '기대: OK'
UNION ALL SELECT '판매 수량 = 이력 수량',        CASE WHEN (SELECT qty FROM sold) = (SELECT qty FROM hist) THEN 'OK' ELSE 'FAIL' END, '기대: OK';
