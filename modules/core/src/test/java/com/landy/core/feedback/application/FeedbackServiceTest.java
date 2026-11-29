package com.landy.core.feedback.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.task.TaskExecutionAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import com.landy.core.feedback.domain.event.FeedbackIntentSubmittedEvent;
import com.landy.core.feedback.implementation.ContractRegistrationCancelFeedbackRecorder;
import com.landy.core.feedback.implementation.FeedbackIntentRecorder;
import com.landy.core.feedback.infra.slack.SlackFeedbackEventListener;
import com.landy.core.feedback.infra.slack.SlackFeedbackNotifier;
import com.landy.core.global.config.AsyncConfig;
import com.landy.core.global.config.AsyncShutdownLifecycle;
import com.landy.usecases.feedback.application.dto.FeedbackIntentCommand;

class FeedbackServiceTest {

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = "account")
    void deliversFeedbackToSlackOutsideTheRequestThread(String entryPoint) {
        Clock clock = Clock.fixed(Instant.parse("2026-10-04T03:30:00Z"), ZoneOffset.UTC);
        BlockingQueue<Delivery> deliveries = new LinkedBlockingQueue<>();
        SlackFeedbackNotifier notifier = mock(SlackFeedbackNotifier.class);
        doAnswer(invocation -> {
                    deliveries.add(new Delivery(invocation.getArgument(0), Thread.currentThread()));
                    return null;
                })
                .when(notifier)
                .notify(any(FeedbackIntentSubmittedEvent.class));

        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(TaskExecutionAutoConfiguration.class))
                .withUserConfiguration(
                        AsyncConfig.class,
                        AsyncShutdownLifecycle.class,
                        FeedbackService.class,
                        FeedbackIntentRecorder.class,
                        SlackFeedbackEventListener.class)
                .withBean(Clock.class, () -> clock)
                .withBean(
                        ContractRegistrationCancelFeedbackRecorder.class,
                        () -> mock(ContractRegistrationCancelFeedbackRecorder.class))
                .withBean(SlackFeedbackNotifier.class, () -> notifier)
                .withPropertyValues(
                        "spring.task.execution.shutdown.await-termination=true",
                        "spring.task.execution.shutdown.await-termination-period=5s")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    Thread requestThread = Thread.currentThread();

                    context.getBean(FeedbackService.class)
                            .notifyFeedbackIntent(1L, new FeedbackIntentCommand(entryPoint));

                    Delivery delivery = deliveries.poll(5, TimeUnit.SECONDS);
                    assertThat(delivery).isNotNull();
                    assertThat(delivery.event())
                            .isEqualTo(new FeedbackIntentSubmittedEvent(
                                    1L, entryPoint, LocalDateTime.of(2026, 10, 4, 3, 30)));
                    assertThat(delivery.thread()).isNotSameAs(requestThread);
                });
        verify(notifier).notify(any(FeedbackIntentSubmittedEvent.class));
    }

    private record Delivery(FeedbackIntentSubmittedEvent event, Thread thread) {}
}
