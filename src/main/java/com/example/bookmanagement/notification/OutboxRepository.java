package com.example.bookmanagement.notification;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;
import java.util.List;

@Mapper
public interface OutboxRepository {
    @Insert("INSERT INTO outbox_events (id, event_type, payload, created_at) VALUES (#{id}, #{eventType}, #{payload}, #{createdAt})")
    int insert(OutboxEvent event);

    @Select("SELECT id, event_type, payload, created_at FROM outbox_events WHERE published_at IS NULL ORDER BY created_at ASC LIMIT 100")
    List<OutboxEvent> findPending();

    @Update("UPDATE outbox_events SET published_at = #{publishedAt} WHERE id = #{id} AND published_at IS NULL")
    int markPublished(@Param("id") String id, @Param("publishedAt") Instant publishedAt);

    @org.apache.ibatis.annotations.Delete("DELETE FROM outbox_events")
    int deleteAll();
}
