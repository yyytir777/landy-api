-- 위경도 DOUBLE PRECISION 컬럼을 유지하고 지도 클러스터 조회 중에만 공간 함수로 변환한다.
-- DB 서버에 PostGIS가 제공되어야 한다. 설치·생성 권한은 docs/DEPLOY.md를 따른다.
CREATE EXTENSION IF NOT EXISTS postgis;
