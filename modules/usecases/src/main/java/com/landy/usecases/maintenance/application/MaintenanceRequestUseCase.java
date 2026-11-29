package com.landy.usecases.maintenance.application;

import com.landy.usecases.maintenance.application.dto.MaintenanceComparisonResponse;
import com.landy.usecases.maintenance.application.dto.MaintenanceDraftCommand;
import com.landy.usecases.maintenance.application.dto.MaintenanceQuoteDetail;
import com.landy.usecases.maintenance.application.dto.MaintenanceRequestDetail;
import com.landy.usecases.maintenance.application.dto.MaintenanceRequestListResponse;

/** 본인 유지보수 요청의 작성·제출·조회·마감을 제공하는 공개 계약이다. 정기 만료는 별도 배치가 담당한다. */
public interface MaintenanceRequestUseCase {

    /**
     * 초안 작성자의 활성 상태와 건물 소유권을 확인하는 저장 작업을 하나의 트랜잭션으로 실행한다.
     */
    Long create(Long userId, MaintenanceDraftCommand command);

    /**
     * 본인 초안의 내용 교체와 연결 건물 검증을 같은 쓰기 트랜잭션에서 수행한다.
     */
    void replace(Long userId, Long requestId, MaintenanceDraftCommand command);

    /**
     * 본인 초안의 제출과 업체별 견적 생성을 한 번에 반영한다.
     */
    void submit(Long userId, Long requestId);

    /**
     * 본인 초안 삭제와 첨부 사진의 삭제 대기 기록을 함께 커밋한다.
     */
    void delete(Long userId, Long requestId);

    /**
     * 본인 요청의 수동 마감과 미응답 견적 종료를 같은 트랜잭션에서 처리한다.
     */
    void close(Long userId, Long requestId);

    /**
     * 본인 요청·견적·사진을 같은 DB 스냅샷으로 읽어 상세 응답을 반환한다.
     */
    MaintenanceRequestDetail detail(Long userId, Long requestId);

    /**
     * 본인 요청과 업체별 견적 비교 정보를 같은 읽기 스냅샷에서 조립한다.
     */
    MaintenanceComparisonResponse comparison(Long userId, Long requestId);

    /**
     * 견적이 속한 요청의 소유권을 확인하고 현재 상태를 반영한 견적 상세를 반환한다.
     */
    MaintenanceQuoteDetail quote(Long userId, Long quoteId);

    /**
     * 본인 요청 목록과 각 견적 집계를 같은 읽기 스냅샷에서 조회한다.
     */
    MaintenanceRequestListResponse list(Long userId, int page, int size);
}
