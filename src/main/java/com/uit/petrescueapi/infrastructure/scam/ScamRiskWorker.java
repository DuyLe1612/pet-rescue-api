package com.uit.petrescueapi.infrastructure.scam;

import com.uit.petrescueapi.application.port.command.ScamRiskCommandPort;
import com.uit.petrescueapi.domain.event.PostContentSubmittedEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Scam risk off the request thread: a new or edited post is checked right after the write (rules,
 * photos, author; the AI signals follow when the AI reading finishes), and a scheduled pass checks
 * posts that never were (older posts, seeded data) and hashes photos that have no hash yet.
 * Works without the AI. Exceptions are logged, never propagated.
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.scam.enabled", havingValue = "true", matchIfMissing = true)
public class ScamRiskWorker {

    private static final int BATCH = 30;

    private final ScamRiskCommandPort scamRisk;

    @Async
    @TransactionalEventListener(fallbackExecution = true)
    public void onPostSubmitted(PostContentSubmittedEvent event) {
        try {
            scamRisk.assess(event.postId());
        } catch (RuntimeException e) {
            log.warn("Scam assessment of post {} failed: {}", event.postId(), e.getMessage(), e);
        }
    }

    @Scheduled(fixedDelayString = "${app.scam.backfill-ms:120000}", initialDelayString = "${app.scam.backfill-initial-ms:30000}")
    public void backfill() {
        try {
            int assessed = scamRisk.backfill(BATCH);
            if (assessed > 0) {
                log.info("Assessed scam risk of {} posts that had none", assessed);
            }
        } catch (RuntimeException e) {
            log.warn("Scam backfill pass failed: {}", e.getMessage(), e);
        }
    }
}
