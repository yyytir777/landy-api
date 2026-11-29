package com.landy.admin.infra.persistence;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.landy.admin.domain.entity.AdminPayment;
import com.landy.admin.domain.type.AdminPaymentSource;

/** 관리자 납부 목록·중복 집계·단건 조회와 계약서 등록의 초기 납부 적재, 청구 조건 변경의 당월 납부 확인을 위한 저장소다. */
public interface AdminPaymentRepository extends JpaRepository<AdminPayment, Long> {

    /** 청구월과 실제 납부일은 독립 조건이다. 삭제된 임차인의 보존된 납부도 기존 건물 소속으로 찾을 수 있다. */
    @Query("""
            select p from AdminPayment p
            where p.deletedAt is null
              and (:userId is null or p.userId = :userId)
              and (:tenantId is null or p.tenantId = :tenantId)
              and (:paymentId is null or p.paymentId = :paymentId)
              and (:propertyId is null or exists
                   (select t.tenantId from AdminTenant t where t.tenantId = p.tenantId and t.propertyId = :propertyId))
              and (:source is null or p.paymentSource = :source)
              and (cast(:from as date) is null or p.billingMonth >= :from)
              and (cast(:to as date) is null or p.billingMonth <= :to)
              and (cast(:paidFrom as date) is null or p.paidAt >= :paidFrom)
              and (cast(:paidTo as date) is null or p.paidAt <= :paidTo)
            """)
    Page<AdminPayment> findAllBySearchFilter(
            @Param("userId") Long userId,
            @Param("tenantId") Long tenantId,
            @Param("paymentId") Long paymentId,
            @Param("propertyId") Long propertyId,
            @Param("source") AdminPaymentSource source,
            @Param("from") LocalDate from,
            @Param("to") LocalDate to,
            @Param("paidFrom") LocalDate paidFrom,
            @Param("paidTo") LocalDate paidTo,
            Pageable pageable);

    /** 같은 임차인·청구월의 활성 납부를 묶는다. 총수는 납부 수가 아닌 필터 적용 후의 중복 그룹 수다. */
    @Query(value = """
            select p.tenantId, p.billingMonth, count(p)
            from AdminPayment p
            where p.deletedAt is null
              and (:tenantId is null or p.tenantId = :tenantId)
            group by p.tenantId, p.billingMonth
            having count(p) > 1
            """, countQuery = """
            select count(*) from (
                select p.tenantId as tenantId, p.billingMonth as billingMonth
                from AdminPayment p
                where p.deletedAt is null
                  and (:tenantId is null or p.tenantId = :tenantId)
                group by p.tenantId, p.billingMonth
                having count(p) > 1
            ) duplicateGroups
            """)
    Page<Object[]> findDuplicateGroups(@Param("tenantId") Long tenantId, Pageable pageable);

    Optional<AdminPayment> findByPaymentIdAndDeletedAtIsNull(Long paymentId);

    /** 계약 기간 축소가 활성 납부의 귀속 회차를 제거하는지 확인한다. */
    List<AdminPayment> findAllByTenantIdAndDeletedAtIsNull(Long tenantId);

    // 납부 반영 기준은 paidAt이 아니라 billingMonth다. 청구 월이 같으면 그 달을 넘겨 늦게 입금한 건도 포함한다.
    List<AdminPayment> findAllByUserIdAndTenantIdAndBillingMonthAndDeletedAtIsNull(
            Long userId, Long tenantId, LocalDate billingMonth);
}
