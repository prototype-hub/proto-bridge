package com.gaiys.proto.prototypehub.service.content;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.gaiys.proto.prototypehub.exception.PrototypeHubException;
import java.util.List;
import org.junit.jupiter.api.Test;

class PrototypeContentCatalogTest {
    @Test
    void legacyTypeAndAbsentOptionalProviderKeepPrototypeAvailable() {
        var catalog = new PrototypeContentCatalog();
        assertEquals("prototype", PrototypeContentCatalog.canonical(null));
        assertNull(catalog.require(null));
        assertTrue(catalog.types().get(0).available());
        assertFalse(catalog.types().get(1).available());
        assertEquals(
                409,
                assertThrows(PrototypeHubException.class, () -> catalog.require("ui_design"))
                        .getStatus());
        assertThrows(PrototypeHubException.class, () -> catalog.validate(null, "design.fig"));
        catalog.validate(null, "prototype.ZIP");
    }

    @Test
    void installedProviderControlsAcceptedUploadTypeWithoutRelaxingPrototype() throws Exception {
        var provider = mock(PrototypeContentProvider.class);
        when(provider.projectType()).thenReturn("ui_design");
        when(provider.extension()).thenReturn(".fig");
        var catalog = new PrototypeContentCatalog();
        catalog.register(List.of(provider));
        assertTrue(catalog.types().get(1).available());
        catalog.validate("ui_design", "design.FIG");
        assertThrows(
                PrototypeHubException.class, () -> catalog.validate("ui_design", "prototype.zip"));
        assertThrows(
                PrototypeHubException.class, () -> catalog.validate("prototype", "design.fig"));
        assertThrows(
                PrototypeHubException.class, () -> PrototypeContentCatalog.canonical("arbitrary"));
        verify(provider, never()).importFiles(any(), any());
    }
}
