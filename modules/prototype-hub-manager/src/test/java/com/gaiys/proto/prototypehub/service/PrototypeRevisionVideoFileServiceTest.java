package com.gaiys.proto.prototypehub.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.gaiys.proto.prototypehub.configuration.properties.PrototypeHubStorageProperties;
import com.gaiys.proto.prototypehub.exception.PrototypeHubException;
import com.gaiys.proto.prototypehub.storage.work.FileWork;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HexFormat;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DefaultDataBufferFactory;
import org.springframework.http.codec.multipart.FilePart;
import org.springframework.transaction.reactive.TransactionSynchronization;
import org.springframework.transaction.reactive.TransactionSynchronizationManager;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

class PrototypeRevisionVideoFileServiceTest {
    @TempDir Path directory;

    @Test
    void cancelledAttemptWaitsActualWorkerFinallyAndPreventsLateWrites() {
        var attempt = new PrototypeRevisionVideoFileService.Attempt();
        assertTrue(attempt.beginWriting());
        var done = new AtomicBoolean();
        StepVerifier.create(attempt.closeWriting().doOnSuccess(ignored -> done.set(true)))
                .then(
                        () -> {
                            assertFalse(done.get());
                            assertFalse(attempt.beginWriting());
                            attempt.completeWriting();
                        })
                .verifyComplete();
        assertTrue(done.get());
    }

    @ParameterizedTest
    @CsvSource({"0,true,false", "0,false,true", "1,true,true", "2,true,false", "2,false,false"})
    void persistedOwnershipAndActualTransactionOutcomeControlCandidateCleanup(
            int status, boolean owned, boolean deleted) {
        var service = spy(new PrototypeRevisionVideoFileService(null, null, null, null));
        doReturn(Mono.empty()).when(service).delete("p", "path");
        var attempt = new PrototypeRevisionVideoFileService.Attempt();
        attempt.ownDirectory();
        var manager = mock(TransactionSynchronizationManager.class);
        var synchronization = ArgumentCaptor.forClass(TransactionSynchronization.class);
        assertTrue(attempt.enlist(manager));
        verify(manager).registerSynchronization(synchronization.capture());
        attempt.candidateOwned(owned);
        StepVerifier.create(service.release("p", "v", "path", attempt))
                .then(
                        () -> {
                            verify(service, never()).delete("p", "path");
                            synchronization
                                    .getValue()
                                    .afterCompletion(status)
                                    .block(Duration.ofSeconds(2));
                        })
                .verifyComplete();
        verify(service, times(deleted ? 1 : 0)).delete("p", "path");
    }

    @Test
    void failedCandidateDeletionPersistsExactProjectVersionAndFileCleanupTask() {
        var cleanup = mock(FileCleanupService.class);
        var service = spy(new PrototypeRevisionVideoFileService(null, null, cleanup, null));
        doReturn(Mono.error(new java.io.IOException())).when(service).delete("project", "path");
        when(cleanup.enqueueVideoFile("project", "version", "path")).thenReturn(Mono.empty());
        var attempt = new PrototypeRevisionVideoFileService.Attempt();
        attempt.ownDirectory();
        StepVerifier.create(service.release("project", "version", "path", attempt))
                .verifyComplete();
        verify(cleanup).enqueueVideoFile("project", "version", "path");
    }

    @Test
    void
            oversizeStreamingSubtitleDeletesOwnedDirectoryBeforeReturningAndNeverCallsBusinessOperation()
                    throws Exception {
        var properties = new PrototypeHubStorageProperties();
        properties.setRoot(directory);
        try (var work = new FileWork()) {
            var service =
                    new PrototypeRevisionVideoFileService(
                            properties, work, mock(FileCleanupService.class), null);
            var file = mock(FilePart.class);
            when(file.filename()).thenReturn("caption.vtt");
            when(file.content())
                    .thenReturn(
                            Flux.range(0, 17)
                                    .map(
                                            ignored ->
                                                    DefaultDataBufferFactory.sharedInstance.wrap(
                                                            new byte[65536])));
            var called = new AtomicBoolean();
            StepVerifier.create(
                            service.uploadCaption(
                                    "p",
                                    "v",
                                    file,
                                    4000,
                                    candidate -> {
                                        called.set(true);
                                        return Mono.empty();
                                    }))
                    .expectErrorSatisfies(
                            error ->
                                    assertEquals(
                                            "PROTOTYPE_HUB_VIDEO_FILE_TOO_LARGE",
                                            ((PrototypeHubException) error).getCode()))
                    .verify(Duration.ofSeconds(10));
            assertFalse(called.get());
            try (var paths = Files.list(directory.resolve("projects/p/videos"))) {
                assertEquals(0, paths.count());
            }
        }
    }

    @Test
    void cancellingAnActualInFlightStreamKeepsDirectoryUntilTheWorkerStops() throws Exception {
        var properties = new PrototypeHubStorageProperties();
        properties.setRoot(directory);
        CountDownLatch reading = new CountDownLatch(1),
                finishRead = new CountDownLatch(1),
                deleted = new CountDownLatch(1);
        try (var work = new FileWork()) {
            var service = spy(new PrototypeRevisionVideoFileService(properties, work, null, null));
            doAnswer(
                            call ->
                                    ((Mono<Void>) call.callRealMethod())
                                            .doOnSuccess(ignored -> deleted.countDown()))
                    .when(service)
                    .delete(eq("p"), anyString());
            DataBuffer buffer = mock(DataBuffer.class);
            when(buffer.readableByteCount()).thenReturn(1);
            when(buffer.asInputStream(false))
                    .thenReturn(
                            new java.io.InputStream() {
                                private boolean first = true;

                                @Override
                                public int read() {
                                    if (!first) return -1;
                                    first = false;
                                    reading.countDown();
                                    boolean interrupted = false;
                                    while (true) {
                                        try {
                                            finishRead.await();
                                            break;
                                        } catch (InterruptedException ignored) {
                                            interrupted = true;
                                        }
                                    }
                                    if (interrupted) Thread.currentThread().interrupt();
                                    return 'x';
                                }
                            });
            FilePart file = mock(FilePart.class);
            when(file.filename()).thenReturn("caption.vtt");
            when(file.content()).thenReturn(Flux.just(buffer));
            var subscription =
                    service.uploadCaption("p", "v", file, 4000, candidate -> Mono.empty())
                            .subscribe();
            try {
                assertTrue(reading.await(5, TimeUnit.SECONDS));
                subscription.dispose();
                verify(service, never()).delete(eq("p"), anyString());
                try (var paths = Files.list(directory.resolve("projects/p/videos"))) {
                    assertEquals(1, paths.count());
                }
            } finally {
                finishRead.countDown();
                subscription.dispose();
            }
            assertTrue(deleted.await(5, TimeUnit.SECONDS));
            try (var paths = Files.list(directory.resolve("projects/p/videos"))) {
                assertEquals(0, paths.count());
            }
        }
    }

    @Test
    void privateReadVerifiesHashSizeAndAttachmentHeadersWithoutAggregatingVideo() throws Exception {
        var properties = new PrototypeHubStorageProperties();
        properties.setRoot(directory);
        Path file = directory.resolve("projects/p/videos/file/content");
        Files.createDirectories(file.getParent());
        byte[] original;
        try (var stream = getClass().getResourceAsStream("/video/original.mp4")) {
            original = stream.readAllBytes();
        }
        Files.write(file, original);
        String digest =
                HexFormat.of().formatHex(PrototypeCreationReceiptService.sha256().digest(original));
        try (var work = new FileWork()) {
            var service = new PrototypeRevisionVideoFileService(properties, work, null, null);
            var response =
                    service.read(
                                    "p",
                                    "projects/p/videos/file/content",
                                    "原视频.mp4",
                                    original.length,
                                    digest,
                                    false)
                            .block(Duration.ofSeconds(5));
            assertEquals("private, no-store", response.getHeaders().getCacheControl());
            assertEquals("nosniff", response.getHeaders().getFirst("X-Content-Type-Options"));
            assertTrue(response.getHeaders().getContentDisposition().isAttachment());
            assertArrayEquals(original, response.getBody().getInputStream().readAllBytes());
            StepVerifier.create(
                            service.read(
                                    "p",
                                    "projects/p/videos/file/content",
                                    "x.mp4",
                                    original.length,
                                    "0".repeat(64),
                                    false))
                    .expectError(PrototypeHubException.class)
                    .verify();
            Files.writeString(file, "changed");
            StepVerifier.create(
                            service.read(
                                    "p",
                                    "projects/p/videos/file/content",
                                    "x.mp4",
                                    original.length,
                                    digest,
                                    false))
                    .expectError(PrototypeHubException.class)
                    .verify();
        }
    }
}
