package com.zyumlik.springboot.alphaprintexpress;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.zyumlik.springboot.alphaprintexpress.config.MyUserDetails;
import com.zyumlik.springboot.alphaprintexpress.dto.AgencyLaminationTariffUpdate.Prices;
import com.zyumlik.springboot.alphaprintexpress.repository.UserRepository;
import com.zyumlik.springboot.alphaprintexpress.service.PricesService.AgencyTariffWriteAccess;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.net.CookieManager;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static com.zyumlik.springboot.alphaprintexpress.controller.REST.AgencyLaminationTariffController.PATH;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "server.address=127.0.0.1",
        "spring.config.location=optional:classpath:/agency-tariff-no-config/",
        "spring.datasource.url=jdbc:h2:mem:ape_agency_tariff;MODE=MySQL;DB_CLOSE_ON_EXIT=FALSE",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        // The historical schema can contain prices below the current JPA validation minimum.
        "spring.jpa.properties.hibernate.validator.apply_to_ddl=false",
        "spring.sql.init.mode=never",
        "APE_REMEMBER_ME_KEY=synthetic-agency-test-key"
})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@Import(AgencyLaminationTariffTest.IsolatedMySql.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AgencyLaminationTariffTest {
    private static final Prices OLD = new Prices(40, 35, 29, 22, 18, 13, 9);
    private static final Prices UPDATED = new Prices(61, 43, 34, 30, 25, 16, 11);
    private static final Prices OTHER = new Prices(71, 72, 73, 74, 75, 76, 77);
    private static final Prices STANDARD = new Prices(14, 15, 16, 17, 18, 19, 20);
    private static final String HTTP_FIXTURE_PASSWORD = "agency-loopback-test-only";
    private static final String COLUMNS = """
            circulation_up_to1, circulation_up_to10, circulation_up_to25, circulation_up_to50,
            circulation_up_to100, circulation_up_to250, circulation_up_to500
            """;

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired DataSource dataSource;
    @Autowired ObjectMapper json;
    @MockitoBean AgencyTariffWriteAccess writeAccess;
    private static final UUID FILM = UUID.fromString("00000000-0000-4000-8000-000000000011");

    private static UUID actorUuid(int actor) { return new UUID(0x4000, Long.MIN_VALUE | actor); }
    private static byte[] binary(UUID value) {
        return ByteBuffer.allocate(16).putLong(value.getMostSignificantBits()).putLong(value.getLeastSignificantBits()).array();
    }
    @Autowired UserRepository users;
    @Autowired PasswordEncoder passwords;
    @Autowired(required = false) PaperWriteMySqlFixture mysqlFixture;
    @LocalServerPort int port;
    private String adminPasswordHash;
    private String fixtureMarker;
    private boolean mysql57;

    @TestConfiguration(proxyBeanMethods = false)
    @ConditionalOnProperty(name = "ape.test.agency.mysql", havingValue = "true")
    static class IsolatedMySql {
        @Bean
        PaperWriteMySqlFixture agencyMySqlFixture() throws Exception {
            return new PaperWriteMySqlFixture(Boolean.getBoolean("ape.test.agency.mysql57-fixture"));
        }

        @Bean
        DataSource agencyMySqlDataSource(PaperWriteMySqlFixture fixture) {
            return fixture.dataSource();
        }
    }

    @BeforeAll
    void verifyActualJdbcConnection() throws Exception {
        try (var connection = dataSource.getConnection()) {
            var database = connection.getMetaData();
            if (mysqlFixture == null) {
                assertThat(database.getDatabaseProductName()).isEqualTo("H2");
                assertThat(database.getURL()).isEqualTo("jdbc:h2:mem:ape_agency_tariff");
            } else {
                assertThat(database.getDatabaseProductName()).isEqualTo("MySQL");
                mysql57 = Boolean.getBoolean("ape.test.agency.mysql57-fixture");
                assertThat(connection.getCatalog()).isEqualTo(mysql57
                        ? System.getProperty("ape.paper.mysql.lab-schema") : PaperWriteMySqlFixture.SCHEMA);
                assertThat(database.getDatabaseProductVersion()).startsWith(mysql57 ? "5.7.42" : "8.");
                assertThat(database.getURL()).startsWith("jdbc:mysql://127.0.0.1:");
            }
            System.out.printf("Agency tariff tests verified isolated JDBC database: %s %s%n",
                    database.getDatabaseProductName(), database.getDatabaseProductVersion());
        }
        adminPasswordHash = passwords.encode(HTTP_FIXTURE_PASSWORD);
        jdbc.execute(Files.readString(Path.of("db/migrations/prices/common/V4__create_agency_tariff_operations.sql"))
                .replace("${agencyEngine}", mysqlFixture == null ? "" : "ENGINE=InnoDB"));
    }

    @BeforeEach
    void fixtures() {
        for (String table : List.of("agency_tariff_operations", "price_of_lamination_agency", "price_of_lamination", "paper_prices",
                "price_of_printing", "users")) {
            jdbc.update("delete from " + table);
        }
        for (int id = 1; id <= 4; id++) {
            jdbc.update("insert into users (id,name,password,roles,account_instance_uuid) values (?,?,?,?,?)",
                    id, List.of("admin-a", "admin-b", "user", "super").get(id - 1), adminPasswordHash,
                    List.of("ROLE_ADMIN", "ROLE_ADMIN", "ROLE_USER", "ROLE_SUPER_ADMIN").get(id - 1),
                    binary(actorUuid(id)));
        }
        seedFilm("price_of_lamination_agency", 11, "Матовая рулонная", 125, OLD);
        fixtureMarker = UUID.randomUUID().toString();
        seedFilm("price_of_lamination_agency", 12, "Глянцевая рулонная " + fixtureMarker, 32, OTHER);
        seedFilm("price_of_lamination", 11, "Матовая рулонная", 125, STANDARD);
        jdbc.update("insert into paper_prices (id,name,density,format,price,price_agency) values (8,'Мелованная',300,'SRA3',20,18)");
        jdbc.update("""
                insert into price_of_printing (id,chroma,circulation_up_to1,circulation_up_to5,
                    circulation_up_to10,circulation_up_to20,circulation_up_to30,circulation_up_to50,
                    circulation_up_to100,circulation_up_to200,circulation_up_to300,circulation_up_to500,circulation_up_to1000)
                values (1,'4+0',1,1,1,1,1,1,1,1,1,1,1),(2,'1+0',1,1,1,1,1,1,1,1,1,1,1)
                """);
    }

    @Test
    void updatesAllRangesAndKeepsMetadataOtherRowsAndStandardTable() throws Exception {
        var result = submit(1, request(OLD, UPDATED)).andExpect(status().isOk())
                .andExpect(jsonPath("$.current.id").value(11)).andExpect(jsonPath("$.current.name").value("Матовая рулонная"))
                .andExpect(jsonPath("$.current.microns").value(125)).andReturn();
        assertThat(json.treeToValue(json.readTree(result.getResponse().getContentAsByteArray()).at("/current/prices"), Prices.class))
                .isEqualTo(UPDATED);
        assertTables(UPDATED);
        assertThat(jdbc.queryForObject("select name from price_of_lamination_agency where id=11", String.class))
                .isEqualTo("Матовая рулонная");
        assertThat(jdbc.queryForObject("select microns from price_of_lamination_agency where id=11", Integer.class))
                .isEqualTo(125);
        submit(1, request(UPDATED, UPDATED)).andExpect(status().isOk());
        assertTables(UPDATED);
    }

    @Test
    void invalidIdIsRejectedAndMissingRowIsNeverInserted() throws Exception {
        for (String id : List.of("0", "-1", "abc", "2147483648")) {
            mvc.perform(edit(id, request(OLD, UPDATED)).with(account(1)).with(csrf().asHeader()))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_OPERATION_HEADER"));
            assertTables(OLD);
        }
        mvc.perform(edit("99", request(OLD, UPDATED)).with(account(1)).with(csrf().asHeader()))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("AGENCY_LAMINATION_INSTANCE_GONE"));
        assertTables(OLD);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"application/json", "*/*", "application/*", "application/json, application/problem+json",
            "text/plain;q=1, application/json;q=0.25",
            "application/problem+json;q=1, application/json;q=0.25",
            "application/*;q=0, application/json;q=0.5",
            "*/*;q=0, application/json;q=0.5"})
    void realHttpSuccessAlwaysReturnsJson(String accept) throws Exception {
        var session = adminHttpSession();
        assertHttpSaved(session, accept);
    }

    @ParameterizedTest
    @ValueSource(strings = {"text/plain", "text/html", "application/xml", "application/problem+json",
            "text/html;q=0.9, application/problem+json;q=0.8",
            "application/json;q=0", "application/json;q=0, */*;q=1",
            "application/json;q=0, application/*;q=0.9", "application/*;q=0, */*;q=1", "*/*;q=0"})
    void realHttpIncompatibleAcceptCannotWriteOrInvalidateOriginal(String accept) throws Exception {
        var session = adminHttpSession();
        var failure = realEdit(session, PATH + "/11", accept, request(OLD, UPDATED));
        assertThat(failure.statusCode()).isEqualTo(406);
        assertTables(OLD);
        assertHttpSaved(session, "application/json");
    }

    @Test
    void realHttpAcceptsOnlyCanonicalDecodedIdentifiers() throws Exception {
        var session = adminHttpSession();
        String body = request(OLD, UPDATED);
        for (String id : List.of("2147483648", "0", "-11", "+11", "011", "0xB", "1%201",
                "%2011", "11%20", "11.00", "1e1", "abc", "9".repeat(80), "%D9%A1%D9%A1")) {
            var failure = realEdit(session, PATH + "/" + id, "application/json, application/problem+json", body);
            assertThat(failure.statusCode()).as("ID %s", id).isEqualTo(400);
            assertProblem(failure, "INVALID_OPERATION_HEADER");
            assertTables(OLD);
        }
        for (String id : List.of("1", "99", "2147483647")) {
            var failure = realEdit(session, PATH + "/" + id, "application/json, application/problem+json", body);
            assertThat(failure.statusCode()).as("ID %s", id).isEqualTo(404);
            assertProblem(failure, "AGENCY_LAMINATION_INSTANCE_GONE");
            assertTables(OLD);
        }
        assertHttpSaved(session, "application/json");
    }

    @Test
    void realHttpNegotiatesProblemDetailAndReturnsCurrentPricesOnConflict() throws Exception {
        var session = adminHttpSession();
        String stale = request(OTHER, UPDATED);
        var conflict = realEdit(session, PATH + "/11", "application/json, application/problem+json", stale);
        assertThat(conflict.statusCode()).isEqualTo(409);
        assertProblem(conflict, "AGENCY_LAMINATION_CONFLICT");
        assertThat(json.treeToValue(json.readTree(conflict.body()).at("/current/prices"), Prices.class)).isEqualTo(OLD);
        assertTables(OLD);

        var jsonOnly = realEdit(session, PATH + "/11", "application/json", stale);
        assertThat(jsonOnly.statusCode()).isEqualTo(409);
        assertThat(contentType(jsonOnly)).isEqualTo(MediaType.APPLICATION_JSON_VALUE);
        assertThat(json.readTree(jsonOnly.body()).path("code").asText()).isEqualTo("AGENCY_LAMINATION_CONFLICT");
        assertTables(OLD);
    }

    @Test
    void realHttpFailuresOutsideControllerKeepTheirExistingContract() throws Exception {
        var session = adminHttpSession();
        String body = request(OLD, UPDATED);
        for (String path : List.of(PATH, PATH + "/11/")) {
            var refusal = realEdit(session, path, "application/json", body);
            assertThat(refusal.statusCode()).as("Path %s", path).isEqualTo(403);
            assertTables(OLD);
        }
        var unsupported = send(session.client(), http(PATH + "/11")
                .header("Accept", "application/json").header("Content-Type", "text/plain")
                .header(session.header(), session.token()).header("X-APE-Expected-Account", "1")
                .header("X-APE-Expected-Account-Instance", actorUuid(1).toString())
                .PUT(HttpRequest.BodyPublishers.ofString(body)).build());
        assertThat(unsupported.statusCode()).isEqualTo(415);
        assertTables(OLD);
        var accountChanged = send(session.client(), http(PATH + "/11")
                .header("Accept", "application/json").header("Content-Type", "application/json")
                .header(session.header(), session.token()).header("X-APE-Expected-Account", "2")
                .header("X-APE-Expected-Account-Instance", actorUuid(2).toString())
                .PUT(HttpRequest.BodyPublishers.ofString(body)).build());
        assertThat(accountChanged.statusCode()).isEqualTo(403);
        assertThat(accountChanged.headers().firstValue("X-APE-Request-Error")).contains("account-changed");
        assertThat(accountChanged.body()).contains("ACCOUNT_CHANGED");
        assertTables(OLD);
    }

    @Test
    void realHttpCommitFailureReturnsProblemDetailAndRollsBackPrices() throws Exception {
        // Simulate historical metadata that fails JPA validation when Hibernate flushes at commit.
        jdbc.update("update price_of_lamination_agency set name='' where id=11");
        var session = adminHttpSession();
        var failure = realEdit(session, PATH + "/11", "application/json, application/problem+json", request(OLD, UPDATED));
        assertThat(failure.statusCode()).isEqualTo(503);
        assertProblem(failure, "OPERATION_UNRESOLVED");
        assertTables(OLD);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "3.0", "3.5", "\"3\"", "null", "2147483648", "-2147483649",
            "true", "{}", "[]"})
    void malformedNewPriceRejectsEntireUpdate(String invalid) throws Exception {
        rejected(request(OLD, UPDATED).replace("\"from25\":34", "\"from25\":" + invalid));
    }

    @Test
    void rejectsMissingFieldsDuplicateKeysExtraPropertiesAndTrailingJson() throws Exception {
        String valid = request(OLD, UPDATED);
        for (String invalid : List.of(
                valid.replace(",\"from25\":34", ""), valid.replace(",\"from10\":35", ""),
                "{\"updated\":" + json.writeValueAsString(UPDATED) + "}",
                valid.replace("\"original\":{", "\"original\":null,\"extra\":{"),
                valid.replace("\"original\":{", "\"original\":{\"id\":12,"),
                valid.replace("\"updated\":{", "\"updated\":{\"microns\":32,"),
                valid.replace("\"updated\":{", "\"updated\":{\"name\":\"other\","),
                valid.replace("\"updated\":{", "\"id\":12,\"updated\":{"),
                valid.replace("\"from25\":34", "\"from25\":34,\"from25\":35"),
                valid.replace("\"from10\":35", "\"from10\":\"35\""), valid + " {}", "null", "[]")) {
            rejected(invalid);
        }
    }

    @Test
    void acceptsBoundariesAndCanReplaceHistoricalNonpositiveOriginalValues() throws Exception {
        jdbc.update("update price_of_lamination_agency set circulation_up_to1=0, circulation_up_to10=? where id=11",
                Integer.MIN_VALUE);
        var historical = new Prices(0, Integer.MIN_VALUE, 29, 22, 18, 13, 9);
        var bounds = new Prices(1, Integer.MAX_VALUE, 1, 2, 1, 2, 1);
        submit(1, request(historical, bounds)).andExpect(status().isOk());
        assertTables(bounds);
    }

    @ParameterizedTest
    @ValueSource(strings = {"from1", "from10", "from25", "from50", "from100", "from250", "from500"})
    void anyStaleOriginalTierCausesConflict(String field) throws Exception {
        var body = json.readTree(request(OLD, UPDATED));
        ((ObjectNode) body.get("original")).put(field, -1);
        var result = submit(2, json.writeValueAsString(body)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("AGENCY_LAMINATION_CONFLICT")).andReturn();
        var current = json.readTree(result.getResponse().getContentAsByteArray()).at("/current/prices");
        assertThat(json.treeToValue(current, Prices.class)).isEqualTo(OLD);
        assertTables(OLD);
    }

    @Test
    void requestsMustHaveAdminRoleAndValidCsrfBeforeAnyUpdate() throws Exception {
        String body = request(OLD, UPDATED);
        mvc.perform(edit("11", body).with(csrf().asHeader())).andExpect(status().isUnauthorized());
        assertTables(OLD);
        for (int id : List.of(3, 4)) {
            mvc.perform(edit("11", body).with(account(id)).with(csrf().asHeader()))
                    .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
            assertTables(OLD);
        }
        mvc.perform(edit("11", body)).andExpect(status().isForbidden());
        assertTables(OLD);
        mvc.perform(edit("11", body).with(account(1))).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("INVALID_CSRF"))
                .andExpect(header().string("X-APE-Request-Error", "csrf"));
        assertTables(OLD);
        mvc.perform(edit("11", body).with(account(1)).with(csrf().asHeader().useInvalidToken()))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("INVALID_CSRF"))
                .andExpect(header().string("X-APE-Request-Error", "csrf"));
        assertTables(OLD);
        mvc.perform(put("/api/prices/lamination/standard/11").contentType(MediaType.APPLICATION_JSON)
                        .content(body).with(account(1)).with(csrf().asHeader()))
                .andExpect(status().isForbidden());
        assertTables(OLD);
        submit(1, body).andExpect(status().isOk());
        assertTables(UPDATED);
    }

    @Test
    void putWaitsForLockedTariffAndReconcileReturnsCommittedResult() throws Exception {
        var key = UUID.randomUUID().toString();
        String body = request(OLD, UPDATED);
        var executor = Executors.newSingleThreadExecutor();
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            connection.setAutoCommit(false);
            long holder;
            try (var result = statement.executeQuery(mysqlFixture == null ? "select session_id()" : "select connection_id()")) {
                result.next();
                holder = result.getLong(1);
            }
            statement.executeQuery("select id from price_of_lamination_agency where id=11 for update").close();
            var put = executor.submit(() -> mvc.perform(headers(put(PATH + "/11"), 1, key).content(body)
                    .with(account(1)).with(csrf().asHeader())).andExpect(status().isOk()).andReturn());
            try {
                await().atMost(5, TimeUnit.SECONDS).until(() -> waitingOn(holder));
                assertTables(OLD);
                assertThat(jdbc.queryForObject("select count(*) from agency_tariff_operations", Integer.class)).isZero();
            } finally {
                connection.rollback();
            }
            put.get(10, TimeUnit.SECONDS);
            mvc.perform(headers(post(PATH + "/11/operations/reconcile"), 1, key).content(body)
                            .with(account(1)).with(csrf().asHeader()))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.operation.state").value("APPLIED"));
            assertTables(UPDATED);
        } finally {
            executor.shutdownNow();
            assertThat(executor.awaitTermination(15, TimeUnit.SECONDS)).isTrue();
        }
    }

    @Test
    void reconcileClosesBeforePutAndLatePutCannotChangeAnyPrice() throws Exception {
        var key = UUID.randomUUID().toString();
        String body = request(OLD, UPDATED);
        mvc.perform(headers(post(PATH + "/11/operations/reconcile"), 1, key).content(body)
                        .with(account(1)).with(csrf().asHeader()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.operation.state").value("CLOSED"));
        mvc.perform(headers(put(PATH + "/11"), 1, key).content(body).with(account(1)).with(csrf().asHeader()))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("OPERATION_CLOSED"));
        mvc.perform(headers(put(PATH + "/11"), 1, key).content(request(OLD, OTHER)).with(account(1)).with(csrf().asHeader()))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
        assertTables(OLD);
    }

    @Test
    void replayKeepsHistoricalPricesAndReadsFreshCurrentWithoutAnotherWrite() throws Exception {
        var key = UUID.randomUUID().toString();
        String body = request(OLD, UPDATED);
        mvc.perform(headers(put(PATH + "/11"), 1, key).content(body).with(account(1)).with(csrf().asHeader()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.operation.pricesAtCompletion.from1").value(UPDATED.from1()));
        submit(2, request(UPDATED, OTHER)).andExpect(status().isOk());
        mvc.perform(headers(put(PATH + "/11"), 1, key).content(body).with(account(1)).with(csrf().asHeader()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.operation.pricesAtCompletion.from1").value(UPDATED.from1()))
                .andExpect(jsonPath("$.current.prices.from1").value(OTHER.from1()));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM agency_tariff_operations", Integer.class)).isEqualTo(2);
        assertTables(OTHER);
    }

    @Test
    void rejectsDuplicateHeadersAndWrongTariffInstanceBeforeAnyWriteToReplacement() throws Exception {
        String body = request(OLD, UPDATED);
        var key = UUID.randomUUID().toString();
        mvc.perform(headers(put(PATH + "/11"), 1, key).content(body)
                        .header("Idempotency-Key", key).with(account(1)).with(csrf().asHeader()))
                .andExpect(status().isBadRequest()).andExpect(header().string("Cache-Control", "no-store"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM agency_tariff_operations", Integer.class)).isZero();

        jdbc.update("DELETE FROM price_of_lamination_agency WHERE id=11");
        jdbc.update("""
                INSERT INTO price_of_lamination_agency (id,name,microns,tariff_instance_uuid,
                circulation_up_to1,circulation_up_to10,circulation_up_to25,circulation_up_to50,
                circulation_up_to100,circulation_up_to250,circulation_up_to500)
                VALUES (11,'Replacement',125,?,40,35,29,22,18,13,9)
                """, binary(UUID.randomUUID()));
        mvc.perform(headers(put(PATH + "/11"), 1, key).content(body).with(account(1)).with(csrf().asHeader()))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.operation.state").value("FAILED"))
                .andExpect(jsonPath("$.current").value(org.hamcrest.Matchers.nullValue()));
        mvc.perform(headers(post(PATH + "/11/operations/reconcile"), 1, key).content(body)
                        .with(account(1)).with(csrf().asHeader()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.operation.state").value("FAILED"))
                .andExpect(jsonPath("$.current").value(org.hamcrest.Matchers.nullValue()));
        mvc.perform(headers(post(PATH + "/11/operations/reconcile"), 2, key).content(body)
                        .with(account(2)).with(csrf().asHeader()))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("OPERATION_NOT_FOUND"));
        assertTables(OLD);
    }

    @Test
    void mysqlAppliesBothStagedIdentitySchemasAndRejectsSqlMutation() throws Exception {
        org.junit.jupiter.api.Assumptions.assumeTrue(mysqlFixture != null, "Real MySQL DDL verification");
        for (String module : List.of("accounts", "prices")) {
            String actual = module.equals("accounts") ? "users" : "price_of_lamination_agency";
            String shadow = "ape_identity_shadow_" + module;
            String column = module.equals("accounts") ? "account_instance_uuid" : "tariff_instance_uuid";
            Path base = Path.of("db/migrations", module);
            jdbc.execute("CREATE TABLE " + shadow + " (id INT PRIMARY KEY) ENGINE=InnoDB");
            try {
                jdbc.execute("INSERT INTO " + shadow + " VALUES (11)");
                String stage = migration(base.resolve("common"), "V1__").replace(actual, shadow);
                jdbc.execute(stage);
                byte[] original = binary(UUID.randomUUID());
                assertThat(jdbc.update("UPDATE " + shadow + " SET " + column + "=? WHERE " + column + " IS NULL",
                        original)).isEqualTo(1);
                assertThat(jdbc.update("UPDATE " + shadow + " SET " + column + "=? WHERE " + column + " IS NULL",
                        binary(UUID.randomUUID()))).isZero();
                for (String statement : migration(base.resolve("common"), "V2__").replace(actual, shadow).split(";")) {
                    if (!statement.isBlank()) jdbc.execute(statement);
                }
                String trigger = migration(base.resolve("mysql"), "V3__").replace(actual, shadow)
                        .replace("DELIMITER //", "").replace("DELIMITER ;", "").replace("END//", "END");
                jdbc.execute(trigger);
                assertThat(org.assertj.core.api.Assertions.catchThrowable(() ->
                        jdbc.update("UPDATE " + shadow + " SET " + column + "=? WHERE id=11", binary(UUID.randomUUID()))))
                        .isInstanceOf(org.springframework.dao.DataAccessException.class);
                assertThat(jdbc.queryForObject("SELECT " + column + " FROM " + shadow + " WHERE id=11", byte[].class))
                        .containsExactly(original);
                assertThat(org.assertj.core.api.Assertions.catchThrowable(() ->
                        jdbc.update("INSERT INTO " + shadow + " (id," + column + ") VALUES (12,?)", original)))
                        .isInstanceOf(org.springframework.dao.DuplicateKeyException.class);
            } finally {
                jdbc.execute("DROP TABLE " + shadow);
            }
        }
    }

    private static String migration(Path directory, String prefix) throws Exception {
        try (var files = Files.list(directory)) {
            return Files.readString(files.filter(file -> file.getFileName().toString().startsWith(prefix)).findFirst().orElseThrow());
        }
    }

    @Test
    void at06InnoDbDeadlockRollsBackReservationAndAllowsReconciliation() throws Exception {
        org.junit.jupiter.api.Assumptions.assumeTrue(mysqlFixture != null, "AT-06 requires InnoDB");
        var key = UUID.randomUUID();
        String body = request(OLD, UPDATED);
        jdbc.execute("CREATE TABLE IF NOT EXISTS agency_deadlock_ballast (id INT PRIMARY KEY, payload INT) ENGINE=InnoDB");
        jdbc.update("DELETE FROM agency_deadlock_ballast");
        for (int i = 1; i <= 64; i++) jdbc.update("INSERT INTO agency_deadlock_ballast VALUES (?,1)", i);
        long deadlocks = jdbc.queryForObject("SELECT count FROM information_schema.innodb_metrics WHERE name='lock_deadlocks'", Long.class);
        var executor = Executors.newSingleThreadExecutor();
        try (var connection = dataSource.getConnection(); var query = connection.createStatement()) {
            connection.setAutoCommit(false);
            query.executeUpdate("UPDATE agency_deadlock_ballast SET payload=2");
            query.executeQuery("SELECT id FROM price_of_lamination_agency WHERE id=11 FOR UPDATE").close();
            long holder;
            try (var identity = query.executeQuery("SELECT CONNECTION_ID()")) {
                identity.next();
                holder = identity.getLong(1);
            }
            var put = executor.submit(() -> mvc.perform(headers(put(PATH + "/11"), 1, key.toString()).content(body)
                            .with(account(1)).with(csrf().asHeader()))
                    .andExpect(status().isServiceUnavailable()).andReturn());
            try {
                await().atMost(2, TimeUnit.SECONDS).pollInterval(15, TimeUnit.MILLISECONDS).until(() -> waitingOn(holder));
                try (var claim = connection.prepareStatement("""
                        INSERT INTO agency_tariff_operations (operation_id,actor_id,actor_instance_uuid,tariff_id,
                        tariff_instance_uuid,request_format,request_hash,state,created_at)
                        VALUES (?,1,?,11,?,1,?,'CLAIMED',CURRENT_TIMESTAMP)
                        """)) {
                    claim.setBytes(1, binary(key));
                    claim.setBytes(2, binary(actorUuid(1)));
                    claim.setBytes(3, binary(FILM));
                    claim.setBytes(4, new byte[32]);
                    assertThat(claim.executeUpdate()).isEqualTo(1);
                }
            } finally {
                connection.rollback();
            }
            put.get(8, TimeUnit.SECONDS);
            assertThat(jdbc.queryForObject("SELECT count FROM information_schema.innodb_metrics WHERE name='lock_deadlocks'", Long.class))
                    .isGreaterThan(deadlocks);
        } finally {
            executor.shutdownNow();
            assertThat(executor.awaitTermination(15, TimeUnit.SECONDS)).isTrue();
        }
        assertTables(OLD);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM agency_tariff_operations", Integer.class)).isZero();
        mvc.perform(headers(post(PATH + "/11/operations/reconcile"), 1, key.toString()).content(body)
                        .with(account(1)).with(csrf().asHeader()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.operation.state").value("CLOSED"));
    }

    @ParameterizedTest
    @ValueSource(ints = {3, 4, 1, 0})
    void rememberMeUsesAgencyApiStatusesWithoutRedirect(int actor) throws Exception {
        int id = actor == 0 ? 1 : actor;
        String username = List.of("admin-a", "admin-b", "user", "super").get(id - 1);
        jakarta.servlet.http.Cookie cookie;
        if (actor == 0) {
            long expires = System.currentTimeMillis() - 60_000;
            String clear = "APE-INSTANCE-1:" + actorUuid(id) + ":" + username + ":" + expires +
                    ":" + adminPasswordHash + ":synthetic-agency-test-key";
            String signed = java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest(clear.getBytes(StandardCharsets.UTF_8)));
            cookie = new jakarta.servlet.http.Cookie("remember-me", java.util.Base64.getEncoder().encodeToString(
                    (username + ":" + expires + ":APE-INSTANCE-1:" + signed).getBytes(StandardCharsets.UTF_8)));
        } else {
            cookie = mvc.perform(post("/login").with(csrf()).param("username", username)
                            .param("password", HTTP_FIXTURE_PASSWORD).param("remember-me", "on"))
                    .andExpect(status().is3xxRedirection()).andReturn().getResponse().getCookie("remember-me");
        }
        assertThat(cookie).isNotNull();
        String key = UUID.randomUUID().toString();
        for (boolean reconcile : List.of(false, true)) {
            var route = reconcile ? post(PATH + "/11/operations/reconcile") : put(PATH + "/11");
            var result = mvc.perform(headers(route, id, key).content(request(OLD, UPDATED))
                            .cookie(cookie).with(csrf().asHeader()))
                    .andExpect(status().is(actor == 0 ? 401 : actor == 1 ? 200 : 403))
                    .andExpect(header().doesNotExist("Location"))
                    .andExpect(header().string("Cache-Control", "no-store"));
            if (actor == 1) result.andExpect(jsonPath("$.operation.state").value("APPLIED"));
            else result.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.code").value(actor == 0 ? "AUTHENTICATION_REQUIRED" : "ACCESS_DENIED"));
        }
        assertTables(actor == 1 ? UPDATED : OLD);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM agency_tariff_operations", Integer.class))
                .isEqualTo(actor == 1 ? 1 : 0);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void at12ContradictoryHistoryIsUnresolvedOnReplayAndReconcile(boolean conflict) throws Exception {
        String body = request(conflict ? OTHER : OLD, UPDATED);
        UUID key = UUID.randomUUID();
        mvc.perform(headers(put(PATH + "/11"), 1, key.toString()).content(body)
                        .with(account(1)).with(csrf().asHeader()))
                .andExpect(status().is(conflict ? 409 : 200));
        var buffer = ByteBuffer.allocate(28);
        values(OTHER).forEach(buffer::putInt);
        jdbc.update("UPDATE agency_tariff_operations SET result_body=? WHERE operation_id=?", buffer.array(), binary(key));
        for (var route : List.of(put(PATH + "/11"), post(PATH + "/11/operations/reconcile"))) {
            mvc.perform(headers(route, 1, key.toString()).content(body).with(account(1)).with(csrf().asHeader()))
                    .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("OPERATION_UNRESOLVED"));
        }
        assertThat(jdbc.queryForObject("SELECT result_body FROM agency_tariff_operations WHERE operation_id=?",
                byte[].class, binary(key))).containsExactly(buffer.array());
        assertTables(conflict ? OLD : UPDATED);
    }

    @Test
    void publicPricesAndNextCalculatorRequestsReadTheCommittedRatesAcrossAllTiers() throws Exception {
        assertRenderedFilmPrices(OLD);
        assertQuotes("AGENCY", OLD);
        assertQuotes("STANDARD", STANDARD);

        submit(1, request(OLD, UPDATED)).andExpect(status().isOk());
        assertRenderedFilmPrices(UPDATED);
        assertQuotes("AGENCY", UPDATED);
        assertQuotes("STANDARD", STANDARD);
        assertTables(UPDATED);
    }

    private void assertRenderedFilmPrices(Prices expected) throws Exception {
        String html = mvc.perform(get("/prices")).andExpect(status().isOk()).andReturn()
                .getResponse().getContentAsString(StandardCharsets.UTF_8);
        var cells = values(expected).stream()
                .map(price -> "<td data-agency-price=\"from[0-9]+\">" + price + "</td>").toList();
        assertThat(html).containsPattern("<td>Матовая рулонная</td>\\s*<td><b>125</b></td>\\s*"
                + String.join("\\s*", cells));
    }

    private void assertQuotes(String type, Prices expected) throws Exception {
        var tiers = List.of(1, 10, 25, 50, 100, 250, 500);
        for (int index = 0; index < tiers.size(); index++) {
            int quantity = tiers.get(index);
            var body = """
                    {
                      "productMm":{"width":"250","height":"400"},
                      "quantity":%d,
                      "paper":{"positionKey":"paper_prices:8","expectedDensityGsm":300},
                      "chroma":"0+0",
                      "lamination":{"kind":"ORDINARY","surface":"MATTE","thicknessMicrons":125},
                      "operations":{},"priceList":"%s","mode":"STANDARD","priceBasis":"PRODUCTION"
                    }
                    """.formatted(quantity, type);
            var result = mvc.perform(post("/api/calculator/v2/calculate").contentType(MediaType.APPLICATION_JSON)
                            .content(body).with(csrf().asHeader()))
                    .andExpect(status().isOk()).andReturn();
            var production = json.readTree(result.getResponse().getContentAsByteArray()).get("production");
            var price = production.get("price");
            assertThat(price.path("status").asText()).as("%s, quantity %s: %s", type, quantity, production)
                    .isEqualTo("AVAILABLE");
            assertThat(production.at("/layout/requiredSheets").asInt()).isEqualTo(quantity);
            var details = price.get("details");
            assertThat(details.get("laminationMinimumSheets").asInt()).isEqualTo(quantity);
            assertThat(new BigDecimal(details.get("laminationRubles").asText()))
                    .isEqualByComparingTo(BigDecimal.valueOf((long) values(expected).get(index) * quantity));
        }
    }

    private boolean waitingOn(long holder) {
        String query = mysqlFixture == null ? """
                select count(*) from information_schema.sessions where blocker_id=?
                """ : mysql57 ? """
                select count(*) from information_schema.innodb_lock_waits w
                join information_schema.innodb_trx h on h.trx_id = w.blocking_trx_id
                where h.trx_mysql_thread_id=?
                """ : """
                select count(*) from performance_schema.data_lock_waits w
                join performance_schema.threads h on h.thread_id = w.blocking_thread_id
                where h.processlist_id=?
                """;
        return jdbc.queryForObject(query, Integer.class, holder) > 0;
    }

    private void rejected(String body) throws Exception {
        submit(1, body).andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("INVALID_AGENCY_LAMINATION_REQUEST"));
        assertTables(OLD);
    }

    private void assertHttpSaved(HttpSession session, String accept) throws Exception {
        var response = realEdit(session, PATH + "/11", accept, request(OLD, UPDATED));
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(contentType(response)).isEqualTo(MediaType.APPLICATION_JSON_VALUE);
        var row = json.readTree(response.body());
        assertThat(row.at("/current/id").asInt()).isEqualTo(11);
        assertThat(json.treeToValue(row.at("/current/prices"), Prices.class)).isEqualTo(UPDATED);
        assertTables(UPDATED);
    }

    private void assertProblem(HttpResponse<String> response, String code) throws Exception {
        assertThat(contentType(response)).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        JsonNode problem = json.readTree(response.body());
        assertThat(problem.path("status").asInt()).isEqualTo(response.statusCode());
        assertThat(problem.path("code").asText()).isEqualTo(code);
        assertThat(problem.has("trace")).isFalse();
    }

    private HttpSession adminHttpSession() throws Exception {
        var client = HttpClient.newBuilder().cookieHandler(new CookieManager())
                .version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(5)).build();
        var fixture = send(client, http("/prices").GET().build());
        assertThat(fixture.statusCode()).isEqualTo(200);
        assertThat(fixture.body()).contains(fixtureMarker);
        assertTables(OLD);
        var anonymous = sessionContext(client);
        var form = "username=admin-a&password=" + URLEncoder.encode(HTTP_FIXTURE_PASSWORD, StandardCharsets.UTF_8)
                + "&_csrf=" + URLEncoder.encode(anonymous.path("csrfToken").asText(), StandardCharsets.UTF_8);
        var login = send(client, http("/login").header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form)).build());
        assertThat(login.statusCode()).isEqualTo(302);
        var authenticated = sessionContext(client);
        assertThat(authenticated.path("accountId").asText()).isEqualTo("1");
        return new HttpSession(client, authenticated.path("csrfHeader").asText(), authenticated.path("csrfToken").asText());
    }

    private JsonNode sessionContext(HttpClient client) throws Exception {
        var response = send(client, http("/api/session-context").header("Accept", "application/json").GET().build());
        assertThat(response.statusCode()).isEqualTo(200);
        return json.readTree(response.body());
    }

    private HttpResponse<String> realEdit(HttpSession session, String path, String accept, String body) throws Exception {
        var builder = http(path).header("Content-Type", "application/json").header(session.header(), session.token())
                .header("X-APE-Expected-Account", "1").header("X-APE-Expected-Account-Instance", actorUuid(1).toString())
                .header("X-APE-Tariff-Instance", FILM.toString()).header("X-APE-Operation-Format", "1")
                .header("Idempotency-Key", UUID.randomUUID().toString());
        if (accept != null) {
            builder.header("Accept", accept);
        }
        return send(session.client(), builder.PUT(HttpRequest.BodyPublishers.ofString(body)).build());
    }

    private HttpRequest.Builder http(String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).timeout(Duration.ofSeconds(10));
    }

    private static HttpResponse<String> send(HttpClient client, HttpRequest request) throws Exception {
        return client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private static String contentType(HttpResponse<String> response) {
        return response.headers().firstValue("Content-Type").orElseThrow();
    }

    private record HttpSession(HttpClient client, String header, String token) {
    }

    private ResultActions submit(int admin, String body) throws Exception {
        return mvc.perform(headers(put(PATH + "/11"), admin, UUID.randomUUID().toString())
                .content(body).with(account(admin)).with(csrf().asHeader()));
    }

    private RequestPostProcessor account(int id) {
        return user(new MyUserDetails(users.findById((long) id).orElseThrow()));
    }

    private static MockHttpServletRequestBuilder edit(String id, String body) {
        return headers(put(PATH + "/" + id), 1, UUID.randomUUID().toString()).content(body);
    }

    private static MockHttpServletRequestBuilder headers(MockHttpServletRequestBuilder request, int actor, String key) {
        return request.contentType(MediaType.APPLICATION_JSON)
                .header("X-APE-Expected-Account", Integer.toString(actor))
                .header("X-APE-Expected-Account-Instance", actorUuid(actor).toString())
                .header("X-APE-Tariff-Instance", FILM.toString())
                .header("X-APE-Operation-Format", "1").header("Idempotency-Key", key);
    }

    private String request(Prices original, Prices updated) throws Exception {
        return json.writeValueAsString(Map.of("original", original, "updated", updated));
    }

    private void seedFilm(String table, int id, String name, int microns, Prices prices) {
        if ("price_of_lamination_agency".equals(table)) {
            jdbc.update("insert into " + table + " (id,name,microns,tariff_instance_uuid," + COLUMNS +
                            ") values (?,?,?,?,?,?,?,?,?,?,?)", id, name, microns, binary(id == 11 ? FILM : UUID.randomUUID()),
                    prices.from1(), prices.from10(), prices.from25(), prices.from50(), prices.from100(), prices.from250(), prices.from500());
            return;
        }
        jdbc.update("insert into " + table + " (id,name,microns," + COLUMNS + ") values (?,?,?,?,?,?,?,?,?,?)",
                id, name, microns, prices.from1(), prices.from10(), prices.from25(), prices.from50(), prices.from100(),
                prices.from250(), prices.from500());
    }

    private void assertTables(Prices agency) {
        assertThat(prices("price_of_lamination_agency", 11)).isEqualTo(agency);
        assertThat(prices("price_of_lamination_agency", 12)).isEqualTo(OTHER);
        assertThat(prices("price_of_lamination", 11)).isEqualTo(STANDARD);
        assertThat(jdbc.queryForObject("select count(*) from price_of_lamination_agency", Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("select count(*) from price_of_lamination", Integer.class)).isEqualTo(1);
    }

    private Prices prices(String table, int id) {
        return jdbc.queryForObject("select " + COLUMNS + " from " + table + " where id=?",
                (result, number) -> new Prices(result.getInt(1), result.getInt(2), result.getInt(3), result.getInt(4),
                        result.getInt(5), result.getInt(6), result.getInt(7)), id);
    }

    private static List<Integer> values(Prices prices) {
        return List.of(prices.from1(), prices.from10(), prices.from25(), prices.from50(), prices.from100(),
                prices.from250(), prices.from500());
    }
}
