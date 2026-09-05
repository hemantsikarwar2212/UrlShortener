package com.example.ShortUrl.service;

import com.example.ShortUrl.dto.CreateUrlRequest;
import com.example.ShortUrl.dto.CreateUrlResponse;
import com.example.ShortUrl.entity.UrlMapping;
import com.example.ShortUrl.exception.UrlException.InvalidUrlException;
import com.example.ShortUrl.exception.UrlException.UrlExpiredException;
import com.example.ShortUrl.exception.UrlException.UrlNotFoundException;
import com.example.ShortUrl.generator.ShortCodeGenerator;
import com.example.ShortUrl.repository.UrlRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.time.Instant;

@Service
public class UrlService {

    private final UrlRepository urlRepository;
    private final ShortCodeGenerator shortCodeGenerator;

    public UrlService(UrlRepository urlRepository, ShortCodeGenerator shortCodeGenerator) {
        this.urlRepository = urlRepository;
        this.shortCodeGenerator = shortCodeGenerator;
    }

    @Transactional
    public CreateUrlResponse shortenUrl(CreateUrlRequest request, String baseUrl) {
        String longUrl = validateAndNormalizeUrl(request.getUrl());

        // Reuse existing active mapping if non-expiring URL already exists
        if (request.getExpiresAt() == null) {
            var existing = urlRepository.findByLongUrlAndExpiredAtIsNull(longUrl);
            if (existing.isPresent()) {
                UrlMapping mapping = existing.get();
                return toResponse(mapping, baseUrl);
            }
        }

        Long id = urlRepository.getNextSequenceId();
        String shortCode = shortCodeGenerator.generate(id);

        UrlMapping mapping = UrlMapping.builder()
                .id(id)
                .shortCode(shortCode)
                .longUrl(longUrl)
                .createdAt(Instant.now())
                .expiredAt(request.getExpiresAt())
                .build();

        urlRepository.save(mapping);
        return toResponse(mapping, baseUrl);
    }

    @Transactional(readOnly = true)
    public String getOriginalUrl(String shortCode) {
        UrlMapping mapping = urlRepository.findByShortCode(shortCode)
                .orElseThrow(() -> new UrlNotFoundException("Short URL not found for code: " + shortCode));

        if (mapping.getExpiredAt() != null && mapping.getExpiredAt().isBefore(Instant.now())) {
            throw new UrlExpiredException("Short URL has expired");
        }

        return mapping.getLongUrl();
    }

    private String validateAndNormalizeUrl(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) {
            throw new InvalidUrlException("URL must not be empty");
        }
        String trimmed = rawUrl.trim();
        try {
            URI uri = URI.create(trimmed);
            String scheme = uri.getScheme();
            if (scheme == null || (!scheme.equalsIgnoreCase("http") && !scheme.equalsIgnoreCase("https"))) {
                throw new InvalidUrlException("URL must use HTTP or HTTPS protocol");
            }
            if (uri.getHost() == null || uri.getHost().isBlank()) {
                throw new InvalidUrlException("URL must contain a valid host");
            }
            return trimmed;
        } catch (IllegalArgumentException e) {
            throw new InvalidUrlException("Malformed URL: " + e.getMessage());
        }
    }

    private CreateUrlResponse toResponse(UrlMapping mapping, String baseUrl) {
        String shortUrl = baseUrl.replaceAll("/+$", "") + "/" + mapping.getShortCode();
        return new CreateUrlResponse(
                mapping.getShortCode(),
                shortUrl,
                mapping.getLongUrl(),
                mapping.getExpiredAt()
        );
    }
}
