package com.landy.admin.implementation;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.admin.application.readmodel.AdminUserAccountState;
import com.landy.admin.application.readmodel.AdminUserFcmTokenRow;
import com.landy.admin.domain.entity.AdminUserAccount;
import com.landy.admin.domain.type.AdminOAuthProvider;
import com.landy.admin.domain.type.AdminPlatform;
import com.landy.admin.domain.type.AdminUserStatus;
import com.landy.admin.domain.type.UserRole;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.persistence.AdminUserAccountRepository;
import com.landy.admin.infra.persistence.AdminUserFcmTokenQueryRepository;

@Component
@RequiredArgsConstructor
public class AdminUserReader {

    private static final Sort USER_SORT = Sort.by(Sort.Direction.DESC, "userId");

    private final AdminUserAccountRepository adminUserAccountRepository;
    private final AdminUserFcmTokenQueryRepository adminUserFcmTokenQueryRepository;

    /** 사용자 목록의 크기를 제한하고 허용된 ID·가입 시각 정렬과 안정적인 고유키 순서를 적용한다. */
    public Pageable normalizePage(Pageable pageable) {
        return AdminPageSort.normalize(pageable, USER_SORT, Set.of("userId", "createdAt"));
    }

    /** 운영 대상 사용자를 조회하고 삭제되었거나 없는 계정을 사용자 없음 오류로 처리한다. */
    public AdminUserAccount requireActive(Long userId) {
        return adminUserAccountRepository
                .findByUserIdAndDeletedAtIsNull(userId)
                .orElseThrow(() -> AdminException.of(AdminErrorCode.USER_NOT_FOUND));
    }

    /** 관리자 GET 상세·보존 내역의 대상만 확보한다. 인증과 변경 작업은 requireActive를 계속 사용한다. */
    public AdminUserAccount requireReadable(Long userId) {
        return adminUserAccountRepository
                .findByUserId(userId)
                .orElseThrow(() -> AdminException.of(AdminErrorCode.USER_NOT_FOUND));
    }

    /** 소유 데이터 목록을 조회하기 전에 사용자 존재를 확인해 없는 사용자와 빈 목록을 구분한다. */
    public void requireActiveExists(Long userId) {
        if (!existsActive(userId)) throw AdminException.of(AdminErrorCode.USER_NOT_FOUND);
    }

    /** 엔티티를 로딩하지 않고 삭제되지 않은 사용자 존재 여부를 확인한다. */
    public boolean existsActive(Long userId) {
        return adminUserAccountRepository.existsByUserIdAndDeletedAtIsNull(userId);
    }

    /** 목록의 계정 상태 범위 안에서 이메일·전화번호와 정확 ID를 기존 가입 조건과 함께 검색한다. */
    public Page<AdminUserAccount> findUsers(
            Long userId,
            String keyword,
            AdminOAuthProvider provider,
            AdminUserStatus status,
            UserRole role,
            AdminUserAccountState accountState,
            Pageable pageable) {
        Boolean withdrawn = switch (accountState) {
            case ACTIVE -> false;
            case WITHDRAWN -> true;
            case ALL -> null;
        };
        return adminUserAccountRepository.findAllBySearchFilter(
                userId,
                AdminSearchTerms.textPattern(keyword),
                AdminSearchTerms.phonePattern(keyword),
                AdminSearchTerms.exactId(keyword),
                provider,
                status,
                role,
                withdrawn,
                pageable);
    }

    public Page<AdminUserFcmTokenRow> findTokens(
            Long userId, Long fcmTokenId, AdminPlatform platform, Boolean subscribed, Pageable pageable) {
        return adminUserFcmTokenQueryRepository.findActiveByUserId(userId, fcmTokenId, platform, subscribed, pageable);
    }

    /** 현재 사용자 페이지에 등록된 토큰의 OS를 일괄 조회한다. 실제 사용 중인 기기 여부는 추론하지 않는다. */
    public Map<Long, List<AdminPlatform>> findFcmPlatforms(List<Long> userIds) {
        return adminUserFcmTokenQueryRepository.findActivePlatformsByUserIds(userIds);
    }

    /** 건물 목록의 소유자 표시를 위해 삭제되지 않은 사용자들의 이메일을 ID로 묶는다. 대상이 없으면 조회하지 않는다. */
    public Map<Long, String> findEmails(List<Long> userIds) {
        if (userIds.isEmpty()) return Map.of();
        List<AdminUserAccountRepository.UserEmail> ownerEmails =
                adminUserAccountRepository.findEmailsByUserIdIn(userIds);
        return ownerEmails.stream()
                .collect(Collectors.toUnmodifiableMap(
                        AdminUserAccountRepository.UserEmail::getUserId,
                        AdminUserAccountRepository.UserEmail::getEmail));
    }
}
