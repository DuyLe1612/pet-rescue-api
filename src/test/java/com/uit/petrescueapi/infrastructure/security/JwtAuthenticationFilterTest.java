package com.uit.petrescueapi.infrastructure.security;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.User;

import java.util.Base64;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class JwtAuthenticationFilterTest {

    final JwtService jwt = new JwtService(
            Base64.getEncoder().encodeToString("a-test-secret-that-is-long-enough-for-hs256".getBytes()), 900_000, "test");
    final CustomUserDetailsService users = mock(CustomUserDetailsService.class);
    final JwtAuthenticationFilter filter = new JwtAuthenticationFilter(jwt, users);
    final UUID userId = UUID.randomUUID();

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void anActiveUserIsSignedIn() throws Exception {
        givenAccount(true);

        send();

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNotNull();
    }

    @Test
    void aBannedOrLockedUserIsNotSignedInWithATokenIssuedBefore() throws Exception {
        givenAccount(false);

        send();

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    private void givenAccount(boolean nonLocked) {
        when(users.loadUserByUsername(userId.toString())).thenReturn(new User(
                userId.toString(), "", true, true, true, nonLocked, List.of(new SimpleGrantedAuthority("ROLE_USER"))));
    }

    private void send() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/users/me");
        request.addHeader("Authorization", "Bearer " + jwt.generateAccessToken(userId, "a@b.test", List.of("USER"), null));
        filter.doFilter(request, new MockHttpServletResponse(), new MockFilterChain());
    }
}
