package com.uit.petrescueapi.application.usecase;

import com.uit.petrescueapi.application.dto.scam.PostRiskDto;
import com.uit.petrescueapi.application.dto.scam.ScamReviewRequestDto;
import com.uit.petrescueapi.application.dto.scam.ScamRiskMetricsDto;
import com.uit.petrescueapi.application.port.command.ScamRiskCommandPort;
import com.uit.petrescueapi.application.port.out.AuthorRiskPort;
import com.uit.petrescueapi.application.port.out.AuthorRiskPort.AuthorFacts;
import com.uit.petrescueapi.application.port.out.ImageReusePort;
import com.uit.petrescueapi.application.port.out.ScamRiskStorePort;
import com.uit.petrescueapi.application.port.out.ScamRiskStorePort.Assessment;
import com.uit.petrescueapi.application.port.out.ScamRiskStorePort.Review;
import com.uit.petrescueapi.application.port.out.ScamRiskStorePort.Subject;
import com.uit.petrescueapi.application.service.scam.ScamRiskScorer;
import com.uit.petrescueapi.application.service.scam.ScamRuleDetector;
import com.uit.petrescueapi.application.support.CanonicalText;
import com.uit.petrescueapi.domain.exception.ResourceNotFoundException;
import com.uit.petrescueapi.domain.service.NotificationDomainService;
import com.uit.petrescueapi.domain.service.PostDomainService;
import com.uit.petrescueapi.domain.valueobject.NotificationType;
import com.uit.petrescueapi.domain.valueobject.ScamReviewStatus;
import com.uit.petrescueapi.domain.valueobject.ScamRiskLevel;
import com.uit.petrescueapi.domain.valueobject.ScamSignal;
import com.uit.petrescueapi.domain.valueobject.ScamSignalType;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Scam risk of posts (docs/scam-detection-plan-2026-12-15.md). Four kinds of signal are combined:
 * rules over the text, the AI reading of the post, photos copied from someone else, and the author's
 * history, which only counts once the post itself gives a reason. The result is a level, a reader
 * notice when the post asks for money, and a queue for admins, who alone decide.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ScamRiskUseCase implements ScamRiskCommandPort {

    static final Duration NEW_ACCOUNT_AGE = Duration.ofDays(7);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    private final ScamRiskStorePort store;
    private final ScamRuleDetector rules;
    private final ImageReusePort images;
    private final AuthorRiskPort authors;
    private final PostDomainService posts;
    private final NotificationDomainService notifications;
    /** Replaced in tests. */
    Clock clock = Clock.systemDefaultZone();

    @Override
    public void assess(UUID postId) {
        Subject subject = store.findSubject(postId).orElse(null);
        if (subject == null) {
            return;
        }
        List<ScamSignal> signals = new ArrayList<>(rules.detect(subject.content()));
        // null: the AI has not read this post for scam signs (disabled, pending, or an older prompt)
        boolean aiAssessed = subject.aiSignals() != null;
        if (aiAssessed) {
            signals.addAll(stillInText(subject.aiSignals(), subject.content()));
        }
        signals.addAll(imageSignals(subject));

        AuthorFacts author = null;
        if (!signals.isEmpty() && subject.authorId() != null) {
            author = authors.facts(subject.authorId());
            signals.addAll(accountSignals(author));
        }
        ScamRiskScorer.Result result = ScamRiskScorer.score(signals, author != null && author.trustedCentreMember(), aiAssessed);

        String hash = contentHash(subject);
        Review review = subject.review() != null && hash.equals(subject.contentHash()) ? subject.review() : null;
        store.save(postId, new Assessment(result.level(), result.score(), result.paymentNotice(), result.signals(),
                hash, LocalDateTime.now(clock), review));
        if (result.level() != ScamRiskLevel.LOW) {
            log.info("Post {} looks like a possible scam: {} ({}), {}", postId, result.level(), result.score(),
                    result.signals().stream().map(s -> s.type().name()).toList());
        }
    }

    /** Photos hashed per backfill pass; thumbnails of a few KB each. */
    private static final int PHOTOS_PER_PASS = 100;

    /**
     * Old photos first: a post is assessed once, so assessing it before the original of its photo is
     * hashed would miss the reuse for good. Posts wait while photos are left; a new post does not come
     * through here, it is assessed when it is submitted.
     */
    @Override
    public int backfill(int limit) {
        try {
            if (images.hashMissing(PHOTOS_PER_PASS) == PHOTOS_PER_PASS) {
                return 0;
            }
        } catch (RuntimeException e) {
            log.warn("Hashing photos failed, posts are assessed without them: {}", e.getMessage());
        }
        int done = 0;
        for (UUID postId : store.findUnassessed(limit)) {
            try {
                assess(postId);
                done++;
            } catch (RuntimeException e) {
                log.warn("Scam assessment of post {} failed: {}", postId, e.getMessage());
            }
        }
        return done;
    }

    @Override
    public PostRiskDto get(UUID postId) {
        return store.find(postId).orElseGet(() -> {
            assess(postId);
            return store.find(postId).orElseThrow(() -> new ResourceNotFoundException("Post", "postId", postId));
        });
    }

    @Override
    public Page<PostRiskDto> list(Set<ScamRiskLevel> levels, boolean reviewed, Pageable pageable) {
        Set<ScamRiskLevel> wanted = levels == null || levels.isEmpty() ? Set.of(ScamRiskLevel.MEDIUM, ScamRiskLevel.HIGH) : levels;
        return store.findByLevel(wanted, reviewed, pageable);
    }

    @Override
    public PostRiskDto review(UUID postId, ScamReviewRequestDto request, UUID adminId) {
        PostRiskDto current = get(postId);
        String note = request.note() == null || request.note().isBlank() ? null : request.note().trim();
        store.review(postId, new Review(request.status(), adminId, LocalDateTime.now(clock), note));
        if (request.status() == ScamReviewStatus.CONFIRMED && !current.postDeleted()) {
            posts.delete(postId);
            if (current.authorId() != null) {
                notifications.notifyUsers(List.of(current.authorId()), NotificationType.POST_REMOVED,
                        "Bài viết của bạn đã bị gỡ",
                        "Quản trị viên xác định bài viết có dấu hiệu lừa đảo (thu tiền khi cho nhận nuôi hoặc kêu gọi chuyển khoản cá nhân)."
                                + (note == null ? "" : " Ghi chú: " + note),
                        Map.of("postId", postId.toString()));
            }
        }
        return store.find(postId).orElseThrow(() -> new ResourceNotFoundException("Post", "postId", postId));
    }

    @Override
    public ScamRiskMetricsDto metrics() {
        return store.metrics();
    }

    /** An AI signal from an older version of the post counts only if its evidence is still there. */
    private static List<ScamSignal> stillInText(List<ScamSignal> aiSignals, String content) {
        String text = CanonicalText.key(content);
        if (text == null) {
            return List.of();
        }
        return aiSignals.stream()
                .filter(s -> {
                    String evidence = CanonicalText.key(s.evidence());
                    return evidence != null && text.contains(evidence);
                })
                .toList();
    }

    private List<ScamSignal> imageSignals(Subject subject) {
        if (subject.mediaIds().isEmpty()) {
            return List.of();
        }
        try {
            return images.findEarlierCopies(subject.mediaIds(), subject.authorId()).stream()
                    .findFirst()
                    .map(m -> List.of(new ScamSignal(ScamSignalType.IMAGE_REUSED, ScamSignal.Source.IMAGE,
                            ScamRiskScorer.weight(ScamSignalType.IMAGE_REUSED),
                            "Ảnh giống ảnh người khác đã tải lên"
                                    + (m.originalUploadedAt() == null ? "" : " ngày " + DAY.format(m.originalUploadedAt()))
                                    + " (khác " + m.distance() + "/64 bit)")))
                    .orElse(List.of());
        } catch (RuntimeException e) {
            // photos are a bonus: a download or database hiccup must not block the text checks
            log.warn("Photo reuse check for post {} failed: {}", subject.postId(), e.getMessage());
            return List.of();
        }
    }

    private List<ScamSignal> accountSignals(AuthorFacts author) {
        List<ScamSignal> out = new ArrayList<>();
        if (author.createdAt() != null && author.createdAt().isAfter(LocalDateTime.now(clock).minus(NEW_ACCOUNT_AGE))) {
            long days = Duration.between(author.createdAt(), LocalDateTime.now(clock)).toDays();
            out.add(account(ScamSignalType.NEW_ACCOUNT, days == 0 ? "Tài khoản tạo hôm nay" : "Tài khoản tạo " + days + " ngày trước"));
        }
        if (!author.emailVerified()) {
            out.add(account(ScamSignalType.UNVERIFIED_EMAIL, "Email chưa xác thực"));
        }
        // a member of an approved centre shares the centre's record, even before finishing a case personally
        if (!author.hasTrackRecord() && !author.trustedCentreMember()) {
            out.add(account(ScamSignalType.NO_TRACK_RECORD, "Chưa có ca cứu hộ hay lượt nhận nuôi nào hoàn tất"));
        }
        return out;
    }

    private static ScamSignal account(ScamSignalType type, String evidence) {
        return new ScamSignal(type, ScamSignal.Source.ACCOUNT, ScamRiskScorer.weight(type), evidence);
    }

    /** Text and photos the risk was computed for; an admin decision holds only while they stay the same. */
    static String contentHash(Subject subject) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update((subject.content() == null ? "" : subject.content()).getBytes(StandardCharsets.UTF_8));
            subject.mediaIds().stream().map(UUID::toString).sorted()
                    .forEach(id -> digest.update(("|" + id).getBytes(StandardCharsets.UTF_8)));
            return HexFormat.of().formatHex(digest.digest(), 0, 12);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
