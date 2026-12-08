package com.gaiys.proto.prototypehub.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.gaiys.proto.prototypehub.service.license.PrototypeAdvancedFeaturePolicy;
import com.gaiys.proto.prototypehub.service.license.PrototypeAdvancedFeaturePolicy.Feature;
import com.gaiys.proto.prototypehub.web.PrototypeLicenseController;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

@SuppressWarnings("unchecked")
class PrototypeLicenseCatalogTest {
    @Test
    void absentModuleReturnsExplicitEmptyCatalogAndInstalledModuleSuppliesItsOwnDefinitions() {
        ObjectProvider<PrototypeAdvancedFeaturePolicy> policies = mock(ObjectProvider.class);
        var service =
                new PrototypeLicenseService(null, null, null, null, null, policies, null, null);
        var absent = service.features();
        assertEquals(1, absent.schemaVersion());
        assertFalse(absent.moduleAvailable());
        assertTrue(absent.features().isEmpty());
        var policy = mock(PrototypeAdvancedFeaturePolicy.class);
        var list =
                new ArrayList<>(
                        List.of(
                                new Feature(
                                        "business-feature", "示例功能", "Example", List.of("Legacy"))));
        when(policies.getIfAvailable()).thenReturn(policy);
        when(policy.features()).thenReturn(list);
        var installed = service.features();
        assertTrue(installed.moduleAvailable());
        assertEquals("business-feature", installed.features().getFirst().id());
        list.clear();
        assertEquals(1, installed.features().size());
        assertThrows(UnsupportedOperationException.class, () -> installed.features().clear());
    }

    @Test
    void controllerCannotReadCatalogBeforeCurrentAdministratorCheckCompletes() {
        var service = mock(PrototypeLicenseService.class);
        var access = mock(PrototypeProjectAccessService.class);
        when(access.requireAdministrator())
                .thenReturn(Mono.error(new IllegalStateException("denied")));
        StepVerifier.create(new PrototypeLicenseController(service, access).features())
                .expectErrorMessage("denied")
                .verify();
        verifyNoInteractions(service);
    }
}
