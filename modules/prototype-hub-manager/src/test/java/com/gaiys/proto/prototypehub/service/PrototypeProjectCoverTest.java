package com.gaiys.proto.prototypehub.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.gaiys.proto.prototypehub.configuration.properties.PrototypeHubStorageProperties;
import com.gaiys.proto.prototypehub.entity.PrototypeProjectEntity;
import com.gaiys.proto.prototypehub.exception.PrototypeHubException;
import com.gaiys.proto.prototypehub.service.PrototypeProjectAccessService.Action;
import com.gaiys.proto.prototypehub.storage.work.FileWork;
import com.gaiys.proto.prototypehub.web.request.ProjectRequest;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.imageio.ImageIO;
import org.hswebframework.ezorm.rdb.mapping.ReactiveRepository;
import org.hswebframework.ezorm.rdb.mapping.ReactiveUpdate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.transaction.reactive.TransactionalOperator;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

/** 验证真实图片读取权限与封面引用回收；原图片上传校验/取消测试由公共上传器覆盖。 */
class PrototypeProjectCoverTest {
    private static final String IMAGE = "a".repeat(43);
    @TempDir Path root;

    @Test
    void readsActualPngOnlyForCurrentCoverAndProjectReader() throws Exception {
        var access = mock(PrototypeProjectAccessService.class);
        var project = project();
        when(access.requireProject("p", Action.READ))
                .thenReturn(Mono.just(new PrototypeProjectAccessService.Grant(project, "viewer")));
        var properties = new PrototypeHubStorageProperties();
        properties.setRoot(root);
        var output = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(3, 2, BufferedImage.TYPE_INT_RGB), "png", output);
        byte[] png = output.toByteArray();
        Path file = root.resolve(PrototypeProjectCoverService.storagePath("p", project.getCover()));
        Files.createDirectories(file.getParent());
        Files.write(file, png);
        try (var work = new FileWork()) {
            var covers =
                    new PrototypeProjectCoverService(
                            access, null, null, null, properties, work, null);
            StepVerifier.create(covers.read("p", IMAGE))
                    .assertNext(
                            response -> {
                                assertEquals(
                                        "image/png",
                                        response.getHeaders().getContentType().toString());
                                assertEquals(
                                        "private, no-store",
                                        response.getHeaders().getCacheControl());
                                try {
                                    assertArrayEquals(
                                            png, response.getBody().getContentAsByteArray());
                                } catch (Exception error) {
                                    throw new AssertionError(error);
                                }
                            })
                    .verifyComplete();
            StepVerifier.create(covers.read("p", "b".repeat(43)))
                    .expectErrorSatisfies(
                            error -> assertEquals(404, ((PrototypeHubException) error).getStatus()))
                    .verify();
            when(access.requireProject("p", Action.READ))
                    .thenReturn(Mono.error(PrototypeHubException.missing("project")));
            StepVerifier.create(covers.read("p", IMAGE))
                    .expectError(PrototypeHubException.class)
                    .verify();
        }
    }

    @Test
    void removingOwnedCoverEnqueuesFileButLegacyExternalUrlNeverBecomesADeleteTarget() {
        var access = mock(PrototypeProjectAccessService.class);
        ReactiveRepository<PrototypeProjectEntity, String> projects =
                mock(ReactiveRepository.class);
        var update = mock(ReactiveUpdate.class, RETURNS_SELF);
        when(projects.createUpdate()).thenReturn(update);
        when(update.execute()).thenReturn(Mono.just(1));
        var cleanup = mock(FileCleanupService.class);
        String path = PrototypeProjectCoverService.storagePath("p", project().getCover());
        when(cleanup.enqueueReviewImage("p", null, path)).thenReturn(Mono.empty());
        var transactions = mock(TransactionalOperator.class);
        when(transactions.transactional(any(Mono.class))).thenAnswer(call -> call.getArgument(0));
        when(access.lockProject("p")).thenReturn(Mono.empty());
        var project = project();
        when(access.requireProject("p", Action.EDIT))
                .thenReturn(Mono.just(new PrototypeProjectAccessService.Grant(project, "owner")));
        var covers =
                new PrototypeProjectCoverService(
                        access, projects, null, cleanup, null, null, transactions);
        StepVerifier.create(covers.remove("p"))
                .assertNext(saved -> assertNull(saved.getCover()))
                .verifyComplete();
        verify(cleanup).enqueueReviewImage("p", null, path);
        project.setCover("https://example.com/legacy.png");
        StepVerifier.create(covers.remove("p"))
                .assertNext(saved -> assertNull(saved.getCover()))
                .verifyComplete();
        verifyNoMoreInteractions(cleanup);
        when(access.requireProject("p", Action.EDIT))
                .thenReturn(Mono.error(PrototypeHubException.missing("project")));
        clearInvocations(projects);
        StepVerifier.create(covers.remove("p")).expectError(PrototypeHubException.class).verify();
        verifyNoInteractions(projects);
    }

    @Test
    void metadataEditPreservesPersistedLegacyCoverAndRejectsArbitraryNewUrl() {
        var access = mock(PrototypeProjectAccessService.class);
        var transactions = mock(TransactionalOperator.class);
        when(transactions.transactional(any(Mono.class))).thenAnswer(call -> call.getArgument(0));
        var project = project();
        project.setCover("https://example.com/legacy.png");
        when(access.lockProject("p")).thenReturn(Mono.empty());
        when(access.requireProject("p", Action.EDIT))
                .thenReturn(Mono.just(new PrototypeProjectAccessService.Grant(project, "owner")));
        var service = spy(new PrototypeProjectService(null, null, transactions, access, null));
        doReturn(Mono.just(1)).when(service).updateById("p", project);
        StepVerifier.create(service.update("p", new ProjectRequest("Name", null, null), "actor"))
                .assertNext(
                        saved -> assertEquals("https://example.com/legacy.png", saved.getCover()))
                .verifyComplete();
        StepVerifier.create(
                        service.update(
                                "p",
                                new ProjectRequest("Name", null, "https://other.example/image.png"),
                                "actor"))
                .expectErrorSatisfies(
                        error ->
                                assertEquals(
                                        "PROTOTYPE_HUB_PROJECT_COVER_UPLOAD_REQUIRED",
                                        ((PrototypeHubException) error).getCode()))
                .verify();
        assertNull(PrototypeProjectCoverService.storagePath("other", project().getCover()));
        assertNull(
                PrototypeProjectCoverService.storagePath(
                        "p", "/prototype-hub/projects/p/cover/../secret"));
    }

    private static PrototypeProjectEntity project() {
        var project = new PrototypeProjectEntity();
        project.setId("p");
        project.setCover(PrototypeProjectCoverService.url("p", IMAGE));
        return project;
    }
}
