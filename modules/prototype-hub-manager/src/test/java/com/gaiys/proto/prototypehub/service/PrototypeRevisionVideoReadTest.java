package com.gaiys.proto.prototypehub.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.gaiys.proto.prototypehub.entity.PrototypeRevisionEntity;
import com.gaiys.proto.prototypehub.entity.PrototypeRevisionVideoEntity;
import com.gaiys.proto.prototypehub.entity.PrototypeVersionEntity;
import com.gaiys.proto.prototypehub.exception.PrototypeHubException;
import com.gaiys.proto.prototypehub.service.PrototypeProjectAccessService.Action;
import com.gaiys.proto.prototypehub.service.PrototypeProjectAccessService.Actor;
import org.hswebframework.ezorm.rdb.mapping.ReactiveQuery;
import org.hswebframework.ezorm.rdb.mapping.ReactiveRepository;
import org.hswebframework.web.authorization.Authentication;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.http.ResponseEntity;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

class PrototypeRevisionVideoReadTest {
    @Test
    void privateReadChecksCurrentPermissionAgainAfterIntegrityIo() {
        var f = new Fixture();
        when(f.query.fetch()).thenReturn(Flux.just(f.row));
        when(f.files.read("p", "video-path", "video.mp4", 2L, "video-hash", false))
                .thenReturn(
                        Mono.defer(
                                () -> {
                                    when(f.access.actor("u"))
                                            .thenReturn(
                                                    Mono.error(
                                                            PrototypeProjectAccessService
                                                                    .roleDenied()));
                                    return Mono.just(f.content);
                                }));
        StepVerifier.create(f.service.read("v", "r", "video", false))
                .expectErrorMatches(
                        error -> error instanceof PrototypeHubException p && p.getStatus() == 403)
                .verify();
        verify(f.access, times(2)).current();
        verify(f.access, times(2)).actor("u");
    }

    @Test
    void replacedCaptionCannotReturnAnAlreadyReadOldResource() {
        var f = new Fixture();
        var changed = row();
        changed.setCaptionStoragePath("new-caption-path");
        changed.setCaptionSha256("new-caption-hash");
        when(f.query.fetch()).thenReturn(Flux.just(f.row), Flux.just(changed));
        when(f.files.read("p", "caption-path", "captions.vtt", 3L, "caption-hash", true))
                .thenReturn(Mono.just(f.content));
        StepVerifier.create(f.service.read("v", "r", "video", true))
                .expectErrorMatches(
                        error ->
                                error instanceof PrototypeHubException p
                                        && p.getCode().equals("PROTOTYPE_HUB_VIDEO_FILE_MISSING"))
                .verify();
    }

    @Test
    void unchangedOriginalMayBeReadAfterIndependentConfigurationChanges() {
        var f = new Fixture();
        var changed = row();
        changed.setConfigVersion(1L);
        changed.setTitle("Changed title");
        when(f.query.fetch()).thenReturn(Flux.just(f.row), Flux.just(changed));
        when(f.files.read("p", "video-path", "video.mp4", 2L, "video-hash", false))
                .thenReturn(Mono.just(f.content));
        StepVerifier.create(f.service.read("v", "r", "video", false))
                .assertNext(result -> assertSame(f.content, result))
                .verifyComplete();
    }

    private static PrototypeRevisionVideoEntity row() {
        var row = new PrototypeRevisionVideoEntity();
        row.setId("video");
        row.setStoragePath("video-path");
        row.setFileName("video.mp4");
        row.setFileSize(2L);
        row.setSha256("video-hash");
        row.setProjectId("p");
        row.setCaptionStoragePath("caption-path");
        row.setCaptionFileName("captions.vtt");
        row.setCaptionSize(3L);
        row.setCaptionSha256("caption-hash");
        return row;
    }

    private static final class Fixture {
        final ReactiveRepository<PrototypeRevisionVideoEntity, String> videos =
                mock(ReactiveRepository.class);
        final ReactiveQuery<PrototypeRevisionVideoEntity> query =
                mock(ReactiveQuery.class, RETURNS_SELF);
        final PrototypeRevisionVideoFileService files =
                mock(PrototypeRevisionVideoFileService.class);
        final PrototypeProjectAccessService access = mock(PrototypeProjectAccessService.class);
        final PrototypeRevisionVideoEntity row = row();
        final ResponseEntity<Resource> content =
                ResponseEntity.ok(new ByteArrayResource(new byte[2]));
        final PrototypeRevisionVideoService service;

        Fixture() {
            var auth = mock(Authentication.class);
            when(auth.hasPermission("prototype-hub-version", "query")).thenReturn(true);
            var actor = new Actor("u", auth, false);
            var version = new PrototypeVersionEntity();
            version.setId("v");
            version.setProjectId("p");
            var revision = new PrototypeRevisionEntity();
            revision.setId("r");
            var revisions = mock(PrototypeRevisionService.class);
            when(access.current()).thenReturn(Mono.just(actor));
            when(access.actor("u")).thenReturn(Mono.just(actor));
            when(access.requireVersion(actor, "v", Action.READ, true))
                    .thenReturn(Mono.just(version));
            when(revisions.require(version, "r")).thenReturn(Mono.just(revision));
            when(videos.createQuery()).thenReturn(query);
            service =
                    new PrototypeRevisionVideoService(
                            videos, files, access, revisions, null, null, null, new ObjectMapper());
        }
    }
}
