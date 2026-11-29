-- 기본 건물 개념 제거의 contract 단계: V29(expand)가 DEFAULT를 깔아 롤링 공존을 보장했고,
-- is_default를 읽고 쓰는 구버전 서버가 모두 내려간 뒤에만 컬럼·인덱스를 실제로 제거한다.
-- 세입자가 없으면 어떤 건물이든 삭제할 수 있게 하고,
-- "유저당 활성 건물 최소 1개"는 서비스의 마지막 건물 삭제 금지 검증으로 보장한다.
-- propertyId 미지정 임차인·호실 생성의 fallback은 기본 건물 → 가장 오래된 활성 건물로 대체된다.

DROP INDEX IF EXISTS properties_user_default_unique;

ALTER TABLE properties DROP COLUMN IF EXISTS is_default;
