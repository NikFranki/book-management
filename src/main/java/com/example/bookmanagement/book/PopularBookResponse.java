package com.example.bookmanagement.book;

import java.io.Serializable;
import java.math.BigDecimal;

public record PopularBookResponse(
        Long id,
        String title,
        String author,
        String isbn,
        BigDecimal price,
        Integer availableCopies,
        Long borrowCount
) implements Serializable {
}
