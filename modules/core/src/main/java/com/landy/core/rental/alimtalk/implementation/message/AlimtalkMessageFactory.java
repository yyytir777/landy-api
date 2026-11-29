package com.landy.core.rental.alimtalk.implementation.message;

import java.text.NumberFormat;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.alimtalk.application.message.AlimtalkInvoiceInstallment;
import com.landy.core.rental.alimtalk.application.message.AlimtalkMessage;
import com.landy.core.rental.alimtalk.application.message.AlimtalkResolution;
import com.landy.core.rental.alimtalk.application.message.AlimtalkTemplatePresentation;
import com.landy.core.rental.alimtalk.application.message.AlimtalkTemplateView;
import com.landy.core.rental.alimtalk.application.message.ApprovedAlimtalkSnapshot;
import com.landy.core.rental.alimtalk.domain.type.AlimtalkBlockReason;
import com.landy.core.rental.alimtalk.domain.type.AlimtalkType;
import com.landy.core.rental.billing.domain.BillingPolicyTimeline;
import com.landy.core.rental.billing.domain.BillingRule;
import com.landy.core.rental.billing.domain.BillingSettlement;
import com.landy.core.rental.billing.domain.BillingTerms;
import com.landy.core.rental.payment.application.calculation.OutstandingCalculation;
import com.landy.core.rental.payment.application.calculation.OutstandingInstallment;
import com.landy.core.rental.payment.application.calculation.PaymentAccountSnapshot;
import com.landy.core.rental.payment.application.calculation.PaymentRuleEngine;
import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.implementation.OldestOutstandingBillingCalculator.BillingData;
import com.landy.core.rental.tenant.implementation.TenantBillingDataLoader;
import com.landy.core.rental.tenant.implementation.TenantDisplayLabel;

/**
 * 세입자에게 보낼 알림톡 한 건의 발송 자격과 본문을 결정한다.
 *
 * <p>미리보기·미납 즉시 발송·납부일 배치가 모두 이 클래스만 호출한다. 판정과 변수 조립이 한곳에 있어야 미리보기에서
 * 본 내용과 실제로 나간 내용이 갈라지지 않는다.
 *
 * <p>발송 여부는 계약의 현재 월세·관리비가 아니라 <b>대상 회차들의 실제 청구 잔액</b>으로 판정한다. 합계가 0원이면 보내지 않고,
 * 0원이 아니면 임대료 없이 관리비만 있는 계약도 보낸다. {@code rentPrice}로 게이트하면 관리비만 있는 계약이 통째로
 * 빠지며, 이는 LD-237이 초기 납부내역 생성에서 이미 고친 것과 같은 실수다. 이 규칙은 임대인 푸시 알림의 납부일 판정과
 * 같은 도메인 함수를 쓴다.
 *
 * <p>채널·템플릿·본문은 호출자가 읽어 넘긴다. 처리 단위마다 한 번 읽은 값을 재사용해야 같은 실행 안에서 문구가
 * 갈리지 않고, 발송과 미리보기가 같은 설정을 본다는 것도 타입으로 드러난다.
 *
 * <p>금액은 귀속월 정책 스냅샷에서 계산한다. 최신 금액으로 과거 회차를 역산하면 임대료를 올린 뒤 과거 미납 안내 금액이
 * 통째로 틀어지고, 세입자에게 이미 나간 메시지는 되돌릴 수 없다.
 */
@Component
@RequiredArgsConstructor
public class AlimtalkMessageFactory {

    /** 승인 템플릿 변수로 안전하게 들어갈 수 있는 표기만 허용한다. */
    private static final Pattern DISPLAY_TEXT = Pattern.compile("[\\p{L}\\p{N} .()·_-]+");

    private static final int MAX_NAME_LENGTH = 30;
    private static final int MAX_SUBJECT_LENGTH = 80;

    private static final Pattern TEMPLATE_VARIABLE = Pattern.compile("#\\{[^}]+}");
    private static final String VARIABLE_TENANT_NAME = "#{세입자명}";
    private static final String VARIABLE_SUBJECT = "#{세대정보}";
    private static final String VARIABLE_CHARGE = "#{청구항목}";
    private static final String VARIABLE_AMOUNT = "#{납부액}";
    private static final String VARIABLE_ELAPSED_DAYS = "#{경과일}";

    private final TenantBillingDataLoader tenantBillingDataLoader;
    private final PaymentRuleEngine paymentRuleEngine;

    /**
     * 오늘이 납부일인 회차를 찾아 납부일 안내를 만든다.
     *
     * <p>선불은 당월, 후불은 직전월이 후보다. 연 주기 계약은 선불만 허용되므로 두 후보로 충분하다. 납부 예정일은
     * 계약 시작일 보정까지 포함한 도메인 규칙으로 계산한다. 월말 보정이나 연 주기 첫 회차를 직접 계산하면 계약
     * 시작 전에 안내가 나간다.
     */
    public AlimtalkResolution createDue(
            AlimtalkTemplateView template, Tenant tenant, String roomName, BillingData billingData, LocalDate today) {
        PaymentAccountSnapshot account = tenantBillingDataLoader.toPaymentAccount(tenant, billingData);
        YearMonth thisMonth = YearMonth.from(today);
        AlimtalkBlockReason reason = AlimtalkBlockReason.NOT_DUE_TODAY;
        for (YearMonth candidate : List.of(thisMonth, thisMonth.minusMonths(1))) {
            BillingTerms terms = BillingPolicyTimeline.findEffective(account.policies(), candidate)
                    .orElse(null);
            if (terms == null || !today.equals(BillingRule.calculateDueDate(account.contract(), terms, candidate))) {
                continue;
            }
            long paidAmount = account.payments().containsKey(candidate)
                    ? account.payments().get(candidate).amount()
                    : 0L;
            BillingSettlement settlement =
                    BillingSettlement.of(account.contract(), terms, candidate, paidAmount, today);
            if (!settlement.isBillable()) {
                reason = AlimtalkBlockReason.NO_CHARGE;
                continue;
            }
            if (settlement.remainingAmount() == 0L) {
                reason = AlimtalkBlockReason.NO_OUTSTANDING;
                continue;
            }
            return build(
                    template,
                    AlimtalkType.DUE,
                    tenant,
                    roomName,
                    candidate,
                    settlement.rentAmount(),
                    settlement.maintenanceAmount(),
                    settlement.remainingAmount(),
                    null,
                    List.of());
        }
        return AlimtalkResolution.blocked(reason);
    }

    /**
     * 납부 예정일이 지난 모든 미정산 회차를 하나의 고지서로 만든다.
     *
     * <p>부분 납부·과거 정책·일회 청구는 공용 수납 계산기의 회차별 잔액을 그대로 사용한다. 가장 오래된 귀속월은
     * 기존 요청 확인 기준으로 유지하지만 금액과 본문의 범위는 해당 임차인의 전체 미납분이다.
     */
    public AlimtalkResolution createOverdue(
            AlimtalkTemplateView template, Tenant tenant, String roomName, BillingData billingData, LocalDate today) {
        PaymentAccountSnapshot account = tenantBillingDataLoader.toPaymentAccount(tenant, billingData);
        YearMonth currentMonth = YearMonth.from(today);
        OutstandingCalculation outstanding = paymentRuleEngine.calculateOutstanding(account, today, currentMonth);
        List<OutstandingInstallment> installments = outstanding.installments();
        if (installments.isEmpty()) {
            return AlimtalkResolution.blocked(AlimtalkBlockReason.NO_OUTSTANDING);
        }
        OutstandingInstallment oldest = installments.getFirst();
        int elapsedDays = (int) ChronoUnit.DAYS.between(oldest.dueDate(), today);
        List<AlimtalkInvoiceInstallment> coveredInstallments = installments.stream()
                .map(installment -> AlimtalkInvoiceInstallment.of(
                        installment.billingMonth(),
                        installment.dueDate(),
                        installment.totalCharge(),
                        installment.paidAmount(),
                        installment.remainingAmount()))
                .toList();
        long rentAmount = installments.stream()
                .mapToLong(OutstandingInstallment::rentAmount)
                .sum();
        long maintenanceAmount = installments.stream()
                .mapToLong(OutstandingInstallment::maintenanceAmount)
                .sum();
        long amount = installments.stream()
                .mapToLong(OutstandingInstallment::remainingAmount)
                .sum();
        return build(
                template,
                AlimtalkType.OVERDUE,
                tenant,
                roomName,
                oldest.billingMonth(),
                rentAmount,
                maintenanceAmount,
                amount,
                elapsedDays,
                coveredInstallments);
    }

    /** 수신 전화번호와 표시 문자열을 검증한 뒤 템플릿 변수·본문을 함께 구성한다. 공급자가 처리하기 어려운 입력은 발송 차단 사유로 반환한다. */
    private AlimtalkResolution build(
            AlimtalkTemplateView template,
            AlimtalkType type,
            Tenant tenant,
            String roomName,
            YearMonth billingMonth,
            long rentAmount,
            long maintenanceAmount,
            long amount,
            Integer elapsedDays,
            List<AlimtalkInvoiceInstallment> coveredInstallments) {
        ApprovedAlimtalkSnapshot snapshot = template.snapshot();
        if (snapshot != null && !snapshot.isSendableFor(template.pfId(), template.templateId())) {
            return AlimtalkResolution.blocked(AlimtalkBlockReason.UNAVAILABLE);
        }
        if (!AlimtalkPhone.isSendable(tenant.getPhone())) {
            return AlimtalkResolution.blocked(AlimtalkBlockReason.PHONE_INVALID);
        }
        String phone = AlimtalkPhone.normalize(tenant.getPhone());
        List<String> textTemplates = new ArrayList<>();
        collectText(textTemplates, template.body());
        collectText(textTemplates, template.title());
        Map<String, Object> templateOptions = snapshot == null ? Map.of() : snapshot.templateOptions();
        if (snapshot != null) {
            collectText(textTemplates, snapshot.emphasizeSubtitle());
            collectText(textTemplates, snapshot.extra());
            collectText(textTemplates, snapshot.ad());
            collectText(textTemplates, templateOptions);
        }
        String subject = textTemplates.stream().anyMatch(text -> text.contains(VARIABLE_TENANT_NAME))
                ? TenantDisplayLabel.location(tenant, roomName)
                : TenantDisplayLabel.subject(tenant, roomName);
        if (!isValidDisplayText(tenant.getName(), MAX_NAME_LENGTH)
                || !isValidDisplayText(subject, MAX_SUBJECT_LENGTH)) {
            return AlimtalkResolution.blocked(AlimtalkBlockReason.DISPLAY_INVALID);
        }

        Map<String, String> availableVariables = new LinkedHashMap<>();
        availableVariables.put(VARIABLE_TENANT_NAME, tenant.getName());
        availableVariables.put(VARIABLE_SUBJECT, subject);
        String charge = TenantDisplayLabel.chargeSubject(tenant, rentAmount, maintenanceAmount);
        availableVariables.put(
                VARIABLE_CHARGE,
                coveredInstallments.isEmpty() ? charge : wholeOutstandingCharge(charge, coveredInstallments));
        availableVariables.put(
                VARIABLE_AMOUNT, NumberFormat.getIntegerInstance(Locale.KOREA).format(amount));
        if (elapsedDays != null) {
            availableVariables.put(VARIABLE_ELAPSED_DAYS, Integer.toString(elapsedDays));
        }

        Map<String, String> variables = templateVariables(
                textTemplates, snapshot == null ? List.of() : snapshot.variableNames(), availableVariables);
        if (variables == null) {
            return AlimtalkResolution.blocked(AlimtalkBlockReason.UNAVAILABLE);
        }
        Map<String, Object> renderedOptions = new LinkedHashMap<>();
        templateOptions.forEach((key, value) -> renderedOptions.put(key, renderValue(value, variables)));
        AlimtalkTemplatePresentation presentation = snapshot == null
                ? null
                : new AlimtalkTemplatePresentation(
                        snapshot.messageType(),
                        snapshot.emphasizeType(),
                        renderNullable(snapshot.emphasizeSubtitle(), variables),
                        renderNullable(snapshot.extra(), variables),
                        renderNullable(snapshot.ad(), variables));
        return AlimtalkResolution.sendable(new AlimtalkMessage(
                type,
                tenant.getTenantId(),
                billingMonth,
                amount,
                elapsedDays,
                phone,
                template.pfId(),
                template.templateId(),
                variables,
                render(template.body(), variables),
                coveredInstallments,
                renderNullable(template.title(), variables),
                renderedOptions,
                presentation));
    }

    /** 승인 본문과 제목에서 쓰는 변수만 제출하며 지원하지 않는 변수가 남으면 공급자 호출 전에 차단한다. */
    private static Map<String, String> templateVariables(
            List<String> templates, List<String> declaredVariables, Map<String, String> availableVariables) {
        Map<String, String> variables = new LinkedHashMap<>();
        List<String> names = new ArrayList<>(declaredVariables);
        for (String template : templates) {
            Matcher matcher = TEMPLATE_VARIABLE.matcher(template);
            while (matcher.find()) names.add(matcher.group());
        }
        for (String variable : names) {
            String value = availableVariables.get(variable);
            if (value == null || value.isBlank()) {
                return null;
            }
            variables.put(variable, value);
        }
        return variables;
    }

    private static void collectText(List<String> texts, Object value) {
        if (value instanceof String text) texts.add(text);
        else if (value instanceof Map<?, ?> fields) fields.values().forEach(item -> collectText(texts, item));
        else if (value instanceof List<?> values) values.forEach(item -> collectText(texts, item));
    }

    private static Object renderValue(Object value, Map<String, String> variables) {
        if (value instanceof String text) return render(text, variables);
        if (value instanceof Map<?, ?> fields) {
            Map<String, Object> rendered = new LinkedHashMap<>();
            fields.forEach((key, item) -> rendered.put((String) key, renderValue(item, variables)));
            return rendered;
        }
        if (value instanceof List<?> values)
            return values.stream().map(item -> renderValue(item, variables)).toList();
        return value;
    }

    private static String renderNullable(String template, Map<String, String> variables) {
        return template == null || template.isBlank() ? null : render(template, variables);
    }

    /** 연속한 귀속월을 범위로 묶되 완납한 중간 월은 포함하지 않아 실제 공급자 변수의 전체 미납 범위를 간결히 표현한다. */
    private static String wholeOutstandingCharge(String charge, List<AlimtalkInvoiceInstallment> installments) {
        List<String> ranges = new ArrayList<>();
        YearMonth start = installments.getFirst().billingMonth();
        YearMonth end = start;
        for (int index = 1; index < installments.size(); index++) {
            YearMonth month = installments.get(index).billingMonth();
            if (month.equals(end.plusMonths(1))) {
                end = month;
            } else {
                ranges.add(monthRange(start, end));
                start = month;
                end = month;
            }
        }
        ranges.add(monthRange(start, end));
        return charge + " 전체 미납분 (" + String.join(", ", ranges) + ") 합계";
    }

    /** 연도 경계를 포함해 귀속월 범위를 표시하며, 한 회차이면 시작월만 표시한다. */
    private static String monthRange(YearMonth start, YearMonth end) {
        String first = start.getYear() + "년 " + start.getMonthValue() + "월";
        if (start.equals(end)) {
            return first;
        }
        String last = start.getYear() == end.getYear()
                ? end.getMonthValue() + "월"
                : end.getYear() + "년 " + end.getMonthValue() + "월";
        return first + "~" + last;
    }

    /** 승인 템플릿 사본을 같은 변수 맵으로 치환한다. 실제 문구는 공급자가 승인 본문으로 렌더링한다. */
    private static String render(String template, Map<String, String> variables) {
        String body = template;
        for (Map.Entry<String, String> variable : variables.entrySet()) {
            body = body.replace(variable.getKey(), variable.getValue());
        }
        return body;
    }

    /** 템플릿에 삽입할 이름과 대상 문구가 비어 있거나 길이·허용 문자 제약을 벗어나지 않는지 확인한다. */
    private static boolean isValidDisplayText(String value, int maxLength) {
        return value != null
                && !value.isBlank()
                && value.length() <= maxLength
                && DISPLAY_TEXT.matcher(value).matches();
    }
}
