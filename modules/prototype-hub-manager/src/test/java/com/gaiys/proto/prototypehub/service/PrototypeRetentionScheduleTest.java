package com.gaiys.proto.prototypehub.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;
import static org.springframework.boot.availability.ReadinessState.ACCEPTING_TRAFFIC;
import static org.springframework.boot.availability.ReadinessState.REFUSING_TRAFFIC;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.availability.ApplicationAvailability;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;
import reactor.test.publisher.PublisherProbe;

@ExtendWith(MockitoExtension.class)
class PrototypeRetentionScheduleTest {
    @Mock ApplicationAvailability availability;
    @Mock PrototypeReviewService review;
    @Mock PrototypeReviewThreadService threads;
    @Mock PrototypeStatisticsService statistics;
    @Mock FileCleanupService cleanup;
    @Spy @InjectMocks PrototypeRetentionService retention;

    @Test
    void oneScheduledPublisherChecksReadinessOnEverySubscription() {
        var purge = PublisherProbe.<Void>empty();
        var files = PublisherProbe.<Void>empty();
        doReturn(purge.mono()).when(retention).purgeExpired();
        when(review.cleanupExpired()).thenReturn(Mono.empty());
        when(threads.cleanupEvents()).thenReturn(Mono.empty());
        when(statistics.cleanup()).thenReturn(Mono.empty());
        when(cleanup.retryPending()).thenReturn(files.mono());

        when(availability.getReadinessState()).thenReturn(REFUSING_TRAFFIC);
        var scheduled = retention.maintain();
        StepVerifier.create(scheduled).verifyComplete();
        purge.assertWasNotSubscribed();
        files.assertWasNotSubscribed();

        when(availability.getReadinessState()).thenReturn(ACCEPTING_TRAFFIC);
        StepVerifier.create(scheduled).verifyComplete();
        purge.assertWasSubscribed();
        files.assertWasSubscribed();

        when(availability.getReadinessState()).thenReturn(REFUSING_TRAFFIC);
        StepVerifier.create(scheduled).verifyComplete();
        assertEquals(1, purge.subscribeCount());
        assertEquals(1, files.subscribeCount());
    }
}
