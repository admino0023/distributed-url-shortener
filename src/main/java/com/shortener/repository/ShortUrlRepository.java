package com.shortener.repository;

import com.shortener.entity.ShortUrl;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface ShortUrlRepository extends JpaRepository<ShortUrl, Long> {

    Optional<ShortUrl> findByShortCode(String shortCode);

    boolean existsByShortCode(String shortCode);

    Optional<ShortUrl> findByUserIdAndIdempotencyKey(Long userId, String idempotencyKey);

    Page<ShortUrl> findByUserId(Long userId, Pageable pageable);

    @Query("""
            SELECT s FROM ShortUrl s
            WHERE s.userId = :userId
              AND (LOWER(s.longUrl) LIKE LOWER(CONCAT('%', :search, '%'))
                   OR LOWER(s.shortCode) LIKE LOWER(CONCAT('%', :search, '%')))
            """)
    Page<ShortUrl> searchByUserId(@Param("userId") Long userId, @Param("search") String search, Pageable pageable);

    /**
     * Atomic, race-safe click counter increment - avoids the classic
     * read-modify-write lost-update bug under concurrent redirects, and is
     * cheaper than pessimistic/optimistic locking for a simple counter bump.
     */
    @Modifying
    @Query("UPDATE ShortUrl s SET s.clickCount = s.clickCount + :delta WHERE s.id = :id")
    int incrementClickCount(@Param("id") Long id, @Param("delta") long delta);
}
