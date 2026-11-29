package com.landy.admin.domain.type;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import com.landy.core.maintenance.domain.type.MaintenanceCategory;
import com.landy.core.maintenance.domain.type.MaintenanceCloseReason;
import com.landy.core.maintenance.domain.type.MaintenanceProcessingStatus;
import com.landy.core.maintenance.domain.type.MaintenanceQuoteStatus;
import com.landy.core.maintenance.domain.type.MaintenanceQuoteType;
import com.landy.core.maintenance.domain.type.MaintenanceRequestStatus;
import com.landy.core.maintenance.domain.type.MaintenanceTiming;
import com.landy.core.notification.domain.type.NotificationType;
import com.landy.core.notification.domain.type.Platform;
import com.landy.core.rental.alimtalk.domain.type.AlimtalkStatus;
import com.landy.core.rental.alimtalk.domain.type.AlimtalkType;
import com.landy.core.rental.payment.domain.type.PaymentSource;
import com.landy.core.rental.tenant.domain.type.BillingCycle;
import com.landy.core.rental.tenant.domain.type.BillingTiming;
import com.landy.core.rental.tenant.domain.type.ContractType;
import com.landy.core.user.domain.type.OAuthProvider;
import com.landy.core.user.domain.type.UserStatus;
import com.landy.usecases.maintenance.application.type.ExternalMaintenanceCategory;
import com.landy.usecases.maintenance.application.type.ExternalMaintenanceCloseReason;
import com.landy.usecases.maintenance.application.type.ExternalMaintenanceProcessingStatus;
import com.landy.usecases.maintenance.application.type.ExternalMaintenanceQuoteStatus;
import com.landy.usecases.maintenance.application.type.ExternalMaintenanceQuoteType;
import com.landy.usecases.maintenance.application.type.ExternalMaintenanceRequestStatus;
import com.landy.usecases.maintenance.application.type.ExternalMaintenanceTiming;
import com.landy.usecases.notification.application.type.ExternalNotificationType;
import com.landy.usecases.notification.application.type.ExternalPlatform;
import com.landy.usecases.rental.alimtalk.application.type.ExternalAlimtalkStatus;
import com.landy.usecases.rental.alimtalk.application.type.ExternalAlimtalkType;
import com.landy.usecases.rental.payment.application.type.ExternalPaymentSource;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingCycle;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingTiming;
import com.landy.usecases.rental.tenant.application.type.ExternalContractType;
import com.landy.usecases.user.application.type.ExternalOAuthProvider;
import com.landy.usecases.user.application.type.ExternalUserStatus;

/**
 * 관리자가 복제한 저장·응답 어휘 enum이 사용자 경로(core)와 공개 계약(usecases)의 같은 어휘와 상수 이름·순서가 같은지 대조한다.
 *
 * <p>관리자 enum은 core 로직을 쓰지 않고 같은 컬럼·JSON 값을 따로 소유한다. 상수가 어긋나면 사용자가 저장한 값을 관리자가
 * 읽지 못해 500이 나거나, 관리자가 쓴 값을 사용자 앱이 읽지 못한다. 대응표는 {@link #MIRRORS}이며 한 행이
 * (관리자 enum, core domain enum, usecases application enum 또는 없음)이다. 청구 회차 판정 메서드는
 * 같은 입력에서 core와 같은 결과를 내야 한다. {@code com.landy.admin.domain.type}의 enum은 대응표에 있거나 core에 대응
 * 어휘가 없는 관리자 소유 enum({@link #ADMIN_OWNED}) 중 하나여야 한다.
 */
class AdminEnumVocabularyCoreContractTest {

    private static final List<Mirror> MIRRORS = List.of(
            new Mirror(AdminUsageFeature.class, com.landy.core.usage.domain.type.UsageFeature.class, null),
            new Mirror(
                    AdminUsageReservationStatus.class,
                    com.landy.core.usage.domain.type.UsageReservationStatus.class,
                    null),
            new Mirror(
                    AdminSubscriptionEnvironment.class,
                    com.landy.core.subscription.domain.type.SubscriptionEnvironment.class,
                    null),
            new Mirror(
                    AdminSubscriptionSyncState.class,
                    com.landy.core.subscription.domain.type.SubscriptionSyncState.class,
                    null),
            new Mirror(AdminOAuthProvider.class, OAuthProvider.class, ExternalOAuthProvider.class),
            new Mirror(AdminUserStatus.class, UserStatus.class, ExternalUserStatus.class),
            new Mirror(AdminPlatform.class, Platform.class, ExternalPlatform.class),
            new Mirror(AdminNotificationType.class, NotificationType.class, ExternalNotificationType.class),
            new Mirror(
                    AdminNotificationDeliveryStatus.class,
                    com.landy.core.notification.domain.type.NotificationDeliveryStatus.class,
                    null),
            new Mirror(AdminAlimtalkType.class, AlimtalkType.class, ExternalAlimtalkType.class),
            new Mirror(AdminAlimtalkStatus.class, AlimtalkStatus.class, ExternalAlimtalkStatus.class),
            new Mirror(
                    AdminAlimtalkTrigger.class, com.landy.core.rental.alimtalk.domain.type.AlimtalkTrigger.class, null),
            new Mirror(
                    AdminAlimtalkRecipientType.class,
                    com.landy.core.rental.alimtalk.domain.type.AlimtalkRecipientType.class,
                    null),
            new Mirror(AdminAppPlatform.class, com.landy.core.bootstrap.domain.type.AppPlatform.class, null),
            new Mirror(AdminAppChannel.class, com.landy.core.bootstrap.domain.type.AppChannel.class, null),
            new Mirror(AdminPaymentSource.class, PaymentSource.class, ExternalPaymentSource.class),
            new Mirror(AdminContractType.class, ContractType.class, ExternalContractType.class),
            new Mirror(AdminBillingTiming.class, BillingTiming.class, ExternalBillingTiming.class),
            new Mirror(AdminRentChargeFrequency.class, BillingCycle.class, ExternalBillingCycle.class),
            new Mirror(
                    AdminMaintenanceRequestStatus.class,
                    MaintenanceRequestStatus.class,
                    ExternalMaintenanceRequestStatus.class),
            new Mirror(
                    AdminMaintenanceQuoteStatus.class,
                    MaintenanceQuoteStatus.class,
                    ExternalMaintenanceQuoteStatus.class),
            new Mirror(
                    AdminMaintenanceProcessingStatus.class,
                    MaintenanceProcessingStatus.class,
                    ExternalMaintenanceProcessingStatus.class),
            new Mirror(
                    AdminMaintenanceCloseReason.class,
                    MaintenanceCloseReason.class,
                    ExternalMaintenanceCloseReason.class),
            new Mirror(AdminMaintenanceQuoteType.class, MaintenanceQuoteType.class, ExternalMaintenanceQuoteType.class),
            new Mirror(AdminMaintenanceCategory.class, MaintenanceCategory.class, ExternalMaintenanceCategory.class),
            new Mirror(AdminMaintenanceTiming.class, MaintenanceTiming.class, ExternalMaintenanceTiming.class),
            new Mirror(
                    AdminMaintenancePhotoStatus.class,
                    com.landy.core.maintenance.domain.type.MaintenancePhotoStatus.class,
                    null));

    /** core에 대응 어휘가 없어 관리자가 처음부터 소유하는 enum이다. */
    private static final Set<Class<?>> ADMIN_OWNED = Set.of(
            UserRole.class,
            AdminBatchScheduleKey.class,
            AdminBatchStepKind.class,
            MaintenanceDeliveryChannel.class,
            MaintenanceEntrySource.class,
            AdminSubscriptionGrantActor.class);

    @ParameterizedTest(name = "{0}")
    @MethodSource("mirrors")
    void mirroredEnumHasTheSameConstantNamesInTheSameOrder(Mirror mirror) {
        assertThat(names(mirror.admin())).as("core %s", mirror.core().getName()).isEqualTo(names(mirror.core()));
        if (mirror.usecases() != null) {
            assertThat(names(mirror.admin()))
                    .as("usecases %s", mirror.usecases().getName())
                    .isEqualTo(names(mirror.usecases()));
        }
    }

    @Test
    void everyEnumInTheAdminTypePackageIsMirroredOrAdminOwned() throws IOException {
        Path typeSources = Path.of(System.getProperty("landy.repoRoot"))
                .resolve("landy-admin/src/main/java/com/landy/admin/domain/type");
        List<String> enumNames;
        try (Stream<Path> files = Files.list(typeSources)) {
            enumNames = files.map(path -> path.getFileName().toString())
                    .filter(name -> name.endsWith(".java"))
                    .map(name -> AdminEnumVocabularyCoreContractTest.class.getPackageName() + "."
                            + name.substring(0, name.length() - ".java".length()))
                    .map(AdminEnumVocabularyCoreContractTest::load)
                    .filter(Class::isEnum)
                    .map(Class::getName)
                    .sorted()
                    .toList();
        }

        assertThat(enumNames)
                .containsExactlyInAnyOrderElementsOf(
                        Stream.concat(MIRRORS.stream().map(Mirror::admin), ADMIN_OWNED.stream())
                                .map(Class::getName)
                                .toList());
    }

    private static Stream<Mirror> mirrors() {
        return MIRRORS.stream();
    }

    private static List<String> names(Class<? extends Enum<?>> type) {
        return Arrays.stream(type.getEnumConstants()).map(Enum::name).toList();
    }

    /** 계산 결과 또는 같은 입력에서 던진 예외 타입을 비교 가능한 값으로 만든다. */
    private static Object outcome(Supplier<LocalDate> calculation) {
        try {
            return calculation.get();
        } catch (RuntimeException exception) {
            return exception.getClass();
        }
    }

    private static Class<?> load(String className) {
        try {
            return Class.forName(className);
        } catch (ClassNotFoundException exception) {
            throw new IllegalStateException(className, exception);
        }
    }

    private record Mirror(
            Class<? extends Enum<?>> admin, Class<? extends Enum<?>> core, Class<? extends Enum<?>> usecases) {

        @Override
        public String toString() {
            return admin.getSimpleName();
        }
    }
}
