-- 원본 위경도를 직접 수정해도 다음 지도 조회에 반영되는 읽기 전용 공간 좌표다.
-- 누락·범위 밖·NaN/Infinity는 원본을 보존한 채 지도 검색에서 제외한다.
-- merc_x·merc_y는 클러스터 격자용 Web Mercator(EPSG:3857) 미터 좌표다. 요청마다 행별 투영을 반복하지 않도록
-- 저장하며, 위도는 투영 가능한 ±85.05112878도로 제한한다. 조회는 round(merc / 격자 한 변)으로 칸 번호를 얻는다.
ALTER TABLE maintenance_vendors
    ADD COLUMN location geometry(Point, 4326)
    GENERATED ALWAYS AS (
        CASE WHEN latitude BETWEEN -90 AND 90 AND longitude BETWEEN -180 AND 180
            THEN ST_SetSRID(ST_MakePoint(longitude, latitude), 4326)
            ELSE NULL
        END
    ) STORED,
    ADD COLUMN merc_x DOUBLE PRECISION GENERATED ALWAYS AS (6378137.0 * radians(longitude)) STORED,
    ADD COLUMN merc_y DOUBLE PRECISION GENERATED ALWAYS AS (
        6378137.0 * ln(tan(pi() / 4 + radians(least(85.05112878, greatest(-85.05112878, latitude))) / 2))
    ) STORED;
