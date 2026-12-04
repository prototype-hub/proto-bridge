package com.gaiys.proto.prototypehub.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.gaiys.proto.prototypehub.entity.PrototypeCreationReceiptEntity;
import com.gaiys.proto.prototypehub.entity.PrototypeProjectEntity;
import com.gaiys.proto.prototypehub.exception.PrototypeHubException;
import com.gaiys.proto.prototypehub.web.request.ProjectRequest;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.reactive.TransactionalOperator;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

class PrototypeProjectTypeCompatibilityTest {
    @Test
    void persistedLegacyPrototypeReceiptReplaysWithOmittedOrExplicitType() {
        var receipts = spy(new PrototypeCreationReceiptService());
        var legacy =
                receipts.request("actor", "create-project", "", "same-key", "Release", null, null);
        var saved = new PrototypeCreationReceiptEntity();
        saved.setId(legacy.id());
        saved.setFingerprint(legacy.fingerprint());
        saved.setResourceId("old-project");
        doReturn(Mono.just(saved)).when(receipts).findById(legacy.id());
        var service = new PrototypeProjectService(null, receipts, null, null, null);
        for (String type : new String[] {null, "prototype"}) {
            var request =
                    service.creationRequest(
                            new ProjectRequest(" Release ", null, null, type), "actor", "same-key");
            StepVerifier.create(receipts.replay(request, Mono::just))
                    .expectNext("old-project")
                    .verifyComplete();
        }
        var design =
                service.creationRequest(
                        new ProjectRequest("Release", null, null, "ui_design"),
                        "actor",
                        "same-key");
        StepVerifier.create(receipts.replay(design, Mono::just))
                .expectErrorSatisfies(
                        error -> assertEquals(409, ((PrototypeHubException) error).getStatus()))
                .verify();
    }

    @Test
    void updateRejectsTypeChangeBeforeMetadataPersistence() {
        var access = mock(PrototypeProjectAccessService.class);
        var tx = mock(TransactionalOperator.class);
        when(tx.transactional(any(Mono.class))).thenAnswer(call -> call.getArgument(0));
        var project = new PrototypeProjectEntity();
        project.setId("project");
        project.setProjectType("ui_design");
        when(access.lockProject("project")).thenReturn(Mono.empty());
        when(access.requireProject("project", PrototypeProjectAccessService.Action.EDIT))
                .thenReturn(Mono.just(new PrototypeProjectAccessService.Grant(project, "owner")));
        var service = spy(new PrototypeProjectService(null, null, tx, access, null));
        doReturn(Mono.just(1)).when(service).updateById("project", project);
        StepVerifier.create(
                        service.update(
                                "project",
                                new ProjectRequest("Changed", null, null, "prototype"),
                                "actor"))
                .expectErrorSatisfies(
                        error -> assertEquals(400, ((PrototypeHubException) error).getStatus()))
                .verify();
        verify(service, never()).updateById("project", project);
    }

    @Test
    void omittedTypePreservesDesignDuringOrdinaryMetadataUpdate() {
        var access = mock(PrototypeProjectAccessService.class);
        var tx = mock(TransactionalOperator.class);
        when(tx.transactional(any(Mono.class))).thenAnswer(call -> call.getArgument(0));
        var project = new PrototypeProjectEntity();
        project.setId("project");
        project.setProjectType("ui_design");
        when(access.lockProject("project")).thenReturn(Mono.empty());
        when(access.requireProject("project", PrototypeProjectAccessService.Action.EDIT))
                .thenReturn(Mono.just(new PrototypeProjectAccessService.Grant(project, "owner")));
        var service = spy(new PrototypeProjectService(null, null, tx, access, null));
        doReturn(Mono.just(1)).when(service).updateById("project", project);
        StepVerifier.create(
                        service.update(
                                "project", new ProjectRequest("Changed", null, null), "actor"))
                .expectNext(project)
                .verifyComplete();
        assertEquals("ui_design", project.getProjectType());
        assertEquals("Changed", project.getName());
    }
}
