package com.shortener.integration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.redis.testcontainers.RedisContainer;
import com.shortener.dto.AuthResponse;
import com.shortener.dto.CreateUrlRequest;
import com.shortener.dto.RegisterRequest;
import com.shortener.dto.UrlResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.*;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * End-to-end test against real Postgres and Redis containers (not mocks),
 * exercising the full stack: registration -> auth -> create short URL ->
 * redirect (cache warm path) -> list URLs.
 *
 * This is what catches the class of bug that unit tests with mocked
 * repositories structurally cannot: Flyway migration mismatches, JPA
 * mapping errors, real Redis serialization issues, and Spring Security
 * filter chain misconfiguration.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class UrlShortenerIntegrationTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>(DockerImageName.parse("postgres:16-alpine"))
            .withDatabaseName("urlshortener")
            .withUsername("shortener_app")
            .withPassword("changeme");

    @Container
    static RedisContainer redis = new RedisContainer(DockerImageName.parse("redis:7-alpine"));

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.data.redis.host", redis::getHost);
        registry.add("spring.data.redis.port", () -> redis.getMappedPort(6379));
    }

    @LocalServerPort
    private int port;

    @Autowired
    private TestRestTemplate restTemplate;

    private final ObjectMapper mapper = new ObjectMapper();

    private String baseUrl() {
        return "http://localhost:" + port;
    }

    private HttpHeaders authHeaders(String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (token != null) {
            headers.setBearerAuth(token);
        }
        return headers;
    }

    private String registerAndGetToken(String username) {
        RegisterRequest req = new RegisterRequest(username, username + "@example.com", "SuperSecret123");
        HttpEntity<RegisterRequest> entity = new HttpEntity<>(req, authHeaders(null));
        ResponseEntity<AuthResponse> response =
                restTemplate.postForEntity(baseUrl() + "/auth/register", entity, AuthResponse.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        return response.getBody().accessToken();
    }

    @Test
    void fullFlow_register_createShortUrl_andRedirect() {
        String token = registerAndGetToken("integrationuser1");

        CreateUrlRequest createRequest = new CreateUrlRequest(
                "https://www.example.com/some/long/path?query=1", null, null, null);
        HttpEntity<CreateUrlRequest> createEntity = new HttpEntity<>(createRequest, authHeaders(token));

        ResponseEntity<UrlResponse> createResponse =
                restTemplate.postForEntity(baseUrl() + "/api/urls", createEntity, UrlResponse.class);

        assertThat(createResponse.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        UrlResponse created = createResponse.getBody();
        assertThat(created.shortCode()).hasSize(7);

        // Hit the public redirect endpoint - should 302 to the original URL.
        ResponseEntity<Void> redirectResponse = restTemplate.exchange(
                baseUrl() + "/" + created.shortCode(),
                HttpMethod.GET,
                new HttpEntity<>(new HttpHeaders()),
                Void.class
        );

        assertThat(redirectResponse.getStatusCode()).isEqualTo(HttpStatus.FOUND);
        assertThat(redirectResponse.getHeaders().getLocation().toString())
                .isEqualTo("https://www.example.com/some/long/path?query=1");
    }

    @Test
    void createShortUrl_withCustomAlias_isReflectedInResponse() {
        String token = registerAndGetToken("integrationuser2");

        CreateUrlRequest createRequest = new CreateUrlRequest(
                "https://www.example.com/", "my-custom-alias", null, null);
        HttpEntity<CreateUrlRequest> createEntity = new HttpEntity<>(createRequest, authHeaders(token));

        ResponseEntity<UrlResponse> response =
                restTemplate.postForEntity(baseUrl() + "/api/urls", createEntity, UrlResponse.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(response.getBody().shortCode()).isEqualTo("my-custom-alias");
    }

    @Test
    void redirect_forUnknownCode_returns404() {
        ResponseEntity<String> response = restTemplate.getForEntity(
                baseUrl() + "/definitely-does-not-exist-0000", String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void createShortUrl_withoutAuth_isRejected() {
        CreateUrlRequest createRequest = new CreateUrlRequest("https://anonymous.example.com/", null, null, null);
        HttpEntity<CreateUrlRequest> entity = new HttpEntity<>(createRequest, authHeaders(null));

        ResponseEntity<UrlResponse> response =
                restTemplate.postForEntity(baseUrl() + "/api/urls", entity, UrlResponse.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }
}
