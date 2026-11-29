package com.gaiys.proto.prototypehub.service;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.gaiys.proto.prototypehub.exception.PrototypeHubException;
import com.gaiys.proto.prototypehub.service.validation.RevisionVideoConfiguration;
import com.gaiys.proto.prototypehub.web.info.PrototypePageInfo;
import com.gaiys.proto.prototypehub.web.info.RevisionVideoPoint;
import com.gaiys.proto.prototypehub.web.request.RevisionVideoRequests;
import com.gaiys.proto.prototypehub.web.response.RevisionVideoMutationResponse;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PrototypeRevisionVideoConfigurationTest {
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void configurationKeepsOrdinaryTextAndStableIdsInChronologicalOrder() {
        var child = PrototypePageInfo.page("Child", "child.html");
        var parent = PrototypePageInfo.page("Home", "index.html", List.of(child));
        var config =
                RevisionVideoConfiguration.of(
                        "<b>Title</b>",
                        null,
                        List.of(
                                new RevisionVideoPoint("z", 1, "Second", null, parent.pageId()),
                                new RevisionVideoPoint(
                                        "a", 1, "First", "line\ntext", child.pageId()),
                                new RevisionVideoPoint("zero", 0, "Start", "", null)),
                        json);
        assertEquals("<b>Title</b>", config.title());
        assertEquals("", config.description());
        assertEquals(
                List.of("zero", "a", "z"),
                config.points().stream().map(RevisionVideoPoint::id).toList());
        assertEquals("", config.points().getLast().notes());
        config.requirePages(List.of(parent));
        config.requireDuration(2);
        assertThrows(PrototypeHubException.class, () -> config.requireDuration(1));
        assertThrows(PrototypeHubException.class, () -> config.requirePages(List.of(child)));
    }

    @Test
    void duplicatesPointCountTotalUtf8SizeAndNulAreBounded() {
        var point = new RevisionVideoPoint("one", 0, "Title", "", null);
        assertThrows(
                PrototypeHubException.class,
                () -> RevisionVideoConfiguration.of("Title", "", List.of(point, point), json));
        assertThrows(
                PrototypeHubException.class,
                () ->
                        RevisionVideoConfiguration.of(
                                "Title", "", java.util.Collections.nCopies(101, point), json));
        var large =
                java.util.stream.IntStream.range(0, 12)
                        .mapToObj(
                                i ->
                                        new RevisionVideoPoint(
                                                "p" + i, i, "Title", "中".repeat(4000), null))
                        .toList();
        assertThrows(
                PrototypeHubException.class,
                () -> RevisionVideoConfiguration.of("Title", "", large, json));
        assertThrows(
                PrototypeHubException.class,
                () -> RevisionVideoConfiguration.of("\ufeff\u3000", "", List.of(), json));
        assertThrows(
                PrototypeHubException.class,
                () -> new RevisionVideoPoint("one", 0, "Title", "a\0b", null));
        var folder = PrototypePageInfo.folder("Folder", List.of());
        var config =
                RevisionVideoConfiguration.of(
                        "Title",
                        "",
                        List.of(new RevisionVideoPoint("one", 0, "Title", "", "folder")),
                        json);
        assertThrows(PrototypeHubException.class, () -> config.requirePages(List.of(folder)));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{\"id\":\"p\",\"timeMs\":0.5,\"title\":\"T\"}",
                "{\"id\":\"p\",\"timeMs\":\"0\",\"title\":\"T\"}",
                "{\"id\":\"p\",\"timeMs\":true,\"title\":\"T\"}",
                "{\"id\":\"p\",\"timeMs\":-1,\"title\":\"T\"}",
                "{\"id\":\"p\",\"timeMs\":0,\"title\":1}",
                "{\"id\":\"p\",\"timeMs\":0,\"title\":\"T\",\"storagePath\":\"a\"}",
                "{\"id\":\"p\",\"timeMs\":9223372036854775808,\"title\":\"T\"}"
            })
    void pointWireRejectsUnknownFieldsAndScalarCoercion(String input) {
        assertThrows(
                com.fasterxml.jackson.core.JsonProcessingException.class,
                () -> json.readValue(input, RevisionVideoPoint.class));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{\"expectedVersion\":0.5}",
                "{\"expectedVersion\":\"0\"}",
                "{\"expectedVersion\":true}",
                "{\"creatorId\":\"me\"}"
            })
    void mutationWireRejectsCoercionAndInjectedOwnership(String input) {
        assertThrows(
                com.fasterxml.jackson.core.JsonProcessingException.class,
                () -> json.readValue(input, RevisionVideoRequests.Delete.class));
    }

    @Test
    void captionAndMultipartCasHaveExactBoundariesAndMutationEnvelopeIsUniform() throws Exception {
        assertEquals(0, RevisionVideoConfiguration.expected("0"));
        assertEquals(9007199254740991L, RevisionVideoConfiguration.expected("9007199254740991"));
        for (String value : List.of("-1", "01", "1.0", "+1", "9007199254740992"))
            assertThrows(
                    PrototypeHubException.class, () -> RevisionVideoConfiguration.expected(value));
        assertEquals("zh-Hans-CN", RevisionVideoConfiguration.language("zh-Hans-CN"));
        for (String value : List.of("", "z", "zh_CN", "https://example.com"))
            assertThrows(
                    PrototypeHubException.class, () -> RevisionVideoConfiguration.language(value));
        var response =
                json.readTree(
                        json.writeValueAsBytes(
                                new RevisionVideoMutationResponse("video", "missing", null)));
        assertEquals(3, response.size());
        assertEquals("missing", response.path("outcome").asText());
        assertTrue(response.path("current").isNull());
    }
}
