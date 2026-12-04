package com.gaiys.proto.prototypehub.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.gaiys.proto.prototypehub.entity.PrototypeRevisionEntity;
import com.gaiys.proto.prototypehub.entity.PrototypeShareEntity;
import com.gaiys.proto.prototypehub.entity.PrototypeVersionEntity;
import com.gaiys.proto.prototypehub.exception.PrototypeHubException;
import com.gaiys.proto.prototypehub.service.keys.PrototypeShareKeys;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

class PrototypeShareDownloadAccessTest {
    @Test
    void currentFlagAndKeyCannotComeFromDifferentShareReads() {
        var reads = new AtomicInteger();
        var denied = share(false);
        var later = share(true);
        var service =
                new PrototypeShareService(null, null, null, null, null, null, null, null) {
                    @Override
                    public Mono<PrototypeShareEntity> requireActive(String token) {
                        return Mono.just(reads.getAndIncrement() == 0 ? denied : later);
                    }
                };
        StepVerifier.create(
                        service.requireRevisionDownloadAccess(
                                "token", PrototypeShareKeys.derive(later, "rid"), "rid"))
                .expectErrorSatisfies(
                        error -> assertEquals(403, ((PrototypeHubException) error).getStatus()))
                .verify();
        assertEquals(1, reads.get());
    }

    @Test
    void allowingSnapshotStillRequiresCorrelatedFixedRevision() {
        var access = mock(PrototypeProjectAccessService.class);
        var revisions = mock(PrototypeRevisionService.class);
        var share = share(true);
        var version = new PrototypeVersionEntity();
        var revision = new PrototypeRevisionEntity();
        var service =
                new PrototypeShareService(null, null, null, null, access, revisions, null, null) {
                    @Override
                    public Mono<PrototypeShareEntity> requireActive(String token) {
                        return Mono.just(share);
                    }
                };
        when(access.correlatedVersion(share)).thenReturn(Mono.just(version));
        when(revisions.require(version, "rid")).thenReturn(Mono.just(revision));
        StepVerifier.create(
                        service.requireRevisionDownloadAccess(
                                "token", PrototypeShareKeys.derive(share, "rid"), "rid"))
                .expectNext(revision)
                .verifyComplete();
        share.setAllowDownload(null);
        StepVerifier.create(
                        service.requireRevisionDownloadAccess(
                                "token", PrototypeShareKeys.derive(share, "rid"), "rid"))
                .expectError(PrototypeHubException.class)
                .verify();
        verify(revisions, times(1)).require(version, "rid");
    }

    private static PrototypeShareEntity share(boolean allowed) {
        var share = new PrototypeShareEntity();
        share.setId("share");
        share.setVersionId("version");
        share.setRevisionMode("fixed");
        share.setRevisionId("rid");
        share.setAccessKey("self-authored-test-key");
        share.setAllowDownload(allowed);
        return share;
    }
}
