package com.urlshortener.repository;

import com.urlshortener.model.Url;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Optional;

@Repository
public interface UrlRepository extends JpaRepository<Url, Long> {
    Optional<Url> findByShortCode(String shortCode);

    @Transactional
    @Modifying
    @Query(value = """
            INSERT INTO urls (short_code, original_url, created_at, expires_at, click_count)
            VALUES (:shortCode, :originalUrl, :createdAt, :expiresAt, 0)
            ON CONFLICT (short_code) DO NOTHING
            """, nativeQuery = true)
    int insertIfAvailable(String shortCode, String originalUrl, LocalDateTime createdAt, LocalDateTime expiresAt);

    @Transactional
    @Modifying
    @Query("""
            UPDATE Url u SET u.clickCount = u.clickCount + 1
            WHERE u.shortCode = :shortCode AND (u.expiresAt IS NULL OR u.expiresAt > :now)
            """)
    int incrementClick(String shortCode, LocalDateTime now);
}
