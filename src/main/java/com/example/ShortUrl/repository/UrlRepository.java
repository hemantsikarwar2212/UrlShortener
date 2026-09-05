package com.example.ShortUrl.repository;

import com.example.ShortUrl.entity.UrlMapping;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface UrlRepository extends JpaRepository<UrlMapping, Long> {
    Optional<UrlMapping> findByShortCode(String shortCode);
    Optional<UrlMapping> findByLongUrlAndExpiredAtIsNull(String longUrl);
    boolean existsByShortCode(String shortCode);

    @Query(value = "SELECT nextval('url_id_seq')", nativeQuery = true)
    Long getNextSequenceId();
}
