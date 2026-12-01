package com.example.bookmanagement.notification;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.Instant;
import java.util.List;

@Mapper
public interface NotificationRepository {
    @Select("SELECT id, title, message, created_at, read_at FROM app_notifications WHERE recipient_name = #{username} ORDER BY created_at DESC")
    List<NotificationResponse> findAllForUser(@Param("username") String username);

    @org.apache.ibatis.annotations.Update("UPDATE app_notifications SET read_at = #{readAt} WHERE recipient_name = #{username} AND read_at IS NULL")
    int markAllReadForUser(@Param("username") String username, @Param("readAt") Instant readAt);

    @Select("SELECT COUNT(*) > 0 FROM app_notifications WHERE event_id = #{eventId}")
    boolean existsByEventId(@Param("eventId") String eventId);

    @Insert("INSERT INTO app_notifications (event_id, recipient_name, title, message, created_at) VALUES (#{eventId}, #{recipient}, #{title}, #{message}, #{createdAt})")
    int insert(@Param("eventId") String eventId, @Param("recipient") String recipient,
               @Param("title") String title, @Param("message") String message,
               @Param("createdAt") Instant createdAt);

    @org.apache.ibatis.annotations.Delete("DELETE FROM app_notifications")
    int deleteAll();
}
