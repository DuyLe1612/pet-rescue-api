package com.uit.petrescueapi.application.usecase;

import com.uit.petrescueapi.application.dto.post.PostResponseDto;
import com.uit.petrescueapi.application.dto.post.PostCursorResponseDto;
import com.uit.petrescueapi.application.dto.post.PostFeedFilter;
import com.uit.petrescueapi.application.dto.post.PostRescueCaseDto;
import com.uit.petrescueapi.application.port.out.CloudStoragePort;
import com.uit.petrescueapi.application.port.out.FeedCandidatePort;
import com.uit.petrescueapi.application.port.out.ViewerProvincePort;
import com.uit.petrescueapi.application.service.feed.FeedRanker;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import java.time.Duration;
import java.util.stream.Collectors;
import com.uit.petrescueapi.application.port.out.PostReferencePort;
import com.uit.petrescueapi.application.port.out.PostReferencePort.RescueCaseCard;
import com.uit.petrescueapi.application.dto.post.PostSummaryResponseDto;
import com.uit.petrescueapi.application.port.out.PostQueryDataPort;
import com.uit.petrescueapi.application.port.query.PostQueryPort;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Query (read) use-case for Post operations.
 *
 * <p>Thin orchestrator: delegates directly to {@link PostQueryDataPort}
 * (implemented by the infrastructure query adapter). No domain service
 * involvement -- queries bypass the domain layer entirely (CQRS).</p>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class PostQueryUseCase implements PostQueryPort {

    private static final Set<String> OPEN_STATUSES = Set.of("REPORTED", "IN_PROGRESS");

    private final PostQueryDataPort queryDataPort;
    private final PostReferencePort references;
    private final CloudStoragePort cloudStorage;
    private final com.uit.petrescueapi.application.service.VietnamPlaceResolver places;
    private final FeedCandidatePort feedCandidates;
    private final ViewerProvincePort viewerProvince;

    /** The "for you" feed ranks the newest {@value #FEED_POOL} posts of the last 30 days. */
    private static final int FEED_POOL = 300;
    private static final Duration FEED_WINDOW = Duration.ofDays(30);
    private static final int LIKES_READ = 100;
    private final FeedRanker ranker = new FeedRanker();

    /** Facets store the catalogue name; accept "sg", "TP HCM" or the code "79" for it. */
    private PostFeedFilter canonical(PostFeedFilter filter) {
        if (filter == null) {
            return PostFeedFilter.none();
        }
        if (filter.province() == null) {
            return filter;
        }
        String name = places.resolve(filter.province(), null, null).provinceName();
        return name == null ? filter : filter.withProvince(name);
    }

    @Override
    public PostResponseDto findById(UUID postId, UUID viewerId) {
        log.debug("Query: find post by id {}", postId);
        PostResponseDto post = queryDataPort.findById(postId);
        if (viewerId != null) {
            post.setLikedByMe(queryDataPort.isLikedBy(postId, viewerId));
        }
        if (post.getRescueCase() != null) {
            post.setRescueCase(card(references.findRescueCaseCards(List.of(post.getRescueCase().getCaseId()))
                    .get(post.getRescueCase().getCaseId())));
        }
        return post;
    }

    @Override
    public Page<PostSummaryResponseDto> findAll(String search, PostFeedFilter filter, Pageable pageable) {
        log.debug("Query: find all posts (paginated, search={})", search);
        Page<PostSummaryResponseDto> page = queryDataPort.findAllSummaries(search, canonical(filter), pageable);
        attachCaseCards(page.getContent());
        return page;
    }

    @Override
    public PostCursorResponseDto findFeedByCursor(LocalDateTime cursor, UUID cursorId, int size, UUID viewerId, PostFeedFilter filter) {
        log.debug("Query: find post feed by cursor {}, size {}", cursor, size);
        PostCursorResponseDto feed = queryDataPort.findFeedByCursor(cursor, cursorId, size, viewerId, canonical(filter));
        attachCaseCards(feed.getItems());
        return feed;
    }

    @Override
    public Page<PostSummaryResponseDto> findForYou(UUID viewerId, int page, int size) {
        int safeSize = Math.clamp(size, 1, 50);
        int safePage = Math.clamp(page, 0, FEED_POOL / safeSize);
        LocalDateTime now = LocalDateTime.now();
        List<FeedRanker.Candidate> pool = feedCandidates.recent(now.minus(FEED_WINDOW), FEED_POOL);
        FeedCandidatePort.LikedTopics liked = feedCandidates.likedTopics(viewerId, LIKES_READ);
        String province = viewerProvince.province(viewerId)
                .map(p -> Objects.requireNonNullElse(places.resolve(p, null, null).provinceName(), p))
                .orElse(null);
        FeedRanker.Viewer viewer = new FeedRanker.Viewer(province, liked.categories(), liked.species());

        List<FeedRanker.Ranked> ranked = ranker.rank(pool, viewer, now, (safePage + 1) * safeSize);
        List<FeedRanker.Ranked> slice = ranked.subList(Math.min(safePage * safeSize, ranked.size()), ranked.size());
        Map<UUID, List<String>> reasons = slice.stream().collect(Collectors.toMap(r -> r.post().postId(),
                r -> r.reasons().stream().map(Enum::name).toList()));
        List<PostSummaryResponseDto> items = queryDataPort.findSummariesByIds(
                slice.stream().map(r -> r.post().postId()).toList(), viewerId);
        items.forEach(item -> item.setReasons(reasons.get(item.getPostId())));
        attachCaseCards(items);
        return new PageImpl<>(items, PageRequest.of(safePage, safeSize), pool.size());
    }

    /**
     * One PostgreSQL lookup for the whole page. The case is read fresh, so a card never shows a stale
     * status, and a post whose case was deleted simply loses its card.
     */
    private void attachCaseCards(List<PostSummaryResponseDto> posts) {
        List<UUID> caseIds = posts.stream()
                .map(PostSummaryResponseDto::getRescueCase)
                .filter(Objects::nonNull)
                .map(PostRescueCaseDto::getCaseId)
                .distinct()
                .toList();
        if (caseIds.isEmpty()) {
            return;
        }
        Map<UUID, RescueCaseCard> cards = references.findRescueCaseCards(caseIds);
        posts.stream()
                .filter(post -> post.getRescueCase() != null)
                .forEach(post -> post.setRescueCase(card(cards.get(post.getRescueCase().getCaseId()))));
    }

    private PostRescueCaseDto card(RescueCaseCard card) {
        if (card == null) {
            return null;
        }
        return PostRescueCaseDto.builder()
                .caseId(card.caseId())
                .caseCode(card.caseCode())
                .status(card.status())
                .open(OPEN_STATUSES.contains(card.status()))
                .priority(card.priority())
                .species(card.species())
                .locationText(card.locationText())
                .provinceName(card.provinceName())
                .imageUrl(card.firstImagePublicId() == null ? null : cloudStorage.buildUrl(card.firstImagePublicId()))
                .build();
    }
}
