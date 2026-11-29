-- Pro entitlement가 있는 실제 스토어 구독은 판매 목록(catalog)에서 빠져도 혜택 근거로 유지한다.
-- 이미 저장한 구독은 구매 당시의 SKU·plan을 그대로 두고, 한 번도 등록된 적 없는 상품만 두 값을 비워 저장한다.
ALTER TABLE store_subscriptions ALTER COLUMN product_identifier DROP NOT NULL;
ALTER TABLE store_subscriptions ALTER COLUMN plan DROP NOT NULL;
