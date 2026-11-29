package com.landy.core.maintenance.application;

import java.time.Instant;
import java.util.Map;

import com.landy.usecases.maintenance.application.dto.MaintenancePhotoViewResponse;

/** 비공개 저장소의 접근 권한을 서버가 생성한 변경 불가능한 키 하나로 제한한다. */
public interface MaintenancePhotoStorage {

    record UploadDescriptor(String url, Map<String, String> headers, Instant expiresAt) {

        public UploadDescriptor {
            headers = Map.copyOf(headers);
        }
    }

    record VerifiedPhoto(String versionId) {}

    /** 정확한 파일 형식과 크기를 서명에 포함해 최대 5분 동안 한 번만 성공할 수 있는 조건부 PUT URL을 발급한다. */
    UploadDescriptor issueUpload(String key, String contentType, long sizeBytes);

    /** 업로드된 파일의 크기와 Content-Type을 HEAD로 확인한다. 파일 본문은 읽지 않는다. */
    VerifiedPhoto verify(String key, String contentType, long sizeBytes);

    class MissingPhotoException extends RuntimeException {}

    class InvalidPhotoException extends RuntimeException {}

    MaintenancePhotoViewResponse view(String key, String versionId);
}
