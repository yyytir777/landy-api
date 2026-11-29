package com.landy.admin.domain.type;

/**
 * 집수리 요청 사진의 업로드·정리 상태다. {@code maintenance_request_photos.status} 저장값이다.
 *
 * <p>관리자는 READY만 열람하지만 상태와 무관하게 행을 읽으므로 모든 상수를 core와 같게 둔다.
 */
public enum AdminMaintenancePhotoStatus {
    UPLOADING,
    READY,
    PURGE_PENDING,
    PURGED
}
