package com.uit.petrescueapi;

import com.uit.petrescueapi.application.dto.scam.PostRiskDto;
import com.uit.petrescueapi.application.dto.scam.ScamReviewRequestDto;
import com.uit.petrescueapi.application.port.command.ScamRiskCommandPort;
import com.uit.petrescueapi.application.port.out.CloudStoragePort;
import com.uit.petrescueapi.application.port.out.PostQueryDataPort;
import com.uit.petrescueapi.domain.valueobject.ScamReviewStatus;
import com.uit.petrescueapi.domain.valueobject.ScamRiskLevel;
import com.uit.petrescueapi.domain.valueobject.ScamSignalType;
import com.uit.petrescueapi.infrastructure.image.PhotoDownloader;
import com.uit.petrescueapi.infrastructure.persistence.mongo.document.AuthorDocument;
import com.uit.petrescueapi.infrastructure.persistence.mongo.document.PostDocument;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MongoDBContainer;
import org.testcontainers.containers.wait.strategy.Wait;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/**
 * Scam risk end to end on the real schema: rules, photo reuse by dHash in PostgreSQL, the author's
 * history, the reader notice on the feed, and the admin decision.
 */
@SpringBootTest(properties = {
        "spring.flyway.enabled=true",
        "spring.jpa.hibernate.ddl-auto=validate",
        "spring.datasource.driver-class-name=org.postgresql.Driver",
        "app.rescue.maintenance-delay-ms=3600000"
})
class ScamRiskIntegrationTest {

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
    @Autowired MongoTemplate mongo;
    @Autowired ScamRiskCommandPort scamRisk;
    @Autowired PostQueryDataPort postQuery;
    @MockitoBean CloudStoragePort cloud;
    @MockitoBean PhotoDownloader downloader;
    @MockitoBean org.springframework.amqp.rabbit.core.RabbitTemplate rabbit;

    final UUID victim = UUID.randomUUID();
    final UUID scammer = UUID.randomUUID();
    final UUID centreStaff = UUID.randomUUID();
    final UUID admin = UUID.randomUUID();

    @BeforeEach
    void people() {
        when(cloud.buildUrl(anyString())).thenAnswer(i -> i.getArgument(0));
        when(downloader.fetch(anyString())).thenAnswer(i -> {
            String url = i.getArgument(0);
            if (url.contains("dog-a")) return Optional.of(photoA(url.contains("copy")));
            return Optional.of(photoB());
        });

        user(victim, "victim", true, LocalDateTime.now().minusYears(1));
        user(scammer, "scammer", false, LocalDateTime.now().minusHours(3));
        user(centreStaff, "staff", true, LocalDateTime.now().minusYears(2));
        user(admin, "admin", true, LocalDateTime.now().minusYears(2));
        UUID org = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO organizations (organization_id, organization_code, name, type, status, created_at)
                VALUES (?, ?, 'Trạm Cứu Hộ Thử', 'SHELTER', 'ACTIVE', now() - interval '2 years')
                """, org, "O-T" + org.toString().substring(0, 6));
        jdbc.update("""
                INSERT INTO organization_members (organization_id, user_id, role, status, created_at)
                VALUES (?, ?, 'STAFF', 'ACTIVE', now())
                """, org, centreStaff);
    }

    @Test
    void aFeeScamWithACopiedPhotoFromANewAccountIsHighAndAdminsDecide() {
        UUID original = media(victim, "img://dog-a", LocalDateTime.now().minusDays(10));
        UUID copy = media(scammer, "img://dog-a-copy", LocalDateTime.now());
        UUID postId = post(scammer, "Tặng bé corgi thuần chủng miễn phí cho ai thương. Chỉ cần chuyển phí ship 300k vào STK 0071 0012 34567 VCB là bé về.",
                List.of(copy));

        scamRisk.assess(postId);
        PostRiskDto risk = scamRisk.get(postId);

        assertThat(risk.level()).isEqualTo(ScamRiskLevel.HIGH);
        assertThat(risk.signals()).extracting(PostRiskDto.Signal::type).contains(
                        ScamSignalType.UPFRONT_FEE, ScamSignalType.BANK_ACCOUNT,
                        ScamSignalType.NEW_ACCOUNT, ScamSignalType.UNVERIFIED_EMAIL, ScamSignalType.NO_TRACK_RECORD)
                .as("the original has no hash yet").doesNotContain(ScamSignalType.IMAGE_REUSED);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM media_files WHERE media_id IN (?, ?) AND phash IS NOT NULL",
                Long.class, original, copy)).as("the post's photo was hashed on first use; the original by the backfill")
                .isEqualTo(1L);
        assertThat(postQuery.findById(postId).getPaymentNotice()).isTrue();
        assertThat(scamRisk.list(Set.of(), false, PageRequest.of(0, 20)).getContent())
                .extracting(PostRiskDto::postId).contains(postId);

        // once the original is hashed (backfill), the copy is found
        scamRisk.backfill(50);
        scamRisk.assess(postId);
        assertThat(scamRisk.get(postId).signals()).extracting(PostRiskDto.Signal::type).contains(ScamSignalType.IMAGE_REUSED);

        PostRiskDto confirmed = scamRisk.review(postId, new ScamReviewRequestDto(ScamReviewStatus.CONFIRMED, "Đã gọi xác minh"), admin);
        assertThat(confirmed.reviewStatus()).isEqualTo(ScamReviewStatus.CONFIRMED);
        assertThat(confirmed.postDeleted()).isTrue();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM notifications WHERE user_id = ? AND type = 'POST_REMOVED'", Long.class, scammer))
                .isEqualTo(1L);
        assertThat(scamRisk.list(Set.of(), false, PageRequest.of(0, 20)).getContent())
                .extracting(PostRiskDto::postId).doesNotContain(postId);
        assertThat(scamRisk.list(Set.of(), true, PageRequest.of(0, 20)).getContent())
                .extracting(PostRiskDto::postId).contains(postId);
    }

    @Test
    void anOrdinaryPostFromANewAccountIsNotFlagged() {
        UUID postId = post(scammer, "Phát hiện bé mèo bị thương ở chân tại hẻm 21 Xô Viết Nghệ Tĩnh, ai gần hỗ trợ với. Gọi 0901234567", List.of());

        scamRisk.assess(postId);

        PostRiskDto risk = scamRisk.get(postId);
        assertThat(risk.level()).isEqualTo(ScamRiskLevel.LOW);
        assertThat(risk.signals()).isEmpty();
        assertThat(postQuery.findById(postId).getPaymentNotice()).isFalse();
    }

    @Test
    void aCentreFundraiserGetsTheNoticeButStaysOutOfTheQueue() {
        UUID postId = post(centreStaff, "Bé Mực cần phẫu thuật chân, viện phí dự kiến 5 triệu. Trạm nhận ủng hộ qua STK 1903 4567 8901 23 Techcombank, sao kê công khai cuối tháng.",
                List.of());

        scamRisk.assess(postId);

        PostRiskDto risk = scamRisk.get(postId);
        assertThat(risk.level()).isEqualTo(ScamRiskLevel.LOW);
        assertThat(risk.signals()).extracting(PostRiskDto.Signal::type)
                .contains(ScamSignalType.DONATION_TO_PERSONAL, ScamSignalType.BANK_ACCOUNT)
                .doesNotContain(ScamSignalType.NEW_ACCOUNT, ScamSignalType.NO_TRACK_RECORD);
        assertThat(risk.paymentNotice()).isTrue();
    }

    @Test
    void aClearedPostKeepsItsDecisionUntilTheTextChanges() {
        UUID postId = post(scammer, "Cần bán bé poodle 2 tháng, giá 3tr, ib zalo để chuyển khoản", List.of());
        scamRisk.assess(postId);
        scamRisk.review(postId, new ScamReviewRequestDto(ScamReviewStatus.CLEARED, null), admin);
        assertThat(postQuery.findById(postId).getPaymentNotice()).as("an admin cleared it").isFalse();

        scamRisk.assess(postId);
        assertThat(scamRisk.get(postId).reviewStatus()).isEqualTo(ScamReviewStatus.CLEARED);

        mongo.updateFirst(org.springframework.data.mongodb.core.query.Query.query(
                        org.springframework.data.mongodb.core.query.Criteria.where("_id").is(postId)),
                new org.springframework.data.mongodb.core.query.Update().set("content", "Cần bán bé poodle, giá 5tr, cọc trước 1tr"),
                PostDocument.class);
        scamRisk.assess(postId);
        assertThat(scamRisk.get(postId).reviewStatus()).as("new text, new decision needed").isNull();
        assertThat(postQuery.findById(postId).getPaymentNotice()).isTrue();
    }

    private void user(UUID id, String name, boolean verified, LocalDateTime createdAt) {
        String tag = name + id.toString().substring(0, 8);
        jdbc.update("""
                INSERT INTO users (user_id, user_code, username, email, password_hash, full_name, status, email_verified, created_at)
                VALUES (?, ?, ?, ?, 'x', ?, 'ACTIVE', ?, ?)
                """, id, "U-T" + id.toString().substring(0, 8), tag, tag + "@scam.test", name, verified,
                java.sql.Timestamp.valueOf(createdAt));
    }

    private UUID media(UUID uploader, String publicId, LocalDateTime createdAt) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO media_files (media_id, uploader_id, public_id, resource_type, format, status, folder, created_at)
                VALUES (?, ?, ?, 'image', 'jpg', 'PERMANENT', 'test', ?)
                """, id, uploader, publicId + "-" + id, java.sql.Timestamp.valueOf(createdAt));
        return id;
    }

    private UUID post(UUID author, String content, List<UUID> mediaIds) {
        UUID id = UUID.randomUUID();
        PostDocument d = PostDocument.builder()
                .id(id)
                .author(new AuthorDocument(author, "Tác giả", null))
                .content(content)
                .media(new java.util.ArrayList<>(mediaIds.stream().map(m -> PostDocument.MediaDocument.builder()
                        .mediaId(m)
                        .publicId(jdbc.queryForObject("SELECT public_id FROM media_files WHERE media_id = ?", String.class, m))
                        .build()).toList()))
                .tags(new java.util.ArrayList<>())
                .stats(new PostDocument.StatsDocument())
                .previewComments(new java.util.ArrayList<>())
                .createdAt(LocalDateTime.now())
                .createdBy(author)
                .build();
        mongo.insert(d);
        return id;
    }

    /** A photo with diagonal bands; the copy is brighter and smaller, as a re-saved download would be. */
    private static BufferedImage photoA(boolean copy) {
        int w = copy ? 320 : 640;
        int h = copy ? 240 : 480;
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        for (int x = 0; x < w; x++) {
            for (int y = 0; y < h; y++) {
                int v = (int) (127 + 100 * Math.sin((x * 9.0 / w + y * 5.0 / h) * Math.PI));
                v = Math.min(255, v + (copy ? 12 : 0));
                img.setRGB(x, y, new Color(v, v, Math.max(0, v - 30)).getRGB());
            }
        }
        g.dispose();
        return img;
    }

    private static BufferedImage photoB() {
        BufferedImage img = new BufferedImage(400, 400, BufferedImage.TYPE_INT_RGB);
        for (int x = 0; x < 400; x++) {
            for (int y = 0; y < 400; y++) {
                int v = ((x / 50) + (y / 37)) % 2 == 0 ? 230 : 20;
                img.setRGB(x, y, new Color(v, 255 - v, v / 2).getRGB());
            }
        }
        return img;
    }
}
