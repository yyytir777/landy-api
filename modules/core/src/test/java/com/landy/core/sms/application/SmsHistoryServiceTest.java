package com.landy.core.sms.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.SliceImpl;
import org.springframework.test.util.ReflectionTestUtils;

import com.landy.core.fixture.PropertyFixture;
import com.landy.core.fixture.SmsHistoryFixture;
import com.landy.core.fixture.SmsRecipientFixture;
import com.landy.core.fixture.SmsTemplateFixture;
import com.landy.core.fixture.TenantFixture;
import com.landy.core.rental.property.domain.entity.Property;
import com.landy.core.rental.property.infra.persistence.PropertyRepository;
import com.landy.core.rental.room.implementation.RoomNameResolver;
import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.infra.persistence.TenantRepository;
import com.landy.core.sms.domain.entity.SmsHistory;
import com.landy.core.sms.domain.entity.SmsRecipient;
import com.landy.core.sms.domain.entity.SmsTemplate;
import com.landy.core.sms.infra.persistence.SmsHistoryRepository;
import com.landy.core.sms.infra.persistence.SmsRecipientRepository;
import com.landy.core.sms.infra.persistence.SmsTemplateRepository;
import com.landy.usecases.global.application.query.PageQuery;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.sms.application.dto.CreateSmsHistoryCommand;
import com.landy.usecases.sms.application.dto.SmsHistoryListResponse;
import com.landy.usecases.sms.application.dto.SmsHistoryResponse;

@ExtendWith(MockitoExtension.class)
class SmsHistoryServiceTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-07-26T03:30:00Z"), ZoneId.of("Asia/Seoul"));
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 7, 26, 12, 30);

    @Mock
    private SmsHistoryRepository smsHistoryRepository;

    @Mock
    private SmsRecipientRepository smsRecipientRepository;

    @Mock
    private SmsTemplateRepository smsTemplateRepository;

    @Mock
    private TenantRepository tenantRepository;

    @Mock
    private PropertyRepository propertyRepository;

    @Mock
    private RoomNameResolver roomNameResolver;

    @BeforeEach
    void resolveFixtureRoomNames() {
        lenient().when(roomNameResolver.resolveAll(any())).thenAnswer(invocation -> {
            List<Long> roomIds = invocation.getArgument(0);
            return roomIds.stream().distinct().collect(java.util.stream.Collectors.toMap(id -> id, Object::toString));
        });
    }

    private SmsHistoryService smsHistoryService() {
        return new SmsHistoryService(
                new com.landy.core.sms.implementation.SmsHistoryAppender(
                        smsHistoryRepository,
                        smsRecipientRepository,
                        smsTemplateRepository,
                        tenantRepository,
                        propertyRepository,
                        roomNameResolver,
                        CLOCK),
                new com.landy.core.sms.implementation.SmsHistoryReader(smsHistoryRepository, smsRecipientRepository));
    }

    @Test
    @DisplayName("템플릿 없이도 발송 이력을 만들고 수신자 스냅샷을 저장한다")
    void createHistoryWithoutTemplateSavesRecipientSnapshots() {
        Tenant tenant = tenant(10L, 1L, 100L, "홍길동", "101");
        Property property = property(100L, 1L, "서초 빌라");
        given(tenantRepository.findAllByTenantIdInAndDeletedAtIsNull(List.of(10L)))
                .willReturn(List.of(tenant));
        given(propertyRepository.findAllByPropertyIdInAndDeletedAtIsNull(List.of(100L)))
                .willReturn(List.of(property));
        given(smsHistoryRepository.save(any(SmsHistory.class))).willAnswer(invocation -> {
            SmsHistory history = invocation.getArgument(0);
            ReflectionTestUtils.setField(history, "smsHistoryId", 20L);
            return history;
        });

        SmsHistoryResponse response = smsHistoryService().createHistory(1L, request(null, List.of(10L)));

        assertThat(response.smsHistoryId()).isEqualTo(20L);
        assertThat(response.smsTemplateId()).isNull();
        assertThat(response.recipients()).hasSize(1);
        assertThat(response.recipients().getFirst().propertyName()).isEqualTo("서초 빌라");
        assertThat(response.recipients().getFirst().name()).isEqualTo("홍길동");
        verify(smsTemplateRepository, never()).findBySmsTemplateIdAndDeletedAtIsNull(any());

        ArgumentCaptor<List<SmsRecipient>> recipientsCaptor = listCaptor();
        verify(smsRecipientRepository).saveAll(recipientsCaptor.capture());
        SmsRecipient saved = recipientsCaptor.getValue().getFirst();
        assertThat(saved.getSmsHistoryId()).isEqualTo(20L);
        assertThat(saved.getTenantId()).isEqualTo(10L);
        assertThat(saved.getPropertyId()).isEqualTo(100L);
        assertThat(saved.getTenantName()).isEqualTo("홍길동");
        assertThat(saved.getRoomNumber()).isEqualTo("101");
    }

    @Test
    @DisplayName("템플릿을 사용해 이력을 만들면 같은 트랜잭션에서 lastUsedAt을 갱신한다")
    void createHistoryWithTemplateUpdatesLastUsedAt() {
        SmsTemplate template =
                SmsTemplateFixture.builder().smsTemplateId(5L).userId(1L).build();
        Tenant tenant = tenant(10L, 1L, 100L, "홍길동", "101");
        Property property = property(100L, 1L, "서초 빌라");
        given(smsTemplateRepository.findBySmsTemplateIdAndDeletedAtIsNull(5L)).willReturn(Optional.of(template));
        given(tenantRepository.findAllByTenantIdInAndDeletedAtIsNull(List.of(10L)))
                .willReturn(List.of(tenant));
        given(propertyRepository.findAllByPropertyIdInAndDeletedAtIsNull(List.of(100L)))
                .willReturn(List.of(property));
        given(smsHistoryRepository.save(any(SmsHistory.class))).willAnswer(invocation -> {
            SmsHistory history = invocation.getArgument(0);
            ReflectionTestUtils.setField(history, "smsHistoryId", 20L);
            return history;
        });

        SmsHistoryResponse response = smsHistoryService().createHistory(1L, request(5L, List.of(10L)));

        assertThat(response.smsTemplateId()).isEqualTo(5L);
        assertThat(template.getLastUsedAt()).isEqualTo(NOW);
    }

    @Test
    @DisplayName("수신자 중 타인 임차인이 있으면 TENANT_FORBIDDEN 예외가 발생한다")
    void createHistoryRejectsOtherUsersTenant() {
        Tenant myTenant = tenant(10L, 1L, 100L, "홍길동", "101");
        Tenant otherTenant = tenant(11L, 999L, 101L, "김철수", "201");
        given(tenantRepository.findAllByTenantIdInAndDeletedAtIsNull(List.of(10L, 11L)))
                .willReturn(List.of(myTenant, otherTenant));

        assertThatThrownBy(() -> smsHistoryService().createHistory(1L, request(null, List.of(10L, 11L))))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.TENANT_FORBIDDEN);
        verify(smsHistoryRepository, never()).save(any());
    }

    @Test
    @DisplayName("발송 이력 목록은 본문 미리보기와 distinct 건물명을 함께 반환한다")
    void getHistoriesReturnsPreviewAndDistinctPropertyNames() {
        String longBody = "0123456789\n".repeat(7);
        SmsHistory history = SmsHistoryFixture.builder()
                .smsHistoryId(20L)
                .body(longBody)
                .createdAt(NOW)
                .build();
        Pageable requested = PageRequest.of(0, 10);
        given(smsHistoryRepository.findSliceByUserIdAndDeletedAtIsNull(eq(1L), any(Pageable.class)))
                .willReturn(new SliceImpl<>(List.of(history), requested, true));
        given(smsRecipientRepository.findAllBySmsHistoryIdInAndDeletedAtIsNullOrderBySmsRecipientIdAsc(List.of(20L)))
                .willReturn(List.of(
                        recipient(1L, 20L, "서초 빌라"), recipient(2L, 20L, "서초 빌라"), recipient(3L, 20L, "역삼 오피스텔")));

        SmsHistoryListResponse response = smsHistoryService().getHistories(1L, new PageQuery(0, 10));

        assertThat(response.page()).isEqualTo(1);
        assertThat(response.size()).isEqualTo(10);
        assertThat(response.hasNext()).isTrue();
        assertThat(response.items().getFirst().bodyPreview())
                .isEqualTo("0123456789 0123456789 0123456789 0123456789 0123456789 0123456…");
        assertThat(response.items().getFirst().propertyNames()).containsExactly("서초 빌라", "역삼 오피스텔");
        assertThat(response.items().getFirst().recipientCount()).isEqualTo(3);
    }

    @Test
    void getHistoriesKeepsPageIndexAndFixedSortWhenCappingSize() {
        Pageable expected = PageRequest.of(
                1,
                100,
                org.springframework.data.domain.Sort.by(
                        org.springframework.data.domain.Sort.Direction.DESC, "createdAt"));
        given(smsHistoryRepository.findSliceByUserIdAndDeletedAtIsNull(1L, expected))
                .willReturn(new SliceImpl<>(List.of(), expected, false));

        SmsHistoryListResponse response = smsHistoryService().getHistories(1L, new PageQuery(1, 500));

        verify(smsHistoryRepository).findSliceByUserIdAndDeletedAtIsNull(1L, expected);
        assertThat(response.page()).isEqualTo(2);
        assertThat(response.size()).isEqualTo(100);
        assertThat(response.hasNext()).isFalse();
    }

    @Test
    @DisplayName("타인 발송 이력 상세 조회 시 SMS_HISTORY_FORBIDDEN 예외가 발생한다")
    void getHistoryRejectsOtherUsersHistory() {
        given(smsHistoryRepository.findBySmsHistoryIdAndDeletedAtIsNull(20L))
                .willReturn(Optional.of(SmsHistoryFixture.builder()
                        .smsHistoryId(20L)
                        .userId(999L)
                        .build()));

        assertThatThrownBy(() -> smsHistoryService().getHistory(1L, 20L))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.SMS_HISTORY_FORBIDDEN);
    }

    @SuppressWarnings("unchecked")
    private ArgumentCaptor<List<SmsRecipient>> listCaptor() {
        return ArgumentCaptor.forClass(List.class);
    }

    private CreateSmsHistoryCommand request(Long smsTemplateId, List<Long> tenantIds) {
        return new CreateSmsHistoryCommand(
                smsTemplateId,
                "월세 안내",
                "월세 납부 안내드립니다.",
                tenantIds.stream().map(CreateSmsHistoryCommand.Recipient::new).toList());
    }

    private Tenant tenant(Long tenantId, Long userId, Long propertyId, String name, String roomNumber) {
        return TenantFixture.builder()
                .tenantId(tenantId)
                .userId(userId)
                .propertyId(propertyId)
                .roomId(Long.valueOf(roomNumber))
                .name(name)
                .build();
    }

    private Property property(Long propertyId, Long userId, String name) {
        return PropertyFixture.builder()
                .propertyId(propertyId)
                .userId(userId)
                .name(name)
                .build();
    }

    private SmsRecipient recipient(Long smsRecipientId, Long smsHistoryId, String propertyName) {
        return SmsRecipientFixture.builder()
                .smsRecipientId(smsRecipientId)
                .smsHistoryId(smsHistoryId)
                .propertyName(propertyName)
                .build();
    }
}
