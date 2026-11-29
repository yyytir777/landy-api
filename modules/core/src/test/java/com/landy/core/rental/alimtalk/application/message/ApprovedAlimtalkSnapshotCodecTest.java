package com.landy.core.rental.alimtalk.application.message;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import tools.jackson.databind.json.JsonMapper;

import com.landy.core.rental.alimtalk.AlimtalkTemplateFixture;
import com.landy.core.rental.alimtalk.domain.entity.AlimtalkTemplate;
import com.landy.core.rental.alimtalk.domain.type.AlimtalkType;
import com.landy.core.rental.alimtalk.implementation.message.AlimtalkTemplateProvider;
import com.landy.core.rental.alimtalk.implementation.message.ApprovedAlimtalkSnapshotCodec;
import com.landy.core.rental.alimtalk.infra.persistence.AlimtalkTemplateRepository;

class ApprovedAlimtalkSnapshotCodecTest {

    private final ApprovedAlimtalkSnapshotCodec codec =
            new ApprovedAlimtalkSnapshotCodec(JsonMapper.builder().build());

    @ParameterizedTest
    @ValueSource(
            strings = {
                "missing",
                "malformed",
                "schema",
                "identity",
                "approval",
                "IMAGE",
                "ITEM_LIST",
                "TEXT",
                "mediaField"
            })
    void rejectsMissingInvalidAndUnsupportedSnapshots(String invalid) {
        String json = AlimtalkTemplateFixture.approvedBasicSnapshot("template-test", "승인 내용");
        json = switch (invalid) {
            case "missing" -> null;
            case "malformed" -> "{";
            case "schema" -> json.replace("\"schemaVersion\":1", "\"schemaVersion\":2");
            case "identity" -> json.replace("template-test", "different-template");
            case "approval" -> json.replace("APPROVED", "PENDING");
            case "mediaField" -> json.replace("\"content\":", "\"imageId\":\"unsupported\",\"content\":");
            default -> json.replace("\"NONE\"", "\"" + invalid + "\"");
        };
        assertThat(codec.findSendable(json, "pf-test", "template-test")).isEmpty();
    }

    @Test
    void textRequiresBothApprovedTitleAndSubtitleAndBasicNormalizesMissingArrays() {
        String text = AlimtalkTemplateFixture.approvedTextSnapshot("template-test", "승인 내용", "제목", "부제목");
        assertThat(codec.findSendable(text, "pf-test", "template-test")).isPresent();
        assertThat(codec.findSendable(text.replace("\"부제목\"", "null"), "pf-test", "template-test"))
                .isEmpty();
        String basic = AlimtalkTemplateFixture.approvedBasicSnapshot("template-test", "승인 내용")
                .replace("\"buttons\":[]", "\"buttons\":null")
                .replace("\"quickReplies\":[]", "\"quickReplies\":null");
        assertThat(codec.findSendable(basic, "pf-test", "template-test")
                        .orElseThrow()
                        .templateOptions())
                .isEmpty();
        assertThat(codec.findSendable(
                        basic.replace("\"emphasizeSubtitle\":null", "\"emphasizeSubtitle\":\"부제목\""),
                        "pf-test",
                        "template-test"))
                .isEmpty();
    }

    @Test
    void runtimeNeverFallsBackToLegacyBodyAndRequiresTheRecordedSync() {
        AlimtalkTemplateRepository repository = mock(AlimtalkTemplateRepository.class);
        AlimtalkTemplateProvider provider = new AlimtalkTemplateProvider(repository, codec);
        when(repository.findByTypeAndDeletedAtIsNull(AlimtalkType.OVERDUE))
                .thenReturn(Optional.of(
                        AlimtalkTemplate.of(AlimtalkType.OVERDUE, "pf-test", "template-test", "임의로 편집한 body", true)));
        assertThat(provider.findSendable(AlimtalkType.OVERDUE)).isEmpty();
        String json = AlimtalkTemplateFixture.approvedBasicSnapshot("template-test", "승인 원본");
        when(repository.findByTypeAndDeletedAtIsNull(AlimtalkType.OVERDUE))
                .thenReturn(Optional.of(AlimtalkTemplate.of(
                        AlimtalkType.OVERDUE, "pf-test", "template-test", "임의로 편집한 body", true, json, null)));
        assertThat(provider.findSendable(AlimtalkType.OVERDUE)).isEmpty();
        when(repository.findByTypeAndDeletedAtIsNull(AlimtalkType.OVERDUE))
                .thenReturn(Optional.of(AlimtalkTemplate.of(
                        AlimtalkType.OVERDUE,
                        "pf-test",
                        "template-test",
                        "임의로 편집한 body",
                        true,
                        json,
                        LocalDateTime.of(2026, 10, 18, 12, 0))));
        assertThat(provider.findSendable(AlimtalkType.OVERDUE).orElseThrow().body())
                .isEqualTo("승인 원본");
    }
}
