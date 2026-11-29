package com.landy.core.rental.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import tools.jackson.databind.json.JsonMapper;

import com.landy.core.rental.domain.vo.Money;
import com.landy.usecases.rental.application.dto.RentalInputConstraints;

class RentalContractBoundaryTest {

    /**
     * 입력 전용 값은 toDomain만, 응답 전용 값은 toContract만 둔다. 있는 방향은 이름이 같은 값으로 빠짐없이 변환해야 하고,
     * 양방향이면 왕복 결과도 원래 값이어야 한다.
     */
    @ParameterizedTest(name = "{0}.{1}의 공개 값은 기존 JSON과 도메인 의미를 보존한다")
    @MethodSource("publicEnumContracts")
    void publicEnumsPreserveJsonValuesAndExplicitMappings(String context, String name, String mapperName)
            throws ReflectiveOperationException {
        Class<?> contractType =
                Class.forName("com.landy.usecases.rental." + context + ".application.type.External" + name);
        Class<?> domainType = Class.forName("com.landy.core.rental." + context + ".domain.type." + name);
        Class<?> mapperType = Class.forName("com.landy.core.rental." + context + ".implementation." + mapperName);
        Method toDomain = findMapping(mapperType, "toDomain", contractType);
        Method toContract = findMapping(mapperType, "toContract", domainType);
        assertThat(toDomain != null || toContract != null)
                .as("%s는 적어도 한 방향의 명시적 변환을 가져야 한다", name)
                .isTrue();
        List<String> domainCodes = Arrays.stream(domainType.getEnumConstants())
                .map(value -> ((Enum<?>) value).name())
                .toList();
        List<String> contractCodes = Arrays.stream(contractType.getEnumConstants())
                .map(value -> ((Enum<?>) value).name())
                .toList();
        assertThat(contractCodes).containsExactlyElementsOf(domainCodes);

        JsonMapper jsonMapper = new JsonMapper();
        for (Object contractValue : contractType.getEnumConstants()) {
            String code = ((Enum<?>) contractValue).name();
            String json = jsonMapper.writeValueAsString(contractValue);
            assertThat(json).isEqualTo('"' + code + '"');
            assertThat(jsonMapper.readValue(json, contractType)).isSameAs(contractValue);
            Object sameNamedDomainValue = Arrays.stream(domainType.getEnumConstants())
                    .filter(value -> ((Enum<?>) value).name().equals(code))
                    .findFirst()
                    .orElseThrow();
            assertThat(json).isEqualTo(jsonMapper.writeValueAsString(sameNamedDomainValue));
        }
        if (toDomain != null) {
            assertThat(toDomain.invoke(null, new Object[] {null})).isNull();
            for (Object contractValue : contractType.getEnumConstants()) {
                Object domainValue = toDomain.invoke(null, contractValue);
                assertThat(((Enum<?>) domainValue).name()).isEqualTo(((Enum<?>) contractValue).name());
                if (toContract != null) {
                    assertThat(toContract.invoke(null, domainValue)).isSameAs(contractValue);
                }
            }
        }
        if (toContract != null) {
            assertThat(toContract.invoke(null, new Object[] {null})).isNull();
            for (Object domainValue : domainType.getEnumConstants()) {
                Object contractValue = toContract.invoke(null, domainValue);
                assertThat(((Enum<?>) contractValue).name()).isEqualTo(((Enum<?>) domainValue).name());
                if (toDomain != null) {
                    assertThat(toDomain.invoke(null, contractValue)).isSameAs(domainValue);
                }
            }
        }
    }

    private static Method findMapping(Class<?> mapperType, String name, Class<?> parameterType) {
        try {
            return mapperType.getMethod(name, parameterType);
        } catch (NoSuchMethodException ignored) {
            return null;
        }
    }

    @Test
    void publicAmountLimitMatchesTheDomainInvariant() {
        assertThat(RentalInputConstraints.MAX_AMOUNT).isEqualTo(Money.MAX_WON);
    }

    private static Stream<Arguments> publicEnumContracts() {
        return Stream.of(
                Arguments.of("tenant", "BillingTiming", "TenantContractMapper"),
                Arguments.of("tenant", "BillingCycle", "TenantContractMapper"),
                Arguments.of("tenant", "ContractType", "TenantContractMapper"),
                Arguments.of("tenant", "TenantCollectionStatus", "TenantContractMapper"),
                Arguments.of("tenant", "TenantContractStatus", "TenantContractMapper"),
                Arguments.of("payment", "PaymentSource", "PaymentContractMapper"),
                Arguments.of("expense", "ExpenseCategory", "ExpenseContractMapper"),
                Arguments.of("expense", "ExpenseScope", "ExpenseContractMapper"),
                Arguments.of("expense", "ExpenseType", "ExpenseContractMapper"),
                Arguments.of("expense", "RecurrenceFrequency", "ExpenseContractMapper"),
                Arguments.of("alimtalk", "AlimtalkType", "AlimtalkContractMapper"),
                Arguments.of("alimtalk", "AlimtalkStatus", "AlimtalkContractMapper"),
                Arguments.of("alimtalk", "AlimtalkBlockReason", "AlimtalkContractMapper"));
    }
}
