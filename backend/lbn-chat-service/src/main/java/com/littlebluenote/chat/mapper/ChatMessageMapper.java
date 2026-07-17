package com.littlebluenote.chat.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.littlebluenote.common.dto.TrendBucketCount;
import com.littlebluenote.chat.entity.ChatMessage;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface ChatMessageMapper extends BaseMapper<ChatMessage> {
    @Select("""
        SELECT DATE_FORMAT(created_at, #{format}) AS bucket, COUNT(*) AS total
        FROM lbn_message
        WHERE created_at >= #{start}
        GROUP BY DATE_FORMAT(created_at, #{format})
        ORDER BY bucket
        """)
    List<TrendBucketCount> countCreatedByBucket(@Param("start") LocalDateTime start,
                                                @Param("format") String format);

    @Insert("""
        INSERT IGNORE INTO lbn_message
          (conversation_id, sender_id, client_message_id, message_type, content,
           status, reply_to_id, created_at, edited_at, recalled_at)
        VALUES
          (#{conversationId}, #{senderId}, #{clientMessageId}, #{messageType}, #{content},
           #{status}, #{replyToId}, #{createdAt}, #{editedAt}, #{recalledAt})
        """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insertIdempotent(ChatMessage message);
}
