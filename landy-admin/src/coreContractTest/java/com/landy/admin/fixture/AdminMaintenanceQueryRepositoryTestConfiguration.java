package com.landy.admin.fixture;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

import com.landy.admin.infra.persistence.AdminMaintenanceOwnerQueryRepository;
import com.landy.admin.infra.persistence.AdminMaintenancePhotoRepository;
import com.landy.admin.infra.persistence.AdminMaintenanceQuoteCorrectionRepository;
import com.landy.admin.infra.persistence.AdminMaintenanceQuoteOperationRepository;
import com.landy.admin.infra.persistence.AdminMaintenanceRequestOperationRepository;
import com.landy.admin.infra.persistence.AdminMaintenanceRequestQueryRepository;
import com.landy.admin.infra.persistence.AdminMaintenanceVendorContactQueryRepository;

/**
 * 사용자 경로와 관리자 집수리를 함께 띄우는 데이터 계약 테스트에 관리자 집수리 저장소와 소유자 활성 확인 저장소만 등록한다. 관리자
 * 엔티티 매핑은 각 테스트가 {@code com.landy.admin.domain.entity}를 함께 스캔해 등록한다.
 */
@TestConfiguration(proxyBeanMethods = false)
@EnableJpaRepositories(
        basePackageClasses = AdminMaintenanceRequestQueryRepository.class,
        includeFilters =
                @ComponentScan.Filter(
                        type = FilterType.ASSIGNABLE_TYPE,
                        classes = {
                            AdminMaintenanceRequestQueryRepository.class,
                            AdminMaintenanceQuoteCorrectionRepository.class,
                            AdminMaintenanceRequestOperationRepository.class,
                            AdminMaintenanceQuoteOperationRepository.class,
                            AdminMaintenanceVendorContactQueryRepository.class,
                            AdminMaintenancePhotoRepository.class,
                            AdminMaintenanceOwnerQueryRepository.class
                        }))
public class AdminMaintenanceQueryRepositoryTestConfiguration {}
