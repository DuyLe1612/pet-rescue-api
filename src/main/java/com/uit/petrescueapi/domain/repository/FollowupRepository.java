package com.uit.petrescueapi.domain.repository;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Storage of follow-up schedules, answers, alerts and outcomes. */
public interface FollowupRepository {

    /** One milestone with the pet's name; {@code answers} is only filled when the adopter responded. */
    record Row(UUID followupId, UUID applicationId, UUID petId, UUID adopterId, UUID organizationId, String milestone,
               String status, String petName, LocalDateTime dueAt, LocalDateTime sentAt, LocalDateTime respondedAt,
               LocalDateTime expiresAt, String severity, Boolean stillHasPet, Map<String, Object> answers) {
    }

    record Contact(String email, String name) {
    }

    /** Work for the organization: one row per worrying answer, support request or return request. */
    record AlertRow(UUID alertId, UUID followupId, UUID applicationId, UUID petId, String petName, UUID organizationId,
                    String severity, List<String> reasons, String status, UUID assignedTo, LocalDateTime firstActionAt,
                    LocalDateTime resolvedAt, String resolution, String note, LocalDateTime createdAt,
                    String milestone, UUID adopterId, String adopterName, String adopterNote) {
    }

    /** Records the completion time and creates one row per milestone; repeating it adds nothing. */
    void schedule(UUID applicationId, LocalDateTime completedAt, List<Duration> offsets);

    /** Cancels every milestone that has not been answered. Returns how many were cancelled. */
    int cancelOpen(UUID applicationId);

    /** Milestones that are due and have not been sent. */
    List<UUID> findDueIds(LocalDateTime now, int limit);

    /** An older milestone that is still unsent when a later one is also due is dropped: ask the newest question only. */
    int expireSuperseded(LocalDateTime now);

    /** Marks one due milestone as sent and stores the hash of its link token; empty if someone else got it first. */
    Optional<Row> claim(UUID followupId, String tokenHash, LocalDateTime now, LocalDateTime expiresAt);

    Optional<Row> findByTokenHash(String tokenHash);

    Optional<Row> findById(UUID followupId);

    List<Row> findByApplication(UUID applicationId);

    /** Stores the answers only while the milestone is still open (sent and not expired); false otherwise. */
    boolean recordAnswers(UUID followupId, Map<String, Object> answers, Boolean stillHasPet, String severity, LocalDateTime now);

    /** Attaches photos to an answer, in the given order. */
    void savePhotos(UUID followupId, List<UUID> mediaIds);

    /** Public ids of the photos of each check-in of the application, in the order they were sent. */
    Map<UUID, List<String>> findPhotos(UUID applicationId);

    /** Marks sent-but-unanswered milestones as reminded and returns them. */
    List<Row> claimReminders(LocalDateTime now, LocalDateTime sentBefore);

    /** Marks sent milestones past their expiry as expired and returns them. */
    List<Row> expireOverdue(LocalDateTime now);

    Optional<Contact> findContact(UUID userId);

    /**
     * Numbers for the admin page. A rate is null when its denominator is zero: with a handful of
     * adoptions no percentage means anything, and an empty one must not read as 0%.
     */
    record Metrics(List<MilestoneStat> milestones, AlertStats alerts, List<OutcomeStat> outcomes, Double medianDaysToOutcome) {
    }

    /**
     * {@code asked} milestones were sent. Of those, {@code responded} answered and {@code unanswered} did not
     * (expired or still waiting): not answering is counted on its own and never as "doing fine".
     */
    record MilestoneStat(String milestone, long asked, long responded, long unanswered, Double responseRate,
                         long stillHasPet, Double stillHasPetRate) {
    }

    record AlertStats(long red, long yellow, long unresolved, Double medianMinutesToFirstAction, Double onTimeRate) {
    }

    record OutcomeStat(String outcomeType, String reasonCode, long count) {
    }

    Metrics metrics(LocalDateTime now);

    UUID createAlert(UUID followupId, UUID applicationId, UUID organizationId, String severity, List<String> reasons, String note);

    /** Most urgent first, then oldest. {@code status} null means every status. */
    List<AlertRow> findAlerts(UUID organizationId, String status, int limit);

    Optional<AlertRow> findAlert(UUID alertId);

    /** Every alert of one adoption, oldest first. */
    List<AlertRow> findAlertsByApplication(UUID applicationId);

    void updateAlert(UUID alertId, String status, UUID assignedTo, String note, String resolution, LocalDateTime now);

    /** True while the application has an alert with this reason that nobody has closed. */
    boolean hasUnresolvedAlert(UUID applicationId, String reason);

    /** Closes every unresolved alert of the application, for example because the pet went back. */
    void resolveOpenAlerts(UUID applicationId, String resolution, LocalDateTime now);

    /** How an adoption ended. */
    record Outcome(UUID outcomeId, UUID applicationId, UUID petId, String outcomeType, String reasonCode, UUID initiatedBy,
                   LocalDateTime occurredAt, Integer daysSinceCompleted, String note) {
    }

    /** At most one per application: false if it already has one. */
    boolean insertOutcome(UUID applicationId, UUID petId, String outcomeType, String reasonCode, UUID initiatedBy,
                          LocalDateTime occurredAt, String note);

    Optional<Outcome> findOutcome(UUID applicationId);

    void setOptOut(UUID applicationId, boolean optOut);

    /** Milestones cancelled earlier that are still in the future go back on the schedule. */
    int reviveFuture(UUID applicationId, LocalDateTime now);

    /** The organization an owner or staff member works for; empty if none. */
    Optional<UUID> findHandlerOrganizationId(UUID userId);

    /** An active owner or staff member of the organization. */
    boolean isOrganizationHandler(UUID organizationId, UUID userId);
}
