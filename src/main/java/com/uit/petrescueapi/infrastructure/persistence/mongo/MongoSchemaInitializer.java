package com.uit.petrescueapi.infrastructure.persistence.mongo;

import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.Indexes;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.data.mongodb.core.MongoTemplate;

import java.util.List;

import static com.uit.petrescueapi.infrastructure.persistence.mongo.MongoCollections.*;

/**
 * Creates MongoDB validators and indexes on startup — the Mongo counterpart of Flyway.
 * Idempotent: re-creating an identical index is a no-op, validators are re-applied via collMod.
 * Index names are stable so they can be asserted on and dropped deliberately.
 */
@Slf4j
@RequiredArgsConstructor
public class MongoSchemaInitializer implements ApplicationRunner {

    private final MongoTemplate mongo;

    @Override
    public void run(ApplicationArguments args) {
        createValidators();
        createIndexes();
        removeUsernameSnapshots();
        useCatalogueProvinceNames();
        log.info("MongoDB schema (validators + indexes) is up to date");
    }

    /**
     * Author snapshots used to copy the username, which people sign in with. Drops it from the
     * documents written before that stopped. Matches nothing once it has run, so it is cheap to repeat.
     */
    private void removeUsernameSnapshots() {
        MongoDatabase db = mongo.getDb();
        long posts = db.getCollection(POSTS).updateMany(
                new Document("author.username", new Document("$exists", true)),
                new Document("$unset", new Document("author.username", ""))).getModifiedCount();
        long previews = db.getCollection(POSTS).updateMany(
                new Document("previewComments.author.username", new Document("$exists", true)),
                new Document("$unset", new Document("previewComments.$[].author.username", ""))).getModifiedCount();
        long comments = db.getCollection(COMMENTS).updateMany(
                new Document("author.username", new Document("$exists", true)),
                new Document("$unset", new Document("author.username", ""))).getModifiedCount();
        if (posts + previews + comments > 0) {
            log.info("Removed usernames from author snapshots: {} posts, {} with comment previews, {} comments",
                    posts, previews, comments);
        }
    }

    /** Province names facets held before they were matched to the address catalogue. */
    private static final java.util.Map<String, String> OLD_PROVINCE_NAMES = java.util.Map.of(
            "TP. Hồ Chí Minh", "Thành phố Hồ Chí Minh",
            "TP.HCM", "Thành phố Hồ Chí Minh",
            "TP HCM", "Thành phố Hồ Chí Minh",
            "Hồ Chí Minh", "Thành phố Hồ Chí Minh",
            "Hà Nội", "Thành phố Hà Nội",
            "TP. Hà Nội", "Thành phố Hà Nội",
            "Đà Nẵng", "Thành phố Đà Nẵng",
            "TP. Đà Nẵng", "Thành phố Đà Nẵng");

    /**
     * Facets now store the province as the address catalogue names it, so the province filter
     * matches; renames the forms written before. Matches nothing once it has run.
     */
    private void useCatalogueProvinceNames() {
        MongoDatabase db = mongo.getDb();
        long renamed = 0;
        for (var entry : OLD_PROVINCE_NAMES.entrySet()) {
            renamed += db.getCollection(POSTS).updateMany(
                    new Document("facets.province", entry.getKey()),
                    new Document("$set", new Document("facets.province", entry.getValue()))).getModifiedCount();
        }
        if (renamed > 0) {
            log.info("Renamed the province of {} post facets to the catalogue name", renamed);
        }
    }

    // ── Validators (moderate: only new/updated valid docs are checked) ──

    private void createValidators() {
        validator(CONVERSATIONS, List.of("type", "participantIds", "seq"));
        validator(INBOXES, List.of("userId", "conversationId", "sortAt"));
        validator(MESSAGE_BUCKETS, List.of("conversationId", "bucketNo", "messages"));
        validator(POSTS, List.of("author", "createdAt", "deleted"));
        validator(COMMENTS, List.of("postId", "author", "createdAt", "deleted"));
    }

    private void validator(String collection, List<String> required) {
        Document schema = new Document("$jsonSchema",
                new Document("bsonType", "object").append("required", required));
        MongoDatabase db = mongo.getDb();
        if (!mongo.collectionExists(collection)) {
            db.runCommand(new Document("create", collection)
                    .append("validator", schema)
                    .append("validationLevel", "moderate"));
        } else {
            db.runCommand(new Document("collMod", collection)
                    .append("validator", schema)
                    .append("validationLevel", "moderate"));
        }
    }

    // ── Indexes (migrate.md §2, §3, §5) ──

    private void createIndexes() {
        // chat
        index(CONVERSATIONS, "conversation_direct_key", Indexes.ascending("directKey"),
                new IndexOptions().unique(true).sparse(true));
        index(INBOXES, "inbox_list", Indexes.compoundIndex(
                Indexes.ascending("userId", "hidden"), Indexes.descending("sortAt", "conversationId")));
        index(INBOXES, "inbox_peer", Indexes.ascending("peer.userId"));
        index(INBOXES, "inbox_conversation", Indexes.ascending("conversationId"));
        index(MESSAGE_BUCKETS, "bucket_message_id", Indexes.ascending("messages.messageId"));

        // posts
        index(POSTS, "post_feed", Indexes.compoundIndex(
                Indexes.ascending("deleted"), Indexes.descending("createdAt", "_id")));
        index(POSTS, "post_facets", Indexes.compoundIndex(
                        Indexes.ascending("facets.category", "facets.species", "facets.district"),
                        Indexes.descending("createdAt", "_id")),
                new IndexOptions().partialFilterExpression(new Document("deleted", false)));
        dropIndex(POSTS, "post_tags");      // replaced: it could not serve the feed's createdAt + _id order
        index(POSTS, "post_tags_feed", Indexes.compoundIndex(Indexes.ascending("tags"), Indexes.descending("createdAt", "_id")));
        index(POSTS, "post_preview_author", Indexes.ascending("previewComments.author.userId"), new IndexOptions().sparse(true));
        index(POSTS, "post_author", Indexes.compoundIndex(Indexes.ascending("author.userId"), Indexes.descending("createdAt")));
        index(POSTS, "post_analysis_status", Indexes.ascending("analysis.status", "createdAt"));
        index(POSTS, "post_risk_queue", Indexes.compoundIndex(
                Indexes.ascending("risk.level", "risk.review.status"), Indexes.descending("risk.assessedAt")),
                new IndexOptions().sparse(true));
        index(POSTS, "post_rescue_case", Indexes.ascending("rescueCase.caseId"), new IndexOptions().sparse(true));
        index(POSTS, "post_text", Indexes.text("content"), new IndexOptions().defaultLanguage("none"));

        // comments + likes
        index(COMMENTS, "comment_thread", Indexes.compoundIndex(
                Indexes.ascending("postId", "parentId"), Indexes.descending("createdAt", "_id")));
        index(COMMENTS, "comment_replies", Indexes.compoundIndex(
                Indexes.ascending("parentId"), Indexes.ascending("createdAt", "_id")));
        index(COMMENTS, "comment_author", Indexes.ascending("author.userId"));
        index(POST_LIKES, "post_like_user", Indexes.ascending("_id.userId"));
        index(COMMENT_LIKES, "comment_like_user", Indexes.ascending("_id.userId"));

        // DA2 — AI analysis runs (evaluation dataset)
        index(POST_ANALYSIS_RUNS, "run_post", Indexes.compoundIndex(Indexes.ascending("postId"), Indexes.descending("createdAt")));
        index(POST_ANALYSIS_RUNS, "run_prompt_version", Indexes.compoundIndex(Indexes.ascending("promptVersion"), Indexes.descending("createdAt")));
    }

    private void dropIndex(String collection, String name) {
        for (Document existing : mongo.getCollection(collection).listIndexes()) {
            if (name.equals(existing.getString("name"))) {
                mongo.getCollection(collection).dropIndex(name);
                return;
            }
        }
    }

    private void index(String collection, String name, Bson keys) {
        index(collection, name, keys, new IndexOptions());
    }

    private void index(String collection, String name, Bson keys, IndexOptions options) {
        mongo.getCollection(collection).createIndex(keys, options.name(name));
    }
}
