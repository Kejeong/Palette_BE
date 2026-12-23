-- 측정이 만든 주문·이력을 지우고 대상 옵션 재고를 되돌린다. 로컬 전용.
-- 지우는 대상은 구매자가 load-{run}-{번호}@test.com 인 주문이고 (같은 형식의 다른 데이터도 함께 지워진다), 회원·장바구니는 남긴다.
-- 사용법: docker exec -i palette-postgres psql -U palette -d palette -v run=stock -v stock=100 -v option=1460 -f - < cleanup.sql
BEGIN;

CREATE TEMP TABLE target_orders ON COMMIT DROP AS
SELECT o.id FROM market.market_order o
JOIN member.member m ON m.id = o.buyer_id
WHERE m.email ~ ('^load-' || :'run' || '-[0-9]+@test\.com$');

DELETE FROM market.coupon_usage WHERE order_id IN (SELECT id FROM target_orders);
DELETE FROM market.stock_history WHERE order_id IN (SELECT id FROM target_orders);
DELETE FROM market.order_status_history WHERE order_id IN (SELECT id FROM target_orders);
DELETE FROM market.market_order_item WHERE order_id IN (SELECT id FROM target_orders);
DELETE FROM market.market_order WHERE id IN (SELECT id FROM target_orders);

-- 측정용 쿠폰(prepare.py의 COUPON_MODE가 만든 k6-{run}-shared, k6-{run}-{번호})도 지운다
CREATE TEMP TABLE target_coupons ON COMMIT DROP AS
SELECT id FROM market.coupon WHERE name ~ ('^k6-' || :'run' || '-(shared|[0-9]+)$');
DELETE FROM market.coupon_usage WHERE coupon_id IN (SELECT id FROM target_coupons);
DELETE FROM market.cart_coupon_tier WHERE coupon_id IN (SELECT id FROM target_coupons);
DELETE FROM market.coupon WHERE id IN (SELECT id FROM target_coupons);

UPDATE market.option_stock SET stock = :stock WHERE option_id = :option;

COMMIT;
