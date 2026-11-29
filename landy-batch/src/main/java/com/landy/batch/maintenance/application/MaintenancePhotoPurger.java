package com.landy.batch.maintenance.application;

/** 정리 배치가 비공개 저장소에서 사진 객체를 지우는 출력 포트다. 업로드·조회 URL 발급은 core 저장소 포트가 맡는다. */
public interface MaintenancePhotoPurger {

    /** 서버가 생성한 이 키에 해당하는 모든 객체 버전과 삭제 마커를 제거한다. */
    void purge(String key);
}
