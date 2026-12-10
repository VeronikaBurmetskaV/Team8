package ua.fulla.ops;

import static io.zonky.test.db.AutoConfigureEmbeddedDatabase.DatabaseProvider.ZONKY;
import static io.zonky.test.db.AutoConfigureEmbeddedDatabase.RefreshMode.AFTER_EACH_TEST_METHOD;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import io.zonky.test.db.AutoConfigureEmbeddedDatabase;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/** ADR-0022: the Bevza demo brand from its fixture, on an empty and on a filled database. */
@SpringBootTest
@AutoConfigureMockMvc
@AutoConfigureEmbeddedDatabase(provider = ZONKY, refresh = AFTER_EACH_TEST_METHOD)
class DemoBrandSeederTest {

    static final DemoBrandFixture BEVZA = DemoBrandFixture.load(DemoBrandFixture.BEVZA);

    /** The header logo of bevza.com (black letters on transparent, so the light tile suits it). */
    static final String BEVZA_LOGO = "https://bevza.com/cdn/shop/files/b-logo-n.png?v=1694118053";

    @Autowired
    DemoBrandSeeder seeder;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    MockMvc mvc;

    @Autowired
    ApplicationContext context;

    @Test
    void fixtureHasNoPersonalDataAndOnlyLinkedPhotos() {
        assertThat(BEVZA.account().email()).isEqualTo("demo-bevza@example.com");
        assertThat(BEVZA.profile().name()).isEqualTo("Bevza(demo)");
        assertThat(BEVZA.products()).hasSize(51);
        assertThat(BEVZA.products().stream().filter(DemoBrandFixture.Product::published)).hasSize(47);
        assertThat(BEVZA.products()).allSatisfy(p -> {
            assertThat(p.photoUrl()).startsWith("https://");
            assertThat(p.productUrl()).startsWith("https://bevza.com/");
            assertThat(p.status()).isIn("DRAFT", "PUBLISHED");
        });
        assertThat(BEVZA.profile().logoUrl()).isEqualTo(BEVZA_LOGO);
    }

    @Test
    void theNewDemoBrandHasItsSiteLogoInApiBrands() throws Exception {
        seeder.seed(BEVZA);

        assertThat(logoUrlOf("demo-bevza@example.com")).isEqualTo(BEVZA_LOGO);
        assertThat(apiBrandsLogo("Bevza(demo)")).isEqualTo(BEVZA_LOGO);
    }

    /** A demo brand created before the fixture had a logo gets it on the next start. */
    @Test
    void anEarlierDemoBrandWithoutALogoGetsItOnTheNextStart() throws Exception {
        seeder.seed(BEVZA);
        jdbc.sql("UPDATE brand_profiles SET logo_url = NULL").update();
        long products = count("SELECT count(*) FROM products", null);

        assertThat(seeder.seed(BEVZA)).isEqualTo(DemoBrandSeeder.Outcome.ALREADY_PRESENT);

        assertThat(logoUrlOf("demo-bevza@example.com")).isEqualTo(BEVZA_LOGO);
        assertThat(apiBrandsLogo("Bevza(demo)")).isEqualTo(BEVZA_LOGO);
        assertThat(count("SELECT count(*) FROM products", null)).isEqualTo(products);
    }

    @Test
    void aLogoAlreadySetIsKept() {
        seeder.seed(BEVZA);
        jdbc.sql("UPDATE brand_profiles SET logo_url = 'https://cdn.example.com/own.png'").update();

        seeder.seed(BEVZA);

        assertThat(logoUrlOf("demo-bevza@example.com")).isEqualTo("https://cdn.example.com/own.png");
    }

    @Test
    void emptyDatabaseGetsTheBrandAndItsCards() throws Exception {
        assertThat(seeder.seed(BEVZA)).isEqualTo(DemoBrandSeeder.Outcome.CREATED);

        UUID brandId = jdbc.sql("SELECT id FROM brand_accounts WHERE email = 'demo-bevza@example.com'")
            .query(UUID.class).single();
        assertThat(jdbc.sql("""
                SELECT name || '|' || website_url || '|' || (consent_given_at IS NOT NULL)
                FROM brand_profiles WHERE brand_id = :id
                """).param("id", brandId).query(String.class).single())
            .isEqualTo("Bevza(demo)|https://bevza.com/|true");
        assertThat(count("SELECT count(*) FROM products WHERE brand_id = :id", brandId)).isEqualTo(51);
        assertThat(count("SELECT count(*) FROM products WHERE brand_id = :id AND status = 'published'", brandId))
            .isEqualTo(47);
        assertThat(count("SELECT count(*) FROM products WHERE brand_id = :id AND photo_url LIKE 'https://%'", brandId))
            .isEqualTo(51);
        assertThat(count("SELECT count(*) FROM images WHERE uploaded_by = :id", brandId)).isZero();
        // Sizes, colours and the category come over as stored.
        assertThat(jdbc.sql("""
                SELECT price_uah || '|' || category || '|' || sizes::text || '|' || colors::text FROM products
                WHERE brand_id = :id AND external_id = '/products/kozhukh-coat'
                """).param("id", brandId).query(String.class).single())
            .isEqualTo("36850|outerwear|"
                + "[{\"label\": \"XS\", \"available\": true}, {\"label\": \"S\", \"available\": false}, "
                + "{\"label\": \"M\", \"available\": false}, {\"label\": \"L\", \"available\": true}]|"
                + "[{\"hex\": \"#1F2F5C\", \"name\": \"темно-синій\"}]");

        // The documented demo login works (README «Локальний запуск»).
        mvc.perform(post("/api/brand/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"brandName":"Bevza(demo)","email":"demo-bevza@example.com","password":"bevza-demo-2026"}
                    """))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.profileState").value("CONSENTED"));
    }

    @Test
    void secondRunCreatesNothing() {
        seeder.seed(BEVZA);
        long products = count("SELECT count(*) FROM products", null);

        assertThat(seeder.seed(BEVZA)).isEqualTo(DemoBrandSeeder.Outcome.ALREADY_PRESENT);

        assertThat(count("SELECT count(*) FROM brand_accounts WHERE email = 'demo-bevza@example.com'", null))
            .isEqualTo(1);
        assertThat(count("SELECT count(*) FROM brand_profiles WHERE name = 'Bevza(demo)'", null)).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM products", null)).isEqualTo(products);
    }

    @Test
    void aBrandWithTheSameNameMadeByHandIsLeftAlone() {
        UUID own = jdbc.sql("""
                INSERT INTO brand_accounts (email, password_hash) VALUES ('owner@brand.ua', 'x') RETURNING id
                """).query(UUID.class).single();
        jdbc.sql("INSERT INTO brand_profiles (brand_id, name) VALUES (:id, 'bevza(DEMO)')").param("id", own).update();
        long accounts = count("SELECT count(*) FROM brand_accounts", null);
        long products = count("SELECT count(*) FROM products", null);

        assertThat(seeder.seed(BEVZA)).isEqualTo(DemoBrandSeeder.Outcome.ALREADY_PRESENT);

        assertThat(count("SELECT count(*) FROM brand_accounts", null)).isEqualTo(accounts);
        assertThat(count("SELECT count(*) FROM products", null)).isEqualTo(products);
        assertThat(jdbc.sql("SELECT name || '|' || (logo_url IS NULL) FROM brand_profiles WHERE brand_id = :id")
            .param("id", own).query(String.class).single()).isEqualTo("bevza(DEMO)|true");
    }

    @Test
    void theStartRunnerIsNotInTestsWithoutProfileDev() {
        assertThat(context.getBeansOfType(DevSeedRunner.class)).isEmpty();
        assertThat(count("SELECT count(*) FROM brand_accounts WHERE email = 'demo-bevza@example.com'", null))
            .isZero();
    }

    private String logoUrlOf(String email) {
        return jdbc.sql("""
                SELECT p.logo_url FROM brand_profiles p JOIN brand_accounts a ON a.id = p.brand_id
                WHERE a.email = :email
                """).param("email", email).query(String.class).single();
    }

    private String apiBrandsLogo(String name) throws Exception {
        String json = mvc.perform(get("/api/brands")).andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString();
        List<String> logos = JsonPath.read(json, "$[?(@.name == '" + name + "')].logoUrl");
        assertThat(logos).as("brand %s in /api/brands", name).hasSize(1);
        return logos.get(0);
    }

    private long count(String sql, UUID id) {
        var statement = jdbc.sql(sql);
        if (id != null && sql.contains(":id")) {
            statement = statement.param("id", id);
        }
        return statement.query(Long.class).single();
    }
}
