package com.landy.admin.infra.persistence;

import java.util.List;
import java.util.Optional;

import org.springframework.data.repository.Repository;

import com.landy.admin.domain.entity.AdminMaintenancePhoto;

/** 관리자 상세의 사진 목록과 사진 열람 대상 조회다. 첨부·삭제·저장소 정리는 사용자 경로와 배치가 담당한다. */
public interface AdminMaintenancePhotoRepository extends Repository<AdminMaintenancePhoto, Long> {

    /** 상태·삭제 여부와 무관하게 사진 행을 읽는다. 열람 가능 여부는 호출 작업이 판단한다. */
    Optional<AdminMaintenancePhoto> findById(Long photoId);

    /** 요청의 모든 사진을 첨부 순서로 읽는다. 상세는 이 중 삭제되지 않은 첨부 완료 사진만 보여 준다. */
    List<AdminMaintenancePhoto> findByRequestIdOrderByPhotoIdAsc(Long requestId);
}
