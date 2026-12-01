package com.example.bookmanagement.borrowing;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Mapper
public interface BorrowApplicationRepository {
    String COLUMNS = "SELECT r.id, r.book_id, b.title AS book_title, r.borrower_name, r.requested_at, r.status, r.decided_at, r.decided_by FROM borrow_requests r JOIN books b ON b.id = r.book_id ";

    @Select(COLUMNS + "WHERE r.borrower_name = #{username} ORDER BY r.requested_at DESC")
    List<BorrowApplicationResponse> findAllForReader(@Param("username") String username);

    @Select(COLUMNS + "WHERE r.status = 'PENDING' ORDER BY r.requested_at ASC")
    List<BorrowApplicationResponse> findPending();

    @Select(COLUMNS + "WHERE r.book_id = #{bookId} AND r.borrower_name = #{username} AND r.status = 'PENDING' ORDER BY r.requested_at ASC LIMIT 1")
    Optional<BorrowApplicationResponse> findPendingForBookAndReader(
            @Param("bookId") Long bookId, @Param("username") String username);

    @Select(COLUMNS + "WHERE r.id = #{id}")
    Optional<BorrowApplicationResponse> findResponseById(@Param("id") Long id);

    @Select("SELECT id, book_id, borrower_name, requested_at, status, decided_at, decided_by FROM borrow_requests WHERE id = #{id}")
    Optional<BorrowApplication> findById(@Param("id") Long id);

    @Insert("INSERT INTO borrow_requests (book_id, borrower_name, requested_at, status) VALUES (#{bookId}, #{borrowerName}, #{requestedAt}, 'PENDING')")
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(BorrowApplication application);

    @Update("UPDATE borrow_requests SET status = #{status}, decided_at = #{decidedAt}, decided_by = #{decidedBy} WHERE id = #{id} AND status = 'PENDING'")
    int decide(@Param("id") Long id, @Param("status") BorrowRequestStatus status,
               @Param("decidedAt") Instant decidedAt, @Param("decidedBy") String decidedBy);

    @Select("SELECT COUNT(*) FROM borrow_requests WHERE status = 'PENDING'")
    long countPending();

    @org.apache.ibatis.annotations.Delete("DELETE FROM borrow_requests")
    int deleteAll();
}
