-- 기본 건물 개념 제거의 expand 단계. 이 버전의 서버는 is_default를 더 이상 매핑하지 않아
-- INSERT가 컬럼을 생략하므로, NOT NULL(V11) 컬럼에 DEFAULT를 깔아 롤링 배포 중
-- is_default를 읽고 쓰는 구버전 서버와 공존한다. 컬럼·인덱스의 실제 제거는
-- 구버전 서버가 모두 내려간 뒤의 contract 단계(V31)가 수행한다.

ALTER TABLE properties ALTER COLUMN is_default SET DEFAULT false;
