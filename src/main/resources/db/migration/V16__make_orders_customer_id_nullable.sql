-- 주문을 만들 때 고객 행을 더 이상 생성하지 않는다 (이슈 #229).
-- 고객 행이 없는 이메일의 주문은 customer_id가 비므로 NULL을 허용한다.
-- 기존 값과 외래키(fk_orders_customer), 인덱스는 그대로 둔다.
ALTER TABLE orders
    MODIFY customer_id BIGINT NULL;
