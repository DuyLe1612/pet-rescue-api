package com.uit.petrescueapi.infrastructure.persistence.mongo.adapter;

import com.uit.petrescueapi.application.dto.scam.PostRiskDto;
import com.uit.petrescueapi.application.dto.scam.ScamRiskMetricsDto;
import com.uit.petrescueapi.application.port.out.CloudStoragePort;
import com.uit.petrescueapi.application.port.out.ScamRiskStorePort;
import com.uit.petrescueapi.application.support.DisplayName;
import com.uit.petrescueapi.domain.valueobject.ScamReviewStatus;
import com.uit.petrescueapi.domain.valueobject.ScamRiskLevel;
import com.uit.petrescueapi.infrastructure.persistence.mongo.document.PostDocument;
import com.uit.petrescueapi.infrastructure.persistence.mongo.document.PostDocument.ReviewDocument;
import com.uit.petrescueapi.infrastructure.persistence.mongo.document.PostDocument.RiskDocument;
import lombok.RequiredArgsConstructor;
import org.bson.Document;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.springframework.data.mongodb.core.query.Criteria.where;
import static org.springframework.data.mongodb.core.query.Query.query;

/** Scam risk lives on the post document ({@code risk}), next to the AI analysis it partly comes from. */
@Component
@RequiredArgsConstructor
public class MongoScamRiskStore implements ScamRiskStorePort {

    private final MongoTemplate mongo;
    private final CloudStoragePort cloudStorage;

    @Override
    public Optional<Subject> findSubject(UUID postId) {
        PostDocument d = mongo.findOne(query(where("_id").is(postId).and("deleted").is(false)), PostDocument.class);
        if (d == null) {
            return Optional.empty();
        }
        var suggested = d.getAnalysis() == null ? null : d.getAnalysis().getSuggested();
        RiskDocument risk = d.getRisk();
        return Optional.of(new Subject(
                d.getId(),
                d.getAuthor() == null ? null : d.getAuthor().getUserId(),
                d.getContent(),
                d.getMedia().stream().map(PostDocument.MediaDocument::getMediaId).filter(java.util.Objects::nonNull).toList(),
                suggested == null ? List.of() : suggested.scamSignals(),
                risk == null ? null : review(risk.getReview()),
                risk == null ? null : risk.getContentHash()));
    }

    @Override
    public void save(UUID postId, Assessment a) {
        RiskDocument risk = RiskDocument.builder()
                .level(a.level().name())
                .score(a.score())
                .paymentNotice(a.paymentNotice())
                .signals(new ArrayList<>(a.signals()))
                .contentHash(a.contentHash())
                .assessedAt(a.assessedAt())
                .review(document(a.review()))
                .build();
        mongo.updateFirst(query(where("_id").is(postId)), new Update().set("risk", risk), PostDocument.class);
    }

    @Override
    public void review(UUID postId, Review review) {
        mongo.updateFirst(query(where("_id").is(postId).and("risk").exists(true)),
                new Update().set("risk.review", document(review)), PostDocument.class);
    }

    @Override
    public Optional<PostRiskDto> find(UUID postId) {
        return Optional.ofNullable(mongo.findOne(query(where("_id").is(postId).and("risk").exists(true)), PostDocument.class))
                .map(this::toDto);
    }

    @Override
    public Page<PostRiskDto> findByLevel(Set<ScamRiskLevel> levels, boolean reviewed, Pageable pageable) {
        Criteria criteria = where("risk.level").in(levels.stream().map(Enum::name).toList());
        if (reviewed) {
            criteria = criteria.and("risk.review").ne(null);
        } else {
            // the queue: undecided and still visible
            criteria = criteria.and("risk.review").is(null).and("deleted").is(false);
        }
        long total = mongo.count(query(criteria), PostDocument.class);
        Query q = query(criteria)
                .with(Sort.by(Sort.Order.desc("risk.score"), Sort.Order.desc("risk.assessedAt")))
                .skip(pageable.getOffset())
                .limit(pageable.getPageSize());
        q.fields().exclude("analysis", "previewComments");
        List<PostRiskDto> items = mongo.find(q, PostDocument.class).stream().map(this::toDto).toList();
        return new PageImpl<>(items, pageable, total);
    }

    @Override
    public List<UUID> findUnassessed(int limit) {
        Query q = query(where("deleted").is(false).and("risk").exists(false))
                .with(Sort.by(Sort.Order.desc("createdAt")))
                .limit(limit);
        q.fields().include("_id");
        return mongo.find(q, PostDocument.class).stream().map(PostDocument::getId).toList();
    }

    @Override
    public ScamRiskMetricsDto metrics() {
        long assessed = mongo.count(query(where("risk").exists(true)), PostDocument.class);
        Map<String, Long> byLevel = new LinkedHashMap<>();
        for (ScamRiskLevel level : ScamRiskLevel.values()) {
            byLevel.put(level.name(), mongo.count(query(where("risk.level").is(level.name())), PostDocument.class));
        }
        long notice = mongo.count(query(where("risk.paymentNotice").is(true).and("deleted").is(false)), PostDocument.class);
        long awaiting = mongo.count(query(where("risk.level").in(ScamRiskLevel.MEDIUM.name(), ScamRiskLevel.HIGH.name())
                .and("risk.review").is(null).and("deleted").is(false)), PostDocument.class);
        long cleared = mongo.count(query(where("risk.review.status").is(ScamReviewStatus.CLEARED.name())), PostDocument.class);
        long confirmed = mongo.count(query(where("risk.review.status").is(ScamReviewStatus.CONFIRMED.name())), PostDocument.class);

        Map<String, Long> bySignal = new LinkedHashMap<>();
        Aggregation agg = Aggregation.newAggregation(
                Aggregation.match(where("risk.signals.0").exists(true)),
                Aggregation.unwind("risk.signals"),
                Aggregation.group("risk.signals.type").count().as("n"),
                Aggregation.sort(Sort.Direction.DESC, "n"));
        for (Document row : mongo.aggregate(agg, PostDocument.class, Document.class).getMappedResults()) {
            bySignal.put(String.valueOf(row.get("_id")), ((Number) row.get("n")).longValue());
        }
        Double precision = cleared + confirmed == 0 ? null : (double) confirmed / (cleared + confirmed);
        return new ScamRiskMetricsDto(assessed, byLevel, notice, awaiting, cleared, confirmed, precision, bySignal);
    }

    private PostRiskDto toDto(PostDocument d) {
        RiskDocument r = d.getRisk();
        ReviewDocument review = r.getReview();
        return new PostRiskDto(
                d.getId(),
                d.getAuthor() == null ? null : d.getAuthor().getUserId(),
                DisplayName.of(d.getAuthor() == null ? null : d.getAuthor().getFullName()),
                d.getContent(),
                d.getMedia().stream().map(m -> cloudStorage.buildUrl(m.getPublicId())).toList(),
                d.getCreatedAt(),
                d.isDeleted(),
                ScamRiskLevel.valueOf(r.getLevel()),
                r.getScore(),
                d.showsPaymentNotice(),
                r.getSignals() == null ? List.of() : r.getSignals().stream().map(PostRiskDto.Signal::of).toList(),
                r.getAssessedAt(),
                review == null ? null : ScamReviewStatus.valueOf(review.getStatus()),
                review == null ? null : review.getBy(),
                review == null ? null : review.getAt(),
                review == null ? null : review.getNote());
    }

    private static Review review(ReviewDocument d) {
        return d == null || d.getStatus() == null ? null
                : new Review(ScamReviewStatus.valueOf(d.getStatus()), d.getBy(), d.getAt(), d.getNote());
    }

    private static ReviewDocument document(Review r) {
        return r == null ? null : ReviewDocument.builder()
                .status(r.status().name()).by(r.by()).at(r.at()).note(r.note()).build();
    }
}
