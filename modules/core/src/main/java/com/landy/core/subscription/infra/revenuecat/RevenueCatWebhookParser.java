package com.landy.core.subscription.infra.revenuecat;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Component;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import com.landy.core.subscription.domain.type.SubscriptionEnvironment;
import com.landy.core.subscription.implementation.sync.IncomingSubscriptionWebhook;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

@Component
public class RevenueCatWebhookParser {

    private final ObjectMapper objectMapper;

    public RevenueCatWebhookParser(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public IncomingSubscriptionWebhook parse(byte[] body) {
        try {
            JsonNode event = objectMapper.readTree(body).path("event");
            if (!event.isObject()) throw invalid();
            String eventId = requiredText(event, "id", 255);
            String type = requiredText(event, "type", 64).toUpperCase(Locale.ROOT);
            boolean transfer = "TRANSFER".equals(type);
            boolean ignored = Set.of(
                            "TEST", "NON_RENEWING_PURCHASE", "VIRTUAL_CURRENCY_TRANSACTION", "SUBSCRIBER_ALIAS")
                    .contains(type);
            SubscriptionEnvironment environment = SubscriptionEnvironment.parse(requiredText(event, "environment", 16));
            String appId = optionalText(event, "app_id", 255);
            List<UUID> targets = new ArrayList<>();
            if (transfer) {
                collectUuids(event.get("transferred_from"), targets);
                collectUuids(event.get("transferred_to"), targets);
            } else {
                addUuid(optionalText(event, "app_user_id", 1500), targets);
                // 여러 활성 Landy UUID가 alias로 병합된 경우 Recorder가 fan-out하지 않고 격리한다.
                collectUuids(event.get("aliases"), targets);
                addUuid(optionalText(event, "original_app_user_id", 1500), targets);
            }
            targets = targets.stream().distinct().sorted().toList();
            if (targets.size() > 32) throw invalid();
            Map<String, Object> safe = new LinkedHashMap<>();
            safe.put("id", eventId);
            safe.put("type", type);
            safe.put("environment", environment.name());
            if (appId != null) safe.put("app_id", appId);
            safe.put("target_uuids", targets.stream().map(UUID::toString).toList());
            return new IncomingSubscriptionWebhook(
                    eventId,
                    type,
                    environment,
                    appId,
                    targets,
                    transfer,
                    ignored,
                    HexFormat.of()
                            .formatHex(MessageDigest.getInstance("SHA-256").digest(body)),
                    objectMapper.writeValueAsString(safe));
        } catch (BusinessException exception) {
            throw exception;
        } catch (RuntimeException | NoSuchAlgorithmException exception) {
            throw invalid();
        }
    }

    private void collectUuids(JsonNode node, List<UUID> result) {
        if (node == null || node.isNull()) return;
        if (!node.isArray() || node.size() > 128) throw invalid();
        for (JsonNode item : node) {
            if (!item.isString() || item.stringValue().length() > 1500) throw invalid();
            addUuid(item.stringValue(), result);
        }
    }

    private void addUuid(String text, List<UUID> result) {
        if (text == null) return;
        try {
            UUID uuid = UUID.fromString(text);
            if (uuid.toString().equalsIgnoreCase(text)) result.add(uuid);
        } catch (IllegalArgumentException ignored) {
            /* anonymous/vendor identities never authorize a Landy account */
        }
    }

    private String requiredText(JsonNode node, String name, int max) {
        String value = optionalText(node, name, max);
        if (value == null) throw invalid();
        return value;
    }

    private String optionalText(JsonNode node, String name, int max) {
        JsonNode value = node.get(name);
        if (value == null || value.isNull()) return null;
        if (!value.isString()
                || value.stringValue().isBlank()
                || value.stringValue().length() > max) throw invalid();
        return value.stringValue();
    }

    private BusinessException invalid() {
        return BusinessException.of(ErrorCode.REVENUECAT_WEBHOOK_INVALID);
    }
}
