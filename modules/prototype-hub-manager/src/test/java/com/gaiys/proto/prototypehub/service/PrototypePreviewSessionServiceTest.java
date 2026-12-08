package com.gaiys.proto.prototypehub.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.gaiys.proto.prototypehub.entity.PrototypePreviewSessionEntity;
import com.gaiys.proto.prototypehub.entity.PrototypeProjectEntity;
import com.gaiys.proto.prototypehub.entity.PrototypeRevisionEntity;
import com.gaiys.proto.prototypehub.entity.PrototypeVersionEntity;
import com.gaiys.proto.prototypehub.exception.PrototypeHubException;
import com.gaiys.proto.prototypehub.service.PrototypeProjectAccessService.Action;
import com.gaiys.proto.prototypehub.service.PrototypeProjectAccessService.Actor;
import com.gaiys.proto.prototypehub.service.PrototypeProjectAccessService.Grant;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import org.hswebframework.ezorm.rdb.mapping.ReactiveRepository;
import org.hswebframework.ezorm.rdb.mapping.ReactiveUpdate;
import org.hswebframework.web.authorization.Authentication;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.reactive.TransactionalOperator;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

/** 同一短能力续期不得替换原型URL、扩大固定修订或复活失效授权；真实事务另由HTTP/PG验收。 */
@SuppressWarnings({"rawtypes", "unchecked"})
class PrototypePreviewSessionServiceTest {
    static final String TOKEN = "a".repeat(64);

    @Test
    void renewalPreservesRuntimeAndFixedRevisionAfterCurrentPointerChanges() {
        var f = new Fixture();
        f.version.setCurrentRevisionId("new-current");
        long before = System.currentTimeMillis();
        StepVerifier.create(f.service.renew("v", "r", TOKEN))
                .assertNext(
                        value -> {
                            assertEquals(
                                    "/api/prototype-hub/runtime/v/" + TOKEN,
                                    value.runtimeBaseUrl());
                            assertEquals(
                                    value.runtimeBaseUrl() + "/index.html", value.previewUrl());
                            assertTrue(
                                    value.expiresAt()
                                            >= before + PrototypePreviewSessionService.TTL_MILLIS);
                            assertTrue(value.expiresAt() > f.session.getExpiresAt());
                        })
                .verifyComplete();
        var order = inOrder(f.access);
        order.verify(f.access).current();
        order.verify(f.access).lockActiveUsers("u");
        order.verify(f.access).lockProject("p");
        verify(f.update).execute();
    }

    @Test
    void invalidTokenFailsBeforeIdentityOrDatabaseWork() {
        var f = new Fixture();
        denied(f.service.renew("v", "r", "invalid"));
        verifyNoInteractions(f.access, f.sessions, f.versions, f.update);
    }

    @Test
    void expiredOtherUserAndWrongScopeCannotRenew() {
        var expired = new Fixture();
        expired.session.setExpiresAt(System.currentTimeMillis() - 1);
        denied(expired.service.renew("v", "r", TOKEN));
        verify(expired.sessions, never()).createUpdate();
        var other = new Fixture();
        when(other.access.current()).thenReturn(Mono.just(new Actor("other", other.auth, false)));
        when(other.access.lockActiveUsers("other")).thenReturn(Mono.empty());
        denied(other.service.renew("v", "r", TOKEN));
        verify(other.access, never()).lockProject(anyString());
        for (String[] scope : new String[][] {{"other", "r"}, {"v", "other"}}) {
            var wrong = new Fixture();
            denied(wrong.service.renew(scope[0], scope[1], TOKEN));
            verify(wrong.sessions, never()).createUpdate();
        }
    }

    @Test
    void currentPermissionEpochDeletionAndStorageAreRechecked() {
        for (String reason :
                new String[] {"permission", "epoch", "deleted", "storage", "revision"}) {
            var f = new Fixture();
            switch (reason) {
                case "permission" ->
                        when(f.auth.hasPermission("prototype-hub-version", "query"))
                                .thenReturn(false);
                case "epoch" -> f.project.setAccessEpoch("revoked");
                case "deleted" -> f.version.setDeletedTime(System.currentTimeMillis());
                case "storage" -> f.revision.setStoragePath("different");
                case "revision" ->
                        when(f.revisions.require(f.version, "r")).thenReturn(Mono.empty());
                default -> fail(reason);
            }
            denied(f.service.renew("v", "r", TOKEN));
            verify(f.sessions, never()).createUpdate();
        }
    }

    @Test
    void prunedOrExpiredDuringValidationDoesNotReturnAUsableRenewal() {
        var f = new Fixture();
        when(f.update.execute()).thenReturn(Mono.just(0));
        denied(f.service.renew("v", "r", TOKEN));
    }

    private static void denied(Mono<?> operation) {
        StepVerifier.create(operation)
                .expectErrorSatisfies(
                        error -> {
                            var value = assertInstanceOf(PrototypeHubException.class, error);
                            assertEquals("PROTOTYPE_HUB_PREVIEW_ACCESS_DENIED", value.getCode());
                        })
                .verify();
    }

    static final class Fixture {
        final PrototypeProjectAccessService access = mock(PrototypeProjectAccessService.class);
        final ReactiveRepository<PrototypeVersionEntity, String> versions =
                mock(ReactiveRepository.class);
        final ReactiveRepository<PrototypePreviewSessionEntity, String> sessions =
                mock(ReactiveRepository.class);
        final ReactiveUpdate update = mock(ReactiveUpdate.class, RETURNS_SELF);
        final PrototypeRevisionService revisions = mock(PrototypeRevisionService.class);
        final Authentication auth = mock(Authentication.class);
        final PrototypePreviewSessionEntity session = new PrototypePreviewSessionEntity();
        final PrototypeProjectEntity project = new PrototypeProjectEntity();
        final PrototypeVersionEntity version = new PrototypeVersionEntity();
        final PrototypeRevisionEntity revision = new PrototypeRevisionEntity();
        final PrototypePreviewSessionService service;

        Fixture() {
            try {
                session.setId(
                        HexFormat.of()
                                .formatHex(
                                        MessageDigest.getInstance("SHA-256")
                                                .digest(
                                                        TOKEN.getBytes(
                                                                StandardCharsets.US_ASCII))));
            } catch (Exception impossible) {
                throw new AssertionError(impossible);
            }
            session.setUserId("u");
            session.setProjectId("p");
            session.setVersionId("v");
            session.setRevisionId("r");
            session.setStoragePath("snapshot");
            session.setAccessEpoch("epoch");
            session.setExpiresAt(System.currentTimeMillis() + 10000);
            project.setId("p");
            project.setAccessEpoch("epoch");
            version.setId("v");
            version.setProjectId("p");
            revision.setId("r");
            revision.setStoragePath("snapshot");
            revision.setEntryFile("index.html");
            var actor = new Actor("u", auth, false);
            when(access.current()).thenReturn(Mono.just(actor));
            when(access.actor("u")).thenReturn(Mono.just(actor));
            when(access.lockActiveUsers("u")).thenReturn(Mono.empty());
            when(access.lockProject("p")).thenReturn(Mono.empty());
            when(auth.hasPermission("prototype-hub-version", "query")).thenReturn(true);
            when(access.requireProject(actor, "p", Action.READ, false))
                    .thenReturn(Mono.just(new Grant(project, "viewer")));
            when(versions.findById("v")).thenReturn(Mono.just(version));
            when(sessions.findById(session.getId())).thenReturn(Mono.just(session));
            when(revisions.require(version, "r")).thenReturn(Mono.just(revision));
            when(sessions.createUpdate()).thenReturn(update);
            when(update.execute()).thenReturn(Mono.just(1));
            var transactions = mock(TransactionalOperator.class);
            when(transactions.transactional(any(Mono.class)))
                    .thenAnswer(call -> call.getArgument(0));
            service =
                    new PrototypePreviewSessionService(
                            access, versions, sessions, transactions, revisions);
        }
    }
}
