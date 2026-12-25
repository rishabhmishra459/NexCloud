package com.nexcloud;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nexcloud.security.CurrentUser;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.test.context.support.WithAnonymousUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** Needs Docker. Run with: mvn verify */
@SpringBootTest(properties = {"nexcloud.jwt-secret=MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=",
        "spring.datasource.password=unused"})
@AutoConfigureMockMvc
@Testcontainers
class SecurityFlowIT {
    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;

    @Test
    @WithAnonymousUser
    void anonymousAndCsrfLessRequestsAreRejected() throws Exception {
        mvc.perform(get("/api/v1/organizations")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/auth/logout")).andExpect(status().isForbidden());
    }

    @Test
    void oneTenantCannotSeeAnother() throws Exception {
        UUID alice = user("alice@example.com");
        UUID mallory = user("mallory@example.com");
        mvc.perform(post("/api/v1/organizations").with(as(alice)).with(csrf())
                .contentType("application/json").content("{\"name\":\"Alice Co\"}")).andExpect(status().isCreated());
        UUID org = jdbc.sql("select id from organizations where name = 'Alice Co'").query(UUID.class).single();

        mvc.perform(get("/api/v1/organizations/" + org).with(as(mallory))).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/projects?organizationId=" + org).with(as(mallory))).andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/projects").with(as(mallory)).with(csrf()).contentType("application/json")
                .content("{\"organizationId\":\"" + org + "\",\"name\":\"x\"}")).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/organizations/" + org).with(as(alice))).andExpect(status().isOk());
    }

    private UUID user(String email) {
        UUID id = UUID.randomUUID();
        jdbc.sql("insert into users (id, email, password_hash, display_name, email_verified) values (?,?,'x','t',true)")
                .params(id, email).update();
        return id;
    }

    private static RequestPostProcessor as(UUID id) {
        return authentication(new UsernamePasswordAuthenticationToken(
                new CurrentUser(id, UUID.randomUUID()), null, List.of()));
    }
}
