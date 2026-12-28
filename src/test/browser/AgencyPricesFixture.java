import com.sun.net.httpserver.HttpServer;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.web.util.ContentCachingResponseWrapper;
import com.zyumlik.springboot.alphaprintexpress.AlphaPrintExpressApplication;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.HexFormat;
import javax.sql.DataSource;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

class AgencyPricesFixture {
    private static final String COLUMNS = "circulation_up_to1,circulation_up_to10,circulation_up_to25,"
        + "circulation_up_to50,circulation_up_to100,circulation_up_to250,circulation_up_to500";
    private static final String PRICES = "SELECT " + COLUMNS + " FROM price_of_lamination_agency WHERE id=11";
    private static Connection lock;

    public static void main(String[] args) throws Exception {
        Path lab = Path.of(args[0]).toRealPath();
        String marker = args[1];
        String password = System.getenv("APE_AGENCY_FIXTURE_PASSWORD");
        String probe = System.getenv("APE_AGENCY_FIXTURE_PROBE");
        if (password == null || probe == null || password.equals(marker) || probe.equals(marker)) {
            throw new IllegalArgumentException("Expected private fixture credentials");
        }
        if (!marker.matches("[a-f0-9]{32}") || !lab.getFileName().toString().startsWith("ape-agency-browser-")) {
            throw new IllegalArgumentException("Expected a disposable browser fixture directory");
        }
        Path controls = lab.resolve("control");
        if (!Files.exists(controls)) Files.createDirectory(controls,
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        String url = "jdbc:h2:file:" + lab.resolve("agency_fixture");
        boolean restart = Files.exists(lab.resolve("agency_fixture.mv.db"));
        var runner = new SpringApplication(AlphaPrintExpressApplication.class);
        runner.addInitializers(context -> context.getBeanFactory().registerSingleton(
                "agencyFixtureStorageFault", storageFault()));
        var app = (ServletWebServerApplicationContext) runner.run(
                "--spring.config.location=optional:classpath:/agency-browser-no-config/",
                "--spring.datasource.url=" + url + ";MODE=MySQL;LOCK_TIMEOUT=30000;DATABASE_TO_LOWER=TRUE",
                "--spring.datasource.driver-class-name=org.h2.Driver",
                "--spring.datasource.username=sa", "--spring.datasource.password=",
                "--spring.jpa.hibernate.ddl-auto=" + (restart ? "validate" : "create"),
                "--spring.sql.init.mode=never", "--server.address=127.0.0.1", "--server.port=0",
                "--ape.papers.view-mode=v2", "--APE_REMEMBER_ME_KEY=synthetic-browser-only-fixture-key", "--ape.prices.write-control-directory=" + controls,
                "--logging.level.root=WARN");
        var datasource = app.getBean(DataSource.class);
        String fingerprint;
        String version;
        try (var connection = datasource.getConnection()) {
            var database = connection.getMetaData();
            version = database.getDatabaseProductVersion();
            if (!database.getURL().equals(url) || !"H2".equals(database.getDatabaseProductName())
                    || !version.startsWith("2.3.232") || !"agency_fixture".equalsIgnoreCase(connection.getCatalog())) {
                throw new IllegalStateException("Unsafe browser fixture connection");
            }
            String value = "H2\n" + version + "\n" + database.getURL() + "\n" + connection.getCatalog();
            fingerprint = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        }

        var jdbc = new JdbcTemplate(datasource);
        if (!restart) {
            init(jdbc, marker, password, app);
            if (args.length == 3 && args[2].equals("classic-calculators")) seedClassicCalculators(jdbc);
        }
        String tag = jdbc.queryForObject("SELECT marker FROM agency_fixture_marker", String.class);
        if (!marker.equals(tag)) throw new IllegalStateException("Browser fixture marker mismatch");
        String identity = fingerprint;
        var monitor = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        monitor.createContext("/", request -> {
            try (request) {
                if (!probe.equals(request.getRequestHeaders().getFirst("X-Fixture-Probe"))) {
                    request.sendResponseHeaders(404, -1);
                    return;
                }
                try {
                    byte[] content = answer(request.getRequestURI().getPath(), jdbc, url, controls, identity)
                            .getBytes(StandardCharsets.UTF_8);
                    request.sendResponseHeaders(200, content.length);
                    request.getResponseBody().write(content);
                } catch (Exception failure) {
                    request.sendResponseHeaders(500, -1);
                    failure.printStackTrace();
                }
            }
        });
        monitor.start();
        Runtime.getRuntime().addShutdownHook(new Thread(() -> monitor.stop(0)));
        System.out.printf("APE_AGENCY_FIXTURE %s %d %d %d%n", marker, ProcessHandle.current().pid(),
                app.getWebServer().getPort(), monitor.getAddress().getPort());
    }

    private static FilterRegistrationBean<jakarta.servlet.Filter> storageFault() {
        var filter = new FilterRegistrationBean<jakarta.servlet.Filter>((request, response, chain) -> {
            var http = (HttpServletRequest) request;
            if (!"GET".equals(http.getMethod()) || !"on".equals(http.getParameter("fixtureStorageFault"))) {
                chain.doFilter(request, response);
                return;
            }
            var saved = new ContentCachingResponseWrapper((HttpServletResponse) response);
            chain.doFilter(request, saved);
            String html = new String(saved.getContentAsByteArray(), saved.getCharacterEncoding());
            if (saved.getStatus() == 200 && html.contains("<head>")) {
                String script = """
                        <script>
                        const fixtureOriginalGet = Storage.prototype.getItem;
                        window.fixtureReadDraft = key => fixtureOriginalGet.call(sessionStorage, key);
                        window.fixtureReadFailures = 0;
                        const fixtureFailReads = window.name === 'ape-fixture-storage-fault';
                        Storage.prototype.getItem = function(key) {
                            if (fixtureFailReads && key.startsWith('ape.prices.agency.') &&
                                window.fixtureReadFailures < 2) {
                                window.fixtureReadFailures++;
                                throw new DOMException('Synthetic read failure', 'SecurityError');
                            }
                            return fixtureOriginalGet.call(this, key);
                        };
                        const fixtureOriginalFetch = window.fetch;
                        window.fixtureWrites = [];
                        window.fetch = (url, options) => {
                            if (['PUT', 'POST'].includes(options?.method) && String(url).includes('/lamination/agency/')) {
                                window.fixtureWrites.push([options.method, options.headers['Idempotency-Key'], options.body]);
                            }
                            return fixtureOriginalFetch(url, options);
                        };
                        </script>
                        """;
                saved.resetBuffer();
                saved.getOutputStream().write(html.replaceFirst("<head>", java.util.regex.Matcher.quoteReplacement("<head>" + script))
                        .getBytes(java.nio.charset.Charset.forName(saved.getCharacterEncoding())));
            }
            saved.copyBodyToResponse();
        });
        filter.addUrlPatterns("/prices");
        return filter;
    }

    private static void init(JdbcTemplate jdbc, String marker, String loginPassword, ServletWebServerApplicationContext app) throws Exception {
        jdbc.execute("CREATE TABLE agency_fixture_marker(marker VARCHAR(32))");
        jdbc.update("INSERT INTO agency_fixture_marker VALUES (?)", marker);
        jdbc.execute(Files.readString(Path.of("db/migrations/prices/common/V4__create_agency_tariff_operations.sql"))
                .replace("${agencyEngine}", ""));
        // Hibernate created fixture columns. These rows mark the equivalent schema for the local admission test.
        jdbc.execute("CREATE TABLE ape_accounts_schema_history(version VARCHAR(5), success BOOLEAN)");
        jdbc.execute("CREATE TABLE ape_prices_schema_history(version VARCHAR(5), success BOOLEAN)");
        jdbc.execute("INSERT INTO ape_accounts_schema_history VALUES ('1',TRUE),('2',TRUE),('3',TRUE)");
        jdbc.execute("INSERT INTO ape_prices_schema_history VALUES ('1',TRUE),('2',TRUE),('3',TRUE),('4',TRUE)");
        var encoder = app.getBean(org.springframework.security.crypto.password.PasswordEncoder.class);
        String[] names = {"admin", "admin-b", "user", "production-manager", "production-administrator-long", "W".repeat(255)};
        String password = encoder.encode(loginPassword);
        for (int i = 0; i < names.length; i++) {
            jdbc.update("INSERT INTO users (id,name,password,roles,account_instance_uuid) VALUES (?,?,?,?,?)",
                    i + 1, names[i], password, i < 2 || i == 4 ? "ROLE_ADMIN" : "ROLE_USER", instance(1, i + 1));
        }
        jdbc.update("INSERT INTO users (id,name,password,roles,account_instance_uuid) VALUES (?,?,?,?,?)",
                7, "super", password, "ROLE_SUPER_ADMIN", instance(1, 7));
        jdbc.execute("INSERT INTO offices(id,office) VALUES (1,'Крылова'),(2,'Маркса')");
        jdbc.update("INSERT INTO price_of_lamination_agency (id,name,microns,tariff_instance_uuid," + COLUMNS +
                ") VALUES (11,?,125,?,40,26,24,21,19,16,14),(12,'Соседняя строка',75,?,45,29,25,22,20,17,15)",
                "Матовая рулонная " + marker, instance(2, 11), instance(2, 12));
        jdbc.update("INSERT INTO price_of_lamination (id,name,microns," + COLUMNS +
                ") VALUES (11,'Матовая рулонная',125, 40,26,24,21,19,16,14)");
        jdbc.execute("""
                INSERT INTO price_of_printing (id,chroma,circulation_up_to1,circulation_up_to5,
                circulation_up_to10,circulation_up_to20,circulation_up_to30,circulation_up_to50,
                circulation_up_to100,circulation_up_to200,circulation_up_to300,circulation_up_to500,circulation_up_to1000)
                VALUES (1,'4+0',60,52,48,41,38,33,28,25,23,21,19),
                       (2,'1+0',34,30,27,25,23,21,18,16,14,13,12)
                """);
    }

    private static void seedClassicCalculators(JdbcTemplate jdbc) {
        jdbc.execute("""
            INSERT INTO paper_prices (id,name,density,format,price,price_agency) VALUES
            (1,'Titan, мел. TITAN',300,'324x487',12,10),
            (2,'Color Copy/Colotech',300,'320x450',13,11),
            (3,'Пластик белый Синк',300,'320x450',14,12),
            (4,'Пластик прозрачный Кернау',300,'320x450',15,13),
            (5,'С/к плёнка белая и прозрачная',300,'320x450',16,14)
            """);
        jdbc.execute("""
            INSERT INTO post_printing_processing (id,name,service_type,price) VALUES
            (1,'Резка','synthetic',2),(2,'Биговка','synthetic',3),(3,'Переплет скобой','synthetic',4),
            (4,'Фальцовка','synthetic',2),(5,'Перфорация','synthetic',3),(6,'Сверление','synthetic',4)
            """);
    }

    private static byte[] instance(int domain, int id) {
        return java.nio.ByteBuffer.allocate(16).putLong((long) domain << 32 | 0x4000).putLong(Long.MIN_VALUE | id).array();
    }

    private static String answer(String route, JdbcTemplate jdbc, String url, Path controls, String identity) throws Exception {
        if (route.equals("/backup")) {
            String backup = controls.getParent().resolve("before-writes.zip").toString().replace("'", "''");
            jdbc.execute("BACKUP TO '" + backup + "'");
            return "true";
        }
        if (route.equals("/journal-count")) {
            return jdbc.queryForObject("SELECT COUNT(*) FROM agency_tariff_operations", Long.class).toString();
        }
        if (route.equals("/allow") || route.equals("/revoke")) {
            try (var folders = Files.list(controls)) {
                var inbox = folders.filter(Files::isDirectory).findFirst().orElseThrow();
                var launch = inbox.getFileName().toString().substring(7, 43);
                var command = Files.createFile(inbox.resolve("command"),
                        PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
                Files.writeString(command, (route.equals("/allow") ? "allow " + launch + " " + identity : "revoke " + launch));
                return "true";
            }
        }
        if (route.equals("/lock")) {
            if (lock != null) throw new IllegalStateException("Fixture already locks a row");
            lock = DriverManager.getConnection(url + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE", "sa", "");
            lock.setAutoCommit(false);
            try (var sql = lock.createStatement(); var row = sql.executeQuery(PRICES + " FOR UPDATE")) {
                if (!row.next()) throw new IllegalStateException("Missing synthetic row");
            }
            try (var sql = lock.createStatement(); var result = sql.executeQuery("SELECT SESSION_ID()")) {
                result.next();
                return result.getString(1);
            }
        }
        if (route.equals("/release")) {
            if (lock != null) {
                lock.rollback();
                lock.close();
                lock = null;
            }
            return "true";
        }
        if (route.startsWith("/wait/")) {
            long holder = Long.parseLong(route.substring(6));
            return jdbc.queryForList("SELECT SESSION_ID FROM INFORMATION_SCHEMA.SESSIONS WHERE BLOCKER_ID = ?",
                    Long.class, holder).toString();
        }
        if (route.equals("/active-reconcile")) {
            return jdbc.queryForObject("""
                    SELECT COUNT(*) FROM INFORMATION_SCHEMA.SESSIONS WHERE SESSION_ID<>SESSION_ID()
                    AND LOWER(EXECUTING_STATEMENT) LIKE 'insert into agency_tariff_operations%'
                    """, Integer.class).toString();
        }
        if (route.equals("/pid")) return Long.toString(ProcessHandle.current().pid());
        String query = switch (route) {
            case "/prices" -> PRICES;
            case "/standard" -> "SELECT " + COLUMNS + " FROM price_of_lamination WHERE id=11";
            case "/neighbor" -> "SELECT " + COLUMNS + " FROM price_of_lamination_agency WHERE id=12";
            default -> throw new IllegalArgumentException("Unknown test command");
        };
        return jdbc.queryForObject(query, (row, index) -> {
            var values = new ArrayList<Integer>();
            for (int i = 1; i <= 7; i++) values.add(row.getInt(i));
            return values.toString();
        });
    }
}
