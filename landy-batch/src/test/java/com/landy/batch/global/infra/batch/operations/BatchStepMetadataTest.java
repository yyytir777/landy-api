package com.landy.batch.global.infra.batch.operations;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.batch.core.step.Step;
import org.springframework.batch.core.step.item.ChunkOrientedStep;
import org.springframework.batch.core.step.tasklet.TaskletStep;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.RegexPatternTypeFilter;
import org.springframework.util.ReflectionUtils;

import com.landy.batch.global.infra.batch.BatchOperationsContract;

class BatchStepMetadataTest {

    @Test
    @DisplayName("모든 실제 JobConfig의 Step 이름과 처리 형태가 관리자와 공유하는 운영 계약에 일치한다")
    void contractMatchesEveryConfiguredStep() throws ReflectiveOperationException {
        Map<String, String> configuredKinds = configuredStepKinds();

        assertThat(configuredKinds).isNotEmpty();
        assertThat(BatchOperationsContract.stepKinds()).containsExactlyInAnyOrderEntriesOf(configuredKinds);
    }

    /**
     * 설정 클래스를 자동으로 찾으므로 새 JobConfig나 Step을 추가하고 계약 갱신을 빠뜨려도 실패한다.
     * 실제 Step을 구성하되 collaborator는 mock으로 주입하고 실행하지 않아 DB·외부 발송은 발생하지 않는다.
     */
    private Map<String, String> configuredStepKinds() throws ReflectiveOperationException {
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new RegexPatternTypeFilter(Pattern.compile("com\\.landy\\..*JobConfig")));
        Map<String, String> configuredKinds = new HashMap<>();
        for (BeanDefinition definition : scanner.findCandidateComponents("com.landy")) {
            Class<?> configurationType = Class.forName(definition.getBeanClassName());
            Object configuration = configurationType.getDeclaredConstructor().newInstance();
            for (Method factory : configurationType.getDeclaredMethods()) {
                if (!factory.isAnnotationPresent(Bean.class) || !Step.class.isAssignableFrom(factory.getReturnType())) {
                    continue;
                }
                Object[] dependencies = Arrays.stream(factory.getParameterTypes())
                        .map(this::dependency)
                        .toArray();
                ReflectionUtils.makeAccessible(factory);
                Step step = (Step) factory.invoke(configuration, dependencies);
                String previousKind = configuredKinds.put(step.getName(), kindOf(step));
                assertThat(previousKind).as("Step 이름 중복: %s", step.getName()).isNull();
            }
        }
        return configuredKinds;
    }

    private Object dependency(Class<?> dependencyType) {
        if (dependencyType == int.class) {
            return 10;
        }
        return mock(dependencyType);
    }

    private String kindOf(Step step) {
        if (step instanceof ChunkOrientedStep<?, ?>) {
            return "CHUNK";
        }
        if (step instanceof TaskletStep) {
            return "TASKLET";
        }
        return "UNKNOWN";
    }
}
