package dev.bothub.bot.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import dev.bothub.auth.persistence.User;
import dev.bothub.auth.persistence.UserRepository;
import dev.bothub.bot.domain.BotSortField;
import dev.bothub.bot.domain.BotSummary;
import dev.bothub.bot.domain.CatalogBot;
import dev.bothub.bot.persistence.Bot;
import dev.bothub.bot.persistence.BotRepository;
import dev.bothub.chat.application.ChatTransactions;
import dev.bothub.http.CollectionQuery;
import dev.bothub.http.CollectionQuery.Order;
import dev.bothub.model.persistence.ModelRepository;
import dev.bothub.observability.ApiRequestLoggingFilter;
import dev.bothub.payment.persistence.PaymentCardRepository;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.cache.CacheManager;
import org.springframework.cache.concurrent.ConcurrentMapCache;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@ExtendWith(OutputCaptureExtension.class)
@SpringBootTest(
        properties = {
            "spring.autoconfigure.exclude=org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration",
            "spring.flyway.enabled=false",
            "spring.data.redis.password="
        })
class BotHttpTest {
    private static final String BOTS = "/api/v1/bots";
    private static final String DETAIL = BOTS + "/1";
    private static final String JSON = "application/json";
    private static final String MERGE_PATCH = "application/merge-patch+json";
    private static final String CREATE =
            """
            {"name":"Synthetic name","description":"Synthetic description",
             "metaPrompt":"Synthetic prompt","type":"Professional"}
            """;

    @Autowired private WebApplicationContext context;
    @Autowired private FilterChainProxy securityFilters;
    @Autowired private ApiRequestLoggingFilter requestLogging;
    @Autowired private ObjectMapper mapper;
    @MockitoBean private UserRepository users;
    @MockitoBean private BotRepository bots;
    @MockitoBean private ModelRepository models;
    @MockitoBean private PaymentCardRepository paymentCards;
    @MockitoBean private ChatTransactions chats;
    @MockitoBean private CacheManager cacheManager;
    private final ConcurrentMapCache cache = spy(new ConcurrentMapCache("catalog"));
    private final Map<Long, Bot> stored = new LinkedHashMap<>();
    private MockMvc http;
    private MockHttpSession owner;
    private MockHttpSession other;
    private MockHttpSession admin;
    private MockHttpSession blocked;

    @Test
    void catalogReturnsMethodNotAllowedAfterCsrfValidation() throws Exception {
        var visitor = new MockHttpSession();
        for (String path : List.of(CatalogRoutes.COLLECTION, CatalogRoutes.COLLECTION + "/1")) {
            problem(perform(visitor, post(path)), 403, "csrf_failed");
            var unsupported = write(visitor, post(path));
            problem(unsupported, 405, "method_not_allowed");
            assertThat(unsupported.getResponse().getHeader("Allow")).contains("GET");
        }
    }

    @Test
    void anonymousCatalogDefaultsShareTheCacheAndHaveFreshResponseHeaders() throws Exception {
        var query = new CollectionQuery<>(0, 25, List.of(new Order<>(BotSortField.ID, false)));
        when(bots.findCatalogPage(query, ""))
                .thenReturn(
                        List.of(new CatalogBot.Card("9007199254740994", "Study Bot", "Public")));
        var first = http.perform(get(CatalogRoutes.COLLECTION)).andReturn().getResponse();
        var second =
                http.perform(
                                get(CatalogRoutes.COLLECTION)
                                        .param("q", "  ")
                                        .param("page", "0")
                                        .param("pageSize", "25")
                                        .param("sort", "id"))
                        .andReturn()
                        .getResponse();

        assertThat(first.getStatus()).isEqualTo(200);
        assertThat(second.getStatus()).isEqualTo(200);
        assertThat(first.getHeader("Cache-Control")).isEqualTo("no-store");
        assertThat(second.getHeader("Cache-Control")).isEqualTo("no-store");
        assertThat(first.getHeader("X-Request-ID")).isNotBlank();
        assertThat(second.getHeader("X-Request-ID"))
                .isNotBlank()
                .isNotEqualTo(first.getHeader("X-Request-ID"));
        assertThat(mapper.readTree(first.getContentAsString()))
                .isEqualTo(
                        mapper.readTree(
                                """
                {"items":[{"id":"9007199254740994","name":"Study Bot","description":"Public"}],
                 "page":0,"pageSize":25,"hasNext":false,"q":""}
                """));
        assertThat(second.getContentAsString()).isEqualTo(first.getContentAsString());
        verify(bots, times(1)).findCatalogPage(query, "");
        verifyNoInteractions(users);
    }

    @Test
    void anonymousSearchReturnsAnEmptyPageWithEffectiveMetadata(CapturedOutput output)
            throws Exception {
        var query =
                new CollectionQuery<>(
                        3,
                        9,
                        List.of(
                                new Order<>(BotSortField.NAME, true),
                                new Order<>(BotSortField.ID, false)));
        when(bots.findCatalogPage(query, "Synthetic Search")).thenReturn(List.of());
        var result =
                http.perform(
                                get(CatalogRoutes.COLLECTION)
                                        .param("q", " Synthetic Search ")
                                        .param("page", "3")
                                        .param("pageSize", "9")
                                        .param("sort", "-name"))
                        .andReturn()
                        .getResponse();
        assertThat(result.getStatus()).isEqualTo(200);
        assertThat(mapper.readTree(result.getContentAsString()))
                .isEqualTo(
                        mapper.readTree(
                                """
                        {"items":[],"page":3,"pageSize":9,"hasNext":false,"q":"Synthetic Search"}
                        """));
        verify(bots).findCatalogPage(query, "Synthetic Search");
        assertThat(output)
                .contains("path=\"/api/v1/catalog/bots\"")
                .doesNotContain("Synthetic Search");
        verify(cache, never()).get(any());
        verify(cache, never()).put(any(), any());
        verifyNoInteractions(users);
    }

    @Test
    void invalidCatalogQueriesAreRejectedBeforeCacheAccess() throws Exception {
        var invalid =
                List.of(
                        get(CatalogRoutes.COLLECTION).param("extra", "1"),
                        get(CatalogRoutes.COLLECTION).param("q", "a", "b"),
                        get(CatalogRoutes.COLLECTION).param("page", "0", "1"),
                        get(CatalogRoutes.COLLECTION).param("page", "2147483648"),
                        get(CatalogRoutes.COLLECTION).param("page", "-1"),
                        get(CatalogRoutes.COLLECTION).param("pageSize", "0"),
                        get(CatalogRoutes.COLLECTION).param("pageSize", "101"),
                        get(CatalogRoutes.COLLECTION).param("sort", "name,-name"),
                        get(CatalogRoutes.COLLECTION).param("sort", "description"),
                        get(CatalogRoutes.COLLECTION).param("q", "bad" + (char) 0));
        for (var request : invalid) {
            var response = http.perform(request).andReturn().getResponse();
            assertThat(response.getStatus()).isEqualTo(400);
            assertThat(response.getHeader("Cache-Control")).isEqualTo("no-store");
            assertThat(response.getHeader("X-Request-ID")).isNotBlank();
            assertThat(mapper.readTree(response.getContentAsString()).get("code").asString())
                    .isEqualTo("invalid_query_parameter");
        }
        verify(cache, never()).get(any());
        verify(cache, never()).put(any(), any());
        verifyNoInteractions(users);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "01", "oops", "9223372036854775808"})
    void invalidCatalogIdsUseProblemDetails(String id) throws Exception {
        var response = http.perform(get(CatalogRoutes.DETAIL, id)).andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(400);
        assertThat(mapper.readTree(response.getContentAsString()).get("code").asString())
                .isEqualTo("invalid_bot_id");
        verify(cache, never()).get(any());
        verify(cache, never()).put(any(), any());
        verifyNoInteractions(users);
    }

    @Test
    void anonymousDetailsUseOnlyPublicFieldsAndHideUnpublishedBots(CapturedOutput output)
            throws Exception {
        when(bots.findPublished(1))
                .thenReturn(
                        Optional.of(
                                new CatalogBot("1", "Study Bot", "Public", "Synthetic author")));
        var published = http.perform(get(CatalogRoutes.DETAIL, "1")).andReturn().getResponse();
        assertThat(published.getStatus()).isEqualTo(200);
        assertThat(published.getHeader("Cache-Control")).isEqualTo("no-store");
        assertThat(published.getHeader("X-Request-ID")).isNotBlank();
        assertThat(mapper.readTree(published.getContentAsString()))
                .isEqualTo(
                        mapper.readTree(
                                """
                {"id":"1","name":"Study Bot","description":"Public","author":"Synthetic author"}
                """));

        var unpublished = http.perform(get(CatalogRoutes.DETAIL, "2")).andReturn().getResponse();
        var missing = http.perform(get(CatalogRoutes.DETAIL, "3")).andReturn().getResponse();
        assertThat(unpublished.getStatus()).isEqualTo(404);
        assertThat(missing.getStatus()).isEqualTo(404);
        assertThat(unpublished.getContentAsString()).isEqualTo(missing.getContentAsString());
        assertThat(mapper.readTree(missing.getContentAsString()).get("code").asString())
                .isEqualTo("bot_not_found");
        assertThat(output)
                .contains("path=\"/api/v1/catalog/bots/{botId}\"")
                .doesNotContain("Synthetic author");
        verify(cache, never()).get(any());
        verify(cache, never()).put(any(), any());
        verifyNoInteractions(users);
    }

    @BeforeEach
    void prepare() {
        when(cacheManager.getCache(anyString())).thenReturn(cache);
        http =
                MockMvcBuilders.webAppContextSetup(context)
                        .addFilters(requestLogging, securityFilters)
                        .build();
        owner = session(10L, false, false);
        other = session(20L, false, false);
        admin = session(30L, true, false);
        blocked = session(40L, false, true);
        when(bots.findPage(any(), nullable(Long.class)))
                .thenAnswer(
                        invocation -> {
                            CollectionQuery<BotSortField> query = invocation.getArgument(0);
                            Long scope = invocation.getArgument(1);
                            return stored.values().stream()
                                    .map(Bot::details)
                                    .filter(
                                            details ->
                                                    scope == null
                                                            || Long.toString(scope)
                                                                    .equals(details.ownerId()))
                                    .skip(query.offset())
                                    .limit(query.pageSize() + 1L)
                                    .map(
                                            details ->
                                                    new BotSummary(
                                                            details.id(),
                                                            details.ownerId(),
                                                            details.name(),
                                                            details.type(),
                                                            details.published()))
                                    .toList();
                        });
        when(bots.findManaged(anyLong(), nullable(Long.class)))
                .thenAnswer(
                        invocation ->
                                managed(invocation.getArgument(0), invocation.getArgument(1)));
        when(bots.lockManaged(anyLong(), nullable(Long.class)))
                .thenAnswer(
                        invocation ->
                                managed(invocation.getArgument(0), invocation.getArgument(1)));
        when(bots.saveAndFlush(any()))
                .thenAnswer(
                        invocation -> {
                            Bot bot = invocation.getArgument(0);
                            Long id = (Long) ReflectionTestUtils.getField(bot, "id");
                            if (id == null) {
                                id = stored.size() + 1L;
                                ReflectionTestUtils.setField(bot, "id", id);
                            }
                            stored.put(id, bot);
                            return bot;
                        });
        doAnswer(
                        invocation -> {
                            Bot bot = invocation.getArgument(0);
                            stored.remove(Long.valueOf(bot.details().id()));
                            return null;
                        })
                .when(bots)
                .delete(any());
    }

    @Test
    void checksCsrfAndCurrentAccountAndLogsRedactedRoutes(CapturedOutput output) throws Exception {
        for (var request :
                List.of(get(BOTS + "?bad=synthetic-query"), get(BOTS + "/synthetic-path"))) {
            var missing = http.perform(request).andReturn();
            problem(missing, 401, "authentication_required");
            assertThat(missing.getResponse().getHeader("WWW-Authenticate"))
                    .isEqualTo("Session realm=\"BotHub\"");
            problem(perform(blocked, request), 403, "access_denied");
        }
        problem(http.perform(post(BOTS)).andReturn(), 403, "csrf_failed");
        problem(write(blocked, delete(DETAIL)), 403, "access_denied");
        problem(perform(owner, get(BOTS + "/unlisted/path")), 403, "access_denied");

        var rejected =
                perform(
                        owner,
                        patch(BOTS + "/synthetic-path").contentType(JSON).content("{malformed"));
        problem(rejected, 403, "csrf_failed");
        assertThat(output.getAll().lines())
                .anySatisfy(
                        line ->
                                assertThat(line)
                                        .contains(
                                                rejected.getResponse().getHeader("X-Request-ID"),
                                                "http_request",
                                                "path=\"[unmatched]\"",
                                                "403",
                                                "problem=\"csrf_failed\"",
                                                "durationMs"));
        assertThat(output.getAll())
                .doesNotContain("synthetic-path", "synthetic-query", "malformed");
        verifyNoInteractions(bots);
    }

    @Test
    void scopesAllOperationsAndPreservesTheOwnerWhenAnAdministratorWrites(CapturedOutput output)
            throws Exception {
        var first = write(owner, post(BOTS).contentType(JSON).content(CREATE));
        assertThat(first.getResponse().getStatus()).isEqualTo(201);
        assertThat(first.getResponse().getHeader("Location")).isEqualTo(DETAIL);
        var full = json(first);
        assertThat(full.get("ownerId").asString()).isEqualTo("10");
        assertThat(full.get("published").asBoolean()).isFalse();
        assertThat(full.get("greetingMessage").isNull()).isTrue();
        assertThat(json(perform(owner, get(DETAIL)))).isEqualTo(full);

        write(
                other,
                post(BOTS)
                        .contentType(JSON)
                        .content(CREATE.replace("Synthetic name", "Other bot")));
        write(
                owner,
                post(BOTS)
                        .contentType(JSON)
                        .content(CREATE.replace("Synthetic name", "Another bot")));
        var createdByAdmin =
                json(
                        write(
                                admin,
                                post(BOTS)
                                        .contentType(JSON)
                                        .content(CREATE.replace("Synthetic name", "Admin bot"))));
        assertThat(createdByAdmin.get("ownerId").asString()).isEqualTo("30");
        var firstPage = json(perform(owner, get(BOTS + "?pageSize=1")));
        assertThat(firstPage.get("hasNext").asBoolean()).isTrue();
        assertThat(firstPage.get("items").get(0).get("id").asString()).isEqualTo("1");
        var secondPage = json(perform(owner, get(BOTS + "?page=1&pageSize=1")));
        assertThat(secondPage.get("hasNext").asBoolean()).isFalse();
        assertThat(secondPage.get("items").get(0).get("id").asString()).isEqualTo("3");
        assertThat(firstPage.get("items").get(0).propertyNames())
                .containsExactlyInAnyOrder("id", "ownerId", "name", "type", "published");
        assertThat(json(perform(admin, get(BOTS))).get("items").size()).isEqualTo(4);
        var adminOwned = json(perform(admin, get(BOTS + "?scope=mine&pageSize=1")));
        assertThat(adminOwned.get("items").get(0).get("id")).isEqualTo(createdByAdmin.get("id"));
        assertThat(adminOwned.get("hasNext").asBoolean()).isFalse();
        assertThat(json(perform(owner, get(BOTS + "?scope=mine&page=1&pageSize=1"))))
                .isEqualTo(secondPage);

        var hidden = perform(other, get(DETAIL));
        var missing = perform(other, get(BOTS + "/999"));
        problem(hidden, 404, "bot_not_found");
        assertThat(json(hidden)).isEqualTo(json(missing));
        assertThat(json(write(other, patch(DETAIL).contentType(MERGE_PATCH).content("{}"))))
                .isEqualTo(json(missing));
        assertThat(json(write(other, delete(DETAIL)))).isEqualTo(json(missing));
        assertThat(json(write(other, patch(BOTS + "/999").contentType(MERGE_PATCH).content("{}"))))
                .isEqualTo(json(missing));
        assertThat(json(write(other, delete(BOTS + "/999")))).isEqualTo(json(missing));

        assertThat(json(perform(admin, get(DETAIL)))).isEqualTo(full);
        var published =
                json(
                        write(
                                admin,
                                patch(DETAIL)
                                        .contentType(MERGE_PATCH)
                                        .content(
                                                "{\"greetingMessage\":\"Synthetic greeting\",\"published\":true}")));
        assertThat(published.get("ownerId").asString()).isEqualTo("10");
        assertThat(published.get("published").asBoolean()).isTrue();
        assertThat(published.get("description")).isEqualTo(full.get("description"));
        assertThat(published.get("metaPrompt")).isEqualTo(full.get("metaPrompt"));
        assertThat(json(write(owner, patch(DETAIL).contentType(MERGE_PATCH).content("{}"))))
                .isEqualTo(published);
        var unpublished =
                json(
                        write(
                                owner,
                                patch(DETAIL)
                                        .contentType(MERGE_PATCH)
                                        .content(
                                                "{\"published\":false,\"greetingMessage\":null}")));
        assertThat(unpublished).isEqualTo(full);
        assertThat(
                        json(write(
                                        admin,
                                        patch(BOTS + "/2")
                                                .contentType(MERGE_PATCH)
                                                .content("{\"published\":true}")))
                                .get("ownerId")
                                .asString())
                .isEqualTo("20");

        var removed = write(admin, delete(DETAIL));
        assertThat(removed.getResponse().getStatus()).isEqualTo(204);
        assertThat(removed.getResponse().getContentAsByteArray()).isEmpty();
        problem(perform(owner, get(DETAIL)), 404, "bot_not_found");
        problem(
                write(owner, patch(DETAIL).contentType(MERGE_PATCH).content("{}")),
                404,
                "bot_not_found");
        problem(write(admin, delete(DETAIL)), 404, "bot_not_found");
        assertThat(output.getAll())
                .doesNotContain(
                        "Synthetic name",
                        "Synthetic description",
                        "Synthetic prompt",
                        "Synthetic greeting");
    }

    @Test
    void validatesQueryIdsMediaTypesAndBodyFields() throws Exception {
        for (String query :
                List.of(
                        "unknown=x",
                        "scope=all",
                        "scope=",
                        "scope=mine&scope=mine",
                        "page=-1",
                        "page=2147483648",
                        "pageSize=0",
                        "pageSize=101",
                        "page=1&page=2",
                        "sort=-name,name",
                        "sort=published",
                        "sort=id,")) {
            problem(perform(owner, get(BOTS + "?" + query)), 400, "invalid_query_parameter");
        }
        var page = json(perform(owner, get(BOTS + "?page=2147483647&pageSize=100&sort=-name")));
        assertThat(page.get("page").asInt()).isEqualTo(Integer.MAX_VALUE);
        assertThat(page.get("items").isEmpty()).isTrue();
        assertThat(page.get("hasNext").asBoolean()).isFalse();
        verify(bots)
                .findPage(
                        new CollectionQuery<>(
                                Integer.MAX_VALUE,
                                100,
                                List.of(
                                        new Order<>(BotSortField.NAME, true),
                                        new Order<>(BotSortField.ID, false))),
                        10L);
        for (String bad : List.of("0", "01", "-1", "text", "9223372036854775808")) {
            problem(perform(owner, get(BOTS + "/" + bad)), 400, "invalid_bot_id");
        }
        problem(perform(owner, get(BOTS + "/9223372036854775807")), 404, "bot_not_found");
        problem(
                write(owner, post(BOTS).contentType("text/plain").content("{}")),
                415,
                "unsupported_media_type");
        problem(
                write(owner, patch(DETAIL).contentType(JSON).content("{}")),
                415,
                "unsupported_media_type");
        problem(
                write(owner, post(BOTS).contentType(JSON).content("{} {}")),
                400,
                "invalid_request_body");
        problem(write(owner, post(BOTS).contentType(JSON)), 400, "invalid_request_body");
        issue(write(owner, post(BOTS).contentType(JSON).content("null")), "", "invalid_type");

        var invalid =
                write(
                        owner,
                        post(BOTS)
                                .contentType(JSON)
                                .content(
                                        """
                {"name":"\u2003","description":null,"type":"Unknown",
                 "ownerId":"20","published":true,"/~":true,"greetingMessage":4}
                """));
        issue(invalid, "/name", "blank");
        issue(invalid, "/description", "required");
        issue(invalid, "/metaPrompt", "required");
        issue(invalid, "/type", "invalid_value");
        issue(invalid, "/ownerId", "unknown_field");
        issue(invalid, "/published", "unknown_field");
        issue(invalid, "/~1~0", "unknown_field");
        issue(invalid, "/greetingMessage", "invalid_type");

        var oversized = (tools.jackson.databind.node.ObjectNode) mapper.readTree(CREATE);
        oversized.put("name", "😀".repeat(101));
        oversized.put("description", "d".repeat(2001));
        oversized.put("metaPrompt", "p".repeat(10001));
        var tooLong = write(owner, post(BOTS).contentType(JSON).content(oversized.toString()));
        for (String pointer : List.of("/name", "/description", "/metaPrompt")) {
            issue(tooLong, pointer, "too_long");
        }
        oversized.put("name", "😀".repeat(100));
        oversized.put("description", "");
        oversized.put("metaPrompt", "");
        oversized.put("greetingMessage", "\0");
        issue(
                write(owner, post(BOTS).contentType(JSON).content(oversized.toString())),
                "/greetingMessage",
                "invalid_value");
        oversized.putNull("greetingMessage");
        assertThat(
                        write(owner, post(BOTS).contentType(JSON).content(oversized.toString()))
                                .getResponse()
                                .getStatus())
                .isEqualTo(201);
        var invalidPatch =
                write(
                        owner,
                        patch(DETAIL)
                                .contentType(MERGE_PATCH)
                                .content(
                                        "{\"name\":null,\"published\":null,\"ownerId\":\"20\",\"id\":\"2\"}"));
        issue(invalidPatch, "/name", "required");
        issue(invalidPatch, "/published", "required");
        issue(invalidPatch, "/ownerId", "unknown_field");
        issue(invalidPatch, "/id", "unknown_field");
    }

    @Test
    void mapsANameConstraintViolationToConflictOnCreateAndPatch() throws Exception {
        write(owner, post(BOTS).contentType(JSON).content(CREATE));
        var violation = mock(ConstraintViolationException.class);
        when(violation.getSQLState()).thenReturn("23505");
        when(violation.getConstraintName()).thenReturn("bots_name_lower_unique");
        doThrow(new DataIntegrityViolationException("Duplicate test name", violation))
                .when(bots)
                .saveAndFlush(any());

        problem(
                write(other, post(BOTS).contentType(JSON).content(CREATE)),
                409,
                "bot_name_already_exists");
        problem(
                write(
                        owner,
                        patch(DETAIL).contentType(MERGE_PATCH).content("{\"name\":\"Duplicate\"}")),
                409,
                "bot_name_already_exists");
    }

    private Optional<Bot> managed(long id, Long ownerId) {
        return Optional.ofNullable(stored.get(id))
                .filter(
                        bot ->
                                ownerId == null
                                        || Long.toString(ownerId).equals(bot.details().ownerId()));
    }

    private MockHttpSession session(long accountId, boolean administrator, boolean isBlocked) {
        var user = mock(User.class);
        when(user.getId()).thenReturn(accountId);
        when(user.isAdmin()).thenReturn(administrator);
        when(user.isBlocked()).thenReturn(isBlocked);
        when(users.findById(accountId)).thenReturn(Optional.of(user));
        var session = new MockHttpSession();
        var auth = UsernamePasswordAuthenticationToken.authenticated(accountId, null, List.of());
        session.setAttribute(
                HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,
                new SecurityContextImpl(auth));
        return session;
    }

    private MvcResult perform(MockHttpSession session, MockHttpServletRequestBuilder request)
            throws Exception {
        var result = http.perform(request.session(session)).andReturn();
        assertThat(result.getResponse().getHeader("Cache-Control")).isEqualTo("no-store");
        assertThat(result.getResponse().getHeader("X-Request-ID")).isNotBlank();
        return result;
    }

    private MvcResult write(MockHttpSession session, MockHttpServletRequestBuilder request)
            throws Exception {
        var token = json(perform(session, get("/api/v1/auth/csrf-token"))).get("token").asString();
        return perform(session, request.header("X-CSRF-TOKEN", token));
    }

    private JsonNode json(MvcResult result) throws Exception {
        return mapper.readTree(result.getResponse().getContentAsByteArray());
    }

    private void problem(MvcResult result, int status, String code) throws Exception {
        var response = result.getResponse();
        assertThat(response.getStatus()).isEqualTo(status);
        assertThat(response.getContentType()).startsWith("application/problem+json");
        assertThat(response.getHeader("Cache-Control")).isEqualTo("no-store");
        assertThat(json(result).get("code").asString()).isEqualTo(code);
    }

    private void issue(MvcResult result, String pointer, String code) throws Exception {
        problem(result, 422, "validation_failed");
        assertThat(json(result).get("errors"))
                .anySatisfy(
                        issue -> {
                            assertThat(issue.get("pointer").asString()).isEqualTo(pointer);
                            assertThat(issue.get("code").asString()).isEqualTo(code);
                        });
    }
}
