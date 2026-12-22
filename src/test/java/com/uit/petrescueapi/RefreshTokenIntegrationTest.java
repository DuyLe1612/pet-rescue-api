package com.uit.petrescueapi;

import com.uit.petrescueapi.application.dto.auth.RefreshTokenRequestDto;
import com.uit.petrescueapi.application.port.command.AuthCommandPort;
import com.uit.petrescueapi.domain.exception.AccountBannedException;
import com.uit.petrescueapi.domain.exception.AccountLockedException;
import com.uit.petrescueapi.domain.exception.UnauthorizedException;
import com.uit.petrescueapi.domain.service.AuthDomainService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MongoDBContainer;
import org.testcontainers.containers.wait.strategy.Wait;

import java.time.Duration;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Refresh-token rotation on the real schema. Transactions matter here (a read-only one silently drops the
 * new token), so nothing between the use case and PostgreSQL is mocked.
 */
@SpringBootTest(properties = {
        "spring.flyway.enabled=true",
        "spring.jpa.hibernate.ddl-auto=validate",
        "spring.datasource.driver-class-name=org.postgresql.Driver",
        "app.rescue.maintenance-delay-ms=3600000"
})
class RefreshTokenIntegrationTest {

    private static final String DB = "petrescue";

    @SuppressWarnings("resource")
    static final GenericContainer<?> POSTGIS = new GenericContainer<>("postgis/postgis:16-3.5-alpine")
            .withEnv("POSTGRES_DB", DB)
            .withEnv("POSTGRES_USER", DB)
            .withEnv("POSTGRES_PASSWORD", DB)
            .withExposedPorts(5432)
            .waitingFor(Wait.forLogMessage(".*database system is ready to accept connections.*\\n", 2)
                    .withStartupTimeout(Duration.ofMinutes(3)));

    @ServiceConnection
    static final MongoDBContainer MONGO = new MongoDBContainer("mongo:7");

    static {
        POSTGIS.start();
        MONGO.start();
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url",
                () -> "jdbc:postgresql://" + POSTGIS.getHost() + ":" + POSTGIS.getMappedPort(5432) + "/" + DB);
        registry.add("spring.datasource.username", () -> DB);
        registry.add("spring.datasource.password", () -> DB);
    }

    @Autowired JdbcTemplate jdbc;
    @Autowired AuthCommandPort auth;
    @Autowired AuthDomainService authDomain;
    @MockitoBean org.springframework.amqp.rabbit.core.RabbitTemplate rabbit;

    final UUID userId = UUID.randomUUID();

    @BeforeEach
    void person() {
        String name = "u" + userId.toString().substring(0, 8);
        jdbc.update("""
                INSERT INTO users (user_id, user_code, username, email, password_hash, full_name, status, email_verified, created_at)
                VALUES (?, ?, ?, ?, 'x', 'Người Thử', 'ACTIVE', TRUE, now())
                """, userId, "U-" + name, name, name + "@refresh.test");
    }

    @Test
    void aSessionCanBeRefreshedAgainAndAgain() {
        String token = signIn();
        for (int i = 0; i < 3; i++) {
            String next = refresh(token);
            assertThat(next).isNotEqualTo(token);
            token = next;
        }
        assertThat(usableTokens()).as("each refresh retires the token it used").isEqualTo(1);
    }

    @Test
    void twoTabsRefreshingWithTheSameTokenBothStaySignedIn() {
        String shared = signIn();

        String firstTab = refresh(shared);
        String secondTab = refresh(shared);

        assertThat(refresh(firstTab)).isNotBlank();
        assertThat(refresh(secondTab)).isNotBlank();
    }

    @Test
    void reusingAnOldTokenSignsOutEverySession() {
        String stolen = signIn();
        String current = refresh(stolen);
        jdbc.update("UPDATE refresh_tokens SET rotated_at = now() - interval '5 minutes' WHERE token = ?", stolen);

        assertThatThrownBy(() -> refresh(stolen)).isInstanceOf(UnauthorizedException.class);

        assertThat(usableTokens()).as("the revocation is committed although the request fails").isZero();
        assertThatThrownBy(() -> refresh(current)).isInstanceOf(UnauthorizedException.class);
    }

    @Test
    void anExpiredTokenOnOneDeviceLeavesTheOtherDevicesSignedIn() {
        String oldPhone = signIn();
        String laptop = signIn();
        jdbc.update("UPDATE refresh_tokens SET expires_at = now() - interval '1 day' WHERE token = ?", oldPhone);

        assertThatThrownBy(() -> refresh(oldPhone)).isInstanceOf(UnauthorizedException.class);

        assertThat(refresh(laptop)).isNotBlank();
    }

    @Test
    void afterLogoutNoTokenWorksNotEvenOneRotatedAMomentAgo() {
        String before = signIn();
        String current = refresh(before);

        auth.logout(userId.toString());

        assertThatThrownBy(() -> refresh(before)).isInstanceOf(UnauthorizedException.class);
        assertThatThrownBy(() -> refresh(current)).isInstanceOf(UnauthorizedException.class);
    }

    @Test
    void aDeviceSignedOutEarlierDoesNotEndTheNewSession() {
        String phone = signIn();
        auth.logout(userId.toString());
        String laptop = signIn();

        assertThatThrownBy(() -> refresh(phone)).isInstanceOf(UnauthorizedException.class);

        assertThat(refresh(laptop)).isNotBlank();
    }

    @Test
    void aBannedOrLockedAccountCannotExtendItsSession() {
        String token = signIn();

        jdbc.update("UPDATE users SET status = 'BANNED' WHERE user_id = ?", userId);
        assertThatThrownBy(() -> refresh(token)).isInstanceOf(AccountBannedException.class);

        jdbc.update("UPDATE users SET status = 'LOCKED' WHERE user_id = ?", userId);
        assertThatThrownBy(() -> refresh(token)).isInstanceOf(AccountLockedException.class);
    }

    @Test
    void resettingThePasswordEndsExistingSessions() {
        String token = signIn();

        authDomain.resetPassword(userId, "new-hash");

        assertThatThrownBy(() -> refresh(token)).isInstanceOf(UnauthorizedException.class);
    }

    private String signIn() {
        return authDomain.createRefreshToken(userId, 7).getToken();
    }

    private String refresh(String token) {
        RefreshTokenRequestDto request = new RefreshTokenRequestDto();
        request.setRefreshToken(token);
        return auth.refreshToken(request).getRefreshToken();
    }

    private long usableTokens() {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM refresh_tokens WHERE user_id = ? AND NOT revoked", Long.class, userId);
    }
}
