package com.landy.admin.fixture;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;

/**
 * 관리자 임대 HTTP 테스트가 사용자 경로가 만든 것과 같은 모양의 행을 SQL로 준비한다.
 *
 * <p>관리자는 사용자·건물·지출 행을 만들지 않으므로 core 엔티티 대신 테이블에 직접 넣는다. 테스트 트랜잭션의 연결을 그대로 쓰므로
 * 롤백으로 함께 정리된다. 관리자 쓰기 결과도 같은 방식으로 다시 읽어 DB에 실제로 남은 값을 확인한다.
 */
public final class AdminRentalFixture {

    private static final LocalDateTime SEEDED_AT = LocalDateTime.of(2026, 1, 1, 9, 0);

    private final JdbcClient jdbc;

    public AdminRentalFixture(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** 가입을 마친 일반 사용자다. */
    public long user() {
        return insert("""
                INSERT INTO users (provider, email, user_status, notify_due, notify_overdue, notify_contract_expiry,
                                   created_at, updated_at)
                VALUES ('KAKAO', :email, 'VERIFIED', true, true, true, :now, :now)
                """, Map.of("email", UUID.randomUUID() + "@example.com", "now", SEEDED_AT), "user_id");
    }

    /** 관리자 역할의 사용자다. */
    public long admin() {
        long userId = user();
        jdbc.sql("UPDATE users SET role = 'ADMIN' WHERE user_id = :userId")
                .param("userId", userId)
                .update();
        return userId;
    }

    public long property(long userId, String name, String address) {
        return insert("""
                INSERT INTO properties (user_id, name, address, created_at, updated_at)
                VALUES (:userId, :name, :address, :now, :now)
                """, params("userId", userId, "name", name, "address", address, "now", SEEDED_AT), "property_id");
    }

    /** 이름이 없으면 월주차 전용 무기명 호실이다. */
    public long room(long userId, long propertyId, String name) {
        return insert(
                """
                INSERT INTO rooms (user_id, property_id, name, created_at, updated_at)
                VALUES (:userId, :propertyId, :name, :now, :now)
                """, params("userId", userId, "propertyId", propertyId, "name", name, "now", SEEDED_AT), "room_id");
    }

    public long tenant(TenantRow row) {
        return insert(
                """
                INSERT INTO tenants (user_id, property_id, room_id, contract_type, parking_enabled, vehicle_number,
                                     name, phone, rent_price, maintenance_fee, deposit_amount, payment_day,
                                     billing_timing, rent_billing_cycle, start_date, end_date, notify_enabled,
                                     due_alimtalk_enabled, created_at, updated_at, deleted_at)
                VALUES (:userId, :propertyId, :roomId, :contractType, :parkingEnabled, :vehicleNumber,
                        :name, :phone, :rentPrice, :maintenanceFee, :depositAmount, :paymentDay,
                        :billingTiming, :rentChargeFrequency, :startDate, :endDate, :notifyEnabled,
                        :dueAlimtalkEnabled, :now, :now, :deletedAt)
                """,
                params(
                        "userId", row.userId,
                        "propertyId", row.propertyId,
                        "roomId", row.roomId,
                        "contractType", row.contractType,
                        "parkingEnabled", row.parkingEnabled,
                        "vehicleNumber", row.vehicleNumber,
                        "name", row.name,
                        "phone", row.phone,
                        "rentPrice", row.rentPrice,
                        "maintenanceFee", row.maintenanceFee,
                        "depositAmount", row.depositAmount,
                        "paymentDay", row.paymentDay,
                        "billingTiming", row.billingTiming,
                        "rentChargeFrequency", row.rentChargeFrequency,
                        "startDate", row.startDate,
                        "endDate", row.endDate,
                        "notifyEnabled", row.notifyEnabled,
                        "dueAlimtalkEnabled", row.dueAlimtalkEnabled,
                        "now", SEEDED_AT,
                        "deletedAt", row.deletedAt),
                "tenant_id");
    }

    public long policy(long tenantId, LocalDate month, long rentPrice, long maintenanceFee, int paymentDay) {
        return insert(
                """
                INSERT INTO tenant_billing_policies (tenant_id, effective_from_month, rent_price, maintenance_fee,
                                                     payment_day, billing_timing, rent_billing_cycle,
                                                     created_at, updated_at)
                VALUES (:tenantId, :month, :rentPrice, :maintenanceFee, :paymentDay, 'PREPAID', 'MONTHLY',
                        :now, :now)
                """,
                params(
                        "tenantId", tenantId,
                        "month", month,
                        "rentPrice", rentPrice,
                        "maintenanceFee", maintenanceFee,
                        "paymentDay", paymentDay,
                        "now", SEEDED_AT),
                "tenant_billing_policy_id");
    }

    public long payment(
            long userId,
            long tenantId,
            LocalDate billingMonth,
            LocalDate paidAt,
            long amount,
            String source,
            LocalDateTime deletedAt) {
        return insert(
                """
                INSERT INTO payments (user_id, tenant_id, billing_month, paid_at, amount, rent_amount,
                                      maintenance_amount, payment_source, created_at, updated_at, deleted_at)
                VALUES (:userId, :tenantId, :billingMonth, :paidAt, :amount, :amount, 0, :source, :now, :now,
                        :deletedAt)
                """,
                params(
                        "userId", userId,
                        "tenantId", tenantId,
                        "billingMonth", billingMonth,
                        "paidAt", paidAt,
                        "amount", amount,
                        "source", source,
                        "now", SEEDED_AT,
                        "deletedAt", deletedAt),
                "payment_id");
    }

    /**
     * 건물 또는 호실에 걸린 정기 지출 묶음의 최초 규칙이다. 적용 구간은 [from, to)이고 to가 없으면 무기한이다. 정기 규칙은 지출일 없이
     * 반복 기준일로만 회차를 만든다(스키마 검사 {@code expenses_recurrence_shape_check}).
     */
    public long recurringExpense(long userId, Long propertyId, Long roomId, LocalDate from, LocalDate to) {
        return expenseRule(userId, propertyId, roomId, null, from, to);
    }

    /** 같은 묶음을 나중에 분할한 규칙이다. */
    public long expenseSegment(long userId, Long propertyId, Long roomId, long rootId, LocalDate from, LocalDate to) {
        return expenseRule(userId, propertyId, roomId, rootId, from, to);
    }

    public long expenseException(long rootId, LocalDate scheduledDate) {
        return insert(
                """
                INSERT INTO expense_exceptions (recurrence_root_id, scheduled_date, exception_type,
                                                created_at, updated_at)
                VALUES (:rootId, :scheduledDate, 'SKIP', :now, :now)
                """,
                params("rootId", rootId, "scheduledDate", scheduledDate, "now", SEEDED_AT),
                "expense_exception_id");
    }

    /** 한 행의 현재 DB 값이다. 컬럼 이름은 소문자다. */
    public Map<String, Object> row(String table, String idColumn, long id) {
        return jdbc.sql("SELECT * FROM " + table + " WHERE " + idColumn + " = :id")
                .param("id", id)
                .query()
                .singleRow();
    }

    /** JDBC가 돌려준 DATE 값을 드라이버와 무관하게 LocalDate로 읽는다. */
    public static LocalDate date(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof java.sql.Date sqlDate) {
            return sqlDate.toLocalDate();
        }
        return (LocalDate) value;
    }

    public long count(String sql, Map<String, ?> params) {
        return jdbc.sql(sql).params(params).query(Long.class).single();
    }

    private long expenseRule(long userId, Long propertyId, Long roomId, Long rootId, LocalDate from, LocalDate to) {
        return insert(
                """
                INSERT INTO expenses (user_id, property_id, room_id, amount, spent_at, category, is_recurring,
                                      recurrence_root_id, recurrence_frequency, recurrence_interval,
                                      recurrence_anchor_date, recurrence_effective_from, recurrence_effective_to,
                                      created_at, updated_at)
                VALUES (:userId, :propertyId, :roomId, 30000, NULL, 'UTILITIES', true, :rootId, 'MONTHLY', 1,
                        :from, :from, :to, :now, :now)
                """,
                params(
                        "userId", userId,
                        "propertyId", propertyId,
                        "roomId", roomId,
                        "rootId", rootId,
                        "from", from,
                        "to", to,
                        "now", SEEDED_AT),
                "expense_id");
    }

    private long insert(String sql, Map<String, ?> params, String keyColumn) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbc.sql(sql).params(params).update(keyHolder, keyColumn);
        return keyHolder.getKeyAs(Number.class).longValue();
    }

    /** null 값을 허용하는 이름-값 쌍이다. */
    private static Map<String, Object> params(Object... pairs) {
        Map<String, Object> params = new HashMap<>();
        for (int index = 0; index < pairs.length; index += 2) {
            params.put((String) pairs[index], pairs[index + 1]);
        }
        return params;
    }

    /** 사용자 앱 등록과 같은 기본값을 가진 임차인 행이다. 필요한 값만 바꿔 쓴다. */
    public static final class TenantRow {

        private final long userId;
        private final long propertyId;
        private final long roomId;
        private String contractType = "ROOM";
        private boolean parkingEnabled;
        private String vehicleNumber;
        private String name = "홍길동";
        private String phone = "010-1234-5678";
        private long rentPrice = 500_000L;
        private long maintenanceFee;
        private long depositAmount = 10_000_000L;
        private int paymentDay = 10;
        private String billingTiming = "PREPAID";
        private String rentChargeFrequency = "MONTHLY";
        private LocalDate startDate = LocalDate.of(2024, 1, 1);
        private LocalDate endDate;
        private boolean notifyEnabled = true;
        private boolean dueAlimtalkEnabled;
        private LocalDateTime deletedAt;

        public TenantRow(long userId, long propertyId, long roomId) {
            this.userId = userId;
            this.propertyId = propertyId;
            this.roomId = roomId;
        }

        public TenantRow parking(String vehicleNumber) {
            this.contractType = "PARKING";
            this.parkingEnabled = true;
            this.vehicleNumber = vehicleNumber;
            return this;
        }

        public TenantRow name(String name) {
            this.name = name;
            return this;
        }

        public TenantRow phone(String phone) {
            this.phone = phone;
            return this;
        }

        public TenantRow rent(long rentPrice, long maintenanceFee) {
            this.rentPrice = rentPrice;
            this.maintenanceFee = maintenanceFee;
            return this;
        }

        public TenantRow deposit(long depositAmount) {
            this.depositAmount = depositAmount;
            return this;
        }

        public TenantRow paymentDay(int paymentDay) {
            this.paymentDay = paymentDay;
            return this;
        }

        public TenantRow oneTime() {
            this.rentChargeFrequency = "ONE_TIME";
            return this;
        }

        public TenantRow period(LocalDate startDate, LocalDate endDate) {
            this.startDate = startDate;
            this.endDate = endDate;
            return this;
        }

        public TenantRow notifyEnabled(boolean notifyEnabled) {
            this.notifyEnabled = notifyEnabled;
            return this;
        }

        public TenantRow deletedAt(LocalDateTime deletedAt) {
            this.deletedAt = deletedAt;
            return this;
        }
    }
}
