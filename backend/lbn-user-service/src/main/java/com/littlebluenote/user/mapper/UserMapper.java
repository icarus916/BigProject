package com.littlebluenote.user.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.littlebluenote.common.dto.TrendBucketCount;
import com.littlebluenote.user.entity.User;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface UserMapper extends BaseMapper<User> {
    @Select("""
        SELECT DATE_FORMAT(created_at, #{format}) AS bucket, COUNT(*) AS total
        FROM lbn_user
        WHERE created_at >= #{start}
        GROUP BY DATE_FORMAT(created_at, #{format})
        ORDER BY bucket
        """)
    List<TrendBucketCount> countCreatedByBucket(@Param("start") LocalDateTime start,
                                                @Param("format") String format);
}
