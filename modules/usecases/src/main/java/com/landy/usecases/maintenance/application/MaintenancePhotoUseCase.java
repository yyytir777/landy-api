package com.landy.usecases.maintenance.application;

import com.landy.usecases.maintenance.application.dto.MaintenancePhotoResponse;
import com.landy.usecases.maintenance.application.dto.MaintenancePhotoUploadCommand;
import com.landy.usecases.maintenance.application.dto.MaintenancePhotoUploadResponse;
import com.landy.usecases.maintenance.application.dto.MaintenancePhotoViewResponse;

/** 본인 유지보수 사진의 업로드·조회·삭제를 제공하는 공개 계약이다. 저장소 정리는 별도 배치가 담당한다. */
public interface MaintenancePhotoUseCase {

    /**
     * 요청자의 사진 첨부 예약과 업로드 URL 발급을 연결한다. 저장소 호출을 감싸는 전체 DB 트랜잭션은 열지 않는다.
     */
    MaintenancePhotoUploadResponse issueUpload(Long userId, Long requestId, MaintenancePhotoUploadCommand command);

    /**
     * 저장소의 업로드 결과를 확인한 뒤 첨부 완료 상태를 반영한다. 이미 완료된 사진은 같은 결과로 응답한다.
     */
    MaintenancePhotoResponse complete(Long userId, Long requestId, Long photoId);

    /**
     * 소유한 초안의 사진을 삭제 대기로 바꿔 이후 저장소 정리 대상으로 남긴다.
     */
    void delete(Long userId, Long requestId, Long photoId);

    /**
     * 본인 요청에 첨부 완료된 사진만 조회 URL을 발급받게 한다.
     */
    MaintenancePhotoViewResponse viewUrl(Long userId, Long requestId, Long photoId);
}
