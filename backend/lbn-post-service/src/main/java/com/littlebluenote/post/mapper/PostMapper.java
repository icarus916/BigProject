package com.littlebluenote.post.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.littlebluenote.common.dto.TrendBucketCount;
import com.littlebluenote.post.entity.Post;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface PostMapper extends BaseMapper<Post> {
    @Select("""
        SELECT DATE_FORMAT(created_at, #{format}) AS bucket, COUNT(*) AS total
        FROM lbn_post
        WHERE created_at >= #{start}
        GROUP BY DATE_FORMAT(created_at, #{format})
        ORDER BY bucket
        """)
    List<TrendBucketCount> countCreatedByBucket(@Param("start") LocalDateTime start,
                                                @Param("format") String format);

    @Select("""
        SELECT DATE_FORMAT(created_at, #{format}) AS bucket, COUNT(*) AS total
        FROM (
          SELECT created_at FROM lbn_like WHERE created_at >= #{start}
          UNION ALL
          SELECT created_at FROM lbn_favorite WHERE created_at >= #{start}
          UNION ALL
          SELECT created_at FROM lbn_comment WHERE created_at >= #{start}
        ) interactions
        GROUP BY DATE_FORMAT(created_at, #{format})
        ORDER BY bucket
        """)
    List<TrendBucketCount> countInteractionsByBucket(@Param("start") LocalDateTime start,
                                                     @Param("format") String format);

    @Insert("""
            INSERT INTO lbn_post (
                author_id, field, content, tags, image,
                like_count, comment_count, favorite_count, view_count
            ) VALUES (
                #{authorId}, #{field}, #{content}, #{tags}, #{image},
                #{likeCount}, #{commentCount}, #{favoriteCount}, #{viewCount}
            )
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id", keyColumn = "id")
    int insertPost(Post post);

    @Update("UPDATE lbn_post SET like_count = GREATEST(like_count + #{delta}, 0) WHERE id = #{id}")
    void addLike(@Param("id") Long id, @Param("delta") int delta);

    @Update("UPDATE lbn_post SET favorite_count = GREATEST(favorite_count + #{delta}, 0) WHERE id = #{id}")
    void addFavorite(@Param("id") Long id, @Param("delta") int delta);

    @Update("UPDATE lbn_post SET comment_count = GREATEST(comment_count + #{delta}, 0) WHERE id = #{id}")
    void addComment(@Param("id") Long id, @Param("delta") int delta);

    @Update("UPDATE lbn_post SET view_count = view_count + 1 WHERE id = #{id}")
    void addView(@Param("id") Long id);
}
