package com.uit.petrescueapi.application.dto.post;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.*;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/**
 * Lightweight response DTO for post list views (no media attachments).
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "Post summary for list views")
public class PostSummaryResponseDto {

    @Schema(example = "550e8400-e29b-41d4-a716-446655440000")
    private UUID postId;

    private UUID authorId;

    @Schema(example = "johndoe")
    /** Full name, or "Thành viên PawHome" when the author gave none. Never the username. */
    private String authorName;

    private String authorAvatarUrl;

    @Schema(example = "Found this little guy near the park, he needs help!")
    private String content;

    private List<String> tags;

    @Schema(description = "The rescue case this post is about. Null when the post is not linked to a case.")
    private PostRescueCaseDto rescueCase;

    @Schema(description = "Labels confirmed by the author (category, species, area, needsRescue). Null until confirmed.")
    private com.uit.petrescueapi.application.dto.analysis.PostFacets facets;
    private Integer likeCount;
    private Integer commentCount;
    /** Null for anonymous viewers. */
    private Boolean likedByMe;

    private LocalDateTime createdAt;

    /** Show "PawHome does not collect adoption fees..." on this post: it asks readers for money. */
    private Boolean paymentNotice;
    @Schema(description = "Only in the \"for you\" feed: why this post is shown, at most two of NEEDS_HELP, "
            + "LIKE_YOUR_LIKES, NEAR_YOU, POPULAR, NEW. Null elsewhere.")
    private List<String> reasons;
    private List<String> imageUrls;

    @Schema(description = "Newest root comments (max 2)")
    private List<CommentPreviewDto> previewComments;
}
