package com.landy.core.rental.payment.infra.persistence;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.landy.core.rental.payment.domain.entity.Payment;

@Repository
public interface PaymentRepository extends JpaRepository<Payment, Long> {

    // 납부내역 수정, 삭제시 필요
    Optional<Payment> findByPaymentIdAndDeletedAtIsNull(Long paymentId);

    /** Property 요약의 N+1 조회를 피하기 위해 여러 임차인의 청구월 범위 납부 내역을 한 번에 조회한다. */
    List<Payment> findAllByUserIdAndTenantIdInAndBillingMonthBetweenAndDeletedAtIsNull(
            Long userId, Collection<Long> tenantIds, LocalDate from, LocalDate to);

    /** 배치 생성 키의 tenant/month 후보를 한 번에 조회한다. 교차 조합은 application에서 정확 키로 다시 거른다. */
    List<Payment> findAllByTenantIdInAndBillingMonthInAndDeletedAtIsNull(
            Collection<Long> tenantIds, Collection<LocalDate> billingMonths);

    List<Payment> findAllByUserIdAndTenantIdInAndDeletedAtIsNull(Long userId, Collection<Long> tenantIds);

    // 납부 반영 기준은 paidAt이 아니라 billingMonth다. 청구 월이 같으면 그 달을 넘겨 늦게 입금한 건도 포함한다.
    // paidAt <= 기준일 조건을 함께 걸면 지연 납부가 과거 월 조회에서 빠져 이미 낸 달이 연체로 잡힌다.
    List<Payment> findAllByUserIdAndTenantIdAndBillingMonthAndDeletedAtIsNull(
            Long userId, Long tenantId, LocalDate billingMonth);

    @Query("""
            select p
            from Payment p
            where p.userId = :userId
                and p.deletedAt is null
                and (cast(:from as date) is null or p.billingMonth >= :from)
                and (cast(:to as date) is null or p.billingMonth <= :to)
            """)
    Slice<Payment> findSliceByUserId(
            @Param("userId") Long userId, @Param("from") LocalDate from, @Param("to") LocalDate to, Pageable pageable);

    @Query("""
            select p
            from Payment p
            where p.userId = :userId
                and p.tenantId = :tenantId
                and p.deletedAt is null
                and (cast(:from as date) is null or p.billingMonth >= :from)
                and (cast(:to as date) is null or p.billingMonth <= :to)
            """)
    Slice<Payment> findSliceByUserIdAndTenantId(
            @Param("userId") Long userId,
            @Param("tenantId") Long tenantId,
            @Param("from") LocalDate from,
            @Param("to") LocalDate to,
            Pageable pageable);

    // 해당 월 납부 내역이 있는지 조회, 알림 생성 시 이미 납부된 회차를 제외하기 위해 필요
    boolean existsByTenantIdAndBillingMonthAndDeletedAtIsNull(Long tenantId, LocalDate billingMonth);
}
