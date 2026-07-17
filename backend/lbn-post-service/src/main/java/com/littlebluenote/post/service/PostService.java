package com.littlebluenote.post.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.littlebluenote.common.AdminTrendRange;
import com.littlebluenote.common.Constants;
import com.littlebluenote.common.dto.AuthorInteractionDTO;
import com.littlebluenote.common.dto.InteractionProfileDTO;
import com.littlebluenote.common.dto.TrendBucketCount;
import com.littlebluenote.post.dto.InteractionStatusDTO;
import com.littlebluenote.post.dto.PostInteractionDTO;
import com.littlebluenote.post.dto.PostInteractionPageDTO;
import com.littlebluenote.post.entity.*;
import com.littlebluenote.post.mapper.*;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

@Service
public class PostService {

    private final PostMapper postMapper;
    private final CommentMapper commentMapper;
    private final LikeMapper likeMapper;
    private final FavoriteMapper favoriteMapper;
    private final RabbitTemplate rabbit;
    private final StringRedisTemplate redis;

    public PostService(PostMapper postMapper, CommentMapper commentMapper, LikeMapper likeMapper,
                       FavoriteMapper favoriteMapper, RabbitTemplate rabbit, StringRedisTemplate redis) {
        this.postMapper = postMapper;
        this.commentMapper = commentMapper;
        this.likeMapper = likeMapper;
        this.favoriteMapper = favoriteMapper;
        this.rabbit = rabbit;
        this.redis = redis;
    }

    public IPage<Post> page(int page, int size, String field, Long authorId) {
        QueryWrapper<Post> qw = new QueryWrapper<>();
        if (field != null && !field.isBlank()) qw.eq("field", field);
        if (authorId != null) qw.eq("author_id", authorId);
        qw.orderByDesc("id");
        return postMapper.selectPage(new Page<>(page, size), qw);
    }

    public List<Post> byIds(List<Long> ids) {
        if (ids == null || ids.isEmpty()) return List.of();
        List<Post> list = postMapper.selectBatchIds(ids);
        // preserve requested order (matters for recommendation ranking)
        Map<Long, Post> m = new HashMap<>();
        for (Post p : list) m.put(p.getId(), p);
        List<Post> ordered = new ArrayList<>();
        for (Long id : ids) if (m.containsKey(id)) ordered.add(m.get(id));
        return ordered;
    }

    public List<Post> all() {
        return postMapper.selectList(new QueryWrapper<Post>().orderByDesc("id"));
    }

    public Post get(Long id) {
        Post p = postMapper.selectById(id);
        if (p != null) {
            postMapper.addView(id);
            redis.opsForZSet().incrementScore(Constants.REDIS_HOT_POSTS, String.valueOf(id), 0.2);
        }
        return p;
    }

    @Transactional
    public Post publish(Long authorId, String field, String content, String tags, String image) {
        String safeContent = content == null ? "" : content.trim();
        if (safeContent.isBlank()) throw new IllegalArgumentException("Post content cannot be empty");
        if (safeContent.length() > 280) throw new IllegalArgumentException("Post content cannot exceed 280 characters");

        String safeField = field == null || field.isBlank() ? "Governance & Reform" : field.trim();
        String safeTags = tags == null ? "" : tags.trim();
        if (safeTags.length() > 255) throw new IllegalArgumentException("Tags cannot exceed 255 characters");

        Post p = new Post();
        p.setAuthorId(authorId);
        p.setField(safeField);
        p.setContent(safeContent);
        p.setTags(safeTags);
        p.setImage(image == null || image.isBlank() ? "topic:" + safeField : image.trim());
        p.setLikeCount(0);
        p.setCommentCount(0);
        p.setFavoriteCount(0);
        p.setViewCount(0);
        int inserted = postMapper.insertPost(p);
        if (inserted != 1 || p.getId() == null) {
            throw new IllegalStateException("The post could not be saved");
        }
        // notify recommend-service so the new post enters the candidate pool immediately
        publishEvent(Constants.RK_POST_CREATED, Map.of(
                "postId", p.getId(), "authorId", authorId, "field", safeField));
        return p;
    }

    @Transactional
    public boolean like(Long postId, Long userId) {
        boolean exists = likeMapper.selectCount(new QueryWrapper<Like>()
                .eq("post_id", postId).eq("user_id", userId)) > 0;
        if (exists) {
            likeMapper.delete(new QueryWrapper<Like>().eq("post_id", postId).eq("user_id", userId));
            postMapper.addLike(postId, -1);
            bumpHot(postId, -1.0);
            publishEvent(Constants.RK_POST_INTERACT, Map.of(
                    "type", "like", "active", false, "postId", postId, "userId", userId));
            return false;
        }
        Like l = new Like();
        l.setPostId(postId);
        l.setUserId(userId);
        likeMapper.insert(l);
        postMapper.addLike(postId, 1);
        bumpHot(postId, 1.0);
        publishEvent(Constants.RK_POST_INTERACT, Map.of(
                "type", "like", "active", true, "postId", postId, "userId", userId));
        return true;
    }

    @Transactional
    public boolean favorite(Long postId, Long userId) {
        boolean exists = favoriteMapper.selectCount(new QueryWrapper<Favorite>()
                .eq("post_id", postId).eq("user_id", userId)) > 0;
        if (exists) {
            favoriteMapper.delete(new QueryWrapper<Favorite>().eq("post_id", postId).eq("user_id", userId));
            postMapper.addFavorite(postId, -1);
            bumpHot(postId, -1.5);
            publishEvent(Constants.RK_POST_INTERACT, Map.of(
                    "type", "favorite", "active", false, "postId", postId, "userId", userId));
            return false;
        }
        Favorite f = new Favorite();
        f.setPostId(postId);
        f.setUserId(userId);
        favoriteMapper.insert(f);
        postMapper.addFavorite(postId, 1);
        bumpHot(postId, 1.5);
        publishEvent(Constants.RK_POST_INTERACT, Map.of(
                "type", "favorite", "active", true, "postId", postId, "userId", userId));
        return true;
    }

    @Transactional
    public Comment comment(Long postId, Long userId, String content) {
        Comment c = new Comment();
        c.setPostId(postId);
        c.setUserId(userId);
        c.setContent(content);
        commentMapper.insert(c);
        postMapper.addComment(postId, 1);
        bumpHot(postId, 0.8);
        return c;
    }

    public List<Comment> comments(Long postId) {
        return commentMapper.selectList(new QueryWrapper<Comment>()
                .eq("post_id", postId).orderByDesc("id"));
    }

    public boolean isLiked(Long postId, Long userId) {
        return likeMapper.selectCount(new QueryWrapper<Like>()
                .eq("post_id", postId).eq("user_id", userId)) > 0;
    }

    public boolean isFavorited(Long postId, Long userId) {
        return favoriteMapper.selectCount(new QueryWrapper<Favorite>()
                .eq("post_id", postId).eq("user_id", userId)) > 0;
    }

    public List<Long> favoritePostIds(Long userId) {
        return favoriteMapper.selectList(new QueryWrapper<Favorite>()
                        .eq("user_id", userId).orderByDesc("created_at", "id"))
                .stream().map(Favorite::getPostId).toList();
    }

    public Map<Long, InteractionStatusDTO> interactionStatus(Long userId, List<Long> postIds) {
        if (postIds == null || postIds.isEmpty()) return Map.of();
        List<Long> ids = postIds.stream().filter(Objects::nonNull).distinct().limit(200).toList();
        if (ids.isEmpty()) return Map.of();

        Set<Long> liked = likeMapper.selectList(new QueryWrapper<Like>()
                        .eq("user_id", userId).in("post_id", ids))
                .stream().map(Like::getPostId).collect(java.util.stream.Collectors.toSet());
        Set<Long> favorited = favoriteMapper.selectList(new QueryWrapper<Favorite>()
                        .eq("user_id", userId).in("post_id", ids))
                .stream().map(Favorite::getPostId).collect(java.util.stream.Collectors.toSet());

        Map<Long, InteractionStatusDTO> status = new LinkedHashMap<>();
        for (Long id : ids) {
            status.put(id, new InteractionStatusDTO(liked.contains(id), favorited.contains(id)));
        }
        return status;
    }

    public List<AuthorInteractionDTO> interactionAuthors(Long userId) {
        return interactionProfile(userId).authors();
    }

    public InteractionProfileDTO interactionProfile(Long userId) {
        List<Like> likes = likeMapper.selectList(new QueryWrapper<Like>()
                .eq("user_id", userId).orderByDesc("created_at", "id"));
        List<Favorite> favorites = favoriteMapper.selectList(new QueryWrapper<Favorite>()
                .eq("user_id", userId).orderByDesc("created_at", "id"));

        List<Long> postIds = new ArrayList<>(likes.size() + favorites.size());
        for (Like like : likes) postIds.add(like.getPostId());
        for (Favorite favorite : favorites) postIds.add(favorite.getPostId());
        Map<Long, Post> posts = postMap(postIds.stream().distinct().toList());

        Map<Long, AuthorInteractionAccumulator> authors = new HashMap<>();
        Map<String, Double> fieldWeights = new HashMap<>();
        int interactionCount = 0;
        java.time.LocalDateTime latestInteractionAt = null;
        for (Like like : likes) {
            Post post = posts.get(like.getPostId());
            if (post == null || Objects.equals(post.getAuthorId(), userId)) continue;
            authors.computeIfAbsent(post.getAuthorId(), ignored -> new AuthorInteractionAccumulator())
                    .addLike(like.getCreatedAt());
            if (post.getField() != null && !post.getField().isBlank()) {
                fieldWeights.merge(post.getField(), 1.0, Double::sum);
            }
            interactionCount++;
            latestInteractionAt = latest(latestInteractionAt, like.getCreatedAt());
        }
        for (Favorite favorite : favorites) {
            Post post = posts.get(favorite.getPostId());
            if (post == null || Objects.equals(post.getAuthorId(), userId)) continue;
            authors.computeIfAbsent(post.getAuthorId(), ignored -> new AuthorInteractionAccumulator())
                    .addFavorite(favorite.getCreatedAt());
            if (post.getField() != null && !post.getField().isBlank()) {
                fieldWeights.merge(post.getField(), 2.0, Double::sum);
            }
            interactionCount++;
            latestInteractionAt = latest(latestInteractionAt, favorite.getCreatedAt());
        }

        List<AuthorInteractionDTO> authorProfiles = authors.entrySet().stream()
                .map(entry -> new AuthorInteractionDTO(
                        entry.getKey(),
                        entry.getValue().likeCount,
                        entry.getValue().favoriteCount,
                        entry.getValue().latestInteractionAt))
                .sorted(Comparator
                        .comparingInt((AuthorInteractionDTO item) ->
                                item.likeCount() + item.favoriteCount() * 2)
                        .reversed()
                        .thenComparing(AuthorInteractionDTO::latestInteractionAt,
                                Comparator.nullsLast(Comparator.reverseOrder())))
                .toList();
        return new InteractionProfileDTO(
                interactionCount,
                authorProfiles,
                Map.copyOf(fieldWeights),
                latestInteractionAt);
    }

    public PostInteractionPageDTO likedPosts(Long userId, int page, int size) {
        int safePage = Math.max(page, 1);
        int safeSize = Math.min(Math.max(size, 1), 50);
        IPage<Like> relations = likeMapper.selectPage(new Page<>(safePage, safeSize),
                new QueryWrapper<Like>().eq("user_id", userId).orderByDesc("created_at", "id"));
        List<PostInteractionDTO> records = toLikeViews(relations.getRecords());
        return new PostInteractionPageDTO(relations.getTotal(), safePage, safeSize, records);
    }

    public PostInteractionPageDTO favoritePosts(Long userId, int page, int size) {
        int safePage = Math.max(page, 1);
        int safeSize = Math.min(Math.max(size, 1), 50);
        IPage<Favorite> relations = favoriteMapper.selectPage(new Page<>(safePage, safeSize),
                new QueryWrapper<Favorite>().eq("user_id", userId).orderByDesc("created_at", "id"));
        List<PostInteractionDTO> records = toFavoriteViews(relations.getRecords());
        return new PostInteractionPageDTO(relations.getTotal(), safePage, safeSize, records);
    }

    private List<PostInteractionDTO> toLikeViews(List<Like> relations) {
        Map<Long, Post> posts = postMap(relations.stream().map(Like::getPostId).toList());
        List<PostInteractionDTO> out = new ArrayList<>();
        for (Like relation : relations) {
            Post post = posts.get(relation.getPostId());
            if (post != null) {
                out.add(new PostInteractionDTO(post.getId(), post.getAuthorId(), relation.getUserId(),
                        relation.getCreatedAt(), post));
            }
        }
        return out;
    }

    private List<PostInteractionDTO> toFavoriteViews(List<Favorite> relations) {
        Map<Long, Post> posts = postMap(relations.stream().map(Favorite::getPostId).toList());
        List<PostInteractionDTO> out = new ArrayList<>();
        for (Favorite relation : relations) {
            Post post = posts.get(relation.getPostId());
            if (post != null) {
                out.add(new PostInteractionDTO(post.getId(), post.getAuthorId(), relation.getUserId(),
                        relation.getCreatedAt(), post));
            }
        }
        return out;
    }

    private Map<Long, Post> postMap(List<Long> ids) {
        Map<Long, Post> out = new HashMap<>();
        for (Post post : byIds(ids)) out.put(post.getId(), post);
        return out;
    }

    private java.time.LocalDateTime latest(java.time.LocalDateTime first,
                                           java.time.LocalDateTime second) {
        if (first == null) return second;
        if (second == null) return first;
        return first.isAfter(second) ? first : second;
    }

    private static class AuthorInteractionAccumulator {
        private int likeCount;
        private int favoriteCount;
        private java.time.LocalDateTime latestInteractionAt;

        void addLike(java.time.LocalDateTime at) {
            likeCount++;
            touch(at);
        }

        void addFavorite(java.time.LocalDateTime at) {
            favoriteCount++;
            touch(at);
        }

        private void touch(java.time.LocalDateTime at) {
            if (at != null && (latestInteractionAt == null || at.isAfter(latestInteractionAt))) {
                latestInteractionAt = at;
            }
        }
    }

    /** trending post ids from Redis zset (used by recommend-service as a fallback signal) */
    public Set<String> hotPostIds(int n) {
        Set<String> s = redis.opsForZSet().reverseRange(Constants.REDIS_HOT_POSTS, 0, n - 1);
        return s == null ? Set.of() : s;
    }

    public Map<String, Object> adminStats() {
        LocalDateTime today = LocalDate.now().atStartOfDay();
        LocalDateTime yesterday = today.minusDays(1);
        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("totalPosts", postMapper.selectCount(null));
        stats.put("postsToday", countBetween(today, null));
        stats.put("postsYesterday", countBetween(yesterday, today));
        stats.put("interactionsToday", countInteractions(today, null));
        stats.put("interactionsYesterday", countInteractions(yesterday, today));
        return stats;
    }

    public Map<String, Object> adminStatsTrend(String rangeValue) {
        AdminTrendRange range = AdminTrendRange.parse(rangeValue);
        Map<String, Long> posts = toBucketMap(
                postMapper.countCreatedByBucket(range.start(), range.sqlPattern()));
        Map<String, Long> interactions = toBucketMap(
                postMapper.countInteractionsByBucket(range.start(), range.sqlPattern()));
        List<Map<String, Object>> points = range.buckets().stream().map(bucket -> {
            String key = range.bucketKey(bucket);
            Map<String, Object> point = new LinkedHashMap<>();
            point.put("timestamp", bucket.toString());
            point.put("label", range.label(bucket));
            point.put("posts", posts.getOrDefault(key, 0L));
            point.put("interactions", interactions.getOrDefault(key, 0L));
            return point;
        }).toList();
        return Map.of("range", range.key(), "points", points);
    }

    private long countBetween(LocalDateTime start, LocalDateTime end) {
        QueryWrapper<Post> query = new QueryWrapper<Post>().ge("created_at", start);
        if (end != null) query.lt("created_at", end);
        return postMapper.selectCount(query);
    }

    private long countInteractions(LocalDateTime start, LocalDateTime end) {
        QueryWrapper<Like> likes = new QueryWrapper<Like>().ge("created_at", start);
        QueryWrapper<Favorite> favorites = new QueryWrapper<Favorite>().ge("created_at", start);
        QueryWrapper<Comment> comments = new QueryWrapper<Comment>().ge("created_at", start);
        if (end != null) {
            likes.lt("created_at", end);
            favorites.lt("created_at", end);
            comments.lt("created_at", end);
        }
        return likeMapper.selectCount(likes) + favoriteMapper.selectCount(favorites)
                + commentMapper.selectCount(comments);
    }

    private Map<String, Long> toBucketMap(List<TrendBucketCount> rows) {
        Map<String, Long> result = new HashMap<>();
        for (TrendBucketCount row : rows) {
            result.put(row.getBucket(), row.getTotal() == null ? 0L : row.getTotal());
        }
        return result;
    }

    private void bumpHot(Long postId, double delta) {
        redis.opsForZSet().incrementScore(Constants.REDIS_HOT_POSTS, String.valueOf(postId), delta);
    }

    private void publishEvent(String routingKey, Map<String, Object> payload) {
        try {
            rabbit.convertAndSend(Constants.EXCHANGE_POST, routingKey, payload);
        } catch (Exception ignore) {
            // MQ outage must not break the user-facing write path
        }
    }
}
