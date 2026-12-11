package com.easybi;

import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

/** Base for tests that need the whole application: one shared context, container and source fixture. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
// Set here, not in the dynamic properties: the sign-in mode decides which configuration classes load, and that
// happens before dynamic properties exist. Subclasses can override it.
@TestPropertySource(properties = "easybi.auth.mode=LOCAL")
public abstract class IntegrationTest {

    @Autowired
    protected MockMvcTester mvc;

    @Autowired
    protected JsonMapper json;

    @Autowired
    protected SourceFixture sourceFixture;

    /** The application clock; real time unless a test sets it (reset after every test). */
    @Autowired
    protected MutableClock testClock;

    @AfterEach
    void backToRealTime() {
        testClock.reset();
    }

    /** Signs in through the real login endpoint and returns the session. */
    protected MockHttpSession login(String username, String password) {
        MockHttpSession session = new MockHttpSession();
        MvcTestResult result = mvc.post().uri("/api/auth/login").session(session).with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(toJson(Map.of("username", username, "password", password)))
                .exchange();
        assertThat(result).hasStatusOk();
        return (MockHttpSession) result.getRequest().getSession(false);
    }

    protected MockHttpSession loginAsAdmin() {
        return login(TestcontainersConfiguration.ADMIN_USERNAME, TestcontainersConfiguration.ADMIN_PASSWORD);
    }

    protected String toJson(Object value) {
        return json.writeValueAsString(value);
    }

    protected static final String TEST_PASSWORD = "user-password-123";

    /** Creates a user through the admin API and returns its id. Usernames must be unique across the test run. */
    protected long createUser(MockHttpSession adminSession, String username, String... roles) {
        MvcTestResult result = mvc.post().uri("/api/admin/users").session(adminSession).with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(toJson(Map.of("username", username, "password", TEST_PASSWORD, "roles", roles)))
                .exchange();
        assertThat(result).hasStatus(201);
        return json.readTree(result.getResponse().getContentAsByteArray()).get("id").asLong();
    }

    protected static String unique(String prefix) {
        return prefix + "_" + Long.toString(System.nanoTime(), 36);
    }
}
