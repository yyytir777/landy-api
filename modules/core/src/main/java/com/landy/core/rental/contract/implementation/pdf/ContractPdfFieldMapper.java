package com.landy.core.rental.contract.implementation.pdf;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.landy.usecases.rental.contract.application.dto.ContractPdfRequest;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingTiming;

/** 보유한 계약 값만 표시하며 없는 정보를 추정하거나 합의 사항을 만들어 넣지 않는다. */
@Component
public class ContractPdfFieldMapper {
    private final java.time.Clock clock;

    public ContractPdfFieldMapper(java.time.Clock clock) {
        this.clock = clock;
    }

    /** 월세 계약의 보유 값을 표시하며 보증금 유무로 계약 유형을 바꾸지 않는다. */
    public ContractPdfValues map(ContractPdfRequest r) {
        Fields f = new Fields();
        f.put("contract.date", dateText(LocalDate.now(clock)));
        f.put("landlord.phone", r.landlordPhone());
        f.put("tenant.name", r.tenantName());
        f.put("tenant.phone", r.tenantPhone());
        f.put("property.address", r.propertyAddress());
        f.put("property.detailAddress", r.roomName());
        f.put(
                "deposit.display",
                "금 " + koreanMoney(r.deposit()) + " (₩ " + String.format(Locale.ROOT, "%,d", r.deposit()) + ")원정");
        f.put(
                "monthlyRent",
                "금 " + koreanMoney(r.rentPrice()) + " (₩ " + String.format(Locale.ROOT, "%,d", r.rentPrice()) + ")원정은 "
                        + (r.billingTiming() == ExternalBillingTiming.PREPAID ? "선불로" : "후불로")
                        + " 매월 " + r.paymentDay() + "일에 지불한다.");
        f.put(
                "term.line1",
                "제 2 조 (존속기간) 임대인은 위 부동산을 임대차 목적대로 사용·수익할 수 있는 상태로 " + dateText(r.startDate()) + "까지 임차인에게 인도하며,");
        f.put("term.line2", "임대차 기간은 인도일로부터 " + dateText(r.endDate()) + "까지로 한다.");
        f.put(
                "managementFee",
                "월 관리비: 금 " + koreanMoney(r.managementFee()) + " (₩ "
                        + String.format(Locale.ROOT, "%,d", r.managementFee()) + ")원");
        f.checks.add("leaseKind.MONTHLY");
        return new ContractPdfValues(f.text, f.checks);
    }

    private static String dateText(LocalDate date) {
        return date == null
                ? "    년   월   일"
                : date.getYear() + "년 " + date.getMonthValue() + "월 " + date.getDayOfMonth() + "일";
    }

    /** long 금액을 네 자리 단위로 읽어 0과 미입력을 구별한다. */
    static String koreanMoney(Long value) {
        if (value == null) return null;
        if (value < 0) throw new IllegalArgumentException("amount: negative");
        if (value == 0) return "영";
        String[] groups = {"", "만", "억", "조", "경"};
        String[] digits = {"", "일", "이", "삼", "사", "오", "육", "칠", "팔", "구"};
        String[] units = {"", "십", "백", "천"};
        String result = "";
        long rest = value;
        int group = 0;
        while (rest > 0) {
            int chunk = (int) (rest % 10000);
            String part = "";
            int position = 0;
            while (chunk > 0) {
                int digit = chunk % 10;
                if (digit != 0) part = ((digit == 1 && position > 0) ? "" : digits[digit]) + units[position] + part;
                chunk /= 10;
                position++;
            }
            if (!part.isEmpty()) result = part + groups[group] + result;
            rest /= 10000;
            group++;
        }
        return result;
    }

    private static class Fields {

        private final Map<String, String> text = new HashMap<>();
        private final Set<String> checks = new HashSet<>();
        /** 빈 선택 입력은 원본을 보존한다. */
        void put(String id, Object value) {
            if (value != null && !value.toString().isBlank()) text.put(id, value.toString());
        }
    }
}
