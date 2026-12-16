package com.uit.petrescueapi.domain.service;

import com.uit.petrescueapi.domain.entity.EmailVerificationToken;
import com.uit.petrescueapi.domain.entity.PasswordResetToken;
import com.uit.petrescueapi.domain.entity.RefreshToken;
import com.uit.petrescueapi.domain.entity.Role;
import com.uit.petrescueapi.domain.entity.User;
import com.uit.petrescueapi.domain.exception.AccountBannedException;
import com.uit.petrescueapi.domain.exception.AccountLockedException;
import com.uit.petrescueapi.domain.exception.BusinessException;
import com.uit.petrescueapi.domain.exception.ResourceAlreadyExistsException;
import com.uit.petrescueapi.domain.exception.ResourceNotFoundException;
import com.uit.petrescueapi.domain.exception.UnauthorizedException;
import com.uit.petrescueapi.domain.repository.EmailVerificationTokenRepository;
import com.uit.petrescueapi.domain.repository.PasswordResetTokenRepository;
import com.uit.petrescueapi.domain.repository.RefreshTokenRepository;
import com.uit.petrescueapi.domain.repository.RoleRepository;
import com.uit.petrescueapi.domain.repository.UserRepository;
import com.uit.petrescueapi.domain.repository.VisualCodeRepository;
import com.uit.petrescueapi.domain.valueobject.SystemRole;
import com.uit.petrescueapi.domain.valueobject.UserStatus;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Domain service for authentication & user-registration business rules.
 *
 * Responsibilities:
 * <ul>
 *   <li>Validate uniqueness of email / username</li>
 *   <li>Assign default role on registration</li>
 *   <li>Email-verification flow (create token → verify)</li>
 *   <li>Password-reset flow (create token → verify → reset)</li>
 *   <li>Refresh-token lifecycle (create / rotate / revoke)</li>
 * </ul>
 *
 * Password hashing and JWT creation are <strong>NOT</strong> handled here — those
 * are infrastructure concerns injected via the application layer.
 */
@Service
@RequiredArgsConstructor
@Slf4j
@Transactional
public class AuthDomainService {

    /** How long a rotated token still works, for tabs or retries that send the same one at the same time. */
    private static final Duration ROTATION_GRACE = Duration.ofSeconds(30);

    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final EmailVerificationTokenRepository verificationTokenRepository;
    private final PasswordResetTokenRepository passwordResetTokenRepository;
    private final VisualCodeRepository visualCodeRepository;

    // ── Registration ────────────────────────────

    /**
     * Create a new user entity with the default USER role.
     * The password is expected to be pre-hashed by the caller.
     */
    public User registerUser(String username, String email, String hashedPassword,
                              String fullName, String phone, String gender,
                              String streetAddress, String wardCode, String wardName,
                              String provinceCode, String provinceName) {
        if (userRepository.existsByEmail(email)) {
            throw new ResourceAlreadyExistsException("User", "email", email);
        }
        if (userRepository.existsByUsername(username)) {
            throw new ResourceAlreadyExistsException("User", "username", username);
        }

        Role defaultRole = roleRepository.findByCode(SystemRole.USER.name())
                .orElseThrow(() -> new BusinessException("Default role USER not found. Run DB migration."));

        User user = User.builder()
                .id(UUID.randomUUID())
                .userCode(visualCodeRepository.nextUserCode())
                .username(username)
                .email(email)
                .passwordHash(hashedPassword)
                .fullName(fullName)
                .phone(phone)
                .gender(gender)
                .streetAddress(streetAddress)
                .wardCode(wardCode)
                .wardName(wardName)
                .provinceCode(provinceCode)
                .provinceName(provinceName)
                .status(UserStatus.PENDING_VERIFICATION)
                .emailVerified(false)
                .roles(Set.of(defaultRole))
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .build();

        User saved = userRepository.save(user);
        log.info("Registered user {} ({})", saved.getUsername(), saved.getId());
        return saved;
    }

    // ── Email verification ──────────────────────

    /**
     * Create a one-time verification token for the given user.
     */
    public EmailVerificationToken createVerificationToken(UUID userId, long expiryMinutes) {
        EmailVerificationToken token = EmailVerificationToken.builder()
                .id(UUID.randomUUID())
                .userId(userId)
                .token(UUID.randomUUID().toString())
                .expiresAt(LocalDateTime.now().plusMinutes(expiryMinutes))
                .used(false)
                .createdAt(LocalDateTime.now())
                .build();
        return verificationTokenRepository.save(token);
    }

    /**
     * Verify the email of a user given a raw token string.
     */
    public User verifyEmail(String rawToken) {
        EmailVerificationToken token = verificationTokenRepository.findByToken(rawToken)
                .orElseThrow(() -> new BusinessException("Invalid verification token"));

        if (!token.isUsable()) {
            throw new BusinessException("Verification token is expired or already used");
        }

        token.markUsed();
        verificationTokenRepository.save(token);

        User user = userRepository.findById(token.getUserId())
                .orElseThrow(() -> new ResourceNotFoundException("User", "id", token.getUserId()));
        user.verifyEmail();
        return userRepository.save(user);
    }

    /**
     * Re-send: create a fresh verification token for a user who has not verified yet.
     */
    public EmailVerificationToken resendVerificationToken(String email, long expiryMinutes) {
        User user = userRepository.findByEmail(email)
                .orElseThrow(() -> new ResourceNotFoundException("User", "email", email));

        if (user.isEmailVerified()) {
            throw new BusinessException("Email is already verified");
        }
        return createVerificationToken(user.getId(), expiryMinutes);
    }

    // ── Refresh tokens ──────────────────────────

    public RefreshToken createRefreshToken(UUID userId, long expiryDays) {
        RefreshToken token = RefreshToken.builder()
                .id(UUID.randomUUID())
                .userId(userId)
                .token(UUID.randomUUID().toString())
                .expiresAt(LocalDateTime.now().plusDays(expiryDays))
                .revoked(false)
                .createdAt(LocalDateTime.now())
                .build();
        return refreshTokenRepository.save(token);
    }

    /**
     * Rotate: validate old refresh token, retire it, issue a new one.
     *
     * <p>A token that was already exchanged and comes back later than {@link #ROTATION_GRACE} may be stolen, so
     * it ends every session of the user; {@code noRollbackFor} keeps that although the request fails. A token
     * revoked by logout or a password reset is only refused: the device just has not noticed yet.</p>
     */
    @Transactional(noRollbackFor = UnauthorizedException.class)
    public RefreshToken rotateRefreshToken(String rawToken, long expiryDays) {
        RefreshToken existing = refreshTokenRepository.findByToken(rawToken)
                .orElseThrow(() -> new UnauthorizedException("Invalid refresh token"));

        if (existing.isExpired()) {
            throw new UnauthorizedException("Refresh token expired. Please log in again.");
        }
        if (existing.isRevoked() && existing.getRotatedAt() == null) {
            throw new UnauthorizedException("Signed out. Please log in again.");
        }
        if (existing.isRevoked() && !existing.wasRotatedWithin(ROTATION_GRACE)) {
            refreshTokenRepository.revokeAllByUserId(existing.getUserId());
            log.warn("Retired refresh token used again for user {} - all sessions revoked", existing.getUserId());
            throw new UnauthorizedException("Refresh token revoked. All sessions invalidated.");
        }
        requireMayStaySignedIn(existing.getUserId());

        if (!existing.isRevoked()) {
            existing.rotate();
            refreshTokenRepository.save(existing);
        }
        return createRefreshToken(existing.getUserId(), expiryDays);
    }

    /** The same account checks as login, so a ban also ends sessions that are already open. */
    private void requireMayStaySignedIn(UUID userId) {
        UserStatus status = findById(userId).getStatus();
        if (status == UserStatus.BANNED) {
            throw new AccountBannedException();
        }
        if (status == UserStatus.LOCKED) {
            throw new AccountLockedException("Your account is temporarily locked. Please try again later.");
        }
    }

    public void revokeAllTokens(UUID userId) {
        refreshTokenRepository.revokeAllByUserId(userId);
        log.info("Revoked all refresh tokens for user {}", userId);
    }

    // ── Lookups ─────────────────────────────────

    @Transactional(readOnly = true)
    public User findByEmail(String email) {
        return userRepository.findByEmail(email)
                .orElseThrow(() -> new ResourceNotFoundException("User", "email", email));
    }

    @Transactional(readOnly = true)
    public User findById(UUID id) {
        return userRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("User", "id", id));
    }

    @Transactional(readOnly = true)
    public User findByEmailOrUsername(String emailOrUsername) {
        // Try email first
        Optional<User> byEmail = userRepository.findByEmail(emailOrUsername);
        if (byEmail.isPresent()) {
            return byEmail.get();
        }
        // Try username
        return userRepository.findByUsername(emailOrUsername)
                .orElseThrow(() -> new UnauthorizedException("Invalid credentials"));
    }

    // ── Password reset ──────────────────────────

    /**
     * Create a one-time password reset token for the given user.
     */
    public PasswordResetToken createPasswordResetToken(UUID userId, long expiryMinutes) {
        PasswordResetToken token = PasswordResetToken.builder()
                .id(UUID.randomUUID())
                .userId(userId)
                .token(UUID.randomUUID().toString())
                .expiresAt(LocalDateTime.now().plusMinutes(expiryMinutes))
                .used(false)
                .createdAt(LocalDateTime.now())
                .build();
        return passwordResetTokenRepository.save(token);
    }

    /**
     * Validate password reset token and return the associated user.
     * Marks token as used to prevent replay attacks.
     */
    public User verifyPasswordResetToken(String rawToken) {
        PasswordResetToken token = passwordResetTokenRepository.findByToken(rawToken)
                .orElseThrow(() -> new BusinessException("Invalid password reset token"));

        if (!token.isUsable()) {
            throw new BusinessException("Password reset token is expired or already used");
        }

        token.markUsed();
        passwordResetTokenRepository.save(token);

        return userRepository.findById(token.getUserId())
                .orElseThrow(() -> new ResourceNotFoundException("User", "id", token.getUserId()));
    }

    /**
     * Reset password for a user (password is expected to be pre-hashed by the caller).
     */
    public User resetPassword(UUID userId, String hashedPassword) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User", "id", userId));
        
        user.resetPassword(hashedPassword);
        user.setUpdatedAt(LocalDateTime.now());
        
        // Whoever was signed in with the old password has to sign in again.
        refreshTokenRepository.revokeAllByUserId(userId);

        log.info("Password reset for user {}", user.getEmail());
        return userRepository.save(user);
    }

    /**
     * Create reset token for a given email (throws if email doesn't exist).
     */
    public PasswordResetToken createPasswordResetTokenByEmail(String email, long expiryMinutes) {
        User user = userRepository.findByEmail(email)
                .orElseThrow(() -> new ResourceNotFoundException("User", "email", email));
        return createPasswordResetToken(user.getId(), expiryMinutes);
    }
}
