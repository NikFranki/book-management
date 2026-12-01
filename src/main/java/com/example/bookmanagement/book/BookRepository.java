package com.example.bookmanagement.book;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;
import java.util.Optional;
import java.math.BigDecimal;

@Mapper
public interface BookRepository {
    @Select("SELECT id, title, author, isbn, price, COALESCE(available_copies, 0) AS available_copies FROM books ORDER BY id DESC LIMIT #{size} OFFSET #{offset}")
    List<Book> findPage(@Param("offset") long offset, @Param("size") int size);

    @Select("SELECT COUNT(*) FROM books")
    long countAll();

    @Select("SELECT b.id, b.title, b.author, b.isbn, b.price, COALESCE(b.available_copies, 0) AS available_copies, COUNT(br.id) AS borrow_count " +
            "FROM books b JOIN borrow_records br ON br.book_id = b.id " +
            "GROUP BY b.id, b.title, b.author, b.isbn, b.price, b.available_copies " +
            "ORDER BY borrow_count DESC, MAX(br.borrowed_at) DESC, b.id DESC LIMIT #{limit}")
    @org.apache.ibatis.annotations.ConstructorArgs({
            @org.apache.ibatis.annotations.Arg(column = "id", javaType = Long.class),
            @org.apache.ibatis.annotations.Arg(column = "title", javaType = String.class),
            @org.apache.ibatis.annotations.Arg(column = "author", javaType = String.class),
            @org.apache.ibatis.annotations.Arg(column = "isbn", javaType = String.class),
            @org.apache.ibatis.annotations.Arg(column = "price", javaType = BigDecimal.class),
            @org.apache.ibatis.annotations.Arg(column = "available_copies", javaType = Integer.class),
            @org.apache.ibatis.annotations.Arg(column = "borrow_count", javaType = Long.class)
    })
    List<PopularBookResponse> findPopularBooks(@Param("limit") int limit);

    @Select("SELECT id, title, author, isbn, price, COALESCE(available_copies, 0) AS available_copies FROM books WHERE LOWER(title) LIKE LOWER(CONCAT('%', #{keyword}, '%')) OR LOWER(author) LIKE LOWER(CONCAT('%', #{keyword}, '%')) ORDER BY id DESC LIMIT #{size} OFFSET #{offset}")
    List<Book> searchPage(@Param("keyword") String keyword, @Param("offset") long offset, @Param("size") int size);

    @Select("SELECT COUNT(*) FROM books WHERE LOWER(title) LIKE LOWER(CONCAT('%', #{keyword}, '%')) OR LOWER(author) LIKE LOWER(CONCAT('%', #{keyword}, '%'))")
    long countSearch(@Param("keyword") String keyword);

    @Select("SELECT id, title, author, isbn, price, COALESCE(available_copies, 0) AS available_copies FROM books WHERE id = #{id}")
    Optional<Book> findById(@Param("id") Long id);

    @Select("SELECT id, title, author, isbn, price, COALESCE(available_copies, 0) AS available_copies FROM books WHERE id = #{id} FOR UPDATE")
    Optional<Book> findByIdForUpdate(@Param("id") Long id);

    @Insert("INSERT INTO books (title, author, isbn, price, available_copies) VALUES (#{title}, #{author}, #{isbn}, #{price}, #{availableCopies})")
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(Book book);

    @Update("UPDATE books SET title=#{title}, author=#{author}, isbn=#{isbn}, price=#{price}, available_copies=#{availableCopies} WHERE id=#{id}")
    int update(Book book);

    @Update("UPDATE books SET available_copies = available_copies - 1 WHERE id = #{id} AND available_copies > 0")
    int decrementAvailableCopiesIfAvailable(@Param("id") Long id);

    @Update("UPDATE books SET available_copies = COALESCE(available_copies, 0) + 1 WHERE id = #{id}")
    int incrementAvailableCopies(@Param("id") Long id);

    @Delete("DELETE FROM books WHERE id = #{id}")
    int deleteById(@Param("id") Long id);

    @Select("SELECT COUNT(*) > 0 FROM books WHERE id = #{id}")
    boolean existsById(@Param("id") Long id);

    @Delete("DELETE FROM books")
    int deleteAll();

    @Select("SELECT COUNT(*) FROM books")
    long count();

    default Book save(Book book) {
        if (book.getId() == null) insert(book); else update(book);
        return book;
    }

    default Book saveAndFlush(Book book) { return save(book); }
}
